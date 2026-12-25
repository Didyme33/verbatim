package com.didyme.verbatim.engine

/**
 * Texte d'un résumé découpé en sections pour l'affichage. Les titres reconnus sont ceux imposés
 * au modèle ([Summarizer.HEADINGS]), seuls sur leur ligne ou suivis de « : » et du texte.
 * [heading] = rang du titre dans HEADINGS (0 résumé, 3 actions…), ou -1 pour du texte sans titre.
 */
data class SummarySection(val heading: Int, val title: String?, val paragraphs: List<String>, val bullets: List<String>)

object SummaryText {
    fun parse(text: String, lang: String): List<SummarySection> {
        val names = (Summarizer.HEADINGS[lang] ?: Summarizer.HEADINGS.getValue("en")).map { it.lowercase() }
        val out = ArrayList<SummarySection>()
        var heading = -1; var title: String? = null
        var paras = ArrayList<String>(); var bullets = ArrayList<String>()
        fun flush() {
            // Section vide : le modèle y met « — » (consigne de Summarizer) ; elle n'est pas affichée.
            paras.removeAll { it.trim('-', '—', '–', ' ', '.').isEmpty() }
            bullets.removeAll { it.trim('-', '—', '–', ' ', '.').isEmpty() }
            if (paras.isNotEmpty() || bullets.isNotEmpty()) out += SummarySection(heading, title, paras, bullets)
            paras = ArrayList(); bullets = ArrayList()
        }
        for (raw in text.lines()) {
            // Deux-points chinois : le même rôle.
            val line = raw.trim().let { l -> if (l.substringBefore('：').trim() in names) l.replaceFirst('：', ':') else l }
            if (line.isEmpty()) continue
            val head = line.substringBefore(':').trim().trimEnd(' ').lowercase()
            val idx = names.indexOf(head)
            if (idx >= 0 && (line.length == head.length || line.contains(':'))) {
                flush()
                heading = idx; title = line.substringBefore(':').trim()
                line.substringAfter(':', "").trim().takeIf { it.isNotEmpty() }?.let { paras += it }
                continue
            }
            val bullet = Regex("^[-•*]\\s+").find(line)
            if (bullet != null) bullets += line.substring(bullet.range.last + 1).trim() else paras += line
        }
        flush()
        return out
    }

    /** Texte brut lisible (partage, copie, lecture à voix haute) : titres, paragraphes et puces. */
    fun plain(sections: List<SummarySection>): String = sections.joinToString("\n\n") { s ->
        listOfNotNull(s.title, s.paragraphs.joinToString("\n").ifEmpty { null }, s.bullets.joinToString("\n") { "– $it" }.ifEmpty { null }).joinToString("\n")
    }
}
