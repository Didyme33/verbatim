package com.didyme.verbatim

import android.app.Application
import android.net.Uri
import android.os.StatFs
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.didyme.verbatim.bench.Bench
import com.didyme.verbatim.bench.BenchResult
import com.didyme.verbatim.bench.DeviceProbe
import com.didyme.verbatim.bench.LiveRunner
import com.didyme.verbatim.bench.LiveState
import com.didyme.verbatim.bench.Report
import com.didyme.verbatim.engine.AudioDecoder
import com.didyme.verbatim.engine.Bergamot
import com.didyme.verbatim.engine.Llm
import com.didyme.verbatim.engine.ChatModel
import com.didyme.verbatim.engine.LiteLlm
import com.didyme.verbatim.engine.Summarizer
import com.didyme.verbatim.engine.SummaryKind
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Pass
import com.didyme.verbatim.data.Recording
import com.didyme.verbatim.engine.Speech
import com.didyme.verbatim.engine.Catalog
import com.didyme.verbatim.engine.Engines
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.engine.ModelStore
import com.didyme.reserve.client.Reserve
import com.didyme.verbatim.engine.SAMPLE_RATE
import com.didyme.verbatim.engine.Segmenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

data class ModelUi(
    val spec: ModelSpec,
    val installed: Boolean,
    val present: Long,
    val downloading: Boolean = false,
    val queued: Boolean = false,
    val error: String? = null,
)

data class BenchUi(
    val models: Set<String> = emptySet(),
    val langs: Set<String> = setOf("fr"),
    val threads: Set<Int> = setOf(4),
    val clips: Int = 10,
    val running: Boolean = false,
    val progress: String = "",
    val results: List<BenchResult> = emptyList(),
)

data class LiveUi(
    val model: String? = null,
    val lang: String = "fr",
    val threads: Int = 4,
    val loading: Boolean = false,
    val running: Boolean = false,
    val error: String? = null,
    val live: LiveState = LiveState(),
)

data class TranslateUi(
    /** "bergamot" ou "gemma" (TranslateGemma 4B, facultatif). */
    val engine: String = "bergamot",
    val src: String = "fr",
    val tgt: String = "en",
    val input: String = TRANSLATE_SAMPLE,
    val output: String = "",
    val stats: String = "",
    val speechStats: String = "",
    val running: Boolean = false,
)

/** Cinq phrases FLEURS (français) : le texte d'essai par défaut de l'onglet Traduction. */
const val TRANSLATE_SAMPLE = """L'ONU espère également finaliser un fonds pour aider les pays touchés par le réchauffement climatique à faire face aux impacts.
Bientôt, des agents équipés de matériel anti-émeute sont entrés dans la cour et ont acculé les détenus avec du gaz lacrymogène.
Ce nouvel environnement a des ressources et des concurrents différents, donc la nouvelle population aura besoin de nouvelles caractéristiques.
Le parc national de Torres del Paine est une destination de randonnée prisée au Chili.
Les touristes peuvent s'attendre à des températures inférieures à zéro la nuit."""

data class SummaryUi(
    val recordings: List<Recording> = emptyList(),
    /** Enregistrement à résumer, ou null pour le texte collé [input]. */
    val recordingId: Long? = null,
    val input: String = "",
    val model: String = "gemma-4-e2b-litert",
    /** LiteRT-LM seulement : GPU (OpenCL) ou CPU (XNNPack). */
    val gpu: Boolean = true,
    val kind: SummaryKind = SummaryKind.MEETING,
    /** Langue du résumé ; null = celle de l'enregistrement. */
    val lang: String? = null,
    val context: Int = 8192,
    val running: Boolean = false,
    val progress: String = "",
    val output: String = "",
    val stats: String = "",
)

/** Modèles candidats pour les résumés (catalogue, kind "llm"). */
val SUMMARY_MODELS = listOf("gemma-4-e2b-litert", "gemma-4-e2b", "gemma-4-e4b", "qwen3.5-2b", "qwen3.5-4b")

data class FileUi(
    val uri: Uri? = null,
    val name: String = "",
    val model: String? = null,
    val lang: String = "fr",
    val threads: Int = 4,
    val running: Boolean = false,
    val progress: String = "",
    val output: String = "",
    val stats: String = "",
)

