package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import com.didyme.verbatim.engine.modelName
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.didyme.verbatim.BenchUi
import com.didyme.verbatim.BenchViewModel
import com.didyme.verbatim.FileUi
import com.didyme.verbatim.LiveUi
import com.didyme.verbatim.TranslateUi
import com.didyme.verbatim.SummaryUi
import com.didyme.verbatim.SUMMARY_MODELS
import com.didyme.verbatim.engine.SummaryKind
import com.didyme.verbatim.ModelUi
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.ModelSpec

private val Muted = Color(0xFF9A9AA2)
private fun mb(b: Long) = com.didyme.verbatim.sizeLabel(b)

@Composable
private fun Title(text: String, sub: String? = null) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        sub?.let { Text(it, color = Muted, fontSize = 13.sp) }
    }
}

@Composable
private fun <T> ChipRow(options: List<T>, selected: (T) -> Boolean, label: (T) -> String, onClick: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o -> FilterChip(selected = selected(o), onClick = { onClick(o) }, label = { Text(label(o)) }) }
    }
}

// ---------------------------------------------------------------------------------------

@Composable
fun ModelsScreen(vm: BenchViewModel, models: List<ModelUi>) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Title(L("Modèles", "Models"), L("Téléchargés depuis Hugging Face uniquement, vérifiés par SHA-256. Espace libre : ", "Downloaded from Hugging Face only, checked by SHA-256. Free space: ") + mb(vm.freeSpace()))
        }
        items(models.sortedBy { ModelChoice.rank(it.spec.id) }, key = { it.spec.id }) { m -> ModelCard(vm, m) }
    }
}

@Composable
private fun ModelCard(vm: BenchViewModel, m: ModelUi) {
    val s = m.spec
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(modelName(s.name), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(mb(s.sizeBytes), color = Muted, fontSize = 13.sp)
            }
            ModelChoice.verdict(s.id)?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp) }
            Text(
                buildString {
                    append(s.languages.joinToString(" ") { it.uppercase() })
                    append(if (s.forcedLanguage) L(" · langue forcée", " · set language") else L(" · langue détectée", " · detected language"))
                    if (s.streaming) append(" · streaming")
                },
                color = Muted, fontSize = 13.sp,
            )
            when {
                m.downloading -> {
                    LinearProgressIndicator(progress = { (m.present.toFloat() / s.sizeBytes).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${mb(m.present)} / ${mb(s.sizeBytes)}", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.cancelDownload(s) }) { Text(L("Annuler", "Cancel")) }
                    }
                }
                m.queued -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L("En file d'attente…", "Queued…"), color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.cancelDownload(s) }) { Text(L("Annuler", "Cancel")) }
                }
                m.installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L("✓ Installé", "✓ Installed"), color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.delete(s) }) { Text(if (com.didyme.verbatim.engine.ModelStore.get(androidx.compose.ui.platform.LocalContext.current).isLocal(s)) L("Supprimer", "Delete") else L("Gérer dans Réserve", "Manage in Réserve")) }
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (m.present > 0) L("Partiel : ", "Partial: ") + mb(m.present) else "", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Button(onClick = { vm.download(s) }) { Text(if (vm.viaReserve) L("Installer avec Réserve", "Install with Réserve") else L("Télécharger", "Download")) }
                }
            }
            m.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        }
    }
}

// ---------------------------------------------------------------------------------------

