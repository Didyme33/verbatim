package com.didyme.verbatim.recorder

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.didyme.verbatim.BuildConfig
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Pass
import com.didyme.verbatim.data.TranslationRow
import com.didyme.verbatim.engine.Bergamot
import com.didyme.verbatim.engine.Catalog
import com.didyme.verbatim.engine.ChipGemma
import com.didyme.verbatim.engine.ChipGuard
import com.didyme.verbatim.engine.Llm
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.engine.ModelStore
import com.didyme.verbatim.engine.MtRoute
import com.didyme.verbatim.engine.Speech
import com.didyme.verbatim.engine.Translator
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors

/** Retraduction « précision maximale » en cours (TranslateGemma). */
data class GemmaJob(val recordingId: Long, val lang: String, val done: Int, val total: Int, val error: String? = null)

/** Un Gemma pendant une conversation : gardé en mémoire tant qu'elle est à l'écran. */
sealed interface LiveGemma {
    /** [percent] : null si le moteur ne dit pas où il en est (Tensor G6, une ou deux secondes). */
    data class Loading(val percent: Int?) : LiveGemma
    data object Ready : LiveGemma
    /** Bergamot traduit à sa place ; [memory] : le téléphone n'avait pas la place. */
    data class Failed(val memory: Boolean) : LiveGemma
}

/**
 * Traduction pour toute l'application : Bergamot (direct et après coup) sur un thread dédié,
 * TranslateGemma (précision maximale, lent) sur un autre. Il n'est chargé qu'une fois : la retraduction d'un
 * enregistrement et la conversation se le partagent, phrase par phrase, et le dernier servi le libère. Une conversation
 * peut aussi passer par Gemma sur le Tensor G6 ([ChipGemma]), sur un troisième thread. Les traductions d'un enregistrement
 * sont rangées en base, une par segment et par langue.
 */
class TranslationService private constructor(context: Context) {
    private val dao = LibraryDb.get(context).dao()
    val models: List<ModelSpec> = Catalog.load(context)
    val store = ModelStore.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mt = Executors.newSingleThreadExecutor { Thread(it, "translation") }.asCoroutineDispatcher()
    private val llm = Executors.newSingleThreadExecutor { Thread(it, "gemma") }.asCoroutineDispatcher()
    private var bergamot: Bergamot? = null

    private val _gemma = MutableStateFlow<GemmaJob?>(null)
    val gemma: StateFlow<GemmaJob?> = _gemma.asStateFlow()
    private var gemmaJob: Job? = null
    /** Chargé et libéré sur le thread [llm] seulement. */
    @Volatile private var gemmaModel: Llm? = null
    /** Qui a besoin de TranslateGemma ([TALK], [JOB]) ; qui s'en sert en ce moment. */
    private val holders = HashSet<String>()
    @Volatile private var serving: String? = null
    private val activity = context.getSystemService(ActivityManager::class.java)

    /** Gemma sur le Tensor G6, chargé et libéré sur le thread [chipThread] seulement ; [chipHeld] : la conversation en veut. */
    private val chipThread = Executors.newSingleThreadExecutor { Thread(it, "tensor-g6") }.asCoroutineDispatcher()
    @Volatile private var chip: ChipGemma? = null
    @Volatile private var chipHeld = false
    /** Combien de fois une conversation a demandé TranslateGemma : reconnaît un chargement interrompu puis redemandé. */
    @Volatile private var talks = 0
    /** Celui que la conversation a choisi. */
    @Volatile private var wanted = Translator.BERGAMOT
    private val guard = ChipGuard(File(context.noBackupFilesDir, "tensor-g6"), BuildConfig.VERSION_CODE)
    private val app = context

    private val _live = MutableStateFlow<Map<Translator, LiveGemma>>(emptyMap())
    /** Où en est chaque Gemma demandé par la conversation ; absent : pas demandé, ou rendu. */
    val live: StateFlow<Map<Translator, LiveGemma>> = _live.asStateFlow()

