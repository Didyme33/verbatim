package com.didyme.verbatim.recorder

import com.didyme.verbatim.L
import com.didyme.verbatim.Lang
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.didyme.verbatim.data.KeptPhrase
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Pass
import com.didyme.verbatim.data.Recording
import com.didyme.verbatim.data.RecordingState
import com.didyme.verbatim.data.SegmentRow
import com.didyme.verbatim.data.TranslationRow
import com.didyme.verbatim.engine.Engines
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.SAMPLE_RATE
import com.didyme.verbatim.engine.Segmenter
import com.didyme.verbatim.engine.SpeechEngine
import com.didyme.verbatim.engine.Translator
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.io.Closeable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.Executors

/**
 * Ce qu'une moitié d'écran affiche : la dernière phrase de l'autre, traduite pour elle (en [lang]), et l'original.
 * [writing] : un Gemma est en train de l'écrire.
 */
data class Turn(val translated: String, val original: String, val lang: String, val engine: String = TranslationService.ENGINE_MT, val writing: Boolean = false)

/** Une phrase dite par [side], en [lang], et sa traduction en [to] par [engine] ; [startMs] et [endMs] : heure de l'horloge. */
data class Said(val side: Int, val lang: String, val text: String, val to: String, val translated: String, val startMs: Long, val endMs: Long, val engine: String = TranslationService.ENGINE_MT)

/**
 * Ce qui entre dans la bibliothèque quand on garde la conversation : un « enregistrement » sans son, et ses
 * phrases, datées depuis la première. Les langues sont celles de la fin, si l'on en a changé en route.
 */
fun toKeep(said: List<Said>, title: (Long) -> String): Pair<Recording, List<KeptPhrase>> {
    val start = said.first().startMs
    fun last(side: Int) = said.last().let { if (it.side == side) it.lang else it.to }
    val r = Recording(
        title = title(start), createdAt = start, durationMs = said.last().endMs - start, language = last(0), conversationWith = last(1),
        audioFile = "", state = RecordingState.DONE,
    )
    return r to said.map {
        KeptPhrase(
            SegmentRow(recordingId = 0, pass = Pass.FINAL, startMs = it.startMs - start, endMs = it.endMs - start, text = it.text, lang = it.lang, side = it.side),
            TranslationRow(segmentId = 0, lang = it.to, engine = it.engine, text = it.translated),
        )
    }
}

/** La phrase que [who] doit reprendre : la dernière, sauf si elle est déjà de lui. */
fun toRedo(said: List<Said>, who: Translator): Said? = said.lastOrNull()?.takeIf { it.engine != who.code }

data class ConversationState(
    /** Côté qui parle (0 = moi, en bas ; 1 = l'interlocuteur, en haut), ou null. */
    val listening: Int? = null,
    /** Côté dont la phrase est en cours de transcription/traduction, ou null. */
    val working: Int? = null,
    val level: Float = 0f,
    /** Dernier message destiné à chaque côté. */
    val shown: Map<Int, Turn> = emptyMap(),
    /** Tout ce qui a été dit, dans l'ordre : en mémoire seulement, tant qu'on n'a pas choisi de le garder. */
    val said: List<Said> = emptyList(),
    val error: String? = null,
    /** Qui traduit, si on l'a changé pendant la conversation ; null : celui des Réglages. */
    val engine: Translator? = null,
    /** On vient de changer : la dernière phrase attend d'être reprise par [engine]. */
    val redo: Boolean = false,
)

/**
 * Mode conversation, face à face : chacun touche son micro et parle dans sa langue ; la fin de
 * phrase est détectée au silence (Silero VAD, 1 s) ou par un second appui. La phrase est
 * transcrite (Parakeet), traduite (voir [Translator]) puis lue à voix haute pour l'autre (Piper).
 *
 * Les voix ne sont jamais enregistrées. Le texte reste en mémoire jusqu'à la fermeture, où l'on choisit de
 * le garder ([keep]) ou non. La conversation est unique et survit à l'écran ([open]) : passer par l'écran
 * Langues ou changer de thème ne fait rien perdre.
 */