@Composable
fun BenchScreen(vm: BenchViewModel, ui: BenchUi, onCopy: () -> Unit, onShare: () -> Unit) {
    val installed = vm.installed()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Title(L("Banc d'essai", "Test bench"), L("Corpus FLEURS embarqué : 20 phrases par langue. Mesure vitesse, latence, mémoire, chauffe et WER.", "Built-in FLEURS corpus: 20 sentences per language. Measures speed, latency, memory, heat and WER."))
        vm.crashed?.let {
            Text(L("⚠ Le lancement précédent s'est interrompu pendant $it (plantage ou mémoire). Noté dans le rapport.", "⚠ The previous run stopped during $it (crash or memory). Noted in the report."), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        if (installed.isEmpty()) Text(L("Aucun modèle installé : onglet Modèles.", "No model installed: see the Models tab."), color = Muted)
        Text(L("Modèles", "Models"), fontWeight = FontWeight.Medium)
        installed.forEach { m ->
            val toggle = { c: Boolean -> vm.updateBench { it.copy(models = if (c) it.models + m.id else it.models - m.id) } }
            Row(Modifier.fillMaxWidth().clickable(enabled = !ui.running) { toggle(m.id !in ui.models) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = m.id in ui.models, enabled = !ui.running, onCheckedChange = toggle)
                Text(m.name)
            }
        }
        Text(L("Langues", "Languages"), fontWeight = FontWeight.Medium)
        ChipRow(LANGUAGE_NAMES.keys.toList(), { it in ui.langs }, { it.uppercase() }) { l ->
            if (!ui.running) vm.updateBench { it.copy(langs = if (l in it.langs) it.langs - l else it.langs + l) }
        }
        Text("Threads", fontWeight = FontWeight.Medium)
        ChipRow(listOf(1, 2, 4, 6, 8), { it in ui.threads }, { "$it" }) { t ->
            if (!ui.running) vm.updateBench { it.copy(threads = if (t in it.threads) it.threads - t else it.threads + t) }
        }
        Text(L("Phrases par langue", "Sentences per language"), fontWeight = FontWeight.Medium)
        ChipRow(listOf(5, 10, 20), { it == ui.clips }, { "$it" }) { n -> if (!ui.running) vm.updateBench { it.copy(clips = n) } }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.running) Button(onClick = vm::stopBench) { Text(L("Arrêter", "Stop")) }
            else Button(onClick = vm::runBench, enabled = ui.models.isNotEmpty() && ui.langs.isNotEmpty() && ui.threads.isNotEmpty()) { Text(L("Lancer", "Run")) }
            OutlinedButton(onClick = onCopy) { Text(L("Copier le rapport", "Copy the report")) }
            OutlinedButton(onClick = onShare) { Text(L("Partager", "Share")) }
        }
        if (ui.running) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (ui.progress.isNotEmpty()) Text(ui.progress, color = Muted, fontSize = 13.sp)

        if (ui.results.isNotEmpty()) {
            Text(L("Résultats", "Results"), fontWeight = FontWeight.Medium)
            ui.results.asReversed().forEach { r ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${r.model} · ${r.lang.uppercase()} · ${r.threads} threads", fontWeight = FontWeight.SemiBold)
                        if (r.error != null) Text(r.error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        else Text(
                            "RTF %.3f · latence p50 %.2f s / p95 %.2f s\nWER %.1f %% · CER %.1f %% · chargement %.1f s\nRAM %.0f → %.0f Mo · thermique %d→%d".format(
                                r.rtf, r.latencyP50, r.latencyP95, r.wer * 100, r.cer * 100, r.loadSec, r.rssAfterLoadMb, r.rssPeakMb, r.thermalStart, r.thermalEnd),
                            fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Muted,
                        )
                    }
                }
            }
            TextButton(onClick = vm::clearBench, enabled = !ui.running) { Text(L("Effacer les résultats", "Clear the results")) }
        }
    }
}

// ---------------------------------------------------------------------------------------

@Composable
private fun ModelPicker(vm: BenchViewModel, selected: String?, lang: String, threads: Int, enabled: Boolean,
                        onModel: (String) -> Unit, onLang: (String) -> Unit, onThreads: (Int) -> Unit) {
    val installed = vm.installed()
    if (installed.isEmpty()) { Text(L("Aucun modèle installé : onglet Modèles.", "No model installed: see the Models tab."), color = Muted); return }
    ChipRow(installed, { it.id == selected }, ModelSpec::name) { if (enabled) onModel(it.id) }
    val model = installed.firstOrNull { it.id == selected }
    ChipRow(model?.languages ?: LANGUAGE_NAMES.keys.toList(), { it == lang }, { LANGUAGE_NAMES[it] ?: it }) { if (enabled) onLang(it) }
    if (model != null && !model.forcedLanguage) Text(L("Ce modèle détecte la langue lui-même : le choix sert au suivi seulement.", "This model detects the language itself: the choice is only for tracking."), color = Muted, fontSize = 12.sp)
    ChipRow(listOf(1, 2, 4, 6, 8), { it == threads }, { "$it thr" }) { if (enabled) onThreads(it) }
}

