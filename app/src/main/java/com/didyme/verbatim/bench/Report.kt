package com.didyme.verbatim.bench

import com.didyme.verbatim.BuildConfig

/** Rapport texte à copier-coller : c'est le seul retour terrain du Pixel. */
object Report {
    fun build(device: String, results: List<BenchResult>, hostWer: (BenchResult) -> Double?, extra: List<String>): String = buildString {
        appendLine("# Verbatim ${BuildConfig.VERSION_NAME} — banc d'essai")
        appendLine(device)
        appendLine()
        appendLine("RTF = temps de calcul / durée audio (< 1 : plus rapide que la parole).")
        appendLine("Latence = calcul d'une phrase après sa fin (p50 / p95 / max, s). WER hôte = même modèle sur PC, mêmes phrases.")
        appendLine("Thermique : 0 aucun … 3 sévère ; marge = headroom en fin de mesure (1,0 = bridage).")
        appendLine()
        appendLine("| modèle | langue | thr | RTF | latence p50/p95/max | WER | WER hôte | CER | charge | RSS chargé/pic | therm. | marge |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|")
        for (r in results) {
            if (r.error != null) {
                appendLine("| ${r.model} | ${r.lang} | ${r.threads} | ÉCHEC : ${r.error.take(160)} ||||||||| ")
                continue
            }
            val host = hostWer(r)
            appendLine(
                "| ${r.model} | ${r.lang} | ${r.threads} | %.3f | %.2f / %.2f / %.2f | %.1f %% | %s | %.1f %% | %.1f s | %.0f / %.0f Mo | %d→%d | %.2f |".format(
                    r.rtf, r.latencyP50, r.latencyP95, r.latencyMax, r.wer * 100,
                    host?.let { "%.1f %%".format(it * 100) } ?: "—", r.cer * 100, r.loadSec,
                    r.rssAfterLoadMb, r.rssPeakMb, r.thermalStart, r.thermalEnd, r.headroomEnd,
                ),
            )
        }
        // Écart avec l'hôte : même modèle, même audio → le texte devrait être (presque) identique.
        val drift = results.filter { r -> r.error == null && hostWer(r)?.let { kotlin.math.abs(it - r.wer) > 0.01 } == true }
        if (drift.isNotEmpty()) {
            appendLine()
            appendLine("## Écarts avec l'hôte (> 1 point de WER)")
            for (r in drift) {
                appendLine("${r.model}/${r.lang}/${r.threads}t :")
                r.hypotheses.take(3).forEach { (id, h) -> appendLine("  $id : $h") }
            }
        }
        if (extra.isNotEmpty()) {
            appendLine()
            extra.forEach { appendLine(it) }
        }
    }
}
