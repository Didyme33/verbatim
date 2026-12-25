package com.didyme.verbatim.recorder

import com.didyme.verbatim.L
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Pass
import com.didyme.verbatim.data.Recording
import com.didyme.verbatim.data.RecordingState
import com.didyme.verbatim.data.SegmentRow
import com.didyme.verbatim.engine.AudioDecoder
import com.didyme.verbatim.engine.Engines
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.OpusWriter
import com.didyme.verbatim.engine.PcmSpool
import com.didyme.verbatim.engine.SAMPLE_RATE
import com.didyme.verbatim.engine.SegmentedLive
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.concurrent.Executors

data class ProcessorState(val recordingId: Long? = null, val step: String = "", val progress: Double = 0.0, val queued: Int = 0)

/**
 * File des traitements après enregistrement ou import : encodage Opus, puis passe finale
 * avec le modèle le plus précis installé pour la langue. Reprend là où il s'était arrêté
 * (application tuée, redémarrage) grâce à [Recording.finalProgressMs].
 * Se met en pause pendant un enregistrement, pour laisser tout le CPU au live.
 */
class Processor private constructor(private val context: Context) {
    private val dao = LibraryDb.get(context).dao()
    private val recorder get() = Recorder.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val infer = Executors.newSingleThreadExecutor { Thread(it, "final-inference") }.asCoroutineDispatcher()
    private val queue = Channel<Long>(Channel.UNLIMITED)
    private val pending = java.util.Collections.synchronizedSet(LinkedHashSet<Long>())
    private val _state = MutableStateFlow(ProcessorState())
    val state: StateFlow<ProcessorState> = _state.asStateFlow()

    init {
        scope.launch { for (id in queue) { process(id); pending.remove(id); publish(null, "", 0.0) } }
    }

    fun enqueue(id: Long) {
        if (!pending.add(id)) return
        queue.trySend(id)
        publish(_state.value.recordingId, _state.value.step, _state.value.progress)
        ContextCompat.startForegroundService(context, android.content.Intent(context, ProcessingService::class.java))
    }

    /** Au démarrage de l'application : reprend tout ce qui a été interrompu. */
    suspend fun recover() {
        if (recorder.state.value.phase != RecorderState.Phase.IDLE) return
        for (r in dao.unfinished()) {
            if (r.state == RecordingState.RECORDING) dao.update(r.copy(state = RecordingState.ENCODING, durationMs = recorder.spoolFile(r.id).length() / 2 * 1000 / SAMPLE_RATE))
            enqueue(r.id)
        }
    }

    /** Importe un fichier partagé ou choisi : copie dans l'application, puis transcription. */
    suspend fun import(uri: Uri, language: String, auto: Boolean = false): Long = withContext(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: L("Fichier importé", "Imported file")
        val ext = name.substringAfterLast('.', "audio").lowercase().take(5)
        val id = dao.insert(Recording(title = name, createdAt = System.currentTimeMillis(), language = language, audioFile = "", imported = true, state = RecordingState.ENCODING, autoLanguage = auto))
        val file = File(recorder.audioDir, "$id.$ext")
        try {
            (context.contentResolver.openInputStream(uri) ?: error(L("Fichier illisible", "Unreadable file"))).use { input -> file.outputStream().use { input.copyTo(it) } }
            val dur = AudioDecoder.duration(context, Uri.fromFile(file))
            // État ENCODING pour un import = analyse (crêtes et durée exacte) à faire.
            dao.update(dao.get(id)!!.copy(audioFile = file.name, durationMs = (dur * 1000).toLong()))
        } catch (e: Exception) {
            // Import raté (droit de lecture refusé, fichier illisible…) : on ne laisse pas d'entrée orpheline.
            file.delete()
            dao.delete(id)
            throw e
        }
        enqueue(id)
        id
    }

    private fun publish(id: Long?, step: String, progress: Double) {
        _state.value = ProcessorState(id, step, progress, pending.size)
    }

    private suspend fun waitWhileRecording() {
        recorder.state.first { it.phase == RecorderState.Phase.IDLE }
        // Les sous-titres ont besoin du processeur tout de suite.
        Captions.state.first { it == null }
    }