@Composable
fun LiveScreen(vm: BenchViewModel, ui: LiveUi, onStart: () -> Unit) {
    val list = rememberLazyListState()
    val l = ui.live
    LaunchedEffect(l.lines.size, l.partial) { if (l.lines.isNotEmpty()) list.animateScrollToItem(l.lines.size) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title("Live", L("Parler normalement ; le texte arrive à chaque pause.", "Speak normally; the text arrives at each pause."))
        ModelPicker(vm, ui.model, ui.lang, ui.threads, !ui.running && !ui.loading,
            { m -> vm.updateLive { it.copy(model = m) } }, { g -> vm.updateLive { it.copy(lang = g) } }, { t -> vm.updateLive { it.copy(threads = t) } })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                ui.loading -> { CircularProgressIndicator(Modifier.size(24.dp)); Text(L("Chargement du modèle…", "Loading the model…")) }
                ui.running -> Button(onClick = vm::stopLive) { Text(L("■ Arrêter", "■ Stop")) }
                else -> Button(onClick = onStart, enabled = ui.model != null) { Text(L("● Enregistrer", "● Record")) }
            }
            if (ui.running || l.lines.isNotEmpty()) {
                Text(
                    L("%s  %s  RTF %.2f  file %d", "%s  %s  RTF %.2f  queue %d").format(
                        com.didyme.verbatim.BenchViewModel.clock(l.elapsedSec), if (l.speaking) "🟢" else "⚪", l.rtf, l.backlog),
                    fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Muted,
                )
            }
        }
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        HorizontalDivider()
        SelectionContainer(Modifier.weight(1f)) {
            LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(l.lines) { line ->
                    Column {
                        Text(line.text, fontSize = 17.sp)
                        Text("%s · +%.2f s".format(com.didyme.verbatim.BenchViewModel.clock(line.startSec), line.latencySec), color = Muted, fontSize = 11.sp)
                    }
                }
                if (l.partial.isNotEmpty()) item { Text(l.partial, fontSize = 17.sp, color = Muted) }
            }
        }
    }
}

@Composable
fun FileScreen(vm: BenchViewModel, ui: FileUi, onPick: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title(L("Fichier", "File"), L("Partager un audio vers Verbatim, ou le choisir ici.", "Share an audio file to Verbatim, or choose it here."))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPick, enabled = !ui.running) { Text(L("Choisir…", "Choose…")) }
            Text(ui.name.ifEmpty { L("Aucun fichier", "No file") }, color = Muted, fontSize = 13.sp, maxLines = 2)
        }
        ModelPicker(vm, ui.model, ui.lang, ui.threads, !ui.running,
            { m -> vm.updateFile { it.copy(model = m) } }, { g -> vm.updateFile { it.copy(lang = g) } }, { t -> vm.updateFile { it.copy(threads = t) } })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.running) Button(onClick = vm::stopFile) { Text(L("Arrêter", "Stop")) }
            else Button(onClick = vm::transcribeFile, enabled = ui.uri != null && ui.model != null) { Text(L("Transcrire", "Transcribe")) }
            if (ui.progress.isNotEmpty()) Text(ui.progress, color = Muted, fontSize = 13.sp)
        }
        if (ui.stats.isNotEmpty()) Text(ui.stats, color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        HorizontalDivider()
        SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text(ui.output, fontSize = 15.sp)
        }
    }
}

@Composable
fun TranslateScreen(vm: BenchViewModel, ui: TranslateUi) {
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title(L("Traduction", "Translation"), L("Une phrase par ligne. Bergamot passe par l'anglais pour les paires sans anglais ; TranslateGemma traduit en direct, lentement.", "One sentence per line. Bergamot goes through English for pairs without English; TranslateGemma translates directly, slowly."))
        ChipRow(listOf("bergamot", "gemma"), { it == ui.engine }, { if (it == "gemma") "TranslateGemma 4B" else "Bergamot" }) { e -> if (!ui.running) vm.updateTranslate { it.copy(engine = e) } }
        Text(L("De", "From"), fontWeight = FontWeight.Medium)
        ChipRow(LANGUAGE_NAMES.keys.toList(), { it == ui.src }, { it.uppercase() }) { l -> if (!ui.running) vm.updateTranslate { it.copy(src = l) } }
        Text(L("Vers", "To"), fontWeight = FontWeight.Medium)
        ChipRow(LANGUAGE_NAMES.keys.toList(), { it == ui.tgt }, { it.uppercase() }) { l -> if (!ui.running) vm.updateTranslate { it.copy(tgt = l) } }
        OutlinedTextField(ui.input, { v -> vm.updateTranslate { it.copy(input = v) } }, Modifier.fillMaxWidth().heightIn(min = 140.dp), enabled = !ui.running)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = vm::runTranslate, enabled = !ui.running && ui.src != ui.tgt) { Text(L("Traduire", "Translate")) }
            OutlinedButton(onClick = vm::speakTranslation, enabled = !ui.running && ui.output.isNotEmpty()) { Text(L("Lire", "Read")) }
            if (ui.running) CircularProgressIndicator(Modifier.size(24.dp))
        }
        if (ui.stats.isNotEmpty()) Text(ui.stats, color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        if (ui.speechStats.isNotEmpty()) Text(ui.speechStats, color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        HorizontalDivider()
        SelectionContainer { Text(ui.output, fontSize = 15.sp) }
    }
}

