package com.didyme.verbatim.recorder

import android.content.Context
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Pass
import com.didyme.verbatim.data.TranslationRow
import com.didyme.verbatim.engine.Bergamot
import com.didyme.verbatim.engine.Catalog
import com.didyme.verbatim.engine.Llm
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.engine.ModelStore
import com.didyme.verbatim.engine.MtRoute
import com.didyme.verbatim.engine.Speech
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/** Retraduction « précision maximale » en cours (TranslateGemma). */
data class GemmaJob(val recordingId: Long, val lang: String, val done: Int, val total: Int, val error: String? = null)

/**
 * Traduction pour toute l'application : Bergamot (direct et après coup) sur un thread dédié,
 * TranslateGemma (précision maximale, lent) sur un autre. Les traductions d'un enregistrement
 * sont rangées en base, une par segment et par langue.
 */
class TranslationService private constructor(context: Context) {
    private val dao = LibraryDb.get(context).dao()
    val models: List<ModelSpec> = Catalog.parse(context.assets.open("catalog.json").bufferedReader().readText())
    val store = ModelStore.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mt = Executors.newSingleThreadExecutor { Thread(it, "translation") }.asCoroutineDispatcher()
    private val llm = Executors.newSingleThreadExecutor { Thread(it, "gemma") }.asCoroutineDispatcher()
    private var bergamot: Bergamot? = null

    private val _gemma = MutableStateFlow<GemmaJob?>(null)
    val gemma: StateFlow<GemmaJob?> = _gemma.asStateFlow()
    private var gemmaJob: Job? = null
    @Volatile private var gemmaModel: Llm? = null

    fun canTranslate(src: String, tgt: String) = MtRoute.route(store, models, src, tgt) != null

    /** Modèles Bergamot à installer pour src→tgt. */
    fun missing(src: String, tgt: String): List<ModelSpec> = MtRoute.needed(models, src, tgt).filterNot(store::isInstalled)

    val gemmaSpec get() = models.firstOrNull { it.id == Llm.ID }
    fun gemmaInstalled() = gemmaSpec?.let(store::isInstalled) == true

    /** Traduit des phrases (Bergamot) ; ordre conservé. */
    suspend fun translate(texts: List<String>, src: String, tgt: String): List<String> = withContext(mt) {
        (bergamot ?: Bergamot(store, models).also { bergamot = it }).translate(texts, src, tgt)
    }

    /**
     * Traduit (Bergamot) les segments d'une passe qui n'ont pas encore de traduction dans [tgt].
     * Chaque segment part de sa langue ([com.didyme.verbatim.data.SegmentRow.lang], sinon [src]) ;
     * un segment déjà dans la langue d'arrivée est sa propre traduction.
     */
    suspend fun fill(id: Long, pass: Pass, src: String, tgt: String) {
        val todo = dao.untranslated(id, pass, tgt)
        for ((lang, segs) in todo.groupBy { it.lang ?: src }) {
            if (lang == tgt) { segs.forEach { dao.upsert(TranslationRow(segmentId = it.id, lang = tgt, engine = ENGINE_MT, text = it.text)) }; continue }
            if (!canTranslate(lang, tgt)) continue
            for (batch in segs.chunked(BATCH)) {
                val out = translate(batch.map { it.text }, lang, tgt)
                batch.zip(out).forEach { (seg, text) -> dao.upsert(TranslationRow(segmentId = seg.id, lang = tgt, engine = ENGINE_MT, text = text)) }
            }
        }
    }

    /** Une traduction possible d'au moins une langue de [langs] vers [tgt] (ou rien à traduire). */
    fun canTranslateAny(langs: Collection<String>, tgt: String) = langs.all { it == tgt } || langs.any { it != tgt && canTranslate(it, tgt) }

    /** Retraduit tout un enregistrement avec TranslateGemma, phrase par phrase, en tâche de fond. */
    fun retranslateMax(id: Long, pass: Pass, src: String, tgt: String) {
        val spec = gemmaSpec?.takeIf(store::isInstalled) ?: return
        if (gemmaJob?.isActive == true) return
        gemmaJob = scope.launch {
            try {
                val segs = dao.untranslated(id, pass, tgt, engine = ENGINE_LLM)
                val total = dao.segmentsNow(id, pass).size
                var done = total - segs.size
                _gemma.value = GemmaJob(id, tgt, done, total)
                withContext(llm) {
                    Llm(store, spec).also { gemmaModel = it }.use { model ->
                        for (seg in segs) {
                            ensureActive()
                            val from = seg.lang ?: src
                            val text = if (from == tgt) seg.text else model.translate(seg.text, from, tgt)
                            dao.upsert(TranslationRow(segmentId = seg.id, lang = tgt, engine = ENGINE_LLM, text = text))
                            _gemma.value = GemmaJob(id, tgt, ++done, total)
                        }
                    }
                }
                _gemma.value = null
            } catch (e: CancellationException) {
                _gemma.value = null
                throw e
            } catch (e: Throwable) {
                _gemma.value = _gemma.value?.copy(error = e.message ?: e.toString())
            } finally {
                gemmaModel = null
            }
        }
    }

