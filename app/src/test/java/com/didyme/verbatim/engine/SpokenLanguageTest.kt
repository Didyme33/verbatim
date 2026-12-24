package com.didyme.verbatim.engine

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Détection de la langue sur la sortie RÉELLE de Parakeet v3 : 30 phrases FLEURS par langue
 * (fixture produite sur l'hôte, sherpa-onnx 1.13.8), en entier et réduites à leurs 3 premières
 * secondes (une phrase courte). Pour comparaison, la fixture garde la langue que donne Whisper
 * tiny sur l'audio (identification de sherpa-onnx).
 */
class SpokenLanguageTest {
    private class Row(val lang: String, val hyp: String, val hyp3: String, val whisper: String, val whisper3: String)

    private val id = SpokenLanguage(java.io.File("src/main/assets/langid.txt").readText())
    private val rows = javaClass.classLoader!!.getResourceAsStream("fleurs_parakeet_lid.json")!!.bufferedReader().readText().let { JSONArray(it) }.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { Row(it.getString("lang"), it.getString("hyp"), it.getString("hyp3"), it.getString("whisper"), it.getString("whisper3")) }
    }

    @Test fun accuracyPerLanguage() {
        val sb = StringBuilder("langue  texte entier  3 s (sans avis)  | Whisper tiny : entier  3 s\n")
        var ok = 0; var ok3 = 0; var none3 = 0; var wrong3 = 0
        for ((lang, rs) in rows.groupBy { it.lang }) {
            val full = rs.count { id.guess(it.hyp) == lang }
            val g3 = rs.map { id.guess(it.hyp3) }
            val short = g3.count { it == lang }
            val abstain = g3.count { it == null }
            ok += full; ok3 += short; none3 += abstain; wrong3 += g3.count { it != null && it != lang }
            sb.append("%-6s  %2d/%d         %2d/%d (%d)          | %2d/%d  %2d/%d\n".format(lang, full, rs.size, short, rs.size, abstain, rs.count { it.whisper == lang }, rs.size, rs.count { it.whisper3 == lang }, rs.size))
            rs.filter { id.guess(it.hyp) != lang }.forEach { sb.append("    ✗ ${id.guess(it.hyp)} ← ${it.hyp.take(90)}\n") }
        }
        sb.append("total entier $ok/${rows.size}, 3 s $ok3/${rows.size} (sans avis $none3, faux $wrong3)\n")
        println(sb)
        assertTrue("phrases entières : $ok/${rows.size}", ok >= 348)
        assertTrue("3 s : $ok3/${rows.size}", ok3 >= 262)
    }

    /**
     * Un enregistrement qui change de langue : des phrases mises bout à bout, par blocs de 6 (ou 2)
     * dans l'ordre FR, EN, DE, FR, ES, UK, RU, CS, PL, IT, PT, NL ; entières, ou coupées à 3 s (le pire cas).
     * [close] : la même suite avec le slovaque entre deux blocs de tchèque, sa langue la plus proche.
     */
    @Test fun trackerFollowsLanguageChanges() {
        assertTrue(track("hyp", 6) == 0)
        assertTrue(track("hyp", 2) == 0)
        assertTrue(track("hyp3", 6) <= 7)
        assertEquals(0, track("hyp", 6, close))
        assertEquals(0, track("hyp", 2, close))
        assertTrue(track("hyp3", 6, close) <= 8)
    }

    private val usual = listOf("fr", "en", "de", "fr", "es", "uk", "ru", "cs", "pl", "it", "pt", "nl")
    private val close = listOf("fr", "en", "de", "fr", "es", "uk", "ru", "cs", "sk", "cs", "pl", "it", "pt", "nl")

    private fun track(key: String, block: Int, order: List<String> = usual): Int {
        val used = HashMap<String, Int>()
        val seq = order.flatMap { l -> val from = used[l] ?: 0; used[l] = from + block; rows.filter { it.lang == l }.drop(from).take(block).map { l to if (key == "hyp") it.hyp else it.hyp3 } }
        val tracker = LanguageTracker(id, "fr")
        val labels = ArrayList<String?>()
        for ((_, text) in seq) {
            val label = tracker.next(text)
            labels += label.lang
            label.relabel?.let { labels[it] = label.lang }
        }
        val wrong = seq.indices.filter { labels[it] != seq[it].first }
        println("suivi $key par $block : ${seq.size - wrong.size}/${seq.size} phrases bien étiquetées ; erreurs : " + wrong.joinToString { "#$it ${seq[it].first}→${labels[it]}" })
        return wrong.size
    }

    @Test fun shortRepliesKeepTheCurrentLanguage() {
        val t = LanguageTracker(id, "fr")
        assertEquals("en", t.next("Well, I think that the meeting is on Monday, and we have to be there at nine.").lang)
        assertEquals("en", t.next("OK.").lang)
        assertEquals("en", t.next("Paris.").lang)
        assertEquals("fr", t.next("Bon, alors on se retrouve à la gare avec les enfants, et ensuite on verra.").lang)
    }

    @Test fun cyrillicSplitsUkrainianFromRussian() {
        assertEquals("uk", id.guess("Я думаю, що це дуже гарна ідея, і ми її підтримуємо."))
        assertEquals("ru", id.guess("Я думаю, что это очень хорошая идея, и мы её поддерживаем."))
    }

    @Test fun slovakIsNotCzech() {
        assertEquals("sk", id.guess("Myslím si, že je to veľmi dobrý nápad a chceme ho podporiť."))
        assertEquals("cs", id.guess("Myslím si, že je to velmi dobrý nápad a chceme ho podpořit."))
    }

    @Test fun dominantIsByDuration() {
        assertEquals("en", SpokenLanguage.dominant(listOf("fr" to 3.0, "en" to 10.0, "fr" to 4.0, null to 30.0)))
    }
}
