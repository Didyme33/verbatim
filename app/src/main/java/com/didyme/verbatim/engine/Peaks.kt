package com.didyme.verbatim.engine

import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.log10

/**
 * Forme d'onde fidèle au son : une valeur = crête de [WINDOW] échantillons réels (80 ms),
 * en décibels sur [FLOOR_DB, 0] dBFS, codée sur un octet (0 = silence ≤ −60 dB, 255 = 0 dBFS).
 * Écrites à côté de l'audio (≈ 45 Ko par heure) : la relecture affiche exactement ce qui a été capté.
 */
object Peaks {
    const val WINDOW = SAMPLE_RATE * 80 / 1000
    const val FLOOR_DB = -60f
    const val SECONDS_PER_PEAK = WINDOW.toFloat() / SAMPLE_RATE

    fun encode(peak: Float): Byte {
        val db = if (peak <= 0f) FLOOR_DB else 20f * log10(peak)
        return (((db - FLOOR_DB) / -FLOOR_DB).coerceIn(0f, 1f) * 255f).toInt().toByte()
    }

    /** Hauteur relative [0, 1] d'une valeur codée. */
    fun level(b: Byte): Float = (b.toInt() and 0xFF) / 255f

    fun read(file: File): ByteArray = if (file.exists()) file.readBytes() else ByteArray(0)
}

/** Calcule les crêtes au fil de l'audio (appelé depuis un seul thread). */
class PeakMeter(private val onPeak: (Byte) -> Unit) {
    private var peak = 0f
    private var n = 0

    fun accept(x: FloatArray, count: Int = x.size) {
        for (i in 0 until count) {
            val v = abs(x[i]); if (v > peak) peak = v
            if (++n == Peaks.WINDOW) { onPeak(Peaks.encode(peak)); peak = 0f; n = 0 }
        }
    }
}

/** Fichier de crêtes écrit au fil de l'eau. */
class PeakWriter(file: File, append: Boolean = true) : java.io.Closeable {
    private val out = FileOutputStream(file, append)
    fun write(b: Byte) = out.write(b.toInt())
    fun flush() = out.flush()
    override fun close() = out.close()
}
