package com.didyme.verbatim.engine

import com.didyme.verbatim.L
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteOrder

/**
 * Décode n'importe quel fichier lisible par Android (MP3, AAC/M4A, Opus/OGG, FLAC, WAV, AMR,
 * piste son d'une vidéo…) en 16 kHz mono float, avec les décodeurs natifs de la plateforme.
 */
object AudioDecoder {

    fun decode(context: Context, uri: Uri): FloatArray = collect { stream(context, uri, it) }

    fun decode(afd: AssetFileDescriptor): FloatArray = afd.use { d -> collect { sink -> stream({ it.setDataSource(d.fileDescriptor, d.startOffset, d.length) }, sink) } }

    /** Décodage au fil de l'eau (fichiers longs) : [onChunk] reçoit des blocs 16 kHz mono. */
    fun stream(context: Context, uri: Uri, onChunk: (FloatArray) -> Unit) = stream({ it.setDataSource(context, uri, null) }, onChunk)

    /** Durée annoncée par le conteneur (s), ou 0 si inconnue. */
    fun duration(context: Context, uri: Uri): Double {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(context, uri, null)
            (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.takeIf { it.containsKey(MediaFormat.KEY_DURATION) }?.getLong(MediaFormat.KEY_DURATION)?.div(1e6) ?: 0.0
        } catch (e: Exception) { 0.0 } finally { ex.release() }
    }

    private fun collect(block: ((FloatArray) -> Unit) -> Unit): FloatArray {
        val out = FloatBuilder()
        block { out.addAll(it) }
        return out.toArray()
    }

    private fun stream(source: (MediaExtractor) -> Unit, onChunk: (FloatArray) -> Unit) {
        val extractor = MediaExtractor()
        try {
            source(extractor)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException(L("Aucune piste audio", "No audio track"))
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                drain(extractor, codec, format, onChunk)
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun drain(extractor: MediaExtractor, codec: MediaCodec, input: MediaFormat, onChunk: (FloatArray) -> Unit) {
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        val out = FloatBuilder()
        var resampler: StreamResampler? = null
        fun emit(last: Boolean) {
            val r = resampler ?: StreamResampler(rate, SAMPLE_RATE).also { resampler = it }
            val y = r.process(out.toArray(), last)
            out.clear()
            if (y.isNotEmpty()) onChunk(y)
        }
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        while (true) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                }
                o >= 0 -> {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    // Mixage en mono : moyenne des canaux.
                    when (encoding) {
                        AudioFormat.ENCODING_PCM_FLOAT -> {
                            val fb = buf.asFloatBuffer()
                            while (fb.remaining() >= channels) {
                                var s = 0f; repeat(channels) { s += fb.get() }; out.add(s / channels)
                            }
                        }
                        else -> {
                            val sb = buf.asShortBuffer()
                            while (sb.remaining() >= channels) {
                                var s = 0f; repeat(channels) { s += sb.get() / 32768f }; out.add(s / channels)
                            }
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (eos || out.size >= rate) emit(eos)
                    if (eos) return
                }
            }
        }
    }
}

/** Tableau de floats extensible, sans boxing. */
class FloatBuilder(capacity: Int = 1 shl 16) {
    private var data = FloatArray(capacity)
    var size = 0; private set
    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }
    fun addAll(v: FloatArray, count: Int = v.size) { for (i in 0 until count) add(v[i]) }
    fun toArray(): FloatArray = data.copyOf(size)
    fun clear() { size = 0 }
}

/**
 * Rééchantillonnage par sinus cardinal fenêtré (Hann), avec filtre anti-repliement,
 * au fil de l'eau : garde en mémoire la fin du bloc précédent pour les échantillons de bord.
 */
class StreamResampler(private val from: Int, private val to: Int) {
    private val ratio = to.toDouble() / from
    private val cutoff = minOf(1.0, ratio) * 0.95
    private var buf = FloatArray(0)
    private var base = 0L   // indice absolu de buf[0] dans le flux d'entrée
    private var outIdx = 0L // prochain échantillon de sortie

    fun process(x: FloatArray, last: Boolean = false): FloatArray {
        if (from == to) return x
        buf = buf + x
        val end = base + buf.size // indice absolu après le dernier échantillon reçu
        val y = FloatBuilder(maxOf(16, (x.size * ratio).toInt() + 16))
        val totalOut = if (last) (end * ratio).toLong() else Long.MAX_VALUE
        while (outIdx < totalOut) {
            val t = outIdx / ratio
            val c = t.toLong()
            if (!last && c + HALF_TAPS >= end) break
            var acc = 0.0
            for (k in c - HALF_TAPS + 1..c + HALF_TAPS) {
                val j = (k - base).toInt()
                if (j < 0 || j >= buf.size) continue
                val d = t - k
                val w = 0.5 + 0.5 * Math.cos(Math.PI * d / HALF_TAPS)
                val arg = Math.PI * cutoff * d
                acc += buf[j] * cutoff * (if (arg == 0.0) 1.0 else Math.sin(arg) / arg) * w
            }
            y.add(acc.toFloat())
            outIdx++
        }
        // On ne garde que ce dont le prochain échantillon de sortie aura besoin.
        val keepFrom = ((outIdx / ratio).toLong() - HALF_TAPS).coerceAtLeast(base)
        buf = buf.copyOfRange((keepFrom - base).toInt(), buf.size)
        base = keepFrom
        return y.toArray()
    }

    companion object {
        private const val HALF_TAPS = 16

        fun resample(x: FloatArray, from: Int, to: Int): FloatArray = StreamResampler(from, to).process(x, last = true)
    }
}
