package com.didyme.verbatim.bench

import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.didyme.verbatim.engine.OfflineEngine
import com.didyme.verbatim.engine.SAMPLE_RATE
import com.didyme.verbatim.engine.Segmenter
import com.didyme.verbatim.engine.SpeechEngine
import com.didyme.verbatim.engine.StreamingEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LiveLine(val text: String, val startSec: Double, val latencySec: Double)

data class LiveState(
    val lines: List<LiveLine> = emptyList(),
    val partial: String = "",
    val speaking: Boolean = false,
    val elapsedSec: Double = 0.0,
    /** Segments en attente de calcul : s'il grossit, le modèle ne suit pas la parole. */
    val backlog: Int = 0,
    val computeSec: Double = 0.0,
) {
    val latencies get() = lines.map { it.latencySec }
    val rtf get() = if (elapsedSec > 0) computeSec / elapsedSec else 0.0
}

/**
 * Transcription au micro. Modèle hors ligne : Silero VAD découpe la parole, chaque segment
 * terminé part au calcul ; latence = fin de parole détectée → texte affiché (+ le silence
 * que le VAD attend pour conclure, [MIN_SILENCE]). Modèle streaming : l'audio est poussé par
 * paquets de 100 ms et le texte partiel s'affiche au fil de l'eau.
 */
class LiveRunner(
    private val assets: AssetManager,
    private val engine: SpeechEngine,
    private val infer: CoroutineDispatcher,
) {
    val state = MutableStateFlow(LiveState())

    private sealed interface Cmd {
        class Audio(val samples: FloatArray) : Cmd
        class Speech(val start: Int, val samples: FloatArray, val detectedAt: Long) : Cmd
    }

    @SuppressLint("MissingPermission") // demandée par l'écran avant de démarrer
    suspend fun run() = coroutineScope {
        val chunk = SAMPLE_RATE / 10
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, chunk * 4 * 4),
        )
        val cmds = Channel<Cmd>(Channel.UNLIMITED)
        val worker = launch(infer) { consume(cmds) }
        try {
            withContext(Dispatchers.IO) {
                val segmenter = if (engine is OfflineEngine) Segmenter(assets, maxSpeechSec = 12f, minSilenceSec = MIN_SILENCE) else null
                try {
                    rec.startRecording()
                    val buf = FloatArray(chunk)
                    var total = 0L
                    while (isActive) {
                        val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                        if (n <= 0) continue
                        total += n
                        if (segmenter != null) {
                            for (s in segmenter.accept(buf, n)) {
                                cmds.send(Cmd.Speech(s.start, s.samples, System.nanoTime()))
                                state.update { it.copy(backlog = it.backlog + 1) }
                            }
                            state.update { it.copy(speaking = segmenter.speaking, elapsedSec = total.toDouble() / SAMPLE_RATE) }
                        } else {
                            cmds.send(Cmd.Audio(buf.copyOf(n)))
                            state.update { it.copy(elapsedSec = total.toDouble() / SAMPLE_RATE) }
                        }
                    }
                } finally {
                    rec.stop()
                    rec.release()
                    segmenter?.flush()?.forEach { cmds.trySend(Cmd.Speech(it.start, it.samples, System.nanoTime())) }
                    segmenter?.close()
                    cmds.close()
                }
            }
        } finally {
            worker.join()
        }
    }

    private suspend fun consume(cmds: Channel<Cmd>) {
        val streaming = engine as? StreamingEngine
        val stream = streaming?.createStream()
        var fed = 0L
        var partialStart = 0.0
        try {
            for (cmd in cmds) {
                val t = System.nanoTime()
                when (cmd) {
                    is Cmd.Speech -> {
                        val text = engine.transcribe(cmd.samples)
                        val done = System.nanoTime()
                        val latency = (done - cmd.detectedAt) / 1e9 + MIN_SILENCE
                        state.update {
                            it.copy(
                                lines = if (text.isBlank()) it.lines else it.lines + LiveLine(text, cmd.start.toDouble() / SAMPLE_RATE, latency),
                                backlog = it.backlog - 1,
                                computeSec = it.computeSec + (done - t) / 1e9,
                            )
                        }
                    }
                    is Cmd.Audio -> {
                        stream!!.acceptWaveform(cmd.samples, SAMPLE_RATE)
                        fed += cmd.samples.size
                        val (text, end) = streaming.step(stream)
                        val dt = (System.nanoTime() - t) / 1e9
                        state.update {
                            if (end) it.copy(
                                lines = if (text.isBlank()) it.lines else it.lines + LiveLine(text, partialStart, dt),
                                partial = "", computeSec = it.computeSec + dt,
                            ) else it.copy(partial = text, computeSec = it.computeSec + dt, speaking = text.isNotEmpty())
                        }
                        if (end) partialStart = fed.toDouble() / SAMPLE_RATE
                    }
                }
            }
            if (streaming != null && stream != null) {
                stream.inputFinished()
                val (text, _) = streaming.step(stream)
                if (text.isNotBlank()) state.update { it.copy(lines = it.lines + LiveLine(text, partialStart, 0.0), partial = "") }
            }
        } finally {
            stream?.release()
        }
    }

    companion object {
        const val MIN_SILENCE = 0.5f
    }
}
