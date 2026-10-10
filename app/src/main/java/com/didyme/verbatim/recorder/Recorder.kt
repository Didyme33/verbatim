package com.didyme.verbatim.recorder

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Pass
import com.didyme.verbatim.data.Recording
import com.didyme.verbatim.data.RecordingState
import com.didyme.verbatim.data.SegmentRow
import com.didyme.verbatim.engine.Catalog
import com.didyme.verbatim.engine.Engines
import com.didyme.verbatim.engine.LiveTranscriber
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.engine.ModelStore
import com.didyme.verbatim.engine.PcmSpool
import com.didyme.verbatim.engine.SAMPLE_RATE
import com.didyme.verbatim.engine.SpeechEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Ce que l'écran d'enregistrement affiche. */
data class RecorderState(
    val recordingId: Long? = null,
    val phase: Phase = Phase.IDLE,
    val language: String = "fr",
    val model: String? = null,
    val elapsedSec: Double = 0.0,
    val level: Float = 0f,
    /** Dernières crêtes (80 ms chacune, codées en dB par [com.didyme.verbatim.engine.Peaks]), la plus récente à la fin. */
    val peaks: ByteArray = ByteArray(0),
    val bookmarks: List<Long> = emptyList(),
    val lines: List<com.didyme.verbatim.engine.TimedText> = emptyList(),
    val partial: String = "",
    /** Audio capté mais pas encore transcrit (s) : s'il grossit, le modèle ne suit pas. */
    val lagSec: Double = 0.0,
    /** Modèle live chargé (la captation, elle, démarre immédiatement). */
    val liveReady: Boolean = false,
    val error: String? = null,
    /** Langue de la traduction en direct, ou null. */
    val translateTo: String? = null,
    /** Traduction de chaque phrase terminée, par index dans [lines]. */
    val translations: Map<Int, String> = emptyMap(),
) {
    enum class Phase { IDLE, LOADING, RECORDING, PAUSED, STOPPING }
}

/**
 * Session d'enregistrement, à l'échelle de l'application (le service la maintient en vie).
 *
 * Thread de capture : AudioRecord → spool PCM (source de vérité) → file vers l'inférence.
 * Thread d'inférence : transcription live, segments écrits en base au fur et à mesure.
 * Si le modèle prend du retard, l'audio s'accumule dans la file sans jamais être perdu.
 * À l'arrêt : fin de la transcription live, puis [Processor] encode l'Opus et lance la passe finale.
 */
