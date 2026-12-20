package com.didyme.verbatim.engine

import com.didyme.verbatim.L
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/**
 * Encode un spool PCM 16 kHz en Opus/Ogg avec l'encodeur de la plateforme (Android 10+).
 * 24 kbit/s mono : ≈ 11 Mo par heure, largement suffisant pour de la voix.
 */
object OpusWriter {
    private const val BITRATE = 24_000

    fun encode(pcm: File, dst: File, onProgress: (Double) -> Unit = {}) {
        val tmp = File(dst.path + ".part")
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        val muxer = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val total = pcm.length()
            val info = MediaCodec.BufferInfo()
            var track = -1
            var inputDone = false
            var fed = 0L // octets PCM envoyés
            val raw = ByteArray(1 shl 16)
            pcm.inputStream().buffered(1 shl 16).use { input ->
                while (true) {
                    // On remplit chaque tampon d'entrée disponible (sans attendre), puis on vide la sortie.
                    while (!inputDone) {
                        val i = codec.dequeueInputBuffer(if (track < 0) 10_000 else 0)
                        if (i < 0) break
                        val buf = codec.getInputBuffer(i)!!
                        val want = minOf(buf.capacity(), raw.size) and 1.inv()
                        var n = 0
                        while (n < want) { val r = input.read(raw, n, want - n); if (r < 0) break; n += r }
                        val pts = fed / 2 * 1_000_000L / SAMPLE_RATE
                        if (n <= 0) {
                            codec.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            buf.clear(); buf.put(raw, 0, n)
                            codec.queueInputBuffer(i, 0, n, pts, 0)
                            fed += n
                            if (total > 0) onProgress(fed.toDouble() / total)
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 5_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                        o >= 0 -> {
                            val buf = codec.getOutputBuffer(o)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && track >= 0) {
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                muxer.writeSampleData(track, buf, info)
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            codec.release()
        }
        if (!tmp.renameTo(dst)) error(L("Impossible d'écrire ", "Cannot write ") + dst.name)
    }
}
