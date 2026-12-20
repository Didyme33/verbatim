package com.didyme.verbatim.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.didyme.verbatim.BenchViewModel
import com.didyme.verbatim.BuildConfig
import com.didyme.verbatim.ModelUi
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.engine.AudioDecoder
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.recorder.Recorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun mo(b: Long) = if (b >= 1e9) "%.1f Go".format(b / 1e9).replace('.', ',') else "%d Mo".format((b / 1e6).toLong())

// --- Import ---------------------------------------------------------------------------------

/** Fichier reçu (partage, « Ouvrir avec », bouton Importer) : on choisit la langue, puis on transcrit. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ImportSheet(uri: Uri, onDismiss: () -> Unit, onConfirm: (lang: String, auto: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    var lang by remember { mutableStateOf(prefs.settings.value.language) }
    var auto by remember { mutableStateOf(prefs.settings.value.autoLanguage) }
    val name = remember(uri) {
        runCatching { ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
            ?: uri.lastPathSegment ?: "Fichier"
    }
    var duration by remember(uri) { mutableStateOf<Double?>(null) }
    LaunchedEffect(uri) { duration = withContext(Dispatchers.IO) { AudioDecoder.duration(ctx, uri) } }
    val installed = remember { Recorder.get(ctx).installed() }
    val model = (if (auto) installed.firstOrNull { it.id == ModelChoice.AUTO } else null) ?: ModelChoice.final(lang, installed)
    val estimate = duration?.let { d -> model?.let { m -> ModelChoice.RTF[m.id]?.let { d * it } } }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Ink.Card, dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 16.dp).size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.Border)) }) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("Transcrire un fichier", style = Type.Title.copy(fontSize = 26.sp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.Paper).border(1.dp, Ink.Rule, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Ink.Highlight), contentAlignment = Alignment.Center) { Icon(Icons.Music, null, Modifier.size(20.dp), tint = Ink.Text) }
                Column(Modifier.weight(1f)) {
                    Text(name, style = Type.Ui.copy(fontWeight = FontWeight(500)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(duration?.let { if (it > 0) clock((it * 1000).toLong()) else "durée inconnue" } ?: "…", style = Type.Small.copy(fontSize = 12.sp))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Langue parlée", style = Type.Small)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Détecter", auto) { auto = true }
                    LANGUAGE_NAMES.forEach { (code, n) -> Pill(n, !auto && code == lang) { lang = code; auto = false } }
                }
            }
            Text(
                when {
                    model == null -> "Aucun modèle installé pour cette langue : seul l'audio sera importé."
                    estimate != null && estimate >= 60 -> "Transcription avec ${model.name}, environ %d minutes. Le fichier est copié dans Verbatim ; l'original n'est pas modifié.".format(Math.round(estimate / 60))
                    else -> "Transcription avec ${model.name}, moins d'une minute. Le fichier est copié dans Verbatim ; l'original n'est pas modifié."
                },
                style = Type.Small.copy(lineHeight = 20.sp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onDismiss, Modifier.weight(1f).height(52.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Ink.Border)) { Text("Annuler", color = Ink.Text) }
                Button({ onConfirm(lang, auto && installed.any { it.id == ModelChoice.AUTO }) }, Modifier.weight(2f).height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = Ink.Accent, contentColor = Ink.OnAccent)) { Text("Transcrire", fontSize = 15.sp) }
            }
        }
    }
}

// --- Langues --------------------------------------------------------------------------------

@Composable
fun LanguagesScreen(vm: BenchViewModel, onBack: () -> Unit, onLab: () -> Unit) {
    BackHandler(onBack = onBack)
    val models by vm.models.collectAsState()
    fun ui(id: String) = models.firstOrNull { it.spec.id == id }
    val used = models.filter { it.installed }.sumOf { it.spec.sizeBytes }
    var voiceSheet by remember { mutableStateOf<String?>(null) }
    voiceSheet?.let { VoiceSheet(it, vm, models) { voiceSheet = null } }
    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 32.dp)) {
        BareIconButton(Icons.Back, "Retour", onBack)
        Text("Langues", style = Type.Title, modifier = Modifier.padding(top = 8.dp))
        Text("Transcrire, traduire, lire à voix haute. Chaque élément s'installe à part ; tout reste sur le téléphone.", style = Type.Small.copy(fontSize = 14.sp, lineHeight = 21.sp), modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
        LANGUAGE_NAMES.forEach { (code, name) ->
            val asr = listOfNotNull(ModelChoice.liveCandidate(code, vm.catalog), ModelChoice.finalCandidate(code, vm.catalog)).distinctBy { it.id }.mapNotNull { ui(it.id) }
            val mt = if (code == "en") null else listOfNotNull(ui("bergamot-$code-en"), ui("bergamot-en-$code"))
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(name, style = Type.Body.copy(fontSize = 19.sp), modifier = Modifier.weight(1f))
                    QUALITY[code]?.let { Text(it, style = Type.Small.copy(fontSize = 12.sp)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Part("Transcription", asr, vm, Modifier.weight(1f))
                    Part("Traduction", mt, vm, Modifier.weight(1f))
                    VoicePart(code, models, Modifier.weight(1f)) { voiceSheet = code }
                }
            }
            HorizontalDivider(color = Ink.Rule)
        }
        models.firstOrNull { it.spec.id == com.didyme.verbatim.recorder.SummaryService.MODEL }?.let { m ->
            Card("Résumé · Gemma 4 E2B", m,
                "Résume un enregistrement après coup : réunion, note perso ou conversation, dans la langue de votre choix. Sur le GPU du téléphone, environ une minute.", vm)
        }
        models.firstOrNull { it.spec.id == com.didyme.verbatim.engine.Llm.ID }?.let { gemma ->
            Card("Précision maximale · TranslateGemma", gemma,
                "Retraduit un enregistrement après coup, d'une langue à l'autre sans passer par l'anglais. Plusieurs secondes par phrase : jamais en direct.", vm)
        }
        models.firstOrNull { it.spec.id == ModelChoice.MAX_PRECISION }?.let { cohere ->
            Card("Précision maximale · Cohere", cohere,
                "Transcription : environ trois fois moins d'erreurs que Parakeet, quatre à cinq fois plus lent. À lancer à la main depuis un enregistrement. Français, anglais, espagnol, allemand, italien, portugais, néerlandais, polonais.", vm)
        }
        Text("Espace utilisé par les modèles : ${mo(used)}", style = Type.Small.copy(fontSize = 12.sp), modifier = Modifier.padding(top = 18.dp))
        Text("Tous les modèles (Labo) →", style = Type.Small.copy(color = Ink.Accent), modifier = Modifier.padding(top = 10.dp).clickable(role = Role.Button, onClick = onLab).padding(vertical = 8.dp))
    }
}

/**
 * Un élément d'une langue (transcription, traduction, voix) : installé, à installer (taille de ce qui
 * manque, un appui installe tout), en cours. [uis] null = sans objet (l'anglais sert de pivot).
 */
