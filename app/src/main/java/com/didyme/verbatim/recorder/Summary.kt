package com.didyme.verbatim.recorder

import com.didyme.verbatim.L
import android.content.Context
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Pass
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.data.SummaryRow
import com.didyme.verbatim.engine.Catalog
import com.didyme.verbatim.engine.LiteLlm
import com.didyme.verbatim.engine.Llm
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.engine.ModelStore
import com.didyme.verbatim.engine.Summarizer
import com.didyme.verbatim.engine.SummaryKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Résumé en cours : [step] sur [steps] (une étape par partie d'un long texte, plus la synthèse),
 * lecture du texte ([read] sur [toRead] jetons) puis écriture ([text], au fil de l'eau).
 */
data class SummaryJob(
    val recordingId: Long,
    val kind: SummaryKind,
    val step: Int = 1,
    val steps: Int = 1,
    val read: Int = 0,
    val toRead: Int = 0,
    val text: String = "",
    val error: String? = null,
    /** L'échec vient du GPU : proposer de réessayer sur le CPU. */
    val gpu: Boolean = false,
) {
    /** Avancement global 0..1 : moitié lecture, moitié écriture (≈ 1 500 caractères), par étape. */
    val progress: Float get() {
        val phase = if (text.isEmpty()) 0.5f * read / toRead.coerceAtLeast(1) else 0.5f + 0.5f * (text.length / 1500f).coerceAtMost(1f)
        return ((step - 1) + phase) / steps
    }
}

/**
 * Résumés pour toute l'application : Gemma 4 E2B via LiteRT-LM (GPU ou CPU selon les Réglages),
 * un à la fois, sur un thread dédié ; continue si l'on quitte l'écran. Le résultat est rangé en base.
 */
class SummaryService private constructor(context: Context) {
    private val app = context.applicationContext
    private val dao = LibraryDb.get(context).dao()
    private val prefs = Prefs.get(context)
    private val models: List<ModelSpec> = Catalog.parse(context.assets.open("catalog.json").bufferedReader().readText())
    val store = ModelStore.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "summary") }.asCoroutineDispatcher()

    private val _job = MutableStateFlow<SummaryJob?>(null)
    val job: StateFlow<SummaryJob?> = _job.asStateFlow()
    private var running: Job? = null
    @Volatile private var model: LiteLlm? = null

    /**
     * Témoin d'un résumé sur le GPU en cours : s'il existe encore au lancement suivant, l'app a été
     * tuée net. Sur le Pixel, le pilote graphique Mali plante parfois une fois, à la toute première
     * préparation du GPU (protection mémoire de GrapheneOS) ; la préparation est déjà enregistrée,
     * la fois suivante marche.
     */
    private val gpuMarker = File(app.noBackupFilesDir, "summary-gpu-running")

    init {
        if (gpuMarker.exists()) {
            val (rec, kind) = gpuMarker.readText().split(' ').let { (it.getOrNull(0)?.toLongOrNull() ?: 0L) to it.getOrNull(1) }
            gpuMarker.delete()
            _job.value = SummaryJob(rec, runCatching { SummaryKind.valueOf(kind ?: "") }.getOrDefault(SummaryKind.MEETING),
                error = L("Le résumé a été interrompu par le pilote graphique, pendant la première préparation du GPU. Relancez-le : c'est réglé.", "The summary was interrupted by the graphics driver while preparing the GPU for the first time. Start it again: it is fixed now."), gpu = true)
        }
    }

    /** Le cache de calcul de l'autre unité (GPU ou CPU) ne sert plus : jusqu'à 800 Mo libérés. */
    private fun purgeOtherUnit(cache: File, gpu: Boolean) {
        cache.listFiles()?.forEach { f -> if (f.name.endsWith(".xnnpack_cache") == gpu) f.delete() }
    }

    val spec: ModelSpec? get() = models.firstOrNull { it.id == MODEL }
    fun installed() = spec?.let(store::isInstalled) == true

    /** Résume la transcription (finale, sinon live) de [id] ; [gpu] null = réglage courant. */
    fun start(id: Long, kind: SummaryKind, lang: String, gpu: Boolean? = null) {
        val spec = spec?.takeIf(store::isInstalled) ?: return
        if (running?.isActive == true) return
        val useGpu = gpu ?: prefs.settings.value.summaryGpu
        _job.value = SummaryJob(id, kind)
        val cache = File(app.noBackupFilesDir, "litertlm-cache")
        running = scope.launch {
            try {
                // Conversation : chaque phrase dans ma langue, avec qui l'a dite.
                val talk = dao.get(id)?.conversationWith != null
                val phrases = if (talk) dao.phrasesNow(id) else emptyList()
                val texts = if (talk) phrases.map { it.mine } else dao.segmentsNow(id, Pass.FINAL).ifEmpty { dao.segmentsNow(id, Pass.LIVE) }.map { it.text }
                val lines = if (talk) phrases.map { Summarizer.spoken(it.side, it.mine, lang) } else texts
                val t0 = System.nanoTime()
                val result = withContext(thread) {
                    purgeOtherUnit(cache, useGpu)
                    if (useGpu) gpuMarker.writeText("$id ${kind.name}")
                    LiteLlm(store, spec, useGpu, CONTEXT, cache).also { model = it }.use { m ->
                        Summarizer(m).summarize(lines, kind, lang, sides = talk) { p ->
                            ensureActive()
                            _job.value = SummaryJob(id, kind, p.step, p.steps, p.promptDone, p.promptTotal, p.text)
                        }
                    }
                }
                ensureActive()
                dao.upsert(SummaryRow(id, kind.name, lang, if (useGpu) "gpu" else "cpu", result.text,
                    (System.nanoTime() - t0) / 1e9, sourceHash(texts), System.currentTimeMillis()))
                _job.value = null
            } catch (e: CancellationException) {
                _job.value = null
                throw e
            } catch (e: Throwable) {
                _job.value = _job.value?.copy(error = e.message ?: e.toString(), gpu = useGpu)
            } finally {
                gpuMarker.delete()
                model = null
            }
        }
    }

    fun stop() { model?.cancel(); running?.cancel(); _job.value = null }
    fun clearError() { if (_job.value?.error != null) _job.value = null }

    companion object {
        const val MODEL = "gemma-4-e2b-litert"
        private const val CONTEXT = 8192

        /** Empreinte du texte résumé : un résumé dont l'empreinte diffère est obsolète. */
        fun sourceHash(texts: List<String>): Long = texts.joinToString("\n").hashCode().toLong()

        @Volatile private var instance: SummaryService? = null
        fun get(context: Context): SummaryService = instance ?: synchronized(this) { instance ?: SummaryService(context.applicationContext).also { instance = it } }
    }
}
