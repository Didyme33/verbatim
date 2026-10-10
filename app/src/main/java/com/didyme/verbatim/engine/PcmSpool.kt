package com.didyme.verbatim.engine

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Audio brut du micro (PCM 16 bits, 16 kHz mono, petit-boutiste) écrit au fil de l'eau.
 * C'est la source de vérité pendant l'enregistrement : si l'application est tuée, l'audio
 * capté jusque-là est récupérable. L'Opus définitif est produit à partir de ce fichier à l'arrêt.
 * ≈ 115 Mo par heure ; supprimé une fois l'Opus écrit.
 */
class PcmSpool(val file: File) : Closeable {
    private val out = FileOutputStream(file, true)
    private var bytes = ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN)
    var samples = file.length() / 2; private set

    fun write(x: FloatArray, count: Int = x.size) {
        if (bytes.capacity() < count * 2) bytes = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.clear()
        for (i in 0 until count) bytes.putShort(toPcm16(x[i]))
        out.write(bytes.array(), 0, count * 2)
        samples += count
    }

    /** Pousse vers le stockage : appelé régulièrement pour limiter la perte en cas de coupure. */
    fun sync() { out.flush(); out.fd.sync() }

    override fun close() { sync(); out.close() }

    companion object {
        fun toPcm16(v: Float): Short = (v.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

        /** Relit un spool par blocs de [chunk] échantillons (float). */
        fun read(file: File, chunk: Int = SAMPLE_RATE, onChunk: (FloatArray) -> Unit) {
            BufferedInputStream(FileInputStream(file), 1 shl 16).use { input ->
                val raw = ByteArray(chunk * 2)
                val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                while (true) {
                    var n = 0
                    while (n < raw.size) { val r = input.read(raw, n, raw.size - n); if (r < 0) break; n += r }
                    val count = n / 2
                    if (count == 0) break
                    bb.clear()
                    onChunk(FloatArray(count) { bb.getShort(it * 2) / 32768f })
                    if (n < raw.size) break
                }
            }
        }
    }
}
