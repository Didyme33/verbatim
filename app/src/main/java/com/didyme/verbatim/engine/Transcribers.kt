package com.didyme.verbatim.engine

import android.content.res.AssetManager
import java.io.Closeable

/** Texte horodaté produit par une passe de transcription (secondes depuis le début de l'audio). */
data class TimedText(val startSec: Double, val endSec: Double, val text: String, val lang: String? = null)

/**
 * Transcription au fil de l'audio. [accept] reçoit l'audio dans l'ordre et doit être appelé
 * depuis un seul thread (celui de l'inférence) ; les résultats sortent par les rappels.
 */
interface LiveTranscriber : Closeable {
    /** Texte définitif d'un énoncé. */
    var onFinal: (TimedText) -> Unit
    /** Texte provisoire de l'énoncé en cours (vide : rien en cours). */
    var onPartial: (String) -> Unit

    fun accept(samples: FloatArray)
    /** Fin de l'audio : termine l'énoncé en cours. */
    fun finish()

    companion object {
        /** [maxSpeechSec] : sans texte en continu, une phrase plus longue est coupée là. */
        fun create(assets: AssetManager, engine: SpeechEngine, maxSpeechSec: Float = 12f): LiveTranscriber = when (engine) {
            is StreamingEngine -> StreamingLive(engine)
            is OfflineEngine, is WithChinese -> SegmentedLive(assets, engine, maxSpeechSec)
        }
    }
}

/**
 * Modèle hors ligne + Silero VAD : chaque segment de parole est transcrit une fois terminé
 * (pause de 0,5 s, ou [maxSpeechSec] atteint). Sert aussi à la passe finale (segments plus longs).
 */
class SegmentedLive(assets: AssetManager, private val engine: SpeechEngine, maxSpeechSec: Float) : LiveTranscriber {
    override var onFinal: (TimedText) -> Unit = {}
    override var onPartial: (String) -> Unit = {}
    private val segmenter = Segmenter(assets, maxSpeechSec)
    private var wasSpeaking = false

    override fun accept(samples: FloatArray) {
        emit(segmenter.accept(samples))
        val speaking = segmenter.speaking
        if (speaking != wasSpeaking) { onPartial(if (speaking) "…" else ""); wasSpeaking = speaking }
    }

    override fun finish() = emit(segmenter.flush())

    private fun emit(segments: List<Segment>) {
        for (s in segments) {
            val text = engine.transcribe(s.samples)
            if (text.isNotBlank()) onFinal(TimedText(s.startSec, s.endSec, text))
        }
    }

    override fun close() = segmenter.close()
}

/** Modèle en vrai streaming (Kroko) : texte partiel en continu, énoncé clos à chaque pause. */
class StreamingLive(private val engine: StreamingEngine) : LiveTranscriber {
    override var onFinal: (TimedText) -> Unit = {}
    override var onPartial: (String) -> Unit = {}
    private val stream = engine.createStream()
    private var fed = 0L
    private var utteranceStart = 0L
    private var lastPartial = ""

    override fun accept(samples: FloatArray) {
        stream.acceptWaveform(samples, SAMPLE_RATE)
        fed += samples.size
        val (text, end) = engine.step(stream)
        if (end) close(text) else if (text != lastPartial) { lastPartial = text; onPartial(text) }
        if (text.isEmpty() && !end) utteranceStart = fed // pas encore de parole : l'énoncé commence plus tard
    }

    override fun finish() {
        stream.acceptWaveform(FloatArray(StreamingEngine.TAIL_PADDING), SAMPLE_RATE)
        stream.inputFinished()
        close(engine.step(stream).first)
    }

    private fun close(text: String) {
        if (text.isNotBlank()) onFinal(TimedText(utteranceStart.toDouble() / SAMPLE_RATE, fed.toDouble() / SAMPLE_RATE, text))
        utteranceStart = fed
        lastPartial = ""
        onPartial("")
    }

    override fun close() = stream.release()
}

