package com.didyme.verbatim.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SummarizerTest {
    @Test
    fun chatTemplatesMatchOfficialRendering() {
        // Rendus de chat_template.jinja (google/gemma-4-E4B-it, Qwen/Qwen3.5-4B, enable_thinking=false), sans le <bos>.
        assertEquals("<|turn>system\nS<turn|>\n<|turn>user\nU<turn|>\n<|turn>model\n", Llm.chatPrompt("gemma-4-e2b", "S", "U"))
        assertEquals("<|im_start|>system\nS<|im_end|>\n<|im_start|>user\nU<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n",
            Llm.chatPrompt("qwen3.5-4b", "S", "U"))
    }

    @Test
    fun cleanDropsThinkingAndSpecialTokens() {
        assertEquals("Bonjour", Llm.clean("<|channel>thought\n<channel|>Bonjour<turn|>"))
        assertEquals("Bonjour", Llm.clean("<think>\nhmm\n</think>\n\nBonjour<|im_end|>"))
    }

    @Test
    fun headingsInSummaryLanguage() {
        for (lang in Llm.NAMES.keys) for (kind in SummaryKind.entries) Summarizer.system(kind, lang, false)
        assertTrue(Summarizer.system(SummaryKind.MEETING, "fr", false).contains("Points clés: bullets"))
        assertTrue(Summarizer.system(SummaryKind.CONVERSATION, "ru", true).contains("Темы: one bullet"))
    }

    /** Un moteur qui note ce qu'on lui donne. */
    private class Fake(override val context: Int) : ChatModel {
        val asked = ArrayList<Int>()
        override fun chat(system: String, user: String, maxTokens: Int, listener: Llm.Listener?): String { asked += countTokens(system) + countTokens(user) + maxTokens; return "- noté" }
        override fun countTokens(text: String) = LiteLlm.estimate(text)
        override fun stats() = Llm.Stats(0, 0.0, 0, 0.0)
        override fun cancel() {}
        override fun close() {}
    }

    @Test
    fun longTextsFitTheTensorG6() {
        val french = List(300) { "Nous avons parlé du budget de la semaine prochaine et du local à visiter, numéro $it." }
        val chinese = List(300) { "我们讨论了下周的预算和要参观的场地，第${it}号。" }
        for (text in listOf(french, chinese)) for (kind in SummaryKind.entries) {
            val short = Fake(ChipGemma.CONTEXT); val long = Fake(8192)
            val parts = Summarizer(short).summarize(text, kind, "fr", sides = true) {}.parts
            assertTrue("$parts", parts > Summarizer(long).summarize(text, kind, "fr", sides = true) {}.parts)
            assertTrue("${short.asked}", short.asked.all { it <= ChipGemma.CONTEXT })
        }
    }

    /** Prompts exacts de l'app, pour les essayer sur PC avec llama-completion (VERBATIM_PROMPTS=dossier contenant transcript.txt). */
    @Test
    fun dumpPrompts() {
        val dir = System.getenv("VERBATIM_PROMPTS")?.let(::File) ?: return
        val text = "Transcript:\n\n" + File(dir, "transcript.txt").readText().trim()
        for (kind in SummaryKind.entries) for (model in listOf("gemma-4-e2b", "qwen3.5-2b"))
            File(dir, "p-$model-$kind.txt").writeText(Llm.chatPrompt(model, Summarizer.system(kind, "fr", false), text))
    }
}

class SummaryTextTest {
    @Test
    fun parsesHeadingsInlineAndBullets() {
        val text = "Résumé : Point d'étape sur le protocole.\n\nPoints clés:\n- Retours bons.\n* Saisie faible.\n\nActions\n- Envoyer le tableau — ce soir."
        val s = SummaryText.parse(text, "fr")
        assertEquals(listOf(0, 1, 3), s.map { it.heading })
        assertEquals(listOf("Point d'étape sur le protocole."), s[0].paragraphs)
        assertEquals(listOf("Retours bons.", "Saisie faible."), s[1].bullets)
        assertEquals("Actions", s[2].title)
    }

    @Test
    fun dropsEmptySections() {
        val s = SummaryText.parse("Résumé: Texte.\nDécisions:\n—\nActions:\n- —\nPoints clés:\n- Un point.", "fr")
        assertEquals(listOf(0, 1), s.map { it.heading })
    }

    @Test
    fun textWithoutHeadingsStaysOneSection() {
        val s = SummaryText.parse("Une phrase.\nUne autre : avec deux-points.", "fr")
        assertEquals(1, s.size)
        assertEquals(-1, s[0].heading)
        assertEquals(2, s[0].paragraphs.size)
    }
}
