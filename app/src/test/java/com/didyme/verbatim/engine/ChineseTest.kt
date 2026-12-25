package com.didyme.verbatim.engine

import com.didyme.verbatim.data.matches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChineseTest {
    private val catalog = Catalog.parse(java.io.File("src/main/assets/catalog.json").readText())

    /** Sorties réelles de SenseVoice, sur du chinois puis sur du français et de l'ukrainien. */
    @Test fun `on ne garde que du vrai chinois`() {
        assertTrue(Chinese.heard("桥下垂直净空15米，该项目于2011年8月完工，但直到2017年3月才开始通车。", 9.0, false))
        assertTrue(Chinese.heard("请连接WLAN，然后打开Chrome。", 3.0, false))
        assertFalse(Chinese.heard("Z路 fit。", 8.0, false))
        assertFalse(Chinese.heard("マテふワな飲酒店のマ。", 3.0, false))
        assertFalse(Chinese.heard(".", 5.0, true))
    }

    @Test fun `une réponse courte suit la phrase d'avant`() {
        assertFalse(Chinese.heard("好的。", 1.0, false))
        assertTrue(Chinese.heard("好的。", 1.0, true))
    }

    @Test fun `la langue suit le passage au chinois et le retour`() {
        val t = LanguageTracker(SpokenLanguage(java.io.File("src/main/assets/langid.txt").readText()), "fr")
        assertEquals("fr", t.next("Bon, alors on se retrouve à la gare avec les enfants, et ensuite on verra.").lang)
        assertEquals("zh", t.next("请问火车站怎么走？").lang)
        assertEquals("fr", t.next("OK.").lang)
        assertEquals("zh", t.next("谢谢您。").lang)
        assertEquals("en", t.next("Well, I think that the meeting is on Monday, and we have to be there at nine.").lang)
    }

    @Test fun `les phrases se séparent sans espace`() {
        assertEquals(listOf("你好。", "请问火车站怎么走？", "谢谢！"), Chinese.sentences("你好。请问火车站怎么走？谢谢！"))
        assertEquals(listOf("他说：“好。”", "然后走了"), Chinese.sentences("他说：“好。”然后走了"))
        assertEquals(listOf("没有标点"), Chinese.sentences("没有标点"))
    }

    @Test fun `la ponctuation du traducteur devient chinoise`() {
        assertEquals("你好，请问火车站在哪里？谢谢。", Chinese.tidy("你好, 请问火车站在哪里? 谢谢。"))
        assertEquals("打开 Chrome, please", Chinese.tidy("打开 Chrome, please"))
    }

    @Test fun `on cherche au milieu d'une phrase`() {
        assertTrue(matches("请问火车站怎么走？", listOf("车站")))
        assertFalse(matches("请问火车站怎么走？", listOf("机场")))
        assertTrue(matches("Où est la gare ?", listOf("gar")))
        assertFalse(matches("Où est la gare ?", listOf("are")))
    }

    @Test fun `tout est au catalogue pour transcrire, traduire et parler`() {
        assertEquals("sense-voice", ModelChoice.final("zh", catalog)?.id)
        assertEquals("sense-voice", ModelChoice.live("zh", catalog)?.id)
        assertEquals("parakeet-v3", ModelChoice.final("fr", catalog)?.id)
        assertEquals(listOf("bergamot-fr-en", "bergamot-en-zh"), MtRoute.needed(catalog, "fr", "zh").map { it.id })
        val voices = Speech.voicesOf(catalog, "zh")
        assertEquals("piper-zh", voices.first().id)
        assertEquals(listOf("piper-zh"), Speech.needed(catalog, voices.first()).map { it.id })
        assertEquals(2, Speech.needed(catalog, Speech.voicesOf(catalog, "fr").first()).size)
    }

    @Test fun `un résumé en chinois se découpe en sections`() {
        val s = SummaryText.parse("摘要：我们讨论了计划。\n要点\n- 周一开会\n决定\n—", "zh")
        assertEquals(listOf(0, 1), s.map { it.heading })
        assertEquals("我们讨论了计划。", s[0].paragraphs.single())
    }
}
