package com.didyme.verbatim.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Le WER calculé par l'app doit être exactement celui de bench-src/textnorm.py :
 * on recalcule ici les WER/CER de l'hôte à partir de ses transcriptions.
 */
class TextNormTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test
    fun matchesHostWer() {
        val refs = JSONArray(res("corpus.json")).let { a -> (0 until a.length()).associate { a.getJSONObject(it).let { o -> o.getString("id") to o.getString("text") } } }
        val host = JSONObject(res("host_results.json"))
        assertTrue(host.length() > 0)
        for (key in host.keys()) {
            val o = host.getJSONObject(key)
            val rows = o.getJSONArray("rows")
            val count = ErrorCount()
            for (i in 0 until rows.length()) rows.getJSONObject(i).let { count.add(refs.getValue(it.getString("id")), it.getString("hyp")) }
            assertEquals("WER $key", o.getDouble("wer"), count.wer, 1e-12)
            assertEquals("CER $key", o.getDouble("cer"), count.cer, 1e-12)
        }
    }

    @Test
    fun normalizesPunctuationAndCase() {
        assertEquals(listOf("l", "accident", "a", "eu", "lieu"), TextNorm.words("L’accident a eu lieu."))
        assertEquals(listOf("il", "a", "dit", "on", "ne"), TextNorm.words("Il a dit : « on ne »"))
        assertEquals(listOf("dix", "sept", "6", "6"), TextNorm.words("dix-sept 6-6"))
    }

    @Test
    fun editDistance() {
        assertEquals(1, TextNorm.edits(listOf("a", "b", "c"), listOf("a", "c")))
        assertEquals(3, TextNorm.edits(listOf("a", "b", "c"), listOf()))
    }
}
