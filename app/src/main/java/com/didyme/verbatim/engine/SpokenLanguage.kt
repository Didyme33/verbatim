package com.didyme.verbatim.engine

import android.content.res.AssetManager
import kotlin.math.ln

/**
 * Reconnaît la langue d'une phrase transcrite. Parakeet v3 transcrit les 25 langues de l'UE sans
 * qu'on lui dise laquelle : il suffit donc de lire son texte. Classifieur bayésien naïf sur les
 * n-grammes de lettres (1 à 3) : pour chaque langue, les 3000 plus fréquents, comptés sur les
 * phrases d'entraînement de FLEURS (`assets/langid.txt`, produit par bench-src/gen_langid.py).
 *
 * Mesuré sur la sortie réelle de Parakeet (30 phrases FLEURS de test par langue, SpokenLanguageTest) :
 * 351/360 phrases entières, dont 28/30 en slovaque, ajouté le 24/12/2026 ; les ratées sont surtout
 * laissées sans avis (tchèque et slovaque trop proches) ou transcrites par Parakeet dans une autre
 * langue. Whisper tiny, qui écoute l'audio, en trouve 307/360.
 */
class SpokenLanguage(profiles: String) {
    private class Profile(val counts: HashMap<String, Int>, val total: Double)

    private val profiles: Map<String, Profile> = buildMap {
        var lang: String? = null
        var counts = HashMap<String, Int>()
        var total = 0.0
        fun close() { lang?.let { put(it, Profile(counts, total)) } }
        for (line in profiles.lineSequence()) {
            if (line.isEmpty()) continue
            val tab = line.lastIndexOf('\t')
            if (line[0] == '@') { close(); lang = line.substring(1, tab); counts = HashMap(); total = line.substring(tab + 1).toDouble() }
            else counts[line.substring(0, tab)] = line.substring(tab + 1).toInt()
        }
        close()
    }

    val langs: Set<String> get() = profiles.keys

    /** Ce qu'une phrase dit de sa langue : log-vraisemblance par n-gramme de chaque langue, et le nombre de n-grammes. */
    class Evidence(val perGram: Map<String, Double>, val grams: Int, val letters: Int) {
        /** Assez de texte pour juger (« OK. », « Paris. » n'en disent rien). */
        val enough get() = letters >= MIN_LETTERS
        val best: String? get() = perGram.maxByOrNull { it.value }?.key
        /** Écart (par n-gramme) entre la meilleure langue et [lang] : 0 si [lang] est la meilleure. */
        fun gap(lang: String?): Double {
            val b = best ?: return 0.0
            return perGram.getValue(b) - (perGram[lang] ?: Double.NEGATIVE_INFINITY)
        }
    }

    fun evidence(text: String): Evidence {
        val gs = grams(text)
        val letters = text.count { it.isLetter() }
        if (gs.isEmpty()) return Evidence(emptyMap(), 0, letters)
        val out = HashMap<String, Double>()
        for ((l, p) in profiles) {
            var s = 0.0
            for (g in gs) s += ln(((p.counts[g] ?: 0) + 0.5) / p.total)
            out[l] = s / gs.size
        }
        return Evidence(out, gs.size, letters)
    }

    /** La langue la plus probable, ou `null` si le texte n'en dit pas assez (trop court, ou trop indécis). */
    fun guess(text: String): String? {
        val e = evidence(text)
        if (!e.enough) return null
        val b = e.best ?: return null
        val second = e.perGram.filterKeys { it != b }.values.maxOrNull() ?: return b
        return b.takeIf { e.perGram.getValue(b) - second >= LanguageTracker.KEEP }
    }

    companion object {
        /** En dessous (« OK. », « Paris. », « Merci ! »), une phrase ne dit rien de sa langue. */
        const val MIN_LETTERS = 8

        /** Les n-grammes d'une phrase, découpés comme bench-src/gen_langid.py. */
        fun grams(text: String): List<String> {
            val sb = StringBuilder(" ")
            for (c in text.lowercase()) {
                val keep = c.isLetter() || c == '\''
                if (keep) sb.append(c) else if (sb.last() != ' ') sb.append(' ')
            }
            if (sb.last() != ' ') sb.append(' ')
            if (sb.length <= 1) return emptyList()
            val t = sb.toString()
            val out = ArrayList<String>(t.length * 3)
            for (n in 1..3) for (i in 0..t.length - n) {
                val g = t.substring(i, i + n)
                if (g.isNotBlank()) out += g
            }
            return out
        }

        /** La langue la plus parlée (en durée) parmi des phrases étiquetées, ou null. */
        fun dominant(lines: List<Pair<String?, Double>>): String? =
            lines.filter { it.first != null }.groupBy { it.first!! }.mapValues { e -> e.value.sumOf { it.second } }.maxByOrNull { it.value }?.key

        @Volatile private var instance: SpokenLanguage? = null
        fun get(assets: AssetManager): SpokenLanguage = instance ?: synchronized(this) {
            instance ?: SpokenLanguage(assets.open("langid.txt").bufferedReader().use { it.readText() }).also { instance = it }
        }
    }
}

/**
 * Suit la langue parlée phrase après phrase. Une phrase sans indice (« D'accord. », un nom)
 * garde la langue en cours ; on change de langue sur un indice net, ou quand deux phrases de
 * suite penchent vers la même autre langue — la première est alors réétiquetée ([Label.relabel]).
 * [prior] (la langue habituelle) n'est qu'une supposition : la première phrase parlante la
 * remplace dès qu'elle penche ailleurs. Seuils réglés sur des suites de phrases FLEURS en
 * 12 changements de langue (SpokenLanguageTest).
 */
class LanguageTracker(private val id: SpokenLanguage, prior: String?) {
    var current: String? = prior
        private set
    private var confirmed = false
    private var pending: String? = null
    private var pendingIndex = -1
    private var index = -1
    /** La langue d'avant le chinois, que les n-grammes de lettres ne connaissent pas. */
    private var beforeChinese: String? = null

    /** Langue retenue pour une phrase ; [relabel] : numéro d'une phrase précédente à passer aussi dans [lang]. */
    data class Label(val lang: String?, val relabel: Int? = null)

    fun next(text: String): Label {
        index++
        // Le chinois se reconnaît à son écriture, sans hésitation.
        if (Chinese.isChinese(text)) {
            if (current != Chinese.CODE) beforeChinese = current
            current = Chinese.CODE; pending = null; confirmed = true
            return Label(Chinese.CODE)
        }
        if (current == Chinese.CODE) { current = beforeChinese; confirmed = false }
        val e = id.evidence(text)
        val cur = current
        val best = e.best
        if (!e.enough || best == null) return Label(cur)
        val gap = e.gap(cur)
        if (best == cur || gap < KEEP) { pending = null; confirmed = true; return Label(cur) }
        val strong = !confirmed || gap >= SWITCH
        if (strong || pending == best) {
            val back = pendingIndex.takeIf { pending == best && !strong }
            current = best; pending = null; confirmed = true
            return Label(best, back)
        }
        pending = best; pendingIndex = index
        return Label(cur)
    }

    companion object {
        /** Écart (log-vraisemblance par n-gramme) en dessous duquel on garde la langue en cours. */
        const val KEEP = 0.1
        /** Écart qui fait changer de langue dès la première phrase. */
        const val SWITCH = 0.2
    }
}
