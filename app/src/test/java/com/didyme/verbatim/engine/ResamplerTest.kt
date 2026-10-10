package com.didyme.verbatim.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class ResamplerTest {
    private fun sine(freq: Double, rate: Int, sec: Double) = FloatArray((rate * sec).toInt()) { (0.5 * sin(2 * PI * freq * it / rate)).toFloat() }
    private fun rms(x: FloatArray, from: Int, to: Int) = sqrt((from until to).sumOf { x[it].toDouble() * x[it] } / (to - from))

    @Test
    fun streamingEqualsOneShot() {
        val x = sine(440.0, 44100, 2.0)
        val whole = StreamResampler.resample(x, 44100, 16000)
        val r = StreamResampler(44100, 16000)
        val parts = FloatBuilder()
        var i = 0
        for (size in generateSequence(1000) { it * 3 % 7919 + 17 }) {
            if (i >= x.size) break
            val end = minOf(x.size, i + size)
            parts.addAll(r.process(x.copyOfRange(i, end), last = end == x.size))
            i = end
        }
        assertEquals(whole.size, parts.size)
        assertArrayEquals(whole, parts.toArray(), 1e-6f)
        assertEquals(32000, whole.size)
    }

    @Test
    fun keepsVoiceBandAndRemovesAliasing() {
        // 1 kHz passe intact ; 12 kHz (au-delà de Nyquist à 16 kHz) doit disparaître.
        val pass = StreamResampler.resample(sine(1000.0, 48000, 1.0), 48000, 16000)
        val stop = StreamResampler.resample(sine(12000.0, 48000, 1.0), 48000, 16000)
        assertEquals(0.5 / sqrt(2.0), rms(pass, 1000, 15000), 0.01)
        assert(rms(stop, 1000, 15000) < 0.01) { "repliement : ${rms(stop, 1000, 15000)}" }
    }

    @Test
    fun pcm16Clamps() {
        assertEquals(32767.toShort(), PcmSpool.toPcm16(2f))
        assertEquals((-32767).toShort(), PcmSpool.toPcm16(-2f))
        assert(abs(PcmSpool.toPcm16(0.5f) - 16383) <= 1)
    }
}
