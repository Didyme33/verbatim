package com.didyme.verbatim.engine

/**
 * Qui traduit une conversation, dans l'ordre où l'écran les propose. [code] est gardé dans les réglages et
 * avec chaque phrase de la bibliothèque : ne pas le changer.
 */
enum class Translator(val code: String, /** Sur le sélecteur de la conversation. */ val short: String, /** Sous une phrase. */ val label: String) {
    CHIP("gemma-g6", "Tensor G6", "Gemma · Tensor G6"),
    GEMMA("gemma", "TranslateGemma", "TranslateGemma"),
    BERGAMOT("bergamot", "Bergamot", "Bergamot");

    companion object {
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
