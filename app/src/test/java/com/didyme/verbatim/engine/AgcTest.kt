package com.didyme.verbatim.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AgcTest {
    private fun tone(amp: Float, sec: Double) = FloatArray((SAMPLE_RATE * sec).toInt()) { amp * sin(2 * PI * 300 * it / SAMPLE_RATE).toFloat() }
    private fun peak(x: FloatArray, from: Int) = (from until x.size).maxOf { abs(x[it]) }

    @Test
    fun liftsQuietSpeechToTarget() {
        val y = Agc().process(tone(0.004f, 2.0)) // ≈ −48 dBFS
        assertEquals(Agc.TARGET, peak(y, SAMPLE_RATE), 0.01f)
    }

    @Test
    fun capsGainOnSilence() {
        val y = Agc().process(tone(0.0001f, 1.0)) // bruit de fond : gain plafonné
        assertEquals(0.0001f * Agc.TARGET / Agc.FLOOR, peak(y, 0), 0.001f)
    }

    @Test
    fun chunkingDoesNotMatterForWholeBlocks() {
        val x = tone(0.01f, 1.0)
        val whole = Agc().process(x)
        val agc = Agc()
        val parts = agc.process(x.copyOfRange(0, 8000)) + agc.process(x.copyOfRange(8000, x.size))
        assert(whole.contentEquals(parts))
    }
}
