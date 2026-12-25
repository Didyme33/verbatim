package com.didyme.verbatim.recorder

import com.didyme.verbatim.data.CaptionStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que montrent les sous-titres, d'après ce qui a été dit. */
class CaptionsTest {
    private val en = CaptionState(from = null, heard = "en", to = "fr")

    @Test fun `la phrase en cours suit les phrases finies`() {
        val s = en.copy(lines = listOf(CaptionLine(0, "Hello.", "en", "Bonjour.")), partial = "how are", draft = "comment")
        assertEquals("Hello. how are", s.original())
        assertEquals("Bonjour. comment", s.translated())
    }

    @Test fun `sans traduction, ou déjà dans la bonne langue, un seul texte`() {
        val lines = listOf(CaptionLine(0, "Bonjour.", "fr"))
        assertNull(en.copy(to = null, lines = lines).translated())
        assertNull(en.copy(heard = "fr", lines = lines, partial = "ça va").translated())
    }

    @Test fun `une phrase déjà dans la langue d'arrivée reste telle quelle parmi les autres`() {
        val s = en.copy(lines = listOf(CaptionLine(0, "Bonjour.", "fr"), CaptionLine(1, "Hello.", "en", "Salut."), CaptionLine(2, "OK.", null)))
        assertEquals("Bonjour. Salut. OK.", s.translated())
    }

    @Test fun `des points de suspension ne sont pas une phrase`() {
        val s = en.copy(partial = "…")
        assertEquals("", s.original())
        assertNull(s.translated())
    }

    @Test fun `pas d'espace entre deux phrases chinoises`() {
        assertEquals("你好。今天很冷。", CaptionState.join(listOf("你好。", "今天很冷。")))
        assertEquals("One. Two.", CaptionState.join(listOf("One.", " ", "Two. ")))
    }

    @Test fun `une phrase arrivée d'un bloc se montre en mots entiers`() {
        assertEquals("", CaptionState.cut("Good morning", 0f))
        assertEquals("", CaptionState.cut("Good morning", 0.2f))
        assertEquals("Good", CaptionState.cut("Good morning", 0.6f))
        assertEquals("Good morning", CaptionState.cut("Good morning", 1f))
        assertEquals("今天", CaptionState.cut("今天很冷", 0.5f))
        val s = en.copy(lines = listOf(CaptionLine(0, "Good morning", "en", "Bien le bonjour", shown = 0.6f)))
        assertEquals("Good", s.original())
        assertEquals("Bien le", s.translated())
    }

    @Test fun `une vidéo en pause n'est pas une appli qui interdit la capture`() {
        assertFalse(Captions.blocked(playing = 0, soundAt = 0, now = 60_000))
        assertFalse(Captions.blocked(playing = 10_000, soundAt = 0, now = 15_000))
        assertTrue(Captions.blocked(playing = 10_000, soundAt = 5_000, now = 19_000))
        assertFalse(Captions.blocked(playing = 10_000, soundAt = 12_000, now = 60_000))
    }

    @Test fun `la taille reste dans ses bornes`() {
        assertEquals(CaptionStyle.SIZES.last, CaptionStyle(size = 35).resized(2).size)
        assertEquals(CaptionStyle.SIZES.first, CaptionStyle(size = 15).resized(-2).size)
    }
}