    fun canTranslate(src: String, tgt: String) = MtRoute.route(store, models, src, tgt) != null

    /** Modèles Bergamot à installer pour src→tgt. */
    fun missing(src: String, tgt: String): List<ModelSpec> = MtRoute.needed(models, src, tgt).filterNot(store::isInstalled)

    val gemmaSpec get() = models.firstOrNull { it.id == Llm.ID }
    fun gemmaInstalled() = gemmaSpec?.let(store::isInstalled) == true
    /** Null sur un téléphone sans Tensor G6. */
    val chipSpec get() = models.firstOrNull { it.id == ChipGemma.ID }
    /** Le Tensor G6 a planté deux fois de suite avec Gemma : il est laissé de côté un moment. L'essai en cours ne compte pas. */
    fun chipBlocked() = Translator.CHIP !in _live.value && guard.blocked()

    /** Ceux qui peuvent traduire une conversation sur ce téléphone, Bergamot toujours. */
    fun translators(): List<Translator> = Translator.entries.filter {
        when (it) {
            Translator.CHIP -> chipSpec?.let(store::isInstalled) == true && !chipBlocked()
            Translator.GEMMA -> gemmaSpec?.let(store::isInstalled) == true
            Translator.BERGAMOT -> true
        }
    }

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

    private fun held(who: String? = null) = synchronized(holders) { if (who == null) holders.isNotEmpty() else who in holders }

    /** Le modèle, chargé au besoin (thread [llm]). [onLoad] : pour cent, faux interrompt. Interrompu aussi si plus personne n'en veut. */
    private fun gemma(spec: ModelSpec, onLoad: (Int) -> Boolean = { true }): Llm =
        gemmaModel ?: Llm(store, spec) { p -> onLoad(p) && held() }.also { gemmaModel = it }

