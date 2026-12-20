package com.didyme.verbatim.recorder

import com.didyme.verbatim.L
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.didyme.verbatim.engine.Engines
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.SAMPLE_RATE
import com.didyme.verbatim.engine.Segmenter
import com.didyme.verbatim.engine.SpeechEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.Closeable
import java.util.concurrent.Executors

/** Ce qu'une moitié d'écran affiche : la dernière phrase de l'autre, traduite pour elle, et l'original. */
data class Turn(val translated: String, val original: String)

data class ConversationState(
    /** Côté qui parle (0 = moi, en bas ; 1 = l'interlocuteur, en haut), ou null. */
    val listening: Int? = null,
    /** Côté dont la phrase est en cours de transcription/traduction, ou null. */
    val working: Int? = null,
    val level: Float = 0f,
    /** Dernier message destiné à chaque côté. */
    val shown: Map<Int, Turn> = emptyMap(),
    val error: String? = null,
)

/**
 * Mode conversation, face à face : chacun touche son micro et parle dans sa langue ; la fin de
 * phrase est détectée au silence (Silero VAD, 1 s) ou par un second appui. La phrase est
 * transcrite (Parakeet), traduite (Bergamot) puis lue à voix haute pour l'autre (Piper).
 * Rien n'est enregistré.
 */
class Conversation(private val context: Context) : Closeable {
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

    /** Ce qui manque pour qu'une phrase dite en [from] arrive à l'autre en [to] (transcription et traduction). */
    fun missing(from: String, to: String): List<String> = buildList {
        if (ModelChoice.final(from, recorder.installed()) == null) add(L("transcription ", "transcription ") + from.uppercase())
        if (!translation.canTranslate(from, to)) add(L("traduction ", "translation ") + "${from.uppercase()}→${to.uppercase()}")
    }

    /** Touché du micro d'un côté : commence à écouter, ou termine la phrase en cours. */
    fun toggle(side: Int, from: String, to: String, speakAloud: Boolean) {
        val s = _state.value
        if (s.listening == side) { stopRequested = true; return }
        if (s.listening != null || s.working != null) return
        voice.stop()
        stopRequested = false
        _state.update { it.copy(listening = side, error = null, level = 0f) }
        capture = scope.launch {
            try {
                val audio = listen()
                _state.update { it.copy(listening = null, working = side, level = 0f) }
                if (audio.size < SAMPLE_RATE / 4) return@launch
                val text = transcribe(audio, from)
                if (text.isBlank()) return@launch
                val out = translation.translate(listOf(text), from, to).first()
                _state.update { it.copy(shown = it.shown + ((1 - side) to Turn(out, text))) }
                _state.update { it.copy(working = null) }
                if (speakAloud && voice.canSpeak(to)) voice.say(out, to)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                _state.update { it.copy(listening = null, working = null, level = 0f) }
            }
        }
    }

    /** Relit le dernier message destiné à [side]. */
    fun replay(side: Int, lang: String) {
        val t = _state.value.shown[side] ?: return
        if (voice.canSpeak(lang)) scope.launch { voice.say(t.translated, lang) }
    }

    /** Capte jusqu'à 1 s de silence après la parole, un second appui, ou 30 s. Renvoie la parole (remise à niveau). */
    @SuppressLint("MissingPermission")
    private suspend fun listen(): FloatArray = withContext(Dispatchers.IO) {
        check(recorder.state.value.phase == RecorderState.Phase.IDLE) { L("Un enregistrement est en cours.", "A recording is in progress.") }
        val chunk = SAMPLE_RATE / 10
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, chunk * 4 * 8))
        check(rec.state == AudioRecord.STATE_INITIALIZED) { L("Micro indisponible", "Microphone unavailable") }
        val speech = ArrayList<FloatArray>()
        Segmenter(context.assets, maxSpeechSec = 30f, minSilenceSec = 1.0f).use { vad ->
            try {
                rec.startRecording()
                val buf = FloatArray(chunk)
                var total = 0
                while (isActive && !stopRequested && total < 30 * SAMPLE_RATE) {
                    val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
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
                rec.stop(); rec.release()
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
        stopRequested = true
        voice.stop()
        scope.cancel()
        // Libération des modèles sur leur propre thread, après la fin d'une transcription éventuelle.
        asrThread.executor.execute { engines.values.forEach { it.close() }; engines.clear() }
        (asrThread.executor as java.util.concurrent.ExecutorService).shutdown()
    }
}