    private suspend fun process(id: Long) {
        try {
            waitWhileRecording()
            var r = dao.get(id) ?: return
            val spool = recorder.spoolFile(id)
            val auto = com.didyme.verbatim.data.Prefs.get(context).settings.value.autoFinal
            if (r.state == RecordingState.ENCODING && !r.imported) {
                publish(id, ENCODING, 0.0)
                withContext(Dispatchers.IO) { OpusWriter.encode(spool, File(recorder.audioDir, r.audioFile)) { publish(id, ENCODING, it) } }
                r = r.copy(state = if (auto) RecordingState.TRANSCRIBING else RecordingState.DONE)
                dao.update(r)
            }
            if (r.state == RecordingState.ENCODING && r.imported) {
                publish(id, ANALYSIS, 0.0)
                r = analyse(r)
                r = r.copy(state = if (auto) RecordingState.TRANSCRIBING else RecordingState.DONE)
                dao.update(r)
            }
            if (r.state == RecordingState.TRANSCRIBING) { waitForCharging(id); finalPass(r, spool) }
            spool.delete()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dao.get(id)?.let { dao.update(it.copy(state = RecordingState.FAILED, error = e.toString())) }
        }
    }

    /** Import : crêtes de la forme d'onde et durée exacte, en décodant tout le fichier. */
    private suspend fun analyse(r: Recording): Recording = withContext(Dispatchers.IO) {
        val total = r.durationMs.coerceAtLeast(1) * SAMPLE_RATE / 1000
        var samples = 0L
        com.didyme.verbatim.engine.PeakWriter(recorder.peaksFile(r.id), append = false).use { out ->
            val meter = com.didyme.verbatim.engine.PeakMeter { out.write(it) }
            AudioDecoder.stream(context, Uri.fromFile(File(recorder.audioDir, r.audioFile))) { x ->
                meter.accept(x); samples += x.size
                publish(r.id, ANALYSIS, (samples.toDouble() / total).coerceAtMost(1.0))
            }
        }
        r.copy(durationMs = samples * 1000 / SAMPLE_RATE)
    }

    /** Relance la transcription finale, avec un modèle précis (« précision maximale ») ou le choix par défaut. */
    suspend fun retranscribe(id: Long, modelId: String?) {
        val r = dao.get(id) ?: return
        dao.clear(id, Pass.FINAL)
        dao.update(r.copy(state = RecordingState.TRANSCRIBING, finalModel = modelId, finalProgressMs = 0, error = null))
        enqueue(id)
    }

    private val charging = MutableStateFlow(false)