    private fun memory() = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)

    /**
     * Le téléphone peut-il tenir le modèle ? On ne regarde que sa mémoire totale : la mémoire libre annoncée ne compte
     * pas les applis en veille, qu'Android ferme pour faire de la place. La suite se juge en chargeant ([room]).
     */
    private fun checkMemory(spec: ModelSpec) {
        val m = memory()
        Log.i("Translation", "TranslateGemma : ${m.availMem shr 20} Mo libres sur ${m.totalMem shr 20}, seuil ${m.threshold shr 20}, ${spec.sizeBytes shr 20} à charger")
        if (m.totalMem < spec.sizeBytes * 5 / 2) throw NoMemory()
    }

    /** Pendant le chargement : si Android manque de mémoire, lui laisse le temps d'en libérer ; faux s'il n'y arrive pas. */
    private fun room(): Boolean {
        val end = SystemClock.elapsedRealtime() + ROOM_WAIT_MS
        while (memory().lowMemory) {
            spare()
            if (!held(TALK) || SystemClock.elapsedRealtime() > end) return false
            Thread.sleep(100)
        }
        return true
    }

    /** [who] n'a plus besoin du modèle : il est libéré si c'était le dernier. */
    private fun release(who: String) {
        synchronized(holders) { if (!holders.remove(who)) return }
        if (serving == who) gemmaModel?.cancel()
        scope.launch(llm) { if (!held()) { gemmaModel?.close(); gemmaModel = null } }
    }

    private fun show(s: LiveGemma) = synchronized(holders) { if (TALK in holders) _live.update { it + (Translator.GEMMA to s) } }
    private fun showChip(s: LiveGemma) = synchronized(holders) { if (chipHeld) _live.update { it + (Translator.CHIP to s) } }

    /** Android manque de mémoire : le Gemma qui n'est plus celui qu'on a choisi est rendu. */
    private fun spare() {
        if (!memory().lowMemory) return
        for (t in _live.value.keys - wanted) { Log.i("Translation", "mémoire basse : ${t.label} est rendu"); releaseLive(t) }
    }

    /** Un nouvel essai pour [who], s'il avait échoué. */
    fun retry(who: Translator) = _live.update { if (it[who] is LiveGemma.Failed) it - who else it }

    /** Charge [who] pour une conversation entre [a] et [b], et le garde jusqu'à [releaseLive]. Voir [live]. */
    fun holdLive(who: Translator, a: String, b: String) {
        wanted = who
        when (who) {
            Translator.CHIP -> holdChip()
            Translator.GEMMA -> holdGemma(a, b)
            Translator.BERGAMOT -> Unit
        }
    }

    private fun holdChip() {
        val spec = chipSpec?.takeIf(store::isInstalled) ?: return
        synchronized(holders) { chipHeld = true; _live.update { if (Translator.CHIP in it) it else it + (Translator.CHIP to LiveGemma.Loading(null)) } }
        scope.launch(chipThread) {
            if (!chipHeld || _live.value[Translator.CHIP] is LiveGemma.Failed) return@launch
            try {
                if (chip == null) { spare(); chip = ChipGemma(app, store, spec, guard) }
                showChip(LiveGemma.Ready)
            } catch (e: Throwable) {
                Log.w("Translation", "Gemma, Tensor G6 : refusé", e)
                guard.passed() // un refus n'est pas un plantage
                showChip(LiveGemma.Failed(memory = memory().lowMemory))
            }
        }
    }

    /**
     * Charge TranslateGemma pour une conversation entre [a] et [b], et le garde jusqu'à [releaseLive]. Voir [live].
     * Déjà chargé, il se prépare à ces langues.
     */
    private fun holdGemma(a: String, b: String) {
        val spec = gemmaSpec?.takeIf(store::isInstalled) ?: return
        val talk = synchronized(holders) { if (holders.add(TALK)) talks++; _live.update { if (Translator.GEMMA in it) it else it + (Translator.GEMMA to LiveGemma.Loading(0)) }; talks }
        scope.launch(llm) {
            if (!held(TALK) || _live.value[Translator.GEMMA] is LiveGemma.Failed) return@launch
            var full = false
            try {
                // Le chargement, puis la lecture des deux consignes : c'est le premier vrai passage dans le modèle.
                if (gemmaModel == null) checkMemory(spec)
                val model = gemma(spec) { p -> show(LiveGemma.Loading(p * 8 / 10)); room().also { full = !it } }
                serving = TALK
                model.prepare(a, b)
                if (_live.value[Translator.GEMMA] != LiveGemma.Ready) show(LiveGemma.Loading(90))
                if (held(TALK)) model.prepare(b, a)
                show(LiveGemma.Ready)
            } catch (e: Throwable) {
                // L'écran a été quitté, peut-être rouvert depuis : ce n'est pas une panne, un autre chargement attend.
                if (!held(TALK) || talk != talks) return@launch
                Log.w("Translation", "TranslateGemma : ${memory().availMem shr 20} Mo libres", e)
                show(LiveGemma.Failed(memory = full || e is NoMemory))
            } finally {
                serving = null
            }
        }
    }

    /** La conversation est finie ou n'est plus à l'écran : la mémoire est rendue. */
    fun releaseLive() { releaseLive(Translator.GEMMA); releaseLive(Translator.CHIP) }

    private fun releaseLive(who: Translator) {
        if (who == Translator.CHIP) {
            synchronized(holders) { chipHeld = false; _live.update { it - who } }
            chip?.cancel()
            scope.launch(chipThread) { if (!chipHeld) { chip?.close(); chip = null } }
        } else {
            release(TALK)
            synchronized(holders) { if (TALK !in holders) _live.update { it - who } }
        }
    }

    /**
     * Traduit une phrase de conversation avec le Gemma [who], [onText] recevant le texte à mesure qu'il s'écrit.
     * Null s'il n'est pas prêt ou n'est pas allé au bout : c'est alors à Bergamot de traduire.
     */
    suspend fun translateLive(who: Translator, text: String, src: String, tgt: String, onText: (String) -> Unit): String? {
        if (_live.value[who] != LiveGemma.Ready) return null
        return (if (who == Translator.CHIP) translateChip(text, src, tgt, onText) else translateGemma(text, src, tgt, onText)).also { spare() }
    }

    private suspend fun translateChip(text: String, src: String, tgt: String, onText: (String) -> Unit): String? = withContext(chipThread) {
        val model = chip?.takeIf { chipHeld } ?: return@withContext null
        try {
            // Phrase abandonnée en route (on change encore de moteur) : inutile de la finir.
            model.translate(text, src, tgt) { if (isActive) onText(it) else model.cancel() }
        } catch (e: Throwable) {
            // Il ne tient plus : Bergamot prend la suite, jusqu'à ce qu'on le redemande.
            Log.w("Translation", "Gemma, Tensor G6", e)
            runCatching { model.close() }
            chip = null
            showChip(LiveGemma.Failed(memory = memory().lowMemory))
            null
        }
    }

    private suspend fun translateGemma(text: String, src: String, tgt: String, onText: (String) -> Unit): String? {
        return withContext(llm) {
            val model = gemmaModel?.takeIf { held(TALK) } ?: return@withContext null
            try {
                serving = TALK
                // Une traduction bien plus longue que la phrase est une phrase qui se répète sans fin.
                val max = (4 * model.countTokens(text) + 48).coerceAtMost(Llm.MAX_TOKENS)
                val bytes = ByteArrayOutputStream()
                val out = model.translate(text, src, tgt, max, object : Llm.Listener {
                    override fun onPiece(b: ByteArray) { bytes.write(b); if (isActive) onText(partial(bytes.toByteArray())) else model.cancel() }
                })
                out.takeIf { it.isNotBlank() && !model.cancelled && model.stats().outTokens < max }
            } catch (e: Throwable) {
                Log.w("Translation", "TranslateGemma", e)
                null
            } finally {
                serving = null
            }
        }
    }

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
                synchronized(holders) { holders.add(JOB) }
                for (seg in segs) {
                    val from = seg.lang ?: src
                    // Le thread est rendu entre deux phrases : une conversation passe devant.
                    val text = if (from == tgt) seg.text else withContext(llm) {
                        val model = gemma(spec)
                        serving = JOB
                        try {
                            // Coupée par la fermeture d'une conversation au mauvais moment, la phrase est reprise.
                            var out: String
                            do out = model.translate(seg.text, from, tgt) while (model.cancelled && isActive)
                            out
                        } finally { serving = null }
                    }
                    ensureActive()
                    dao.upsert(TranslationRow(segmentId = seg.id, lang = tgt, engine = ENGINE_LLM, text = text))
                    _gemma.value = GemmaJob(id, tgt, ++done, total)
                }
                _gemma.value = null
            } catch (e: CancellationException) {
                _gemma.value = null
                throw e
            } catch (e: Throwable) {
                _gemma.value = _gemma.value?.copy(error = e.message ?: e.toString())
            } finally {
                release(JOB)
            }
        }
    }

    fun cancelMax() { gemmaJob?.cancel(); if (serving == JOB) gemmaModel?.cancel() }
    fun clearMaxError() { if (_gemma.value?.error != null) _gemma.value = null }

    companion object {
        val ENGINE_MT = Translator.BERGAMOT.code
        val ENGINE_LLM = Translator.GEMMA.code
        private const val BATCH = 16
        private const val ROOM_WAIT_MS = 5_000L
        private const val TALK = "conversation"
        private const val JOB = "retraduction"

        /** Le texte écrit jusqu'ici : un caractère encore incomplet attend sa suite. */
        fun partial(bytes: ByteArray) = String(bytes, Charsets.UTF_8).trimEnd('\uFFFD').trimStart()

        @Volatile private var instance: TranslationService? = null
        fun get(context: Context): TranslationService = instance ?: synchronized(this) { instance ?: TranslationService(context.applicationContext).also { instance = it } }
    }
}

private class NoMemory : Exception()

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
