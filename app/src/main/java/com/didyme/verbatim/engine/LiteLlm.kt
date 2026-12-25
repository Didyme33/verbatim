package com.didyme.verbatim.engine

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.util.concurrent.CountDownLatch

/**
 * Gemma 4 E2B au format .litertlm via LiteRT-LM (Google AI Edge, comme AI Edge Gallery), sur CPU (XNNPack)
 * ou GPU (OpenCL). Le gabarit de dialogue est celui embarqué dans le modèle. Attention : sur le GPU Mali-G715
 * du Tensor G4, LiteRT-LM issue #2202 signale des chiffres et une ponctuation altérés au-delà d'environ
 * 3 000 jetons de contexte : à vérifier sur nos résumés.
 *
 * Chargement long (plusieurs secondes, compilation des noyaux GPU mise en cache dans [cacheDir] : hors du
 * cache Android, que le système vide quand le stockage est plein).
 */
class LiteLlm(
    store: ModelStore,
    spec: ModelSpec,
    val gpu: Boolean,
    override val context: Int,
    cacheDir: File,
    threads: Int = ModelChoice.THREADS,
) : ChatModel {

    private val cache = cacheDir.also { check(it.isDirectory || it.mkdirs()) { "Dossier de cache impossible : $it" } }

    private val engine = Engine(
        EngineConfig(
            modelPath = store.path(spec, "model"),
            backend = if (gpu) Backend.GPU() else Backend.CPU(threadCount = threads),
            maxNumTokens = context,
            cacheDir = cache.absolutePath,
        ),
    ).apply { initialize() }

    @Volatile private var current: Conversation? = null
    private var last = Llm.Stats(0, 0.0, 0, 0.0)

    @OptIn(ExperimentalApi::class) // getBenchmarkInfo
    override fun chat(system: String, user: String, maxTokens: Int, listener: Llm.Listener?): String {
        val config = ConversationConfig(
            systemInstruction = Contents.of(system.trim()),
            samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.6, seed = 1234),
            maxOutputToken = maxTokens,
        )
        return engine.createConversation(config).use { conv ->
            current = conv
            val out = StringBuilder()
            val done = CountDownLatch(1)
            var failure: Throwable? = null
            val estimate = countTokens(system) + countTokens(user)
            val t0 = System.nanoTime()
            var first = 0L
            var pieces = 0
            // Pas de progression pendant la lecture du texte : seulement son ampleur estimée.
            listener?.onPrompt(0, estimate)
            conv.sendMessageAsync(user.trim(), object : MessageCallback {
                override fun onMessage(message: Message) {
                    if (first == 0L) first = System.nanoTime()
                    val piece = message.toString()
                    out.append(piece); pieces++
                    // Une exception de l'écouteur (annulation) ne doit pas remonter dans le thread natif.
                    try { listener?.onPiece(piece.toByteArray()) } catch (e: Throwable) { failure = e; conv.cancelProcess() }
                }
                override fun onDone() { done.countDown() }
                override fun onError(throwable: Throwable) { if (failure == null) failure = throwable; done.countDown() }
            })
            done.await()
            current = null
            val end = System.nanoTime()
            if (first == 0L) first = end
            last = runCatching {
                val b = conv.getBenchmarkInfo()
                check(b.lastPrefillTokenCount > 0)
                Llm.Stats(b.lastPrefillTokenCount, b.lastPrefillTokenCount / b.lastPrefillTokensPerSecond * 1e3,
                    b.lastDecodeTokenCount, b.lastDecodeTokenCount / b.lastDecodeTokensPerSecond * 1e3)
            }.getOrElse {
                // Mesures du moteur indisponibles : temps jusqu'au premier morceau, puis morceaux reçus.
                Llm.Stats(estimate, (first - t0) / 1e6, pieces, (end - first) / 1e6)
            }
            failure?.let { throw it }
            Llm.clean(out.toString())
        }
    }

    override fun countTokens(text: String): Int = estimate(text)

    override fun stats(): Llm.Stats = last

    override fun cancel() { current?.cancelProcess() }

    override fun close() = engine.close()

    companion object {
        /**
         * LiteRT-LM n'expose pas son tokeniseur : 2,7 caractères par jeton, un seul en chinois ou en japonais. Pessimiste
         * exprès : mesuré, de 3,0 (tchèque, ukrainien) à 4,7 (anglais), et 1,5 en chinois.
         */
        fun estimate(text: String): Int {
            val wide = text.count { it.code >= 0x2E80 }
            return wide + (text.length - wide) * 3 / 8 + 1
        }
    }
}