    fun cancelMax() { gemmaModel?.cancel(); gemmaJob?.cancel() }
    fun clearMaxError() { if (_gemma.value?.error != null) _gemma.value = null }

    companion object {
        const val ENGINE_MT = "bergamot"
        const val ENGINE_LLM = "gemma"
        private const val BATCH = 16

        @Volatile private var instance: TranslationService? = null
        fun get(context: Context): TranslationService = instance ?: synchronized(this) { instance ?: TranslationService(context.applicationContext).also { instance = it } }
    }
}

/**
 * Lecture à voix haute (voix Piper) pour toute l'application : une seule phrase à la fois,
 * interruptible. [speaking] donne l'index de la phrase en cours dans la dernière liste lancée.
 */
class VoiceService private constructor(context: Context) {
    private val translation = TranslationService.get(context)
    private val prefs = com.didyme.verbatim.data.Prefs.get(context)
    private fun preferred(lang: String) = prefs.settings.value.voices[lang]
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "speech") }.asCoroutineDispatcher()
    private var speech: Speech? = null
    private var job: Job? = null
    /** Chaque lecture a son numéro ; une lecture s'arrête dès qu'une autre commence ou que [stop] est appelé. */
    @Volatile private var generation = 0

    private val _speaking = MutableStateFlow<Int?>(null)
    val speaking: StateFlow<Int?> = _speaking.asStateFlow()

    private val engine get() = speech ?: Speech(translation.store, translation.models).also { speech = it }

    /** Les voix du catalogue pour [lang] (voix par défaut en tête). */
    fun voices(lang: String) = Speech.voicesOf(translation.models, lang)

    /** Voix utilisée pour [lang] : la préférée si installée, sinon une voix installée (défaut en premier). */
    fun chosen(lang: String): ModelSpec? = voices(lang).filter(translation.store::isInstalled).let { v -> v.firstOrNull { it.id == preferred(lang) } ?: v.firstOrNull() }

    fun canSpeak(lang: String) = missing(lang).isEmpty()
    fun missing(lang: String): List<ModelSpec> =
        Speech.needed(translation.models, chosen(lang) ?: voices(lang).firstOrNull())
            .filterNot(translation.store::isInstalled)

    /** Fait entendre [voice] sur une phrase d'exemple de sa langue. */
    fun preview(voice: ModelSpec) {
        val lang = voice.languages.first()
        stop()
        val gen = generation
        job = scope.launch {
            withContext(thread) {
                val (samples, rate) = engine.synthesize(SAMPLES[lang] ?: SAMPLES.getValue("en"), voice)
                _speaking.value = -1
                Speech.play(samples, rate) { generation != gen }
            }
            if (generation == gen) _speaking.value = null
        }
    }

    /** Lit [texts] dans l'ordre (la phrase suivante se prépare pendant que la précédente est jouée). */
    fun speak(texts: List<String>, lang: String, onDone: () -> Unit = {}) {
        stop()
        val gen = generation
        val stopped = { generation != gen }
        job = scope.launch {
            try {
                withContext(thread) {
                    for ((i, t) in texts.withIndex()) {
                        if (stopped()) break
                        if (t.isBlank()) continue
                        val (samples, rate) = engine.synthesize(t, lang, preferred(lang))
                        if (stopped()) break
                        _speaking.value = i
                        Speech.play(samples, rate, stopped)
                    }
                }
            } finally {
                if (!stopped()) _speaking.value = null
                onDone()
            }
        }
    }

    /** Lit une phrase et rend la main à la fin (mode conversation). */
    suspend fun say(text: String, lang: String) = withContext(thread) {
        val gen = generation
        val (samples, rate) = engine.synthesize(text, lang, preferred(lang))
        Speech.play(samples, rate) { generation != gen }
    }

    fun stop() { generation++; job = null; _speaking.value = null }

    companion object {
        /** Phrase d'essai des voix, dans chaque langue. */
        val SAMPLES = mapOf(
            "fr" to "Bonjour, je suis la voix qui lira vos traductions.",
            "en" to "Hello, I am the voice that will read your translations.",
            "es" to "Hola, soy la voz que leerá sus traducciones.",
            "de" to "Hallo, ich bin die Stimme, die Ihre Übersetzungen vorliest.",
            "it" to "Ciao, sono la voce che leggerà le tue traduzioni.",
            "pt" to "Olá, eu sou a voz que vai ler as suas traduções.",
            "nl" to "Hallo, ik ben de stem die je vertalingen voorleest.",
            "pl" to "Dzień dobry, jestem głosem, który przeczyta twoje tłumaczenia.",
            "cs" to "Dobrý den, jsem hlas, který vám bude číst překlady.",
            "sk" to "Dobrý deň, som hlas, ktorý vám bude čítať preklady.",
            "zh" to "您好，我是为您朗读译文的声音。",
            "uk" to "Привіт, я голос, який читатиме ваші переклади.",
            "ru" to "Здравствуйте, я голос, который будет читать ваши переводы.",
        )

        @Volatile private var instance: VoiceService? = null
        fun get(context: Context): VoiceService = instance ?: synchronized(this) { instance ?: VoiceService(context.applicationContext).also { instance = it } }
    }
}
