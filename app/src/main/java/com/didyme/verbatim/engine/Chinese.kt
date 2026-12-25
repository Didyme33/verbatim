package com.didyme.verbatim.engine

/** Ce que le chinois a de particulier : pas d'espaces entre les mots, une ponctuation à lui. */
object Chinese {
    const val CODE = "zh"

    /** Idéogramme (les plus rares, hors du plan de base, se reconnaissent à leur première moitié). */
    fun isHan(c: Char) = c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF || c.code in 0xD840..0xD88F

    /** Caractère de pleine largeur : idéogramme ou ponctuation chinoise. */
    private fun isWide(c: Char) = isHan(c) || c.code in 0x3000..0x303F || c.code in 0xFF00..0xFFEF

    /** Est-ce du chinois ? Au moins un idéogramme pour cinq lettres (il vaut un mot), et pas de kana (japonais). */
    fun isChinese(text: String): Boolean {
        val han = text.count(::isHan)
        return han > 0 && han * 5 >= text.count { it.isLetter() } && text.none { it.code in 0x3041..0x30FA }
    }

    /**
     * Ce que SenseVoice a entendu en [seconds] est-il vraiment du chinois ? Sur une autre langue, il rend
     * parfois quelques idéogrammes au hasard : il en faut assez, à un débit de parole. Une réponse courte
     * (« 好的。 ») suffit quand la phrase précédente était déjà en chinois ([before]).
     * Mesuré (FLEURS, 25/12/2026) : 60 extraits chinois sur 60 reconnus ; dans les 12 autres langues,
     * aucune des 120 phrases entières prise pour du chinois, 1 des 120 extraits de 3 s.
     */
    fun heard(text: String, seconds: Double, before: Boolean): Boolean {
        val han = text.count(::isHan)
        return isChinese(text) && (before || han >= 4 && han >= 1.5 * seconds)
    }

    /** Les phrases d'un texte chinois : sans espace après « 。 », le traducteur n'en verrait qu'une seule. */
    fun sentences(text: String): List<String> = SENTENCE.findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()

    /** Texte traduit vers le chinois : ponctuation en pleine largeur après un idéogramme, espaces inutiles retirés. */
    fun tidy(text: String): String {
        val sb = StringBuilder()
        for (c in text) {
            val last = sb.lastOrNull()
            val half = if (last != null && isWide(last)) HALF.indexOf(c) else -1
            sb.append(if (half >= 0) FULL[half] else c)
        }
        return sb.toString().replace(GAP, "")
    }

    private val SENTENCE = Regex("[^。！？!?]+[。！？!?]*[”」』）]*|[。！？!?]+")
    private const val HALF = ",!?;:"
    private const val FULL = "，！？；："
    private const val W = "\\u4E00-\\u9FFF\\u3400-\\u4DBF\\u3000-\\u303F\\uFF00-\\uFFEF"
    private val GAP = Regex("(?<=[$W])\\s+(?=[$W])")
}