@Composable
private fun Part(label: String, uis: List<ModelUi>?, vm: BenchViewModel, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = Type.Small.copy(fontSize = 12.sp))
        val todo = uis?.filterNot { it.installed }.orEmpty()
        val small = Type.Small.copy(fontSize = 12.sp)
        // Même marge que le lien « installer » (zone de toucher) : les états restent alignés.
        val pad = Modifier.padding(vertical = 6.dp)
        when {
            uis == null -> Text("langue pivot", style = small, modifier = pad)
            uis.isEmpty() -> Text("—", style = small, modifier = pad)
            todo.isEmpty() -> Text("installée", style = small.copy(color = Ink.Ok), modifier = pad)
            todo.any { it.downloading || it.queued } -> {
                val pct = 100 * todo.sumOf { it.present } / todo.sumOf { it.spec.sizeBytes }.coerceAtLeast(1)
                // Un appui arrête (variante autonome : le partiel est effacé).
                Text((if (todo.any { it.downloading }) "%d %%".format(pct) else "en attente") + " · arrêter", style = small.copy(color = Ink.Busy),
                    modifier = Modifier.clickable(role = Role.Button) { todo.forEach { vm.cancelDownload(it.spec) } }.padding(vertical = 6.dp))
            }
            else -> Text(
                (if (todo.any { it.present > 0 }) "reprendre · " else "installer · ") + mo(todo.sumOf { it.spec.sizeBytes - it.present }),
                style = small.copy(color = Ink.Accent),
                modifier = Modifier.clickable(role = Role.Button) { vm.download(todo.map { it.spec }) }.padding(vertical = 6.dp),
            )
        }
        todo.firstNotNullOfOrNull { it.error }?.let { Text(it, style = Type.Small.copy(fontSize = 11.sp, color = Ink.Busy), maxLines = 2) }
    }
}

