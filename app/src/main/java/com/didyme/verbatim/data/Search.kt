package com.didyme.verbatim.data

import com.didyme.verbatim.engine.Chinese
import java.text.Normalizer

/** Les mots d'une recherche : lettres et chiffres seulement. */
fun words(query: String): List<String> = query.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/** Sans casse ni accents, comme l'index plein texte des enregistrements (unicode61, remove_diacritics). */
fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

/** Chaque mot cherché commence un mot de [text] ; en chinois, écrit sans espaces, il peut être n'importe où. */
fun matches(text: String, words: List<String>): Boolean {
    val folded = fold(text)
    val inside = words(folded)
    return words.all { w -> fold(w).let { f -> if (f.any(Chinese::isHan)) f in folded else inside.any { it.startsWith(f) } } }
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
    // Syntaxe FTS4 : chaque mot en préfixe. L'index ne sépare pas les mots chinois : on parcourt alors les textes.
    val han = words.filter { it.any(Chinese::isHan) }
    val recorded = if (han.isEmpty()) search(words.joinToString(" ") { "$it*" }) else containing(han.maxBy { it.length }).filter { matches(it.text, words) }.take(200)
    val talks = conversations().associateBy { it.id }
    if (talks.isEmpty()) return recorded
    return (recorded + hits(allPhrases(), talks, words)).sortedWith(compareByDescending<SearchHit> { it.createdAt }.thenBy { it.recordingId }.thenBy { it.startMs }).take(200)
}
