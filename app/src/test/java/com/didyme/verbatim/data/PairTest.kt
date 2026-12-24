package com.didyme.verbatim.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Les deux langues de la conversation : jamais deux fois la même, et sans effet sur l'enregistrement. */
class PairTest {
    @Test fun startsFromTheRecordingLanguage() {
        assertEquals("fr" to "en", Settings().pair)
        assertEquals("en" to "fr", Settings(language = "en").pair)
        assertEquals("es" to "sk", Settings(language = "es", conversationLang = "sk").pair)
    }

    @Test fun pickingTheOtherSideSwaps() {
        val s = Settings(conversationMine = "fr", conversationLang = "sk")
        assertEquals("sk" to "fr", s.withPair(mine = true, "sk").pair)
        assertEquals("sk" to "fr", s.withPair(mine = false, "fr").pair)
        assertEquals("fr" to "de", s.withPair(mine = false, "de").pair)
        assertEquals("de" to "sk", s.withPair(mine = true, "de").pair)
    }

    @Test fun recordingLanguageIsLeftAlone() {
        val s = Settings(language = "fr", autoLanguage = false).withPair(mine = true, "de")
        assertEquals("fr", s.language)
        assertEquals("de" to "en", s.pair)
        assertEquals("de" to "en", s.copy(language = "es").pair)
    }
}