@Composable
fun SummaryScreen(vm: BenchViewModel, ui: SummaryUi, models: List<ModelUi>) {
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title(L("Résumé", "Summary"), L("Après coup, hors ligne, par un modèle de langue (llama.cpp, ou LiteRT-LM sur CPU ou GPU). Les longs textes sont résumés par parties, puis synthétisés.", "Afterwards, offline, by a language model (llama.cpp, or LiteRT-LM on CPU or GPU). Long texts are summarized in parts, then combined."))
        Text(L("Modèle", "Model"), fontWeight = FontWeight.Medium)
        val byId = models.associateBy { it.spec.id }
        ChipRow(SUMMARY_MODELS, { it == ui.model }, { id ->
            val m = byId[id]
            (m?.spec?.name ?: id) + if (m?.installed == true) "" else " · " + mb(m?.spec?.sizeBytes ?: 0) + L(" à installer", " to install")
        }) { id -> if (!ui.running) vm.updateSummary { it.copy(model = id) } }
        if (byId[ui.model]?.spec?.engine == "litert") {
            ChipRow(listOf(true, false), { it == ui.gpu }, { if (it) "GPU" else "CPU" }) { g -> if (!ui.running) vm.updateSummary { it.copy(gpu = g) } }
        }
        Text(L("Texte", "Text"), fontWeight = FontWeight.Medium)
        ChipRow(listOf<Long?>(null) + ui.recordings.take(20).map { it.id }, { it == ui.recordingId }, { id ->
            ui.recordings.firstOrNull { it.id == id }?.let { r -> "${r.title} · %.0f min".format(r.durationMs / 60000.0) } ?: L("Texte collé", "Pasted text")
        }) { id -> if (!ui.running) vm.updateSummary { it.copy(recordingId = id) } }
        if (ui.recordingId == null) {
            OutlinedTextField(ui.input, { v -> vm.updateSummary { it.copy(input = v) } }, Modifier.fillMaxWidth().heightIn(min = 120.dp),
                enabled = !ui.running, placeholder = { Text(L("Un paragraphe par ligne", "One paragraph per line")) })
        }
        Text("Format", fontWeight = FontWeight.Medium)
        ChipRow(SummaryKind.entries, { it == ui.kind }, { it.label }) { k -> if (!ui.running) vm.updateSummary { it.copy(kind = k) } }
        Text(L("Langue du résumé", "Summary language"), fontWeight = FontWeight.Medium)
        ChipRow(listOf<String?>(null) + LANGUAGE_NAMES.keys, { it == ui.lang }, { it?.uppercase() ?: L("Celle du texte", "Same as the text") }) { l -> if (!ui.running) vm.updateSummary { it.copy(lang = l) } }
        Text(L("Contexte (jetons)", "Context (tokens)"), fontWeight = FontWeight.Medium)
        ChipRow(listOf(4096, 8192, 16384), { it == ui.context }, { "${it / 1024} k" }) { c -> if (!ui.running) vm.updateSummary { it.copy(context = c) } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!ui.running) Button(onClick = vm::runSummary, enabled = ui.recordingId != null || ui.input.isNotBlank()) { Text(L("Résumer", "Summarize")) }
            else OutlinedButton(onClick = vm::stopSummary) { Text(L("Arrêter", "Stop")) }
            if (ui.running) CircularProgressIndicator(Modifier.size(24.dp))
            if (ui.progress.isNotEmpty()) Text(ui.progress, color = Muted, fontSize = 13.sp)
        }
        if (ui.stats.isNotEmpty()) Text(ui.stats, color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        HorizontalDivider()
        SelectionContainer { Text(ui.output, fontSize = 15.sp) }
    }
}
