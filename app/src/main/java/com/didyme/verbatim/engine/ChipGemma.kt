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
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.util.concurrent.CountDownLatch

/**
 * Gemma 4 E2B (LiteRT-LM), qui traduit phrase par phrase, et résume ([chat]). Préparé par Google pour le Tensor G6 ([ID]), il n'occupe pas
 * le processeur ; le Gemma ordinaire ([PLAIN], [plain]) le remplace quand il n'est pas là ou qu'il est refusé, sur le
 * processeur. Appelé depuis un seul fil ; seul [cancel] vient d'ailleurs.
 */
class ChipGemma(context: Context, store: ModelStore, spec: ModelSpec, private val guard: ChipGuard) : AutoCloseable {
    val plain = spec.id != ID
    private val engine: Engine
    @Volatile private var current: Conversation? = null
    @Volatile private var cancelled = false
    /** Une phrase est déjà sortie depuis le chargement : le pilote tient. */
    private var proven = plain

    init {
        val path = store.path(spec, "model")
        val cache = File(context.noBackupFilesDir, if (plain) "litertlm-cache" else "litertlm-g6").apply { mkdirs() }
        val t0 = System.nanoTime()
        if (!plain) guard.starting()
        engine = try {
            Engine(EngineConfig(
                modelPath = path,
                backend = if (plain) Backend.CPU(threadCount = ModelChoice.THREADS) else Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir),
                maxNumTokens = if (plain) CONTEXT / 2 else CONTEXT,
                cacheDir = cache.absolutePath,
            )).apply { initialize() }
        } finally { if (!plain) guard.loaded() }
        Log.i("Translation", "Gemma, ${if (plain) "processeur" else "Tensor G6"} : prêt en ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    /** Traduit [text], [onText] recevant le texte à mesure ; null si la phrase est coupée, se répète ou n'est pas traduite. */
    fun translate(text: String, src: String, tgt: String, onText: (String) -> Unit): String? {
        val max = maxTokens(text, src)
        val (out, pieces) = say(SYSTEM, prompt(text, src, tgt), max) { _, all -> onText(clean(all.toString())) } ?: return null
        return clean(out).takeIf { pieces < max && translated(text, it) }
    }

    /** Un tour libre (une partie d'un résumé) ; null s'il est interrompu. [Looping] si Gemma se répète sans fin. */
    fun chat(system: String, user: String, maxTokens: Int, onPiece: (String) -> Unit): String? {
        var n = 0
        val (out, _) = say(system.trim(), user.trim(), maxTokens) { piece, all ->
            onPiece(piece)
            if (++n % 32 == 0 && looping(all)) throw Looping()
        } ?: return null
        if (looping(out)) throw Looping()
        return Llm.clean(out)
    }

    class Looping : Exception("Gemma se répète")

    /** Un tour : la réponse brute et le nombre de morceaux reçus ; null s'il est interrompu. */
    private fun say(system: String, user: String, max: Int, onPiece: (String, CharSequence) -> Unit): Pair<String, Int>? {
        cancelled = false
        if (proven) return write(system, user, max, onPiece)
        guard.starting()
        // Rendue, coupée ou refusée : tout sauf un arrêt brutal de Verbatim.
        return try { write(system, user, max, onPiece).also { proven = true } } finally { guard.passed() }
    }

    private fun write(system: String, user: String, max: Int, onPiece: (String, CharSequence) -> Unit): Pair<String, Int>? {
        // Le Tensor G6 choisit lui-même ses mots : il n'accepte pas de réglage de tirage.
        val config = ConversationConfig(systemInstruction = Contents.of(system), samplerConfig = if (plain) SamplerConfig(topK = 40, topP = 0.9, temperature = 0.3, seed = 1234) else null, maxOutputToken = max)
        return engine.createConversation(config).use { conv ->
            current = conv
            val sb = StringBuilder()
            val done = CountDownLatch(1)
            var failure: Throwable? = null
            var pieces = 0
            conv.sendMessageAsync(user, object : MessageCallback {
                override fun onMessage(message: Message) {
                    val piece = message.toString()
                    sb.append(piece); pieces++
                    try { onPiece(piece, sb) } catch (t: Throwable) { failure = t; conv.cancelProcess() }
                }
                override fun onDone() { done.countDown() }
                override fun onError(throwable: Throwable) { if (failure == null) failure = throwable; done.countDown() }
            })
            done.await()
            current = null
            if (cancelled) return@use null
            failure?.let { throw it }
            sb.toString() to pieces
        }
    }

    fun cancel() { cancelled = true; current?.cancelProcess() }

    override fun close() = engine.close()

    companion object {
        const val ID = "gemma-4-e2b-g6"
        /** Le même, pour tous les téléphones : aussi celui des résumés. */
        const val PLAIN = "gemma-4-e2b-litert"
        /** Au-delà, la phrase et sa traduction ne tiennent pas dans le Gemma ordinaire : Bergamot la garde. */
        private const val MAX_CHARS = 2400
        fun fits(text: String, src: String) = (if (src == "zh") 4 else 1) * text.length <= MAX_CHARS
        /** Ce modèle est préparé pour 4 096 jetons, sans autre choix. */
        const val CONTEXT = 4096

        /** La même ligne trois fois, ou la même fin répétée : le Tensor G6 n'a pas de tirage au sort pour en sortir. */
        fun looping(text: CharSequence): Boolean =
            text.lines().map { it.trim() }.filter { it.length > 12 }.groupingBy { it }.eachCount().any { it.value >= 3 } ||
                Regex("(.{3,60}?)\\1{5,}$", RegexOption.DOT_MATCHES_ALL).containsMatchIn(text.takeLast(400))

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
