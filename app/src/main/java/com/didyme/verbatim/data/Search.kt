package com.didyme.verbatim.data

import java.text.Normalizer

/** Les mots d'une recherche : lettres et chiffres seulement. */
fun words(query: String): List<String> = query.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/** Sans casse ni accents, comme l'index plein texte des enregistrements (unicode61, remove_diacritics). */
fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

/** Chaque mot cherché commence un mot de [text]. */
fun matches(text: String, words: List<String>): Boolean {
    val inside = words(fold(text))
    return words.all { w -> fold(w).let { f -> inside.any { it.startsWith(f) } } }
}

/**
 * Phrases d'une conversation qui répondent à la recherche, dans l'une ou l'autre langue : l'index plein texte
 * ne connaît que les mots prononcés, or on se souvient plutôt de ce qu'on a lu. Affiche le texte qui répond.
 */
fun hits(phrases: List<Phrase>, conversations: Map<Long, Recording>, words: List<String>): List<SearchHit> = phrases.mapNotNull { p ->
    val r = conversations[p.recordingId] ?: return@mapNotNull null
    val text = listOfNotNull(p.mine, p.theirs).firstOrNull { matches(it, words) } ?: return@mapNotNull null
    SearchHit(r.id, r.title, p.startMs, text, r.createdAt)
}

/** Recherche dans toute la bibliothèque, du plus récent au plus ancien. */
suspend fun LibraryDao.searchAll(query: String): List<SearchHit> {
    val words = words(query)
    if (words.isEmpty()) return emptyList()
    // Syntaxe FTS4 : chaque mot en préfixe.
    val recorded = search(words.joinToString(" ") { "$it*" })
    val talks = conversations().associateBy { it.id }
    if (talks.isEmpty()) return recorded
    return (recorded + hits(allPhrases(), talks, words)).sortedWith(compareByDescending<SearchHit> { it.createdAt }.thenBy { it.recordingId }.thenBy { it.startMs }).take(200)
}
