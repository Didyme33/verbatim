package com.didyme.verbatim.engine

import com.didyme.verbatim.engine.Translator.BERGAMOT
import com.didyme.verbatim.engine.Translator.CHIP
import com.didyme.verbatim.engine.Translator.GEMMA
import com.didyme.verbatim.recorder.Said
import com.didyme.verbatim.recorder.toRedo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Qui traduit une conversation : le choix, le relais, et Gemma sur le Tensor G6. */
class TranslatorTest {
    @Test fun theChosenOneTranslatesWhenReady() {
        for (t in Translator.entries) assertEquals(t, Translator.serving(t, setOf(CHIP, GEMMA), loading = false))
        // Pendant qu'il se charge, l'autre Gemma continue s'il est là.
        assertEquals(CHIP, Translator.serving(GEMMA, setOf(CHIP), loading = true))
        assertEquals(GEMMA, Translator.serving(CHIP, setOf(GEMMA), loading = true))
        assertEquals(BERGAMOT, Translator.serving(GEMMA, emptySet(), loading = true))
        // En échec : Bergamot, comme l'écran le dit.
        assertEquals(BERGAMOT, Translator.serving(CHIP, setOf(GEMMA), loading = false))
        assertEquals(BERGAMOT, Translator.serving(BERGAMOT, setOf(CHIP, GEMMA), loading = true))
    }

    @Test fun codesAreThoseOfTheLibrary() {
        assertEquals(listOf("gemma-g6", "gemma", "bergamot"), Translator.entries.map { it.code })
        for (t in Translator.entries) assertEquals(t, Translator.of(t.code))
        assertEquals(BERGAMOT, Translator.of(null)); assertEquals(BERGAMOT, Translator.of("inconnu"))
    }

    @Test fun onlyTheLastSentenceIsRedone() {
        val a = Said(0, "fr", "Bonjour", "sk", "Dobrý deň", 0, 1, CHIP.code)
        val b = Said(1, "sk", "Áno", "fr", "Oui", 2, 3, BERGAMOT.code)
        assertNull(toRedo(emptyList(), GEMMA))
        assertEquals(b, toRedo(listOf(a, b), GEMMA))
        assertNull(toRedo(listOf(a, b), BERGAMOT)) // déjà de lui
    }

    @Test fun chipModelIsOnlyForItsChip() {
        val all = Catalog.parse(File("src/main/assets/catalog.json").readText())
        assertEquals("Tensor G6", all.first { it.id == ChipGemma.ID }.soc)
        fun has(soc: String) = Catalog.forDevice(all, soc).any { it.id == ChipGemma.ID }
        assertTrue(has("Tensor G6")); assertFalse(has("Tensor G5")); assertFalse(has(""))
        assertEquals(all.size - 1, Catalog.forDevice(all, "").size)
    }

    @Test fun promptNamesBothLanguages() {
        assertEquals("Traduis ce texte de l’espagnol vers le français. \n\nTexte en espagnol :\nHola\n\nTraduction en français :", ChipGemma.prompt("Hola", "es", "fr"))
        assertEquals("Traduis ce texte du français vers le chinois simplifié. \n\nTexte en français :\nOui\n\nTraduction en chinois simplifié :", ChipGemma.prompt("Oui", "fr", "zh"))
        assertEquals("Traduis ce texte en français (il est sans doute en chinois). \n\nTexte :\n是", ChipGemma.prompt("是", "zh", "fr"))
        for (a in Llm.NAMES.keys) for (b in Llm.NAMES.keys - a) assertTrue(ChipGemma.prompt("x", a, b).contains(frenchName(b)))
    }

    @Test fun refusesWhatIsNotATranslation() {
        assertFalse(ChipGemma.translated("Bonjour", " "))
        assertFalse(ChipGemma.translated("¿Quedamos mañana a las siete?", "Quedamos mañana a las siete."))
        assertTrue(ChipGemma.translated("¿Quedamos mañana a las siete?", "On se voit demain à sept heures ?"))
        assertTrue(ChipGemma.translated("Hotel Paris", "Hotel Paris")) // un nom reste un nom
        assertEquals("Bonjour", ChipGemma.clean("« Bonjour »<end_of_turn>"))
        assertTrue(ChipGemma.maxTokens("我们明天见", "zh") >= 100)
    }

    @Test fun twoCrashesSetTheChipAside() {
        val f = File.createTempFile("puce", ""); var t = 1_000_000L
        fun guard(version: Int = 28) = ChipGuard(f, version) { t }
        f.delete()
        guard().starting(); assertFalse(guard().blocked())
        guard().starting(); assertTrue(guard().blocked())
        assertFalse(guard(29).blocked())
        t += 25 * 3600 * 1000L; assertFalse(guard().blocked())
        guard().passed()
        // Deux arrêts à la première phrase, malgré des chargements réussis.
        guard().starting(); guard().loaded(); guard().starting()
        guard().starting(); guard().loaded(); assertFalse(guard().blocked())
        guard().starting(); assertTrue(guard().blocked())
        guard().passed(); guard().starting(); guard().loaded(); assertFalse(f.exists())
    }
}
