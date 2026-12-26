package com.didyme.verbatim.engine

/**
 * Qui traduit une conversation, dans l'ordre où l'écran les propose. [code] est gardé dans les réglages et
 * avec chaque phrase de la bibliothèque : ne pas le changer.
 */
enum class Translator(val code: String, /** Sur le sélecteur de la conversation. */ val short: String, /** Sous une phrase. */ val label: String) {
    CHIP("gemma-g6", "Tensor G6", "Gemma · Tensor G6"),
    GEMMA("gemma", "TranslateGemma", "TranslateGemma"),
    BERGAMOT("bergamot", "Bergamot", "Bergamot");

    /** Son nom sur le sélecteur : sans le Gemma du Tensor G6 ([chip]), l'ordinaire tient sa place. */
    fun title(chip: Boolean) = if (this == CHIP && !chip) "Gemma" else short

    companion object {
        /** Le Gemma ordinaire, à la place de celui du Tensor G6 quand il manque ou échoue : gardé avec les phrases. */
        const val PLAIN = "gemma-e2b"
        /** Bergamot a traduit, et Gemma n'a pas fait mieux : on ne le lui redemande pas. */
        const val SETTLED = "bergamot-garde"

        /** Reste-t-il à Gemma à reprendre une phrase traduite par [code] (null : pas traduite) ? */
        fun unsettled(code: String?) = code == null || code == BERGAMOT.code

        /**
         * Gemma vaut Bergamot dans ce sens. Pas en tchèque, en slovaque ni vers l'ukrainien : mesuré le 25/12/2026 sur
         * PC (12 phrases FLEURS par sens, chrF), il y perd 6 à 22 points et fait des contresens.
         */
        fun gemmaSuits(src: String, tgt: String) = src !in WEAK && tgt !in WEAK && tgt != "uk"
        private val WEAK = setOf("cs", "sk")

        /** Qui traduit au début d'une conversation entre [a] et [b], quand les Réglages disent [chosen]. */
        fun starting(chosen: Translator, a: String, b: String) = if (chosen == CHIP && !(gemmaSuits(a, b) && gemmaSuits(b, a))) BERGAMOT else chosen

        /** Qui a traduit une phrase, ou un enregistrement entier ([codes]) : le plus précis l'emporte. */
        fun name(code: String?) = if (code == PLAIN) "Gemma" else of(code).label
        fun nameOf(codes: Collection<String>) = when {
            GEMMA.code in codes -> GEMMA.short
            CHIP.code in codes -> CHIP.short
            PLAIN in codes -> "Gemma"
            else -> BERGAMOT.short
        }

        fun of(code: String?) = entries.firstOrNull { it.code == code } ?: BERGAMOT

        /**
         * Qui traduit la prochaine phrase : celui qu'on a choisi s'il est prêt. Pendant qu'il se charge, l'autre
         * Gemma s'il est déjà là ; sinon Bergamot, toujours prêt.
         */
        fun serving(chosen: Translator, ready: Set<Translator>, loading: Boolean): Translator = when {
            chosen == BERGAMOT || chosen in ready -> chosen
            loading -> listOf(CHIP, GEMMA).firstOrNull { it in ready } ?: BERGAMOT
            else -> BERGAMOT
        }
    }
}