/** Case « Voix » d'une langue : la voix choisie (ou ce qu'il faut installer) ; un appui ouvre le choix. */
@Composable
private fun VoicePart(lang: String, models: List<ModelUi>, modifier: Modifier, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val voice = remember { com.didyme.verbatim.recorder.VoiceService.get(ctx) }
    val settings by Prefs.get(ctx).settings.collectAsState()
    val chosen = remember(models, settings.voices) { voice.chosen(lang) }
    val espeak = models.firstOrNull { it.spec.id == com.didyme.verbatim.engine.Speech.ESPEAK }
    val ids = voice.voices(lang).map { it.id }.toSet()
    val busy = models.filter { (it.spec.id in ids || it == espeak) && (it.downloading || it.queued) }
    val small = Type.Small.copy(fontSize = 12.sp)
    Column(modifier.clickable(role = Role.Button, onClickLabel = "Choisir la voix", onClick = onOpen), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text("Voix", style = small)
        when {
            busy.isNotEmpty() -> {
                val pct = 100 * busy.sumOf { it.present } / busy.sumOf { it.spec.sizeBytes }.coerceAtLeast(1)
                Text(if (busy.any { it.downloading }) "%d %%".format(pct) else "en attente", style = small.copy(color = Ink.Busy), modifier = Modifier.padding(vertical = 6.dp))
            }
            chosen != null && espeak?.installed == true -> Text(chosen.name.substringBefore(" · "), style = small.copy(color = Ink.Ok), modifier = Modifier.padding(vertical = 6.dp))
            else -> Text("choisir · ${voice.voices(lang).size}", style = small.copy(color = Ink.Accent), modifier = Modifier.padding(vertical = 6.dp))
        }
    }
}

/** Les voix d'une langue : installer, choisir, écouter, supprimer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceSheet(lang: String, vm: BenchViewModel, models: List<ModelUi>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val voice = remember { com.didyme.verbatim.recorder.VoiceService.get(ctx) }
    val prefs = remember { Prefs.get(ctx) }
    val settings by prefs.settings.collectAsState()
    val speaking by voice.speaking.collectAsState()
    var previewing by remember { mutableStateOf<String?>(null) }
    val chosen = remember(models, settings.voices) { voice.chosen(lang) }
    val espeak = models.firstOrNull { it.spec.id == com.didyme.verbatim.engine.Speech.ESPEAK }
    DisposableEffect(Unit) { onDispose { voice.stop() } }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Ink.Card, dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 16.dp).size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.Border)) }) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Voix · ${LANGUAGE_NAMES[lang] ?: lang}", style = Type.Title.copy(fontSize = 26.sp))
            Text(
                "La voix choisie lit les traductions et parle en mode conversation." +
                    if (espeak?.installed != true) " Les données de prononciation (${mo(espeak?.spec?.sizeBytes ?: 0)}) s'installent avec la première voix." else "",
                style = Type.Small.copy(lineHeight = 20.sp), modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
            )
            voice.voices(lang).forEach { spec ->
                val m = models.firstOrNull { it.spec.id == spec.id } ?: return@forEach
                val selected = chosen?.id == spec.id
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(role = Role.RadioButton, enabled = m.installed) { prefs.update { it.copy(voices = it.voices + (lang to spec.id)) } }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(20.dp).clip(CircleShape).border(1.5.dp, if (selected) Ink.Accent else Ink.Border, CircleShape), contentAlignment = Alignment.Center) {
                        if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(Ink.Accent))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(spec.name, style = Type.Ui)
                        Text(mo(spec.sizeBytes) + if (spec.id == "piper-$lang") " · par défaut" else "", style = Type.Small.copy(fontSize = 12.sp))
                    }
                    when {
                        m.installed && espeak?.installed == true -> {
                            val playing = previewing == spec.id && speaking != null
                            Text(if (playing) "Arrêter" else "Écouter", style = Type.Small.copy(color = Ink.Accent),
                                modifier = Modifier.clickable(role = Role.Button) { if (playing) voice.stop() else { previewing = spec.id; voice.preview(spec) } }.padding(8.dp))
                            if (!selected) Text(if (com.didyme.verbatim.engine.ModelStore.get(ctx).isLocal(spec)) "Supprimer" else "Dans Réserve", style = Type.Small,
                                modifier = Modifier.clickable(role = Role.Button) { vm.delete(spec) }.padding(8.dp))
                        }
                        m.downloading || espeak?.downloading == true -> Text("%d %%".format((100 * m.present / spec.sizeBytes.coerceAtLeast(1)).toInt()), style = Type.Small.copy(color = Ink.Busy))
                        m.queued -> Text("en attente", style = Type.Small)
                        else -> Text("installer", style = Type.Small.copy(color = Ink.Accent),
                            modifier = Modifier.clickable(role = Role.Button) {
                                vm.download(listOfNotNull(espeak?.spec?.takeIf { !espeak.installed }, spec.takeIf { !m.installed }))
                            }.padding(8.dp))
                    }
                }
                m.error?.let { Text(it, style = Type.Small.copy(fontSize = 11.sp, color = Ink.Busy)) }
                HorizontalDivider(color = Ink.Rule)
            }
        }
    }
}

@Composable
private fun Card(title: String, m: ModelUi, text: String, vm: BenchViewModel) {
    Column(
        Modifier.padding(top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.Card).border(1.dp, Ink.Border, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row { Text(title, style = Type.Ui.copy(fontWeight = FontWeight(500)), modifier = Modifier.weight(1f)); Text(mo(m.spec.sizeBytes), style = Type.Time.copy(fontSize = 12.sp)) }
        Text(text, style = Type.Small.copy(lineHeight = 20.sp))
        InstallAction(m, vm)
    }
}

/**
 * Taux d'erreur par mot avec le modèle final. FR/EN/DE/PL/CS : mesuré ici (FLEURS, 20 phrases).
 * Autres : chiffre publié par NVIDIA pour Parakeet v3 (FLEURS, texte normalisé — plus flatteur :
 * NVIDIA donne 5 % en français là où on mesure 10 %).
 */
