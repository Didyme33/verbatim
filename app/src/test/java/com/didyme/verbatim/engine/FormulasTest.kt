package com.didyme.verbatim.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormulasTest {
    @Test fun `les formules passent dans les deux sens`() {
        assertEquals("Je vous en prie.", Formulas.translate("不客气。", "zh", "fr"))
        assertEquals("Hello!", Formulas.translate("你好！", "zh", "en"))
        assertEquals("很高兴认识您。", Formulas.translate("Enchanté.", "fr", "zh"))
        assertEquals("你好！", Formulas.translate("Bonjour !", "fr", "zh"))
        assertEquals("好的。", Formulas.translate("D’accord", "fr", "zh"))
    }

    @Test fun `une phrase, une question ou une autre langue va au moteur`() {
        assertNull(Formulas.translate("Bonjour, où est la gare ?", "fr", "zh"))
        assertNull(Formulas.translate("Oui ?", "fr", "zh"))
        assertNull(Formulas.translate("好吗？", "zh", "fr"))
        assertNull(Formulas.translate("不客气。", "zh", "de"))
        assertNull(Formulas.translate("Merci.", "fr", "en"))
    }

    @Test fun `une traduction ne se répète pas toute seule`() {
        assertEquals("Yes.", Formulas.once("Oui.", "Yes. Yes."))
        assertEquals("什么都没有。", Formulas.once("Rien.", "什么都没有。 什么都没有。"))
        assertEquals("Yes. Yes.", Formulas.once("Oui, oui.", "Yes. Yes."))
        assertEquals("No problem.", Formulas.once("Pas de souci.", "No problem."))
        assertEquals("", Formulas.once("…", ""))
    }
}