    init {
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
        val update = { i: android.content.Intent? ->
            val st = i?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
            charging.value = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
        }
        update(context.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: android.content.Intent?) = update(i)
        }, filter))
    }

    private suspend fun waitForCharging(id: Long) {
        val prefs = com.didyme.verbatim.data.Prefs.get(context)
        if (!prefs.settings.value.chargingOnly || charging.value) return
        publish(id, WAITING_CHARGE, 0.0)
        kotlinx.coroutines.flow.combine(charging, prefs.settings) { c, s -> c || !s.chargingOnly }.first { it }
    }

    private suspend fun finalPass(start: Recording, spool: File) {
        val id = start.id
        val installed = recorder.installed()
        val model = installed.firstOrNull { it.id == start.finalModel && start.language in it.languages && !it.streaming }
            ?: (if (start.autoLanguage) installed.firstOrNull { it.id == ModelChoice.AUTO } else null)
            ?: ModelChoice.final(start.language, installed)
        if (model == null) { dao.update(start.copy(state = RecordingState.DONE)); return }
        // Langue détectée : seul Parakeet la suit ; un autre modèle (Cohere) transcrit dans la langue principale.
        val detect = start.autoLanguage && model.id == ModelChoice.AUTO
        var r = start.copy(finalModel = model.id)
        dao.update(r)
        val fromMs = r.finalProgressMs
        dao.clearFrom(id, Pass.FINAL, fromMs)
        val skip = fromMs * SAMPLE_RATE / 1000
        val totalSec = r.durationMs / 1000.0
        publish(id, TRANSCRIPTION, fromMs / 1000.0 / totalSec.coerceAtLeast(1.0))
        // Reprise : on repart de la langue de la dernière phrase déjà transcrite.
        val done = if (detect) dao.segmentsNow(id, Pass.FINAL) else emptyList()
        val tracker = com.didyme.verbatim.engine.LanguageTracker(com.didyme.verbatim.engine.SpokenLanguage.get(context.assets), done.lastOrNull()?.lang ?: r.language)
        val ids = ArrayList<Long>()
        repeat(done.size) { ids += done[it].id }
        withContext(infer) {
            val engine = if (detect) Engines.detecting(model, installed, recorder.store, ModelChoice.THREADS) else Engines.create(model, recorder.store, r.language, ModelChoice.THREADS)
            try {
                val pass = SegmentedLive(context.assets, engine, maxSpeechSec = 20f)
                val offset = skip.toDouble() / SAMPLE_RATE
                pass.onFinal = { t ->
                    runBlocking {
                        waitWhileRecording()
                        val label = if (detect) tracker.next(t.text) else null
                        ids += dao.insert(SegmentRow(recordingId = id, pass = Pass.FINAL, startMs = ((t.startSec + offset) * 1000).toLong(), endMs = ((t.endSec + offset) * 1000).toLong(), text = t.text, lang = label?.lang))
                        label?.relabel?.let { i -> label.lang?.let { l -> ids.getOrNull(done.size + i)?.let { dao.setSegmentLang(it, l) } } }
                        r = r.copy(finalProgressMs = ((t.endSec + offset) * 1000).toLong())
                        dao.update(r)
                    }
                    publish(id, TRANSCRIPTION, (t.endSec + offset) / totalSec.coerceAtLeast(1.0))
                }
                try {
                    var seen = 0L
                    val feed: (FloatArray) -> Unit = { x ->
                        ensureActive()
                        // Reprise : on saute l'audio déjà transcrit.
                        val from = (skip - seen).coerceIn(0, x.size.toLong()).toInt()
                        seen += x.size
                        if (from < x.size) pass.accept(if (from == 0) x else x.copyOfRange(from, x.size))
                    }
                    if (spool.exists() && !r.imported) PcmSpool.read(spool, onChunk = feed)
                    else AudioDecoder.stream(context, Uri.fromFile(File(recorder.audioDir, r.audioFile)), feed)
                    pass.finish()
                } finally {
                    pass.close()
                }
            } finally {
                engine.close()
            }
        }
        if (detect) {
            val segs = dao.segmentsNow(id, Pass.FINAL)
            com.didyme.verbatim.engine.SpokenLanguage.dominant(segs.map { it.lang to (it.endMs - it.startMs) / 1000.0 })?.let { r = r.copy(language = it) }
        }
        dao.update(r.copy(state = RecordingState.DONE, finalProgressMs = r.durationMs))
        // Texte final ponctué : on le retraduit (la traduction live, elle, suivait Kroko sans ponctuation).
        dao.get(id)?.translateTo?.let { tgt ->
            publish(id, TRANSLATION, 1.0)
            val translation = TranslationService.get(context)
            runCatching { translation.fill(id, Pass.FINAL, r.language, tgt) }
            translation.refine(id, Pass.FINAL, r.language, tgt)
        }
    }

    companion object {
        @Volatile private var instance: Processor? = null
        fun get(context: Context): Processor = instance ?: synchronized(this) { instance ?: Processor(context.applicationContext).also { instance = it } }

        // Étapes publiées dans [ProcessorState.step] : des clés, traduites à l'affichage par [stepName].
        const val ENCODING = "Encodage"
        const val ANALYSIS = "Analyse"
        const val WAITING_CHARGE = "En attente de la charge"
        const val TRANSCRIPTION = "Transcription"
        const val TRANSLATION = "Traduction"

        fun stepName(step: String) = when (step) {
            ENCODING -> L("Encodage", "Encoding")
            ANALYSIS -> L("Analyse", "Analysis")
            WAITING_CHARGE -> L("En attente de la charge", "Waiting for the charger")
            TRANSCRIPTION -> L("Transcription", "Transcription")
            TRANSLATION -> L("Traduction", "Translation")
            else -> step
        }
    }
}