class BenchViewModel(app: Application) : AndroidViewModel(app) {
    /** Tous les modèles téléchargeables (transcription, traduction, voix…). */
    val allModels: List<ModelSpec> = Catalog.parse(app.assets.open("catalog.json").bufferedReader().readText())
    /** Modèles de transcription seulement : Labo, langues, enregistreur. */
    val catalog: List<ModelSpec> = allModels.filter { it.isAsr }
    private val store = ModelStore.get(app)
    private val bench = Bench(app, store)
    private val probe = DeviceProbe(app)
    /** Transcriptions de l'hôte par modèle/langue puis par phrase (bench-src/export.py). */
    private val hostHyp: Map<String, Map<String, String>> = JSONObject(app.assets.open("host_hyp.json").bufferedReader().readText())
        .let { o -> o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { m -> m.keys().asSequence().associateWith(m::getString) } } }

    /** WER de l'hôte sur exactement les mêmes phrases que la mesure, ou null s'il en manque. */
    private fun hostWer(r: BenchResult): Double? {
        val hyps = hostHyp["${r.model}/${r.lang}"] ?: return null
        val refs = bench.corpus.associate { it.id to it.text }
        val count = com.didyme.verbatim.engine.ErrorCount()
        for ((id, _) in r.hypotheses) count.add(refs[id] ?: return null, hyps[id] ?: return null)
        return count.wer
    }

    /** Un seul thread pour l'inférence : les objets sherpa-onnx ne sont pas partagés entre threads. */
    private val infer = Executors.newSingleThreadExecutor { Thread(it, "inference") }.asCoroutineDispatcher()

    private val _models = MutableStateFlow(allModels.map(::modelUi))
    val models: StateFlow<List<ModelUi>> = _models.asStateFlow()
    private val _bench = MutableStateFlow(BenchUi(results = bench.load()))
    val benchUi: StateFlow<BenchUi> = _bench.asStateFlow()
    private val _live = MutableStateFlow(LiveUi())
    val liveUi: StateFlow<LiveUi> = _live.asStateFlow()
    private val _file = MutableStateFlow(FileUi())
    val fileUi: StateFlow<FileUi> = _file.asStateFlow()
    private val _translate = MutableStateFlow(TranslateUi())
    val translateUi: StateFlow<TranslateUi> = _translate.asStateFlow()
    private val _summary = MutableStateFlow(SummaryUi())
    val summaryUi: StateFlow<SummaryUi> = _summary.asStateFlow()
    private val dao = LibraryDb.get(app).dao()

    val deviceInfo: String = probe.describe()

    /** Tentative du lancement précédent qui n'a jamais abouti : plantage natif ou mémoire. */
    val crashed: String? = bench.crashedAttempt()?.also { bench.clearCrashed() }

    private var benchJob: Job? = null
    private var liveJob: Job? = null
    private var fileJob: Job? = null
    /** Variante autonome seulement : la file de téléchargement de Verbatim. */
    private val downloads = com.didyme.verbatim.engine.Autonomy.downloads(app)

    private fun modelUi(m: ModelSpec): ModelUi {
        val d = downloads?.snapshot()?.get(m.id)
        return ModelUi(
            m, store.isInstalled(m), d?.done ?: if (downloads != null) store.bytesPresent(m) else 0L,
            downloading = d?.running == true, queued = d != null && d.error == null && !d.running,
            error = d?.error ?: if (d?.waitingNetwork == true) L("En attente du réseau", "Waiting for the network") else null,
        )
    }
    private fun setModel(id: String, f: (ModelUi) -> ModelUi) = _models.update { l -> l.map { if (it.spec.id == id) f(it) else it } }
    fun installed() = _models.value.filter { it.installed && it.spec.isAsr }.map { it.spec }

    init {
        // Réserve prévient quand un modèle arrive ou part : on relit l'état de tous.
        store.addListener { _models.value = allModels.map(::modelUi) }
        downloads?.addListener { _models.value = allModels.map(::modelUi) }
    }

    fun freeSpace(): Long = StatFs(getApplication<Application>().filesDir.absolutePath).availableBytes

    // --- Modèles -------------------------------------------------------------------------

    fun download(m: ModelSpec) = download(listOf(m))

    /** Faut-il passer par Réserve pour installer ? Toujours en variante Réserve ; en autonome, si elle est là. */
    val viaReserve: Boolean get() = downloads == null || store.reserveAvailable()

    /**
     * Installe des modèles. Par Réserve quand elle est là, qui ouvre sa feuille de demande (rien ne
     * se télécharge sans accord) ; l'état se met à jour quand elle prévient. Sinon, en variante
     * autonome, Verbatim les télécharge elle-même depuis Hugging Face.
     */
    fun download(ms: List<ModelSpec>) {
        if (ms.isEmpty()) return
        val app = getApplication<Application>()
        if (!viaReserve) { downloads!!.enqueue(ms); return }
        if (!store.reserveAvailable()) {
            ms.forEach { m -> setModel(m.id) { it.copy(error = L("Installez Réserve : c'est elle qui télécharge les modèles.", "Install Réserve: it is the app that downloads the models.")) } }
            return
        }
        val purpose = when (ms.first().kind) {
            "asr" -> "Pour transcrire"
            "mt" -> "Pour traduire"
            "tts", "tts-data" -> "Pour lire à voix haute"
            else -> "Pour résumer"
        }
        app.startActivity(Reserve.requestIntent(ms.map { it.id }, purpose).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Supprime la copie locale ; un modèle rangé dans Réserve se supprime dans Réserve. */
    fun delete(m: ModelSpec) {
        if (store.isLocal(m)) { store.delete(m); setModel(m.id) { modelUi(m) } } else openReserve()
    }

    /** Arrête un téléchargement en cours ou en attente (variante autonome). */
    fun cancelDownload(m: ModelSpec) { downloads?.cancel(m.id); setModel(m.id) { modelUi(m) } }

    fun openReserve() {
        val app = getApplication<Application>()
        app.packageManager.getLaunchIntentForPackage(Reserve.PACKAGE)?.let { app.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // --- Banc ----------------------------------------------------------------------------

    fun updateBench(f: (BenchUi) -> BenchUi) = _bench.update(f)

    fun runBench() {
        val cfg = _bench.value
        val plan = catalog.filter { it.id in cfg.models && store.isInstalled(it) }.flatMap { m ->
            m.languages.filter { it in cfg.langs }.flatMap { lang -> cfg.threads.sorted().map { Triple(m, lang, it) } }
        }
        benchJob = viewModelScope.launch {
            _bench.update { it.copy(running = true) }
            try {
                for ((i, t) in plan.withIndex()) {
                    val (m, lang, threads) = t
                    val r = bench.run(m, lang, threads, cfg.clips) { p -> _bench.update { it.copy(progress = "[${i + 1}/${plan.size}] $p") } }
                    _bench.update { it.copy(results = it.results + r) }
                }
            } finally {
                _bench.update { it.copy(running = false, progress = if (plan.isEmpty()) L("Rien à mesurer : choisir un modèle installé et une langue qu'il couvre.", "Nothing to measure: choose an installed model and a language it covers.") else "") }
            }
        }
    }

    fun stopBench() { benchJob?.cancel() }
    fun clearBench() { bench.clear(); _bench.update { it.copy(results = emptyList()) } }

    fun report(): String = Report.build(
        deviceInfo, _bench.value.results, ::hostWer,
        buildList {
            crashed?.let { add("⚠ Lancement précédent interrompu pendant : $it (plantage ou manque de mémoire probable)") }
            val l = _live.value
            if (l.live.lines.isNotEmpty()) {
                val lat = l.live.latencies.sorted()
                add("Live (${l.model}, ${l.lang}, ${l.threads}t) : ${lat.size} segments, %.0f s d'audio, RTF %.2f, latence médiane %.2f s, max %.2f s".format(
                    l.live.elapsedSec, l.live.rtf, lat[lat.size / 2], lat.last()))
            }
            if (_file.value.stats.isNotEmpty()) add("Fichier : ${_file.value.stats}")
            if (_translate.value.stats.isNotEmpty()) add("Traduction : ${_translate.value.stats}")
            if (_translate.value.speechStats.isNotEmpty()) add("Voix : ${_translate.value.speechStats}")
            summaryLog.forEach { add("Résumé : $it") }
        },
    )

    // --- Live ----------------------------------------------------------------------------

    fun updateLive(f: (LiveUi) -> LiveUi) = _live.update(f)

    fun startLive() {
        val cfg = _live.value
        val m = catalog.firstOrNull { it.id == cfg.model } ?: return
        liveJob = viewModelScope.launch {
            _live.update { it.copy(loading = true, error = null, live = LiveState()) }
            try {
                val engine = withContext(infer) { Engines.create(m, store, cfg.lang, cfg.threads) }
                try {
                    val runner = LiveRunner(getApplication<Application>().assets, engine, infer)
                    _live.update { it.copy(loading = false, running = true) }
                    val sync = launch { runner.state.collect { s -> _live.update { it.copy(live = s) } } }
                    try { runner.run() } finally { sync.cancel(); _live.update { it.copy(live = runner.state.value) } }
                } finally {
                    withContext(infer) { engine.close() }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) _live.update { it.copy(error = e.toString()) }
            } finally {
                _live.update { it.copy(loading = false, running = false) }
            }
        }
    }

    fun stopLive() { liveJob?.cancel() }

    // --- Fichier -------------------------------------------------------------------------

    fun updateFile(f: (FileUi) -> FileUi) = _file.update(f)

    fun transcribeFile() {
        val cfg = _file.value
        val uri = cfg.uri ?: return
        val m = catalog.firstOrNull { it.id == cfg.model } ?: return
        val app = getApplication<Application>()
        fileJob = viewModelScope.launch {
            _file.update { it.copy(running = true, output = "", stats = "", progress = L("Décodage…", "Decoding…")) }
            try {
                val t0 = System.nanoTime()
                val audio = withContext(Dispatchers.Default) { AudioDecoder.decode(app, uri) }
                val decodeSec = (System.nanoTime() - t0) / 1e9
                val dur = audio.size.toDouble() / SAMPLE_RATE
                _file.update { it.copy(progress = L("Découpage (VAD)…", "Splitting (VAD)…")) }
                val segments = withContext(infer) { Segmenter.split(app.assets, audio) }
                _file.update { it.copy(progress = L("Chargement du modèle…", "Loading the model…")) }
                val t1 = System.nanoTime()
                withContext(infer) {
                    val engine = Engines.create(m, store, cfg.lang, cfg.threads)
                    try {
                        val load = (System.nanoTime() - t1) / 1e9
                        val t2 = System.nanoTime()
                        segments.forEachIndexed { i, s ->
                            val text = engine.transcribe(s.samples)
                            val line = "[%s] %s".format(clock(s.startSec), text)
                            _file.update { it.copy(output = it.output + line + "\n", progress = "Segment ${i + 1}/${segments.size} — %s / %s".format(clock(s.endSec), clock(dur))) }
                        }
                        val asr = (System.nanoTime() - t2) / 1e9
                        _file.update {
                            it.copy(stats = "%s, %s d'audio, %d segments — décodage %.1f s, chargement %.1f s, transcription %.1f s (RTF %.3f), ${m.id}/${cfg.lang}/${cfg.threads}t".format(
                                it.name, clock(dur), segments.size, decodeSec, load, asr, asr / dur))
                        }
                    } finally {
                        engine.close()
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) _file.update { it.copy(stats = L("Erreur : ", "Error: ") + e) }
            } finally {
                _file.update { it.copy(running = false, progress = "") }
            }
        }
    }

    fun stopFile() { fileJob?.cancel() }

    // --- Traduction ----------------------------------------------------------------------

    private fun runGemma(cfg: TranslateUi, lines: List<String>) {
        val spec = allModels.first { it.id == Llm.ID }
        if (!store.isInstalled(spec)) error(L("À installer (onglet Modèles) : ", "To install (Models tab): ") + spec.id + ", " + sizeLabel(spec.sizeBytes))
        val t0 = System.nanoTime()
        Llm(store, spec).use { llm ->
            val load = (System.nanoTime() - t0) / 1e9
            val out = ArrayList<String>()
            val t1 = System.nanoTime()
            for ((i, line) in lines.withIndex()) {
                out += llm.translate(line, cfg.src, cfg.tgt)
                _translate.update { it.copy(output = out.joinToString("\n\n"), stats = L("TranslateGemma : phrase ", "TranslateGemma: sentence ") + "${i + 1}/${lines.size}…") }
            }
            val sec = (System.nanoTime() - t1) / 1e9
            _translate.update {
                it.copy(stats = "%s→%s TranslateGemma : chargement %.1f s, %d phrases en %.1f s, soit %.1f s/phrase".format(
                    cfg.src, cfg.tgt, load, lines.size, sec, sec / lines.size))
            }
        }
    }

    /** Lit la traduction avec la voix de la langue cible ; mesure la synthèse (RTF) à part. */
    fun speakTranslation() {
        val cfg = _translate.value
        val lines = cfg.output.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return
        viewModelScope.launch {
            _translate.update { it.copy(running = true, speechStats = "") }
            try {
                withContext(infer) {
                    Speech(store, allModels).use { sp ->
                        sp.missing(cfg.tgt).takeIf { it.isNotEmpty() }?.let { m -> error(L("À installer (onglet Modèles) : ", "To install (Models tab): ") + m.joinToString { it.id }) }
                        var synth = 0.0; var audio = 0.0; var first = 0.0
                        for ((i, line) in lines.withIndex()) {
                            val t0 = System.nanoTime()
                            val (samples, rate) = sp.synthesize(line, cfg.tgt)
                            val dt = (System.nanoTime() - t0) / 1e9
                            if (i == 0) first = dt
                            synth += dt; audio += samples.size.toDouble() / rate
                            _translate.update { it.copy(speechStats = L("Phrase ", "Sentence ") + "${i + 1}/${lines.size}…") }
                            Speech.play(samples, rate)
                        }
                        _translate.update { it.copy(speechStats = "Voix ${cfg.tgt} : 1re phrase prête en %.2f s (chargement compris), synthèse %.1f s pour %.1f s de parole (RTF %.2f)".format(first, synth, audio, synth / audio)) }
                    }
                }
            } catch (e: Throwable) {
                if (e !is kotlinx.coroutines.CancellationException) _translate.update { it.copy(speechStats = L("Erreur : ", "Error: ") + (e.message ?: e)) }
            } finally {
                _translate.update { it.copy(running = false) }
            }
        }
    }

    fun updateTranslate(f: (TranslateUi) -> TranslateUi) = _translate.update(f)

    /** Traduit chaque ligne du texte ; mesure le chargement des modèles puis la traduction seule. */
    fun runTranslate() {
        val cfg = _translate.value
        val lines = cfg.input.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return
        viewModelScope.launch {
            _translate.update { it.copy(running = true, output = "", stats = "") }
            try {
                withContext(infer) {
                    if (cfg.engine == "gemma") { runGemma(cfg, lines); return@withContext }
                    Bergamot(store, allModels).use { mt ->
                        val route = mt.route(cfg.src, cfg.tgt)
                            ?: error(L("Modèles manquants (onglet Modèles) : ", "Missing models (Models tab): ") + if (cfg.src == "en" || cfg.tgt == "en") "bergamot-${cfg.src}-${cfg.tgt}" else "bergamot-${cfg.src}-en + bergamot-en-${cfg.tgt}")
                        val t0 = System.nanoTime()
                        mt.translate(listOf(lines.first()), cfg.src, cfg.tgt) // charge les modèles
                        val load = (System.nanoTime() - t0) / 1e6
                        val t1 = System.nanoTime()
                        val out = mt.translate(lines, cfg.src, cfg.tgt)
                        val ms = (System.nanoTime() - t1) / 1e6
                        val words = lines.sumOf { it.split(' ').size }
                        _translate.update {
                            it.copy(output = out.joinToString("\n\n"), stats = "%s→%s via %s : chargement + 1re phrase %.0f ms, puis %d phrases (%d mots) en %.0f ms, soit %.0f ms/phrase".format(
                                cfg.src, cfg.tgt, route.joinToString(" + ") { m -> m.id.removePrefix("bergamot-") }, load, lines.size, words, ms, ms / lines.size))
                        }
                    }
                }
            } catch (e: Throwable) {
                if (e !is kotlinx.coroutines.CancellationException) _translate.update { it.copy(stats = L("Erreur : ", "Error: ") + (e.message ?: e)) }
            } finally {
                _translate.update { it.copy(running = false) }
            }
        }
    }

    override fun onCleared() { infer.close() }

    companion object {
        fun clock(sec: Double): String { val s = sec.toInt(); return "%d:%02d".format(s / 60, s % 60) }
    }

    // --- Résumé --------------------------------------------------------------------------

    private var summaryJob: Job? = null
    @Volatile private var summaryLlm: ChatModel? = null
    /** Mesures de chaque résumé réussi depuis l'ouverture de l'app, pour le rapport (un essai par modèle). */
    private val summaryLog = java.util.Collections.synchronizedList(ArrayList<String>())

    init {
        viewModelScope.launch {
            dao.all().collect { l -> _summary.update { u -> u.copy(recordings = l, recordingId = u.recordingId ?: l.firstOrNull()?.id) } }
        }
    }

    fun updateSummary(f: (SummaryUi) -> SummaryUi) = _summary.update(f)

    /** Résume l'enregistrement choisi (passe finale, sinon live) ou le texte collé ; mesure chaque étape. */
    fun runSummary() {
        val cfg = _summary.value
        summaryJob = viewModelScope.launch {
            _summary.update { it.copy(running = true, output = "", stats = "", progress = L("Chargement du modèle…", "Loading the model…")) }
            try {
                withContext(infer) {
                    val job = coroutineContext[Job]
                    val spec = allModels.first { it.id == cfg.model }
                    if (!store.isInstalled(spec)) error(L("À installer (onglet Modèles) : ", "To install (Models tab): ") + spec.name + ", " + sizeLabel(spec.sizeBytes))
                    val rec = cfg.recordingId?.let { dao.get(it) }
                    val paragraphs = if (rec != null) dao.segmentsNow(rec.id, Pass.FINAL).ifEmpty { dao.segmentsNow(rec.id, Pass.LIVE) }.map { it.text }
                        else cfg.input.lines()
                    val lang = cfg.lang ?: rec?.language?.takeIf { it in Llm.NAMES } ?: "fr"
                    val words = paragraphs.sumOf { p -> p.split(' ').count { it.isNotBlank() } }
                    val t0 = System.nanoTime()
                    val lite = spec.engine == "litert"
                    val model: ChatModel = if (lite) LiteLlm(store, spec, cfg.gpu, cfg.context, File(getApplication<Application>().noBackupFilesDir, "litertlm-cache"))
                        else Llm(store, spec, cfg.context, temperature = 0.6f)
                    val engineName = if (!lite) "${spec.name} (llama.cpp)" else "${spec.name} ${if (cfg.gpu) "GPU" else "CPU"}"
                    model.use { llm ->
                        summaryLlm = llm
                        val load = (System.nanoTime() - t0) / 1e9
                        val t1 = System.nanoTime()
                        val r = Summarizer(llm).summarize(paragraphs, cfg.kind, lang) { p ->
                            job?.ensureActive()
                            val step = if (p.steps > 1) L("Étape ${p.step}/${p.steps} : ", "Step ${p.step}/${p.steps}: ") else ""
                            _summary.update {
                                it.copy(output = p.text, progress = if (p.text.isEmpty()) step + L("lecture ${p.promptDone}/${p.promptTotal} jetons", "reading ${p.promptDone}/${p.promptTotal} tokens") else step + L("écriture…", "writing…"))
                            }
                        }
                        job?.ensureActive() // arrêté pendant la dernière étape : pas de mesures
                        val total = (System.nanoTime() - t1) / 1e9
                        val inTok = r.stats.sumOf { it.promptTokens }; val inMs = r.stats.sumOf { it.promptMs }
                        val outTok = r.stats.sumOf { it.outTokens }; val outMs = r.stats.sumOf { it.outMs }
                        val dur = rec?.let { " (%.0f min)".format(it.durationMs / 60000.0) } ?: ""
                        val line = ("%s, %s → %s, %d mots%s, contexte %d : chargement %.1f s ; lu %d jetons en %.1f s (%.0f j/s) ; " +
                                "écrit %d jetons en %.1f s (%.1f j/s) ; %d étape(s), total %.1f s ; pic mémoire %s").format(
                                engineName, cfg.kind.label, lang, words, dur, cfg.context, load, inTok, inMs / 1e3, inTok / (inMs / 1e3),
                                outTok, outMs / 1e3, outTok / (outMs / 1e3), r.parts, total, peakMemory())
                        summaryLog += line
                        _summary.update { it.copy(output = r.text, stats = line) }
                    }
                }
            } catch (e: Throwable) {
                if (e !is kotlinx.coroutines.CancellationException) _summary.update { it.copy(stats = L("Erreur : ", "Error: ") + (e.message ?: e)) }
                else _summary.update { it.copy(stats = L("Arrêté", "Stopped")) }
            } finally {
                summaryLlm = null
                _summary.update { it.copy(running = false, progress = "") }
            }
        }
    }

    /** Le natif s'arrête au prochain jeton ou bloc de lecture ; la coroutine, au prochain rappel. */
    fun stopSummary() { summaryJob?.cancel(); summaryLlm?.cancel() }

    /** Pic de mémoire résidente du processus (VmHWM), modèle projeté en mémoire compris. */
    private fun peakMemory(): String = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("VmHWM") }.split(Regex("\\s+"))[1].toLong()
            .let { "%.1f Go".format(it / 1e6) }
    }.getOrDefault("?")
}
