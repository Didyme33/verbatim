package com.didyme.verbatim.engine

import com.didyme.verbatim.L
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig
import com.k2fsa.sherpa.onnx.OfflineCohereTranscribeModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.Closeable
import java.io.File

const val SAMPLE_RATE = 16000

/**
 * Un moteur de reconnaissance chargé en mémoire, pour une langue donnée.
 * Les objets sherpa-onnx ne sont pas sûrs entre threads : un moteur ne s'utilise
 * que depuis un seul thread à la fois, et se libère explicitement ([close]).
 */
sealed interface SpeechEngine : Closeable {
    /** Transcrit un segment de parole (16 kHz mono, [-1, 1]). */
    fun transcribe(samples: FloatArray): String
}

class OfflineEngine(private val recognizer: OfflineRecognizer) : SpeechEngine {
    override fun transcribe(samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    override fun close() = recognizer.release()
}

/** Modèle en vrai streaming : le texte partiel s'obtient au fil de l'audio. */
class StreamingEngine(private val recognizer: OnlineRecognizer) : SpeechEngine {
    override fun transcribe(samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            stream.acceptWaveform(FloatArray(TAIL_PADDING), SAMPLE_RATE)
            stream.inputFinished()
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    fun createStream(): OnlineStream = recognizer.createStream()

    /** Consomme l'audio disponible ; renvoie le texte courant et s'il s'agit d'une fin d'énoncé. */
    fun step(stream: OnlineStream): Pair<String, Boolean> {
        while (recognizer.isReady(stream)) recognizer.decode(stream)
        val text = recognizer.getResult(stream).text.trim()
        val end = recognizer.isEndpoint(stream)
        if (end) recognizer.reset(stream)
        return text to end
    }

    /** Oublie l'énoncé en cours (le flux repart à vide). */
    fun reset(stream: OnlineStream) = recognizer.reset(stream)

    override fun close() = recognizer.release()

    companion object {
        /** 0,8 s de silence final pour vider le modèle (identique au banc de l'hôte). */
        const val TAIL_PADDING = (0.8 * SAMPLE_RATE).toInt()
    }
}

/**
 * Langue détectée, chinois compris : Parakeet v3 ne connaît pas le chinois, SenseVoice écoute donc
 * chaque phrase d'abord. Sa réponse n'est gardée que si c'est vraiment du chinois ([Chinese.heard]) ;
 * sinon, la phrase va à Parakeet.
 */
class WithChinese(private val main: SpeechEngine, private val chinese: SpeechEngine) : SpeechEngine {
    private var before = false

    override fun transcribe(samples: FloatArray): String {
        val zh = chinese.transcribe(samples)
        before = Chinese.heard(zh, samples.size.toDouble() / SAMPLE_RATE, before)
        return if (before) zh else main.transcribe(samples)
    }

    override fun close() { main.close(); chinese.close() }
}

object Engines {
    /** Le moteur de la langue détectée : Parakeet, avec SenseVoice pour le chinois s'il est installé. */
    fun detecting(parakeet: ModelSpec, installed: List<ModelSpec>, store: ModelStore, threads: Int): SpeechEngine {
        val main = create(parakeet, store, "auto", threads)
        val zh = installed.firstOrNull { it.id == ModelChoice.CHINESE } ?: return main
        return try { WithChinese(main, create(zh, store, "auto", threads)) } catch (e: Throwable) { main.close(); throw e }
    }

    /**
     * Construit le moteur. Les paramètres reprennent ceux de bench-src/host_bench.py
     * (API Python de sherpa-onnx), pour que les WER mesurés ici et sur l'hôte soient comparables.
     */
    fun create(model: ModelSpec, store: ModelStore, language: String, threads: Int): SpeechEngine {
        fun p(role: String) = store.path(model, role)
        if (model.streaming) {
            return StreamingEngine(
                OnlineRecognizer(
                    config = OnlineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                        modelConfig = OnlineModelConfig(
                            transducer = OnlineTransducerModelConfig(p("encoder"), p("decoder"), p("joiner")),
                            tokens = p("tokens"),
                            numThreads = threads,
                        ),
                        enableEndpoint = true,
                        endpointConfig = EndpointConfig(
                            rule1 = EndpointRule(false, 2.4f, 0.0f),
                            rule2 = EndpointRule(true, 0.8f, 0.0f),
                            rule3 = EndpointRule(false, 0.0f, 20.0f),
                        ),
                    ),
                ),
            )
        }
        var featureDim = 80
        val mc = OfflineModelConfig(numThreads = threads)
        when (model.engine) {
            "whisper" -> {
                mc.whisper = OfflineWhisperModelConfig(
                    encoder = p("encoder"), decoder = p("decoder"), language = language, tailPaddings = -1,
                )
                mc.tokens = p("tokens")
            }
            "transducer" -> {
                mc.transducer = OfflineTransducerModelConfig(p("encoder"), p("decoder"), p("joiner"))
                mc.tokens = p("tokens")
                mc.modelType = "nemo_transducer"
            }
            "canary" -> {
                mc.canary = OfflineCanaryModelConfig(p("encoder"), p("decoder"), srcLang = language, tgtLang = language)
                mc.tokens = p("tokens")
                featureDim = 128
            }
            "qwen3" -> {
                mc.qwen3Asr = OfflineQwen3AsrModelConfig(
                    convFrontend = p("convFrontend"), encoder = p("encoder"), decoder = p("decoder"),
                    tokenizer = File(p("tokenizer/vocab.json")).parent!!,
                )
                featureDim = 128
            }
            "cohere" -> {
                mc.cohereTranscribe = OfflineCohereTranscribeModelConfig(p("encoder"), p("decoder"), language = language)
                mc.tokens = p("tokens")
            }
            "sensevoice" -> {
                // Ponctuation et chiffres compris ; « auto » laisse le modèle reconnaître le chinois.
                mc.senseVoice = OfflineSenseVoiceModelConfig(p("model"), language = language, useInverseTextNormalization = true)
                mc.tokens = p("tokens")
            }
            "omnilingual" -> {
                mc.omnilingual = OfflineOmnilingualAsrCtcModelConfig(p("model"))
                mc.tokens = p("tokens")
            }
            else -> error(L("Moteur inconnu : ", "Unknown engine: ") + model.engine)
        }
        return OfflineEngine(
            OfflineRecognizer(
                config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = featureDim),
                    modelConfig = mc,
                ),
            ),
        )
    }
}
