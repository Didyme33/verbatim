package com.didyme.verbatim.engine

import java.text.Normalizer

/**
 * Normalisation pour le calcul du WER. Doit rester identique à bench-src/textnorm.py :
 * les tests unitaires recalculent les WER de l'hôte à partir de ses transcriptions.
 * NFKC, minuscules, puis toute ponctuation, symbole, séparateur ou caractère de contrôle
 * devient une espace (apostrophes et traits d'union compris).
 */
object TextNorm {
    fun words(s: String): List<String> {
        val n = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        val sb = StringBuilder(n.length)
        var i = 0
        while (i < n.length) {
            val cp = n.codePointAt(i)
            if (isSeparator(Character.getType(cp))) sb.append(' ') else sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.split(' ').filter { it.isNotEmpty() }
    }

    private fun isSeparator(type: Int): Boolean = when (type.toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
        Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION,
        Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL,
        Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
        Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.SURROGATE, Character.UNASSIGNED -> true
        else -> false
    }

    /** Distance de Levenshtein entre deux suites. */
    fun <T> edits(ref: List<T>, hyp: List<T>): Int {
        var prev = IntArray(hyp.size + 1) { it }
        for (i in 1..ref.size) {
            val cur = IntArray(hyp.size + 1)
            cur[0] = i
            for (j in 1..hyp.size) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (ref[i - 1] == hyp[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[hyp.size]
    }

    fun codePoints(words: List<String>): List<Int> = words.joinToString(" ").codePoints().toArray().toList()
}

/** Cumul d'erreurs sur plusieurs phrases : WER = erreurs totales / mots de référence. */
class ErrorCount {
    var wordEdits = 0; private set
    var words = 0; private set
    var charEdits = 0; private set
    var chars = 0; private set

    fun add(reference: String, hypothesis: String) {
        val r = TextNorm.words(reference)
        val h = TextNorm.words(hypothesis)
        wordEdits += TextNorm.edits(r, h); words += r.size
        val rc = TextNorm.codePoints(r)
        charEdits += TextNorm.edits(rc, TextNorm.codePoints(h)); chars += rc.size
    }

    val wer get() = if (words == 0) 0.0 else wordEdits.toDouble() / words
    val cer get() = if (chars == 0) 0.0 else charEdits.toDouble() / chars
}
