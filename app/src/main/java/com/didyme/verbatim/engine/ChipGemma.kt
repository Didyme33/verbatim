package com.didyme.verbatim.engine

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import java.io.File
import java.util.concurrent.CountDownLatch

/**
 * Gemma 4 E2B préparé par Google pour le Tensor G6 (LiteRT-LM) : il traduit les phrases d'une conversation
 * sans occuper le processeur. Appelé depuis un seul fil ; seul [cancel] vient d'ailleurs.
 */
class ChipGemma(context: Context, store: ModelStore, spec: ModelSpec, private val guard: ChipGuard) : AutoCloseable {
    private val engine: Engine
    @Volatile private var current: Conversation? = null
    @Volatile private var cancelled = false
    /** Une phrase est déjà sortie depuis le chargement : le pilote tient. */
    private var proven = false

    init {
        val path = store.path(spec, "model")
        val cache = File(context.noBackupFilesDir, "litertlm-g6").apply { mkdirs() }
        val t0 = System.nanoTime()
        guard.starting()
        engine = try {
            Engine(EngineConfig(
                modelPath = path,
                backend = Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir),
                maxNumTokens = CONTEXT,
                cacheDir = cache.absolutePath,
            )).apply { initialize() }
        } finally { guard.loaded() }
        Log.i("Translation", "Gemma, Tensor G6 : prêt en ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    /** Traduit [text], [onText] recevant le texte à mesure ; null si la phrase est coupée, se répète ou n'est pas traduite. */
    fun translate(text: String, src: String, tgt: String, onText: (String) -> Unit): String? {
        cancelled = false
        if (proven) return write(text, src, tgt, onText)
        guard.starting()
        // Rendue, coupée ou refusée : tout sauf un arrêt brutal de Verbatim.
        return try { write(text, src, tgt, onText).also { proven = true } } finally { guard.passed() }
    }

    private fun write(text: String, src: String, tgt: String, onText: (String) -> Unit): String? {
        val max = maxTokens(text, src)
        // Le Tensor G6 choisit lui-même ses mots : il n'accepte pas de réglage de tirage.
        val config = ConversationConfig(systemInstruction = Contents.of(SYSTEM), samplerConfig = null, maxOutputToken = max)
        return engine.createConversation(config).use { conv ->
            current = conv
            val sb = StringBuilder()
            val done = CountDownLatch(1)
            var failure: Throwable? = null
            var pieces = 0
            conv.sendMessageAsync(prompt(text, src, tgt), object : MessageCallback {
                override fun onMessage(message: Message) {
                    sb.append(message.toString()); pieces++
                    try { onText(clean(sb.toString())) } catch (t: Throwable) { failure = t; conv.cancelProcess() }
                }
                override fun onDone() { done.countDown() }
                override fun onError(throwable: Throwable) { if (failure == null) failure = throwable; done.countDown() }
            })
            done.await()
            current = null
            if (cancelled) return@use null
            failure?.let { throw it }
            clean(sb.toString()).takeIf { pieces < max && translated(text, it) }
        }
    }

    fun cancel() { cancelled = true; current?.cancelProcess() }

    override fun close() = engine.close()

    companion object {
        const val ID = "gemma-4-e2b-g6"
        /** Ce modèle est préparé pour 4 096 jetons, sans autre choix. */
        private const val CONTEXT = 4096

        /** Assez pour toute traduction normale ; au-delà, c'est une phrase qui se répète sans fin. */
        fun maxTokens(text: String, src: String) = ((if (src == "zh") 4 else 1) * text.length + 80).coerceAtMost(CONTEXT / 2)

        /** Faux si rien n'est écrit, ou si une vraie phrase est rendue telle quelle. */
        fun translated(text: String, out: String): Boolean {
            fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            val w = words(text)
            return out.isNotBlank() && (w.size < 4 || words(out) != w)
        }

        /** La consigne de Glyphe, mesurée sur ses textes. */
        private val SYSTEM = """
            Tu es un traducteur. On te donne un texte, et la langue dans laquelle le traduire.
            Réponds uniquement par la traduction : pas de guillemets, pas de titre, pas de commentaire, pas d'explication.
            Traduis fidèlement mais naturellement, comme l'écrirait une personne dont c'est la langue maternelle.
            Garde les noms propres, les chiffres, les prix, les dates et les liens exacts. Garde les paragraphes.
        """.trimIndent()

        /**
         * La langue d'arrivée est redite après le texte : sans cela, Gemma rendait telles quelles des phrases
         * espagnoles et portugaises. Le chinois n'avait pas ce défaut.
         */
        fun prompt(text: String, src: String, tgt: String): String {
            val from = frenchName(src)
            val to = frenchName(tgt)
            val simplified = if (tgt == "zh") " simplifié" else ""
            if (src == "zh") return "Traduis ce texte en $to (il est sans doute en $from). \n\nTexte :\n$text"
            fun vowel(s: String) = s.first() in "aeiou"
            val pair = (if (vowel(from)) "de l’$from" else "du $from") + " vers " + (if (vowel(to)) "l’$to" else "le $to")
            return "Traduis ce texte $pair$simplified. \n\nTexte en $from :\n$text\n\nTraduction en $to$simplified :"
        }

        /** Sans jetons de contrôle, ni guillemets autour de toute la réponse. */
        fun clean(out: String): String {
            var s = out
                .replace(Regex("<\\|channel>.*?<channel\\|>", RegexOption.DOT_MATCHES_ALL), "")
                .replace(Regex("<\\|[a-z_]+\\|?>|<[a-z_]+\\|>|<(start|end)_of_turn>"), "")
                .trim()
            for ((a, b) in listOf("«" to "»", "\"" to "\"", "“" to "”")) {
                if (s.length > 2 && s.startsWith(a) && s.endsWith(b) && s.indexOf(b, 1) == s.length - b.length) s = s.substring(a.length, s.length - b.length).trim()
            }
            return s
        }
    }
}