class Conversation private constructor(private val context: Context) : Closeable {
    private val translation = TranslationService.get(context)
    private val voice = VoiceService.get(context)
    private val recorder = Recorder.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asrThread = Executors.newSingleThreadExecutor { Thread(it, "conversation-asr") }.asCoroutineDispatcher()
    private val engines = HashMap<String, SpeechEngine>()
    private val _state = MutableStateFlow(ConversationState())
    val state: StateFlow<ConversationState> = _state.asStateFlow()
    private var capture: Job? = null
    @Volatile private var stopRequested = false
    /** Écran quitté ou question posée : la phrase en cours se termine, sans lecture à voix haute. */
    @Volatile private var quiet = false
    /** Numéro de la prise de parole : la fin d'une ancienne (voix coupée) ne touche pas à l'état de la suivante. */
    @Volatile private var serial = 0
    /** La reprise de la dernière phrase par un autre moteur ([use]). */
    private var again: Job? = null
    @Volatile private var agains = 0

    /** Ce qui manque pour qu'une phrase dite en [from] arrive à l'autre en [to] (transcription et traduction). */
    fun missing(from: String, to: String): List<String> = buildList {
        if (ModelChoice.final(from, recorder.installed()) == null) add(L("transcription ", "transcription ") + from.uppercase())
        if (!translation.canTranslate(from, to)) add(L("traduction ", "translation ") + "${from.uppercase()}→${to.uppercase()}")
    }

    /** Touché du micro d'un côté : commence à écouter, ou termine la phrase en cours. */
    fun toggle(side: Int, from: String, to: String, speakAloud: Boolean, engine: Translator) {
        val s = _state.value
        if (s.listening == side) { stopRequested = true; return }
        if (s.listening != null || s.working != null) return
        // On passe à la suite : l'ancienne phrase n'est plus à reprendre.
        again?.cancel()
        voice.stop()
        stopRequested = false
        quiet = false
        val mine = ++serial
        val startMs = System.currentTimeMillis()
        _state.update { it.copy(listening = side, error = null, level = 0f, redo = false) }
        capture = scope.launch {
            try {
                val audio = listen()
                val endMs = System.currentTimeMillis()
                _state.update { it.copy(listening = null, working = side, level = 0f) }
                if (audio.size < SAMPLE_RATE / 4) return@launch
                val text = transcribe(audio, from)
                if (text.isBlank()) return@launch
                val (out, by) = translate(text, from, to, 1 - side, _state.value.engine ?: engine)
                _state.update { it.copy(shown = it.shown + ((1 - side) to Turn(out, text, to, translation.codeOf(by))), said = it.said + Said(side, from, text, to, out, startMs, endMs, translation.codeOf(by))) }
                _state.update { it.copy(working = null) }
                if (speakAloud && !quiet && voice.canSpeak(to)) voice.say(out, to)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                if (serial == mine) _state.update { it.copy(listening = null, working = null, level = 0f) }
            }
        }
    }

    /** La traduction et celui qui l'a faite : [chosen] s'il est prêt (la phrase s'écrit pour [reader]), sinon un autre ([Translator.serving]). */
    private suspend fun translate(text: String, from: String, to: String, reader: Int, chosen: Translator): Pair<String, Translator> {
        val live = translation.live.value
        val who = Translator.serving(chosen, live.filterValues { it.ready }.keys, live[chosen] is LiveGemma.Loading)
        if (who != Translator.BERGAMOT) {
            val before = _state.value.shown[reader]
            show(reader, Turn("", text, to, translation.codeOf(who), writing = true))
            write(who, text, from, to, reader)?.let { return it to who }
            show(reader, before)
        }
        return translation.translate(listOf(text), from, to).first() to Translator.BERGAMOT
    }