private val QUALITY = mapOf(
    "fr" to "≈ 10 % d'erreurs", "en" to "≈ 10 % d'erreurs", "de" to "≈ 6 % d'erreurs", "pl" to "≈ 9 % d'erreurs", "cs" to "≈ 25 % d'erreurs",
    "es" to "≈ 3 % (NVIDIA)", "it" to "≈ 3 % (NVIDIA)", "pt" to "≈ 5 % (NVIDIA)", "nl" to "≈ 7 % (NVIDIA)", "uk" to "≈ 7 % (NVIDIA)", "ru" to "≈ 6 % (NVIDIA)",
)

@Composable
private fun InstallAction(m: ModelUi, vm: BenchViewModel, compact: Boolean = false) {
    when {
        m.installed -> Text("installé", style = Type.Small.copy(fontSize = 12.sp, color = Ink.Ok))
        m.downloading || m.queued -> Text(
            (if (m.downloading) "%d %%".format((100 * m.present / m.spec.sizeBytes.coerceAtLeast(1)).toInt()) else "en attente") + " · arrêter",
            style = Type.Small.copy(fontSize = 12.sp, color = Ink.Busy),
            modifier = Modifier.clickable(role = Role.Button) { vm.cancelDownload(m.spec) }.padding(vertical = if (compact) 6.dp else 8.dp),
        )
        else -> Text(
            (if (m.present > 0) "reprendre · " else "installer · ") + mo(m.spec.sizeBytes),
            style = Type.Small.copy(fontSize = 12.sp, color = Ink.Accent),
            modifier = Modifier.clickable(role = Role.Button) { vm.download(m.spec) }.padding(vertical = if (compact) 6.dp else 8.dp),
        )
    }
    m.error?.let { Text(it, style = Type.Small.copy(fontSize = 11.sp, color = Ink.Busy)) }
}

// --- Réglages -------------------------------------------------------------------------------

