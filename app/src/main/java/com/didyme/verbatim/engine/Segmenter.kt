package com.didyme.verbatim.engine

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable

/** Un segment de parole : position dans l'audio (échantillons à 16 kHz) et contenu. */
class Segment(val start: Int, val samples: FloatArray) {
    val startSec get() = start.toDouble() / SAMPLE_RATE
    val endSec get() = (start + samples.size).toDouble() / SAMPLE_RATE
}

/**
 * Découpe l'audio en segments de parole avec Silero VAD (assets/silero_vad.onnx).
 * Même découpage pour le micro (fenêtres de 32 ms au fil de l'eau) et pour un fichier.
 * [maxSpeechSec] borne un segment : Whisper ne voit que 30 s, et en live un segment long
 * retarde l'affichage.
 */
class Segmenter(assets: AssetManager, maxSpeechSec: Float, minSilenceSec: Float = 0.5f) : Closeable {
    private val vad = Vad(
        assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = "silero_vad.onnx",
                threshold = 0.5f,
                minSilenceDuration = minSilenceSec,
                minSpeechDuration = 0.25f,
                windowSize = WINDOW,
                maxSpeechDuration = maxSpeechSec,
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
        ),
    )
    private val window = FloatArray(WINDOW)
    private var filled = 0
    private val agc = Agc()

    /** Pousse de l'audio ; renvoie les segments terminés (audio remis à niveau par [Agc]). */
    fun accept(input: FloatArray, count: Int = input.size): List<Segment> {
        val samples = agc.process(input, count)
        var i = 0
        while (i < count) {
            val take = minOf(WINDOW - filled, count - i)
            System.arraycopy(samples, i, window, filled, take)
            filled += take; i += take
            if (filled == WINDOW) { vad.acceptWaveform(window); filled = 0 } // la JNI copie le tableau
        }
        return drain()
    }

    /** Fin de l'audio : renvoie le dernier segment éventuel. */
    fun flush(): List<Segment> { vad.flush(); return drain() }

    val speaking get() = vad.isSpeechDetected()

    private fun drain(): List<Segment> {
        val out = mutableListOf<Segment>()
        while (!vad.empty()) { val s = vad.front(); out += Segment(s.start, s.samples); vad.pop() }
        return out
    }

    override fun close() = vad.release()

    companion object {
        const val WINDOW = 512

        /** Découpe un audio complet (import de fichier). */
        fun split(assets: AssetManager, audio: FloatArray, maxSpeechSec: Float = 20f): List<Segment> =
            Segmenter(assets, maxSpeechSec).use { it.accept(audio) + it.flush() }
    }
}

/**
 * Contrôle automatique de gain : ramène la crête des 5 dernières secondes vers [TARGET].
 * Silero VAD ignore la parole très faible (constaté sur un extrait FLEURS à −62 dBFS : les
 * 5 premières secondes de parole perdues). Le gain est plafonné (≈ +44 dB) pour ne pas
 * transformer le bruit de fond d'un silence en « parole ». Calculé par blocs de 0,1 s.
 */
class Agc {
    private val peaks = FloatArray(HISTORY)
    private var n = 0
    private var gain = 1f

    fun process(x: FloatArray, count: Int = x.size): FloatArray {
        val y = FloatArray(count)
        var i = 0
        while (i < count) {
            val end = minOf(count, i + BLOCK)
            var peak = 0f
            for (k in i until end) peak = maxOf(peak, kotlin.math.abs(x[k]))
            peaks[n++ % HISTORY] = peak
            var recent = 0f
            for (k in 0 until minOf(n, HISTORY)) recent = maxOf(recent, peaks[k])
            gain = TARGET / maxOf(recent, FLOOR)
            for (k in i until end) y[k] = (x[k] * gain).coerceIn(-1f, 1f)
            i = end
        }
        return y
    }

    companion object {
        const val BLOCK = SAMPLE_RATE / 10
        const val HISTORY = 50
        const val TARGET = 0.5f
        const val FLOOR = 0.003f
    }
}
