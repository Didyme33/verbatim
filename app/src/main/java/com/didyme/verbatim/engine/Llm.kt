package com.didyme.verbatim.engine

/**
 * Modèle de langue via llama.cpp (libllama-jni.so, native/llama) :
 * - TranslateGemma 4B (Q4_K_M, 2,5 Go) : traduction « précision maximale », glouton ([translate]), après coup
 *   ou, au choix, en conversation ;
 * - Gemma 4 / Qwen3.5 : résumés ([chat], voir [Summarizer]), avec un échantillonnage léger ([temperature] > 0).
 *
 * TranslateGemma garde en mémoire la consigne de ses [SLOTS] derniers sens de traduction : la relire prenait
 * plus de temps que de traduire une phrase courte.
 *
 * Appels bloquants, hors du thread UI ; [cancel] peut venir d'un autre thread. [onLoad] suit le chargement
 * (pour cent) et l'interrompt en renvoyant faux : le constructeur échoue alors.
 */
class Llm(
    store: ModelStore,
    private val spec: ModelSpec,
    context: Int = CONTEXT,
    threads: Int = ModelChoice.THREADS,
    temperature: Float = 0f,
    onLoad: ((Int) -> Boolean)? = null,
) : ChatModel {

    /** Progression du préremplissage (jetons lus / total) et texte au fil de l'eau (octets UTF-8 d'un jeton). */
    interface Listener {
        fun onLoad(percent: Int): Boolean = true
        fun onPrompt(done: Int, total: Int) {}
        fun onPiece(bytes: ByteArray) {}
    }

    /** Mesures du dernier appel : jetons lus et écrits, durées en millisecondes. */
    data class Stats(val promptTokens: Int, val promptMs: Double, val outTokens: Int, val outMs: Double)

    init { loadNative }

    /** Sens de traduction gardés en mémoire, le plus ancien d'abord ; les autres modèles n'en gardent pas. */
    private val slots = LinkedHashMap<String, Int>()
    private val kept = if (spec.id == ID) SLOTS else 1

    private var handle = nativeLoad(
        store.path(spec, "model"), context, threads, temperature, kept,
        onLoad?.let { f -> object : Listener { override fun onLoad(percent: Int) = f(percent) } },
    )

    /** Le dernier appel a été coupé par [cancel] : son texte est incomplet. */
    @Volatile var cancelled = false
        private set

    override val context: Int get() = nativeContext(live())

    private fun live(): Long = handle.also { check(it != 0L) { "Modèle libéré" } }

    /** Traduit une phrase (ou un court paragraphe) de [src] vers [tgt]. */
    fun translate(text: String, src: String, tgt: String, maxTokens: Int = MAX_TOKENS, listener: Listener? = null): String =
        complete(prompt(text.trim(), src, tgt), maxTokens, listener, slot("$src>$tgt"))

    /** Lit d'avance la consigne de [src] vers [tgt] : la première phrase n'attend pas plus que les suivantes. */
    fun prepare(src: String, tgt: String) { complete(prompt("", src, tgt), 0, null, slot("$src>$tgt")) }

    /** Emplacement du sens [way] ; un nouveau sens prend la place du plus anciennement servi. */
    private fun slot(way: String): Int {
        val i = slots.remove(way) ?: if (slots.size < kept) slots.size else slots.remove(slots.keys.first())!!
        slots[way] = i
        return i
    }

    /** Un tour de dialogue (consigne système + message), au gabarit du modèle ; réflexion désactivée. */
    override fun chat(system: String, user: String, maxTokens: Int, listener: Listener?): String =
        complete(chatPrompt(spec.id, system, user), maxTokens, listener, -1)

    /** Jetons qu'occupe [text] : sert à découper les longues transcriptions. */
    override fun countTokens(text: String): Int = nativeCountTokens(live(), text)

    override fun stats(): Stats = nativeStats(live()).let { Stats(it[0].toInt(), it[1], it[2].toInt(), it[3]) }

    private fun complete(prompt: String, maxTokens: Int, listener: Listener?, slot: Int): String {
        cancelled = false
        return clean(String(nativeComplete(live(), prompt, maxTokens, listener, slot), Charsets.UTF_8))
    }

    override fun cancel() { cancelled = true; if (handle != 0L) nativeCancel(handle) }

    override fun close() { if (handle != 0L) { nativeFree(handle); handle = 0L } }

    companion object {
        const val ID = "translategemma-4b"
        private const val CONTEXT = 2048
        const val MAX_TOKENS = 512
        /** Les deux sens d'une conversation, et celui d'une retraduction menée en même temps. */
        private const val SLOTS = 3

        /** Noms anglais attendus par le gabarit de TranslateGemma (chat_template du GGUF). */
        val NAMES = mapOf(
            "fr" to "French", "en" to "English", "es" to "Spanish", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
            "nl" to "Dutch", "pl" to "Polish", "cs" to "Czech", "sk" to "Slovak", "uk" to "Ukrainian", "ru" to "Russian", "zh" to "Chinese",
        )

        /** Gabarit officiel, rendu à la main : llama.cpp ne sait pas exécuter le chat_template de TranslateGemma. */
        fun prompt(text: String, src: String, tgt: String): String {
            val s = NAMES.getValue(src); val t = NAMES.getValue(tgt)
            return "<start_of_turn>user\nYou are a professional $s ($src) to $t ($tgt) translator. Your goal is to " +
                "accurately convey the meaning and nuances of the original $s text while adhering to $t grammar, " +
                "vocabulary, and cultural sensitivities.\nProduce only the $t translation, without any additional " +
                "explanations or commentary. Please translate the following $s text into $t:\n\n\n$text" +
                "<end_of_turn>\n<start_of_turn>model\n"
        }

        /**
         * Gabarits officiels (chat_template.jinja de google/gemma-4-E4B-it et Qwen/Qwen3.5-4B), rendus à la main
         * pour un message système + un message utilisateur, réflexion désactivée. Le <bos> de Gemma est
         * ajouté par la tokenisation.
         */
        fun chatPrompt(modelId: String, system: String, user: String): String = when {
            modelId.startsWith("gemma-4") ->
                "<|turn>system\n${system.trim()}<turn|>\n<|turn>user\n${user.trim()}<turn|>\n<|turn>model\n"
            modelId.startsWith("qwen3.5") ->
                "<|im_start|>system\n${system.trim()}<|im_end|>\n<|im_start|>user\n${user.trim()}<|im_end|>\n" +
                    "<|im_start|>assistant\n<think>\n\n</think>\n\n"
            else -> error("Pas de gabarit de dialogue pour $modelId")
        }

        /** Retire ce que la sortie peut contenir de réflexion (canaux Gemma 4, balises Qwen) ou de jetons spéciaux. */
        fun clean(out: String): String = out
            .replace(Regex("<\\|channel>.*?<channel\\|>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<\\|[a-z_]+\\|?>|<[a-z_]+\\|>|<(start|end)_of_turn>"), "")
            .trim()

        /** Bibliothèque chargée à la première instance : les gabarits restent utilisables dans les tests JVM. */
        private val loadNative by lazy { System.loadLibrary("llama-jni") }

        @JvmStatic private external fun nativeLoad(path: String, nCtx: Int, nThreads: Int, temperature: Float, slots: Int, listener: Listener?): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeCancel(handle: Long)
        @JvmStatic private external fun nativeContext(handle: Long): Int
        @JvmStatic private external fun nativeCountTokens(handle: Long, text: String): Int
        @JvmStatic private external fun nativeStats(handle: Long): DoubleArray
        @JvmStatic private external fun nativeComplete(handle: Long, prompt: String, maxTokens: Int, listener: Listener?, slot: Int): ByteArray
    }
}
