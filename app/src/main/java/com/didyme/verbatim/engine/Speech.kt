package com.didyme.verbatim.engine

import com.didyme.verbatim.L
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.Closeable
import java.io.File

/**
 * Synthèse vocale hors ligne : voix Piper (VITS) via sherpa-onnx — plusieurs par langue
 * (`piper-<lang>` = voix par défaut, `piper-<lang>-<nom>` = les autres) — plus les données de
 * prononciation espeak-ng communes (`espeak-ng-data`). Les voix chinoises s'en passent : elles ont
 * leur propre lexique, et des règles pour lire dates et nombres.
 * Une seule voix chargée à la fois (65 à 80 Mo). Appels bloquants, hors du thread UI.
 */
class Speech(private val store: ModelStore, private val models: List<ModelSpec>) : Closeable {

    private var tts: OfflineTts? = null
    private var ttsVoice: String? = null

    private fun espeak() = models.firstOrNull { it.id == ESPEAK && store.isInstalled(it) }

    /** Toutes les voix du catalogue pour [lang], la voix par défaut en tête. */
    fun voices(lang: String) = voicesOf(models, lang)

    /** La voix à utiliser : [preferred] si installée, sinon la voix par défaut, sinon une voix installée. */
    fun voice(lang: String, preferred: String? = null): ModelSpec? {
        val installed = voices(lang).filter(store::isInstalled)
        return installed.firstOrNull { it.id == preferred } ?: installed.firstOrNull()
    }

    fun canSpeak(lang: String, preferred: String? = null) = voice(lang, preferred)?.let { !needsEspeak(it) || espeak() != null } == true

    /** Les modèles à installer pour parler [lang] (vide s'il ne manque rien) : la voix par défaut si aucune n'est installée. */
    fun missing(lang: String, preferred: String? = null): List<ModelSpec> =
        needed(models, voice(lang, preferred) ?: voices(lang).firstOrNull()).filterNot(store::isInstalled)

    private fun load(v: ModelSpec): OfflineTts {
        if (ttsVoice == v.id) tts?.let { return it }
        unload()
        val vits = OfflineTtsVitsModelConfig().apply {
            model = store.path(v, "model")
            tokens = store.path(v, "tokens")
            if (needsEspeak(v)) dataDir = File(store.dir(espeak() ?: error(L("espeak-ng-data non installé", "espeak-ng-data not installed"))), "espeak-ng-data").absolutePath
            else lexicon = store.path(v, "lexicon")
        }
        val config = OfflineTtsConfig().apply {
            model = OfflineTtsModelConfig().apply { this.vits = vits; numThreads = ModelChoice.THREADS }
            ruleFsts = RULES.filter { r -> v.files.any { it.role == r } }.joinToString(",") { store.path(v, it) }
        }
        return OfflineTts(null, config).also { tts = it; ttsVoice = v.id }
    }

    /** Synthétise [text] avec la voix choisie pour [lang] ; renvoie les échantillons et leur fréquence. */
    fun synthesize(text: String, lang: String, preferred: String? = null, speed: Float = 1f): Pair<FloatArray, Int> =
        synthesize(text, voice(lang, preferred) ?: error(L("Aucune voix installée pour $lang", "No voice installed for $lang")), speed)

    /** Synthétise [text] avec une voix précise. */
    fun synthesize(text: String, voice: ModelSpec, speed: Float = 1f): Pair<FloatArray, Int> {
        check(!needsEspeak(voice) || espeak() != null) { L("Données de prononciation (espeak-ng) non installées", "Pronunciation data (espeak-ng) not installed") }
        val t = load(voice)
        val audio = t.generate(text, 0, speed)
        return audio.samples to audio.sampleRate
    }

    fun unload() { tts?.release(); tts = null; ttsVoice = null }

    override fun close() = unload()

    companion object {
        const val ESPEAK = "espeak-ng-data"

        /** Lecture des numéros de téléphone, dates et nombres, dans cet ordre (voix à lexique). */
        private val RULES = listOf("fst-phone", "fst-date", "fst-number")

        /** Une voix sans lexique passe par espeak-ng pour savoir comment prononcer. */
        fun needsEspeak(voice: ModelSpec) = voice.files.none { it.role == "lexicon" }

        /** Tout ce qu'il faut pour que [voice] parle. */
        fun needed(models: List<ModelSpec>, voice: ModelSpec?): List<ModelSpec> =
            if (voice == null) emptyList() else listOfNotNull(models.firstOrNull { it.id == ESPEAK && needsEspeak(voice) }, voice)

        /** Voix du catalogue pour [lang], la voix par défaut (`piper-<lang>`) en tête. */
        fun voicesOf(models: List<ModelSpec>, lang: String): List<ModelSpec> =
            models.filter { it.kind == "tts" && lang in it.languages }.sortedBy { if (it.id == "piper-$lang") "" else it.name }

        /** Joue [samples] ; s'arrête au plus tard 0,1 s après que [stop] devient vrai. */
        fun play(samples: FloatArray, rate: Int, stop: () -> Boolean = { false }) {
            if (samples.isEmpty()) return
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT) * 2)
                .build()
            try {
                track.play()
                val chunk = rate / 10
                var i = 0
                while (i < samples.size && !stop()) {
                    val n = minOf(chunk, samples.size - i)
                    track.write(samples, i, n, AudioTrack.WRITE_BLOCKING)
                    i += n
                }
                // Attendre que le tampon soit joué avant de libérer la piste.
                while (!stop() && track.playbackHeadPosition < i && track.playState == AudioTrack.PLAYSTATE_PLAYING) Thread.sleep(20)
            } finally {
                track.stop(); track.release()
            }
        }
    }
}
