package com.didyme.verbatim.engine

import com.didyme.verbatim.L

/**
 * Choix des modèles d'après les mesures (26/09/2026).
 * Précision (WER, 20 phrases FLEURS, mesurée sur PC — identique sur le téléphone) :
 *                 FR     EN     DE     PL     CS
 *   cohere-2b     6,9    8,0    4,8   10,2     —    (2,9 Go, vitesse Pixel à mesurer)
 *   parakeet-v3   9,8   10,0    5,8    9,2   24,9
 *   canary-180m   9,8   19,8    7,3     —      —
 *   kroko-*      12,2   14,1    7,3     —      —    (streaming)
 *   qwen3-0.6b   14,3    6,4   11,4   50,5   64,4   (lent)
 * Vitesse Pixel 9 Pro XL (RTF, FR, 4 threads) : kroko 0,16 · parakeet 0,20 · canary 0,32 · whisper-small 0,90.
 * → live : Kroko (texte en continu) en FR/EN/DE/ES, Parakeet ailleurs ;
 * 06/10/2026 : ES, IT, PT, NL, UK, RU ajoutés (Parakeet v3 ; Kroko ES non mesuré).
 *   finale : Parakeet (aussi précis que Canary en FR, meilleur ailleurs, plus rapide) ;
 *   Cohere si installé et validé sur le téléphone.
 */
object ModelChoice {
    const val THREADS = 4

    /** Le modèle de la langue détectée : Parakeet v3 transcrit toutes nos langues sans qu'on la lui donne. */
    const val AUTO = "parakeet-v3"

    /**
     * Le chinois : Parakeet ne le connaît pas. Mesuré le 25/12/2026 (FLEURS, 100 phrases, caractères faux) :
     * SenseVoice 7,3 %, et 3,5 % sur les 71 phrases sans chiffres ni mots latins. Il ponctue et écrit les
     * chiffres ; Fun-ASR-Nano, aussi précis, ne le fait pas.
     */
    const val CHINESE = "sense-voice"

    fun live(lang: String, installed: List<ModelSpec>): ModelSpec? =
        pick(lang, installed, listOf("kroko-$lang", "parakeet-v3", CHINESE, "canary-180m"))

    fun final(lang: String, installed: List<ModelSpec>): ModelSpec? =
        pick(lang, installed, listOf("parakeet-v3", CHINESE, "cohere-2b", "canary-180m"))

    /** Temps de calcul / durée audio mesuré sur le Pixel 9 Pro XL (FR, 4 threads, téléphone froid). */
    // SenseVoice : pas encore mesuré sur le téléphone, valeur de Parakeet reprise.
    val RTF = mapOf("parakeet-v3" to 0.08, CHINESE to 0.08, "cohere-2b" to 0.37, "canary-180m" to 0.32, "kroko-fr" to 0.16, "kroko-en" to 0.16, "kroko-de" to 0.16, "kroko-es" to 0.16)

    /** Modèle live « idéal » d'une langue dans le catalogue, installé ou non (écran Langues). */
    fun liveCandidate(lang: String, catalog: List<ModelSpec>): ModelSpec? =
        catalog.firstOrNull { it.id == "kroko-$lang" } ?: finalCandidate(lang, catalog)

    fun finalCandidate(lang: String, catalog: List<ModelSpec>): ModelSpec? =
        catalog.firstOrNull { (it.id == "parakeet-v3" || it.id == CHINESE) && lang in it.languages }

    const val MAX_PRECISION = "cohere-2b"

    private val RANK = listOf("kroko-fr", "parakeet-v3", CHINESE, "cohere-2b", "kroko-en", "kroko-de", "kroko-es", "canary-180m", "qwen3-0.6b", "omnilingual-300m")

    /** Ordre d'affichage : modèles retenus d'abord, écartés (Whisper) à la fin. */
    fun rank(id: String) = RANK.indexOf(id).let { if (it < 0) RANK.size + (if (id.startsWith("whisper")) 1 else 0) else it }

    /** Rôle du modèle d'après les mesures, affiché dans la liste. */
    fun verdict(id: String): String? = when {
        id.startsWith("kroko") -> L("Recommandé : live (texte en continu)", "Recommended: live (continuous text)")
        id == "parakeet-v3" -> L("Recommandé : transcription finale, et live hors FR/EN/DE/ES (25 langues)", "Recommended: final transcription, and live outside FR/EN/DE/ES (25 languages)")
        id == CHINESE -> L("Recommandé : chinois (en direct et final)", "Recommended: Chinese (live and final)")
        id == "cohere-2b" -> L("À l'essai : le plus précis (FR 6,9 %), mais 2,9 Go — vitesse à mesurer", "On trial: the most accurate (FR 6.9%), but 2.9 GB — speed to be measured")
        id == "canary-180m" -> L("Remplacé par Parakeet (aussi précis en FR, meilleur ailleurs)", "Replaced by Parakeet (as accurate in FR, better elsewhere)")
        id == "qwen3-0.6b" -> L("Écarté : lent, et faible en PL/CS", "Dropped: slow, and weak in PL/CS")
        id == "omnilingual-300m" -> L("Écarté : 25 % d'erreurs en français", "Dropped: 25% errors in French")
        id.startsWith("whisper") -> L("Écarté : plus lent et moins précis", "Dropped: slower and less accurate")
        id.startsWith("gemma-4") || id.startsWith("qwen3.5") -> L("À l'essai : résumés (onglet Résumer), vitesse à mesurer", "On trial: summaries (Summarize tab), speed to be measured")
        else -> null
    }

    private fun pick(lang: String, installed: List<ModelSpec>, order: List<String>): ModelSpec? =
        order.firstNotNullOfOrNull { id -> installed.firstOrNull { it.id == id && lang in it.languages } }
            ?: installed.firstOrNull { lang in it.languages && !it.streaming }
}
