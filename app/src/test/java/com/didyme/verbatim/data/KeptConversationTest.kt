package com.didyme.verbatim.data

import com.didyme.verbatim.engine.Llm
import com.didyme.verbatim.engine.Summarizer
import com.didyme.verbatim.engine.SummaryKind
import com.didyme.verbatim.recorder.Said
import com.didyme.verbatim.recorder.TranslationService
import com.didyme.verbatim.recorder.toKeep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Conversation gardée : ce qui entre dans la bibliothèque, ce qu'on y relit et ce qu'on y retrouve. */
class KeptConversationTest {
    private val said = listOf(
        Said(1, "sk", "Kde je najbližšia železničná stanica?", "fr", "Où est la gare la plus proche ?", 1_000_000, 1_003_000),
        Said(0, "fr", "C'est à dix minutes à pied.", "sk", "Je to desať minút pešo.", 1_010_000, 1_012_500),
    )

    @Test fun keepsSidesLanguagesAndTimes() {
        val (r, phrases) = toKeep(said) { "Conversation, $it" }
        assertEquals("Conversation, 1000000", r.title)
        assertEquals("fr" to "sk", r.language to r.conversationWith)
        assertEquals(1_000_000L, r.createdAt); assertEquals(12_500L, r.durationMs)
        assertEquals(RecordingState.DONE, r.state) // jamais repris par le traitement après coup
        assertEquals(listOf(1, 0), phrases.map { it.row.side })
        assertEquals(listOf(0L, 10_000L), phrases.map { it.row.startMs })
        assertEquals(listOf("sk" to "fr", "fr" to "sk"), phrases.map { it.row.lang to it.translation!!.lang })
    }

    @Test fun languagesAreThoseOfTheEnd() {
        val (r, _) = toKeep(said + Said(0, "fr", "Danke sagt man.", "de", "Danke.", 1_020_000, 1_021_000)) { "" }
        assertEquals("fr" to "de", r.language to r.conversationWith)
        val (alone, _) = toKeep(said.take(1)) { "" } // seul l'autre a parlé
        assertEquals("fr" to "sk", alone.language to alone.conversationWith)
    }

    @Test fun keepsWhoTranslated() {
        val (_, phrases) = toKeep(listOf(said[0], said[1].copy(engine = TranslationService.ENGINE_LLM))) { "" }
        assertEquals(listOf(TranslationService.ENGINE_MT, TranslationService.ENGINE_LLM), phrases.map { it.translation!!.engine })
    }

    /** TranslateGemma écrit par octets : un caractère coupé en deux n'apparaît qu'une fois complet. */
    @Test fun writesWholeCharacters() {
        val bytes = " 火车站".toByteArray()
        assertEquals("", TranslationService.partial(bytes.copyOf(2)))
        assertEquals("火", TranslationService.partial(bytes.copyOf(4)))
        assertEquals("火", TranslationService.partial(bytes.copyOf(6)))
        assertEquals("火车站", TranslationService.partial(bytes))
    }

    private fun phrases() = said.mapIndexed { i, s -> Phrase(i + 1L, 7, s.side, s.lang, s.text, s.translated, s.startMs - 1_000_000) }

    @Test fun myLanguageComesFirst() {
        val (other, me) = phrases()
        assertEquals("Où est la gare la plus proche ?", other.mine); assertEquals("Kde je najbližšia železničná stanica?", other.theirs)
        assertEquals("C'est à dix minutes à pied.", me.mine); assertEquals("Je to desať minút pešo.", me.theirs)
        val bare = other.copy(translation = null)
        assertEquals(bare.text, bare.mine); assertNull(bare.theirs) // pas deux fois la même phrase
    }

    @Test fun searchReadsBothLanguages() {
        val talks = mapOf(7L to Recording(7, "Conversation, 17:20", 5, language = "fr", conversationWith = "sk", audioFile = "", state = RecordingState.DONE))
        fun find(q: String) = hits(phrases(), talks, words(q)).map { it.text }
        assertEquals(listOf("Où est la gare la plus proche ?"), find("gare"))
        assertEquals(listOf("Où est la gare la plus proche ?"), find("PROCHE ou"))
        assertEquals(listOf("Kde je najbližšia železničná stanica?"), find("zeleznic"))
        assertEquals(listOf("Je to desať minút pešo."), find("desat"))
        assertEquals(emptyList<String>(), find("are")) // début de mot, comme pour les enregistrements
        assertEquals(emptyList<String>(), find("gare pied")) // tous les mots dans la même phrase
        assertTrue(hits(phrases(), emptyMap(), words("gare")).isEmpty())
    }

    @Test fun summaryKnowsWhoSpeaks() {
        assertEquals("Vous: Bonjour", Summarizer.spoken(0, "Bonjour", "fr"))
        assertEquals("L'autre personne: Bonjour", Summarizer.spoken(1, "Bonjour", "fr"))
        for (lang in Llm.NAMES.keys) for (notes in listOf(false, true)) {
            val s = Summarizer.system(SummaryKind.CONVERSATION, lang, notes, sides = true)
            assertTrue(s.contains(Summarizer.PEOPLE.getValue(lang).second)); assertFalse(s.contains("no speaker labels"))
            assertEquals(!notes, s.contains("Each line starts with who is speaking"))
        }
        assertTrue(Summarizer.system(SummaryKind.CONVERSATION, "fr", false).contains("no speaker labels"))
    }
}
