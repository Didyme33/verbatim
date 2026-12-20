package com.didyme.verbatim.bench

import com.didyme.verbatim.L
import android.content.Context
import com.didyme.verbatim.engine.AudioDecoder
import com.didyme.verbatim.engine.Engines
import com.didyme.verbatim.engine.ErrorCount
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.engine.ModelStore
import com.didyme.verbatim.engine.SAMPLE_RATE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.coroutineContext

class Clip(val id: String, val lang: String, val file: String, val duration: Double, val text: String)

/** Résultat d'un couple modèle × langue × nombre de threads. */
data class BenchResult(
    val model: String,
    val lang: String,
    val threads: Int,
    val clips: Int,
    val audioSec: Double,
    val decodeSec: Double,
    val loadSec: Double,
    val wer: Double,
    val cer: Double,
    val latencyP50: Double,
    val latencyP95: Double,
    val latencyMax: Double,
    val rssAfterLoadMb: Double,
    val rssPeakMb: Double,
    val thermalStart: Int,
    val thermalEnd: Int,
    val headroomEnd: Float,
    val error: String? = null,
    val hypotheses: List<Pair<String, String>> = emptyList(),
) {
    val rtf get() = if (audioSec > 0) decodeSec / audioSec else Double.NaN

    fun toJson() = JSONObject().apply {
        put("model", model); put("lang", lang); put("threads", threads); put("clips", clips)
        put("audioSec", audioSec); put("decodeSec", decodeSec); put("loadSec", loadSec)
        put("wer", wer); put("cer", cer)
        put("latencyP50", latencyP50); put("latencyP95", latencyP95); put("latencyMax", latencyMax)
        put("rssAfterLoadMb", rssAfterLoadMb); put("rssPeakMb", rssPeakMb)
        put("thermalStart", thermalStart); put("thermalEnd", thermalEnd); put("headroomEnd", headroomEnd.toDouble())
        error?.let { put("error", it) }
        put("hyp", JSONArray(hypotheses.map { JSONArray(listOf(it.first, it.second)) }))
    }

    companion object {
        fun fromJson(o: JSONObject) = BenchResult(
            o.getString("model"), o.getString("lang"), o.getInt("threads"), o.getInt("clips"),
            o.getDouble("audioSec"), o.getDouble("decodeSec"), o.getDouble("loadSec"),
            o.getDouble("wer"), o.getDouble("cer"),
            o.getDouble("latencyP50"), o.getDouble("latencyP95"), o.getDouble("latencyMax"),
            o.getDouble("rssAfterLoadMb"), o.getDouble("rssPeakMb"),
            o.getInt("thermalStart"), o.getInt("thermalEnd"), o.optDouble("headroomEnd", Double.NaN).toFloat(),
            if (o.has("error")) o.getString("error") else null,
            o.getJSONArray("hyp").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } },
        )
    }
}

/**
 * Banc d'essai : chaque phrase du corpus est un segment, transcrit comme le ferait le live
 * après le VAD. Latence d'un segment = temps de calcul après la fin de la phrase.
 * Les résultats sont ajoutés un par un à un journal (JSON Lines) : si l'application est tuée
 * (mémoire, chauffe), ce qui a été mesuré avant reste dans le rapport.
 */
class Bench(private val context: Context, private val store: ModelStore) {
    val journal = File(context.filesDir, "bench/results.jsonl")
    private val probe = DeviceProbe(context)

    val corpus: List<Clip> by lazy {
        val a = JSONArray(context.assets.open("corpus/corpus.json").bufferedReader().readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Clip(it.getString("id"), it.getString("lang"), it.getString("file"), it.getDouble("duration"), it.getString("text"))
        }
    }

    fun load(): List<BenchResult> = if (!journal.exists()) emptyList() else
        journal.readLines().filter { it.isNotBlank() }.mapNotNull { runCatching { BenchResult.fromJson(JSONObject(it)) }.getOrNull() }

    fun clear() { journal.delete() }

    /** Journalise une tentative avant de charger le modèle : un plantage natif laisse une trace. */
    private fun markStart(model: String, lang: String, threads: Int) =
        File(context.filesDir, "bench/pending").apply { parentFile?.mkdirs() }.writeText("$model/$lang/${threads}t")

    /** Tentative interrompue lors du lancement précédent (plantage probable). */
    fun crashedAttempt(): String? = File(context.filesDir, "bench/pending").takeIf { it.exists() }?.readText()
    fun clearCrashed() { File(context.filesDir, "bench/pending").delete() }

    suspend fun run(
        model: ModelSpec, lang: String, threads: Int, maxClips: Int,
        onProgress: (String) -> Unit,
    ): BenchResult = withContext(Dispatchers.Default) {
        markStart(model.id, lang, threads)
        val clips = corpus.filter { it.lang == lang }.take(maxClips)
        val thermalStart = probe.thermalStatus()
        var peak = probe.rssMb()
        val sampler = CoroutineScope(coroutineContext).launch {
            while (isActive) { peak = maxOf(peak, probe.rssMb()); delay(200) }
        }
        val result = try {
            onProgress(L("Chargement de ", "Loading ") + model.name + "…")
            val t0 = System.nanoTime()
            val engine = Engines.create(model, store, lang, threads)
            val loadSec = (System.nanoTime() - t0) / 1e9
            val rssAfterLoad = probe.rssMb()
            try {
                val errors = ErrorCount()
                val latencies = mutableListOf<Double>()
                val hyps = mutableListOf<Pair<String, String>>()
                var audioSec = 0.0
                clips.forEachIndexed { i, clip ->
                    ensureActive()
                    onProgress("${model.name} · $lang · ${threads}t — phrase ${i + 1}/${clips.size}")
                    val audio = AudioDecoder.decode(context.assets.openFd("corpus/${clip.file}"))
                    val t = System.nanoTime()
                    val text = engine.transcribe(audio)
                    latencies += (System.nanoTime() - t) / 1e9
                    audioSec += audio.size.toDouble() / SAMPLE_RATE
                    errors.add(clip.text, text)
                    hyps += clip.id to text
                }
                val sorted = latencies.sorted()
                fun pct(p: Double) = if (sorted.isEmpty()) 0.0 else sorted[((sorted.size - 1) * p).toInt()]
                BenchResult(
                    model.id, lang, threads, clips.size, audioSec, latencies.sum(), loadSec,
                    errors.wer, errors.cer, pct(0.5), pct(0.95), sorted.lastOrNull() ?: 0.0,
                    rssAfterLoad, peak, thermalStart, probe.thermalStatus(), probe.thermalHeadroom(),
                    hypotheses = hyps,
                )
            } finally {
                engine.close()
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            BenchResult(model.id, lang, threads, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, peak,
                thermalStart, probe.thermalStatus(), probe.thermalHeadroom(), error = e.toString())
        } finally {
            sampler.cancel()
            clearCrashed()
        }
        peak = maxOf(peak, result.rssPeakMb)
        journal.parentFile?.mkdirs()
        journal.appendText(result.copy(rssPeakMb = peak).toJson().toString() + "\n")
        result
    }
}
