package com.didyme.verbatim.engine

import android.content.res.AssetManager
import java.io.Closeable

/** Texte horodaté produit par une passe de transcription (secondes depuis le début de l'audio). */
data class TimedText(val startSec: Double, val endSec: Double, val text: String)

/**
 * Transcription au fil de l'audio. [accept] reçoit l'audio dans l'ordre et doit être appelé
 * depuis un seul thread (celui de l'inférence) ; les résultats sortent par les rappels.
 */
interface LiveTranscriber : Closeable {
    /** Texte définitif d'un énoncé. */
    var onFinal: (TimedText) -> Unit
    /** Texte provisoire de l'énoncé en cours (vide : rien en cours). */
    var onPartial: (String) -> Unit

    fun accept(samples: FloatArray)
    /** Fin de l'audio : termine l'énoncé en cours. */
    fun finish()

    companion object {
        fun create(assets: AssetManager, engine: SpeechEngine): LiveTranscriber = when (engine) {
            is StreamingEngine -> StreamingLive(engine)
            is OfflineEngine -> SegmentedLive(assets, engine, maxSpeechSec = 12f)
        }
    }
}

/**
 * Modèle hors ligne + Silero VAD : chaque segment de parole est transcrit une fois terminé
 * (pause de 0,5 s, ou [maxSpeechSec] atteint). Sert aussi à la passe finale (segments plus longs).
 */
class SegmentedLive(assets: AssetManager, private val engine: SpeechEngine, maxSpeechSec: Float) : LiveTranscriber {
    override var onFinal: (TimedText) -> Unit = {}
    override var onPartial: (String) -> Unit = {}
    private val segmenter = Segmenter(assets, maxSpeechSec)
    private var wasSpeaking = false

    override fun accept(samples: FloatArray) {
        emit(segmenter.accept(samples))
        val speaking = segmenter.speaking
        if (speaking != wasSpeaking) { onPartial(if (speaking) "…" else ""); wasSpeaking = speaking }
    }

    override fun finish() = emit(segmenter.flush())

    private fun emit(segments: List<Segment>) {
        for (s in segments) {
            val text = engine.transcribe(s.samples)
            if (text.isNotBlank()) onFinal(TimedText(s.startSec, s.endSec, text))
        }
    }

    override fun close() = segmenter.close()
}

/** Modèle en vrai streaming (Kroko) : texte partiel en continu, énoncé clos à chaque pause. */
class StreamingLive(private val engine: StreamingEngine) : LiveTranscriber {
    override var onFinal: (TimedText) -> Unit = {}
    override var onPartial: (String) -> Unit = {}
    private val stream = engine.createStream()
    private var fed = 0L
    private var utteranceStart = 0L
    private var lastPartial = ""

    override fun accept(samples: FloatArray) {
        stream.acceptWaveform(samples, SAMPLE_RATE)
        fed += samples.size
        val (text, end) = engine.step(stream)
        if (end) close(text) else if (text != lastPartial) { lastPartial = text; onPartial(text) }
        if (text.isEmpty() && !end) utteranceStart = fed // pas encore de parole : l'énoncé commence plus tard
    }

    override fun finish() {
        stream.acceptWaveform(FloatArray(StreamingEngine.TAIL_PADDING), SAMPLE_RATE)
        stream.inputFinished()
        close(engine.step(stream).first)
    }

    private fun close(text: String) {
        if (text.isNotBlank()) onFinal(TimedText(utteranceStart.toDouble() / SAMPLE_RATE, fed.toDouble() / SAMPLE_RATE, text))
        utteranceStart = fed
        lastPartial = ""
        onPartial("")
    }

    override fun close() = stream.release()
}