@Composable
fun SettingsScreen(vm: BenchViewModel, onBack: () -> Unit, onLanguages: () -> Unit, onLab: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    val s by prefs.settings.collectAsState()
    val models by vm.models.collectAsState()
    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 32.dp)) {
        BareIconButton(Icons.Back, "Retour", onBack)
        Text("Réglages", style = Type.Title, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp))
        Section("Apparence")
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "Système", "light" to "Clair", "dark" to "Sombre").forEach { (k, label) ->
                Pill(label, s.theme == k) { prefs.update { it.copy(theme = k) } }
            }
        }
        HorizontalDivider(color = Ink.Rule)
        Section("Enregistrement")
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Langue parlée", style = Type.Ui, modifier = Modifier.weight(1f))
            LanguagePicker(s.language, s.autoLanguage) { l -> prefs.update { if (l == null) it.copy(autoLanguage = true) else it.copy(language = l, autoLanguage = false) } }
        }
        HorizontalDivider(color = Ink.Rule)
        Line("Qualité audio", "Opus 24 kbit/s mono, environ 11 Mo par heure", "Voix")
        Section("Transcription")
        Toggle("Transcription finale automatique", "Après chaque enregistrement ou import", s.autoFinal) { v -> prefs.update { it.copy(autoFinal = v) } }
        Toggle("Seulement en charge", "Garde la batterie pour les longs enregistrements", s.chargingOnly) { v -> prefs.update { it.copy(chargingOnly = v) } }
        Line("Langues et modèles", null, mo(models.filter { it.installed }.sumOf { it.spec.sizeBytes }), onLanguages)
        Section("Résumé")
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Calcul", style = Type.Ui, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("GPU", s.summaryGpu) { prefs.update { it.copy(summaryGpu = true) } }
                    Pill("CPU", !s.summaryGpu) { prefs.update { it.copy(summaryGpu = false) } }
                }
            }
            Text(
                if (s.summaryGpu) "Le plus rapide. Si un résumé échoue ou que des chiffres semblent altérés, passez en CPU."
                else "Plus lent, mais le plus sûr pour les chiffres. Prend environ 750 Mo de plus sur le téléphone.",
                style = Type.Small.copy(fontSize = 12.sp, lineHeight = 17.sp),
            )
        }
        HorizontalDivider(color = Ink.Rule)
        val kind = runCatching { com.didyme.verbatim.engine.SummaryKind.valueOf(s.summaryKind) }.getOrDefault(com.didyme.verbatim.engine.SummaryKind.MEETING)
        Line("Format proposé", null, kind.label) {
            val all = com.didyme.verbatim.engine.SummaryKind.entries
            prefs.update { it.copy(summaryKind = all[(all.indexOf(kind) + 1) % all.size].name) }
        }
        models.firstOrNull { it.spec.id == com.didyme.verbatim.recorder.SummaryService.MODEL }?.let { m ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Modèle", style = Type.Ui)
                    Text("Gemma 4 E2B" + (if (m.installed) ", installé · " else " · ") + mo(m.spec.sizeBytes), style = Type.Small.copy(fontSize = 12.sp))
                }
                if (m.installed) {
                    val local = com.didyme.verbatim.engine.ModelStore.get(ctx).isLocal(m.spec)
                    Text(if (local) "Supprimer" else "Gérer dans Réserve", style = Type.Small.copy(fontSize = 14.sp),
                        modifier = Modifier.clickable(role = Role.Button) {
                            vm.delete(m.spec)
                            if (local) java.io.File(ctx.noBackupFilesDir, "litertlm-cache").deleteRecursively()
                        }.padding(vertical = 8.dp))
                }
                else InstallAction(m, vm, compact = true)
            }
            HorizontalDivider(color = Ink.Rule)
        }
        Section("Modèles et réseau")
        if (!BuildConfig.AUTONOMOUS) {
            Line("Aucun accès au réseau", "Les modèles sont rangés dans Réserve, qui les télécharge et les prête. Verbatim n'a pas la permission Réseau : rien de ce que vous enregistrez ne peut quitter le téléphone.", null)
        } else {
            Line("Version autonome", "Verbatim télécharge ses modèles elle-même, depuis Hugging Face uniquement, et vérifie chaque fichier. Le réseau ne sert qu'à ça : rien de ce que vous enregistrez ne quitte le téléphone." +
                if (vm.viaReserve) " Réserve est installée : les nouveaux modèles passent par elle, partagés avec vos autres applis." else "", null)
        }
        if (vm.viaReserve) Line("Ouvrir Réserve", null, null) { vm.openReserve() }
        Section("Labo")
        Line("Banc d'essai", "Vitesse, mémoire, chauffe et précision des modèles", "Ouvrir", onLab)
        Line("Version", null, BuildConfig.VERSION_NAME)
    }
}

@Composable
private fun Section(t: String) = Text(t.uppercase(), style = Type.Overline, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))

@Composable
private fun Line(label: String, hint: String?, value: String?, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = Type.Ui)
            hint?.let { Text(it, style = Type.Small.copy(fontSize = 12.sp, lineHeight = 17.sp)) }
        }
        value?.let { Text(it, style = Type.Small.copy(fontSize = 14.sp)) }
    }
    HorizontalDivider(color = Ink.Rule)
}

@Composable
private fun Toggle(label: String, hint: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Switch) { onChange(!value) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = Type.Ui)
            Text(hint, style = Type.Small.copy(fontSize = 12.sp))
        }
        Switch(value, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Ink.Text, checkedThumbColor = Ink.Card, uncheckedTrackColor = Ink.Future, uncheckedThumbColor = Ink.Card, uncheckedBorderColor = Color.Transparent))
    }
    HorizontalDivider(color = Ink.Rule)
}
