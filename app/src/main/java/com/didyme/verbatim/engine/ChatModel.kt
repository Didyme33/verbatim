package com.didyme.verbatim.engine

import java.io.Closeable

/** Un modèle de dialogue capable de résumer : llama.cpp ([Llm]) ou LiteRT-LM ([LiteLlm]). Appels bloquants. */
interface ChatModel : Closeable {
    /** Taille du contexte, en jetons. */
    val context: Int

    /** Un tour (consigne système + message) ; [listener] reçoit la progression et le texte au fil de l'eau. */
    fun chat(system: String, user: String, maxTokens: Int, listener: Llm.Listener? = null): String

    /** Jetons qu'occupe [text] (estimation si le moteur n'expose pas sa tokenisation). */
    fun countTokens(text: String): Int

    /** Mesures du dernier [chat]. */
    fun stats(): Llm.Stats

    /** Interrompt le [chat] en cours ; sûr depuis un autre thread. */
    fun cancel()
}