class Recorder private constructor(private val context: Context) {
    private val dao = LibraryDb.get(context).dao()
    val catalog: List<ModelSpec> = Catalog.parse(context.assets.open("catalog.json").bufferedReader().readText()).filter { it.isAsr }
    val store = ModelStore(File(context.filesDir, "models"))
    val audioDir = File(context.filesDir, "audio").apply { mkdirs() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val infer = Executors.newSingleThreadExecutor { Thread(it, "live-inference") }.asCoroutineDispatcher()
    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state.asStateFlow()
    private var job: Job? = null
    @Volatile private var paused = false
    private val translation = TranslationService.get(context)
    /** Id en base de chaque phrase live, dans l'ordre de [RecorderState.lines]. */
    private val lineIds = java.util.Collections.synchronizedList(ArrayList<Long>())

    fun installed() = catalog.filter { store.isInstalled(it) }

    fun spoolFile(id: Long) = File(audioDir, "$id.pcm")
    fun peaksFile(id: Long) = File(audioDir, "$id.peaks")

    /** Repère à l'instant présent de l'enregistrement en cours. */
    fun bookmark() {
        val s = _state.value
        val id = s.recordingId ?: return
        val at = (s.elapsedSec * 1000).toLong()
        _state.update { it.copy(bookmarks = it.bookmarks + at) }
        scope.launch { dao.insert(com.didyme.verbatim.data.Bookmark(recordingId = id, atMs = at)) }
    }

    /** Démarre ; la permission micro doit déjà être accordée. [translateTo] : traduction en direct, ou null. */
    fun start(language: String, translateTo: String? = null) {
        if (_state.value.phase != RecorderState.Phase.IDLE) return
        val model = ModelChoice.live(language, installed())
        val target = translateTo?.takeIf { it != language }
        lineIds.clear()
        _state.value = RecorderState(phase = RecorderState.Phase.RECORDING, language = language, model = model?.id, translateTo = target)
        paused = false
        job = scope.launch {
            var id = 0L
            try {
                val now = System.currentTimeMillis()
                id = dao.insert(
                    Recording(
                        title = SimpleDateFormat("EEEE d MMMM, HH:mm", Locale.FRANCE).format(Date(now)).replaceFirstChar { it.uppercase() },
                        createdAt = now, language = language, audioFile = "", state = RecordingState.RECORDING, liveModel = model?.id,
                        translateTo = target,
                    ),
                )
                dao.update(dao.get(id)!!.copy(audioFile = "$id.ogg"))
                _state.update { it.copy(recordingId = id) }
                // La captation démarre tout de suite ; le modèle se charge en parallèle et rattrape
                // l'audio accumulé. Sans modèle installé pour la langue, on enregistre sans live.
                capture(id, model, language)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e.toString()) }
            } finally {
                withContext(NonCancellable) {
                    if (id != 0L) dao.get(id)?.let { dao.update(it.copy(state = RecordingState.ENCODING, durationMs = (spoolFile(id).length() / 2) * 1000 / SAMPLE_RATE)) }
                    _state.value = RecorderState(recordingId = id.takeIf { it != 0L }, language = language)
                    if (id != 0L) Processor.get(context).enqueue(id)
                }
            }
        }
    }

    /** Change (ou coupe, avec null) la traduction en direct ; les phrases déjà dites sont retraduites. */
    fun setTranslateTo(lang: String?) {
        val s = _state.value
        val target = lang?.takeIf { it != s.language }
        if (target == s.translateTo) return
        _state.update { it.copy(translateTo = target, translations = emptyMap()) }
        val id = s.recordingId ?: return
        scope.launch {
            dao.setTranslateTo(id, target)
            if (target == null) return@launch
            val ids = synchronized(lineIds) { lineIds.toList() }
            _state.value.lines.take(ids.size).forEachIndexed { i, line -> translateLine(i, ids[i], line.text, s.language, target) }
        }
    }

    /** Traduit une phrase terminée (fil de traduction : dans l'ordre), la range en base et l'affiche. */
    private fun translateLine(index: Int, segmentId: Long, text: String, src: String, tgt: String) {
        if (!translation.canTranslate(src, tgt)) return
        scope.launch {
            val t = runCatching { translation.translate(listOf(text), src, tgt).first() }
                .onFailure { e -> _state.update { it.copy(error = "Traduction indisponible : ${e.message ?: e}") } }.getOrNull() ?: return@launch
            dao.upsert(com.didyme.verbatim.data.TranslationRow(segmentId = segmentId, lang = tgt, engine = TranslationService.ENGINE_MT, text = t))
            _state.update { if (it.translateTo == tgt) it.copy(translations = it.translations + (index to t)) else it }
        }
    }

    fun pause(p: Boolean) {
        paused = p
        _state.update { if (it.phase == RecorderState.Phase.RECORDING || it.phase == RecorderState.Phase.PAUSED) it.copy(phase = if (p) RecorderState.Phase.PAUSED else RecorderState.Phase.RECORDING) else it }
    }

    fun stop() {
        _state.update { it.copy(phase = RecorderState.Phase.STOPPING) }
        job?.cancel()
    }

    @SuppressLint("MissingPermission")
    private suspend fun capture(id: Long, model: ModelSpec?, language: String) = coroutineScope {
        val chunk = SAMPLE_RATE / 10
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, chunk * 4 * 8))
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "Micro indisponible" }
        val audio = Channel<FloatArray>(Channel.UNLIMITED)
        val queued = java.util.concurrent.atomic.AtomicLong(0)
        // Hors de la portée annulée par stop() : le live doit finir l'audio déjà capté.
        val live = scope.launch(infer) {
            val engine: SpeechEngine? = model?.let {
                runCatching { Engines.create(it, store, language, ModelChoice.THREADS) }
                    .onFailure { e -> _state.update { s -> s.copy(error = "Live indisponible : $e") } }.getOrNull()
            }
            if (engine == null) { for (x in audio) queued.addAndGet(-x.size.toLong()); return@launch }
            _state.update { it.copy(liveReady = true) }
            try {
            val t = LiveTranscriber.create(context.assets, engine)
            t.onPartial = { p -> _state.update { it.copy(partial = p) } }
            t.onFinal = { line ->
                val segId = runBlocking { dao.insert(SegmentRow(recordingId = id, pass = Pass.LIVE, startMs = (line.startSec * 1000).toLong(), endMs = (line.endSec * 1000).toLong(), text = line.text)) }
                var index = 0
                synchronized(lineIds) { index = lineIds.size; lineIds += segId }
                _state.update { it.copy(lines = it.lines + line) }
                _state.value.translateTo?.let { tgt -> translateLine(index, segId, line.text, language, tgt) }
            }
            try {
                for (x in audio) {
                    t.accept(x)
                    queued.addAndGet(-x.size.toLong())
                    _state.update { it.copy(lagSec = queued.get().toDouble() / SAMPLE_RATE) }
                }
                t.finish()
            } finally {
                t.close()
            }
            } finally {
                engine.close()
            }
        }
        withContext(Dispatchers.IO) {
            val spool = PcmSpool(spoolFile(id))
            val peakFile = com.didyme.verbatim.engine.PeakWriter(peaksFile(id))
            val recent = ArrayDeque<Byte>()
            val meter = com.didyme.verbatim.engine.PeakMeter { p ->
                peakFile.write(p)
                recent.addLast(p); if (recent.size > RECENT_PEAKS) recent.removeFirst()
            }
            try {
                rec.startRecording()
                _state.update { it.copy(phase = if (paused) RecorderState.Phase.PAUSED else RecorderState.Phase.RECORDING) }
                val buf = FloatArray(chunk)
                var sinceSync = 0
                while (isActive) {
                    val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                    if (n <= 0 || paused) continue
                    val x = buf.copyOf(n)
                    spool.write(x)
                    queued.addAndGet(n.toLong())
                    audio.trySend(x)
                    meter.accept(x)
                    val peaks = recent.toByteArray()
                    _state.update { it.copy(elapsedSec = spool.samples.toDouble() / SAMPLE_RATE, peaks = peaks) }
                    if (++sinceSync >= 20) { spool.sync(); peakFile.flush(); sinceSync = 0 } // toutes les 2 s
                }
            } finally {
                rec.stop(); rec.release()
                spool.close()
                peakFile.close()
                audio.close()
            }
        }
        // Arrêt : on laisse le live finir l'audio en attente (non annulable).
        withContext(NonCancellable) { live.join() }
    }

    companion object {
        /** 10 s de forme d'onde à l'écran. */
        const val RECENT_PEAKS = 125
        @Volatile private var instance: Recorder? = null
        fun get(context: Context): Recorder = instance ?: synchronized(this) { instance ?: Recorder(context.applicationContext).also { instance = it } }
    }
}