    private fun show(reader: Int, t: Turn?) = _state.update { it.copy(shown = if (t == null) it.shown - reader else it.shown + (reader to t)) }

    /** La phrase s'écrit sous les yeux de [reader] ; null si [who] n'est pas allé au bout. */
    private suspend fun write(who: Translator, text: String, from: String, to: String, reader: Int) =
        translation.translateLive(who, text, from, to) { show(reader, Turn(it, text, to, translation.codeOf(who), writing = true)) }

    /** [who] pour les langues [a] et [b], gardé tant que l'écran se voit. */
    fun hold(who: Translator, a: String, b: String) = translation.holdLive(who, a, b)

    /** L'écran ne se voit plus : la mémoire des Gemma est rendue. */
    fun release() = translation.releaseLive()

    /**
     * Change celui qui traduit, pour cette conversation. On change souvent parce qu'une phrase n'a pas été comprise :
     * [who] reprend la dernière dès qu'il est prêt, à moins qu'on ne se remette à parler avant.
     */
    fun use(who: Translator, mine: String, theirs: String, speakAloud: Boolean) {
        again?.cancel()
        val n = ++agains
        quiet = false
        translation.retry(who)
        translation.holdLive(who, mine, theirs)
        _state.update { it.copy(engine = who, redo = toRedo(it.said, who) != null || it.working != null) }
        again = scope.launch {
            try {
                if (who != Translator.BERGAMOT && translation.live.first { it[who].ready || it[who] is LiveGemma.Failed }[who] is LiveGemma.Failed) return@launch
                // La phrase en cours finit d'abord d'être traduite par l'ancien.
                _state.first { it.listening == null && it.working == null }
                val last = toRedo(_state.value.said, who) ?: return@launch
                redo(last, who, speakAloud)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                if (agains == n) _state.update { it.copy(redo = false) }
            }
        }
    }

    private suspend fun redo(last: Said, who: Translator, speakAloud: Boolean) {
        val reader = 1 - last.side
        val mine = ++serial
        voice.stop()
        val before = _state.value.shown[reader]
        _state.update { it.copy(working = last.side, error = null) }
        try {
            val out = if (who == Translator.BERGAMOT) translation.translate(listOf(last.text), last.lang, last.to).first()
                else write(who, last.text, last.lang, last.to, reader)
            // Pas allé au bout : l'ancienne traduction reste.
            if (out == null) { show(reader, before); return }
            _state.update { s ->
                s.copy(shown = s.shown + (reader to Turn(out, last.text, last.to, translation.codeOf(who))), said = s.said.map { if (it === last) it.copy(translated = out, engine = translation.codeOf(who)) else it })
            }
            _state.update { it.copy(working = null, redo = false) }
            if (speakAloud && !quiet && voice.canSpeak(last.to)) voice.say(out, last.to)
        } catch (e: Throwable) {
            if (_state.value.shown[reader]?.writing == true) show(reader, before)
            throw e
        } finally {
            if (serial == mine) _state.update { it.copy(working = null) }
        }
    }

    /** Relit le dernier message destiné à [side], dans la langue où il a été traduit. */
    fun replay(side: Int) {
        val t = _state.value.shown[side]?.takeIf { !it.writing } ?: return
        if (voice.canSpeak(t.lang)) scope.launch { voice.say(t.translated, t.lang) }
    }

    /** Referme le micro et fait taire la voix ; la phrase en cours finit d'être traduite. */
    fun pause() {
        quiet = true
        stopRequested = true
        voice.stop()
    }