/**
 * Langue détectée, et suivie si elle change en cours de route. Le texte définitif vient de
 * Parakeet v3, qui transcrit toutes nos langues sans qu'on lui dise laquelle : chaque segment de
 * parole (Silero VAD) est transcrit puis étiqueté par [LanguageTracker]. Pour garder le texte en
 * continu, Kroko (un modèle par langue) affiche le partiel dans la langue en cours, et se
 * recharge quand la langue change ; sans Kroko pour cette langue, le partiel est « … ».
 * Avec [WithChinese], le moteur transcrit aussi le chinois.
 */
class AutoLive(
    assets: AssetManager,
    private val engine: SpeechEngine,
    initial: String?,
    maxSpeechSec: Float = 12f,
    /** Le Kroko d'une langue, ou null s'il n'est pas installé (appelé sur le fil d'inférence). */
    private val streaming: (String) -> StreamingEngine?,
) : LiveTranscriber {
    override var onFinal: (TimedText) -> Unit = {}
    override var onPartial: (String) -> Unit = {}
    /** Une phrase déjà sortie change de langue (le changement s'est confirmé à la suivante). */
    var onRelabel: (index: Int, lang: String) -> Unit = { _, _ -> }
    /** La langue en cours change (premier indice, ou changement confirmé). */
    var onLanguage: (String) -> Unit = {}

    private val segmenter = Segmenter(assets, maxSpeechSec)
    private val tracker = LanguageTracker(SpokenLanguage.get(assets), initial)
    private var count = 0
    private var krokoLang: String? = null
    private var kroko: StreamingEngine? = null
    private var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null
    /** Partiel : énoncés que Kroko a déjà clos dans le segment en cours, puis l'énoncé courant. */
    private var said = ""
    private var lastPartial = ""
    private var wasSpeaking = false

    init { initial?.let(::useKroko) }

    /** Langue en cours (null : pas encore d'indice). */
    val language get() = tracker.current

    /** Le modèle du partiel, pour l'affichage (« kroko-fr »), ou null. */
    val partialModel get() = krokoLang?.let { "kroko-$it" }

    override fun accept(samples: FloatArray) {
        val k = kroko
        val st = stream
        if (k != null && st != null) {
            st.acceptWaveform(samples, SAMPLE_RATE)
            val (text, end) = k.step(st)
            val p = listOf(said, text).filter { it.isNotBlank() }.joinToString(" ")
            if (end && text.isNotBlank()) said = p
            showPartial(p)
        }
        val segments = segmenter.accept(samples)
        if (k == null) {
            val speaking = segmenter.speaking
            if (speaking != wasSpeaking) { showPartial(if (speaking) "…" else ""); wasSpeaking = speaking }
        }
        emit(segments)
    }

    override fun finish() = emit(segmenter.flush())

    private fun showPartial(p: String) { if (p != lastPartial) { lastPartial = p; onPartial(p) } }

    private fun emit(segments: List<Segment>) {
        if (segments.isEmpty()) return
        for (s in segments) {
            val text = engine.transcribe(s.samples)
            if (text.isBlank()) continue
            val before = tracker.current
            val label = tracker.next(text)
            val lang = label.lang
            onFinal(TimedText(s.startSec, s.endSec, text, lang))
            label.relabel?.let { i -> if (lang != null) onRelabel(i, lang) }
            count++
            if (lang != null && lang != before) { useKroko(lang); onLanguage(lang) }
        }
        // Le segment est clos : le partiel repart de zéro, en phase avec le prochain segment.
        said = ""
        stream?.let { kroko?.reset(it) }
        showPartial("")
    }

    /** Index de la prochaine phrase (celui que recevra le prochain [onFinal]). */
    val lines get() = count

    private fun useKroko(lang: String) {
        if (lang == krokoLang) return
        closeKroko()
        kroko = runCatching { streaming(lang) }.getOrNull()
        krokoLang = if (kroko != null) lang else null
        stream = kroko?.createStream()
        said = ""
    }

    private fun closeKroko() {
        stream?.release(); stream = null
        kroko?.close(); kroko = null
        krokoLang = null
    }

    override fun close() {
        closeKroko()
        segmenter.close()
    }
}
