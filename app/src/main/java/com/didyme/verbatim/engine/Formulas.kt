package com.didyme.verbatim.engine

/**
 * Formules courtes entre le chinois et le français ou l'anglais. Bergamot traduit bien les phrases, mais
 * pas ces mots isolés : « 不客气 » (de rien) devenait « Incompensable », et « Enchanté » « magie »
 * (essayé le 25/12/2026). Une formule n'est reconnue que seule dans sa phrase, jamais dans une question.
 */
object Formulas {
    /** Chinois → (français, anglais). */
    private val FROM = listOf(
        "你好 您好" to ("Bonjour" to "Hello"),
        "谢谢 谢谢你 谢谢您 多谢" to ("Merci" to "Thank you"),
        "非常感谢 太谢谢你了 太谢谢您了" to ("Merci beaucoup" to "Thank you very much"),
        "不客气 不用谢 不用客气 别客气" to ("Je vous en prie" to "You're welcome"),
        "再见 拜拜" to ("Au revoir" to "Goodbye"),
        "对不起 抱歉 很抱歉" to ("Pardon" to "I'm sorry"),
        "不好意思 请问" to ("Excusez-moi" to "Excuse me"),
        "没关系 没事 没事儿" to ("Ce n'est pas grave" to "That's all right"),
        "是 是的 对 对的" to ("Oui" to "Yes"),
        "不 不是 不对" to ("Non" to "No"),
        "好 好的 行 可以" to ("D'accord" to "All right"),
        "很高兴认识你 很高兴认识您" to ("C'est un plaisir de vous rencontrer" to "Nice to meet you"),
        "晚安" to ("Bonne nuit" to "Good night"),
        "干杯" to ("Santé" to "Cheers"),
    ).flatMap { (zh, t) -> zh.split(' ').map { it to t } }.toMap()

    /** Français ou anglais → chinois. */
    private val TO = listOf(
        "你好" to "bonjour|salut|hello|hi",
        "晚上好" to "bonsoir|good evening",
        "谢谢" to "merci|thank you|thanks",
        "非常感谢" to "merci beaucoup|thank you very much|thanks a lot",
        "不客气" to "de rien|je vous en prie|je t'en prie|avec plaisir|you're welcome",
        "再见" to "au revoir|goodbye|bye|bye bye",
        "对不起" to "pardon|désolé|désolée|je suis désolé|je suis désolée|sorry|i'm sorry",
        "不好意思" to "excusez-moi|excuse-moi|excuse me",
        "没关系" to "ce n'est pas grave|c'est pas grave|that's all right",
        "是的" to "oui|yes",
        "不是" to "non|no",
        "好的" to "d'accord|ok|okay|entendu|all right",
        "很高兴认识您" to "enchanté|enchantée|ravi de vous rencontrer|ravie de vous rencontrer|nice to meet you",
        "祝您愉快" to "bonne journée|have a nice day",
        "晚安" to "bonne nuit|good night",
        "干杯" to "santé|cheers",
        "请结账" to "l'addition, s'il vous plaît|the bill, please|the check, please",
    ).flatMap { (zh, t) -> t.split('|').map { it to zh } }.toMap()

    /** La formule traduite, ou null si [text] n'en est pas une (ou pour une autre paire de langues). */
    fun translate(text: String, src: String, tgt: String): String? {
        val t = text.trim()
        val bare = t.trimEnd('.', '!', '。', '！', ' ', '\u00A0', '\u202F')
        val loud = t.length > bare.length && t.substring(bare.length).any { it == '!' || it == '！' }
        return when {
            src == Chinese.CODE && tgt == "fr" -> FROM[bare]?.first?.plus(if (loud) " !" else ".")
            src == Chinese.CODE && tgt == "en" -> FROM[bare]?.second?.plus(if (loud) "!" else ".")
            tgt == Chinese.CODE && (src == "fr" || src == "en") -> TO[bare.lowercase().replace('’', '\'')]?.plus(if (loud) "！" else "。")
            else -> null
        }
    }

    /** « Oui. » sortait « Yes. Yes. » : on retire la répétition que [source] ne contient pas. */
    fun once(source: String, translated: String): String {
        val out = translated.trim().split(SPACES)
        return if (doubled(out) && !doubled(source.trim().split(SPACES))) out.take(out.size / 2).joinToString(" ") else translated
    }

    private fun doubled(words: List<String>): Boolean {
        val w = words.map { x -> x.filter(Char::isLetterOrDigit).lowercase() }
        return w.size % 2 == 0 && w.any { it.isNotEmpty() } && w.take(w.size / 2) == w.drop(w.size / 2)
    }

    private val SPACES = Regex("\\s+")
}