    /** Range la conversation dans la bibliothèque, phrase en cours comprise ; dit si c'est fait. */
    suspend fun keep(): Boolean {
        pause()
        capture?.join()
        again?.cancelAndJoin()
        val said = _state.value.said
        if (said.isEmpty()) return true
        return try {
            val (r, phrases) = toKeep(said) { L("Conversation, ", "Conversation, ") + SimpleDateFormat("HH:mm", Lang.locale).format(Date(it)) }
            LibraryDb.get(context).dao().keep(r, phrases)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(error = L("La conversation n'a pas pu être gardée : ", "The conversation could not be kept: ") + (e.message ?: e.toString())) }
            false
        }
    }

    /** Capte jusqu'à 1 s de silence après la parole, un second appui, ou 30 s. Renvoie la parole (remise à niveau). */
    @SuppressLint("MissingPermission")
    private suspend fun listen(): FloatArray = withContext(Dispatchers.IO) {
        check(recorder.state.value.phase == RecorderState.Phase.IDLE) { L("Un enregistrement est en cours.", "A recording is in progress.") }
        val chunk = SAMPLE_RATE / 10
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        // Essais sur émulateur (debug seulement), comme dans Recorder : un fichier PCM float 16 kHz tient lieu de micro.
        val fake = if (com.didyme.verbatim.BuildConfig.DEBUG) context.getExternalFilesDir(null)?.let { java.io.File(it, "fakemic.f32") }?.takeIf { it.exists() } else null
        val fakeIn = fake?.let { java.io.DataInputStream(it.inputStream().buffered()) }
        val rec = if (fake != null) null else AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, chunk * 4 * 8))
        check(rec == null || rec.state == AudioRecord.STATE_INITIALIZED) { L("Micro indisponible", "Microphone unavailable") }
        val speech = ArrayList<FloatArray>()
        Segmenter(context.assets, maxSpeechSec = 30f, minSilenceSec = 1.0f).use { vad ->
            try {
                rec?.startRecording()
                val buf = FloatArray(chunk)
                var total = 0
                while (isActive && !stopRequested && total < 30 * SAMPLE_RATE) {
                    val n = if (fakeIn != null) {
                        val b = ByteArray(chunk * 4)
                        java.nio.ByteBuffer.wrap(b, 0, (fakeIn.readNBytes(b, 0, b.size) / 4 * 4).also { if (it == 0) stopRequested = true }).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { f -> f.remaining().also { f.get(buf, 0, it) } }
                    } else rec!!.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                    if (n <= 0) continue
                    total += n
                    var peak = 0f
                    for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(buf[i]))
                    _state.update { it.copy(level = peak) }
                    val done = vad.accept(buf, n)
                    speech += done.map { it.samples }
                    if (done.isNotEmpty()) break // fin de phrase : 1 s de silence après la parole
                }
            } finally {
                rec?.stop(); rec?.release(); fakeIn?.close()
            }
            if (speech.isEmpty()) speech += vad.flush().map { it.samples }
        }
        val out = FloatArray(speech.sumOf { it.size })
        var o = 0
        for (x in speech) { System.arraycopy(x, 0, out, o, x.size); o += x.size }
        out
    }

    private suspend fun transcribe(audio: FloatArray, lang: String): String = withContext(asrThread) {
        val spec = ModelChoice.final(lang, recorder.installed()) ?: error(L("Aucun modèle de transcription pour $lang", "No transcription model for $lang"))
        val engine = engines.getOrPut("${spec.id}/$lang") { Engines.create(spec, recorder.store, lang, ModelChoice.THREADS) }
        engine.transcribe(audio)
    }

    override fun close() {
        if (current === this) current = null
        stopRequested = true
        voice.stop()
        scope.cancel()
        translation.releaseLive()
        // Libération des modèles sur leur propre thread, après la fin d'une transcription éventuelle.
        asrThread.executor.execute { engines.values.forEach { it.close() }; engines.clear() }
        (asrThread.executor as java.util.concurrent.ExecutorService).shutdown()
    }

    companion object {
        /** La conversation en cours, ou null. */
        @Volatile var current: Conversation? = null
            private set

        fun open(context: Context): Conversation = synchronized(this) { current ?: Conversation(context.applicationContext).also { current = it } }
    }
}
