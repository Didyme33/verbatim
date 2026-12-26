package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import com.didyme.verbatim.Lang
import com.didyme.verbatim.sizeLabel
import com.didyme.verbatim.engine.modelName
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
import com.didyme.verbatim.engine.ChipGemma
import com.didyme.verbatim.engine.Translator
import androidx.compose.foundation.selection.selectable
import com.didyme.verbatim.engine.AudioDecoder
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.recorder.Recorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun mo(b: Long) = sizeLabel(b)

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
            ?: uri.lastPathSegment ?: L("Fichier", "File")
    }
    var duration by remember(uri) { mutableStateOf<Double?>(null) }
    LaunchedEffect(uri) { duration = withContext(Dispatchers.IO) { AudioDecoder.duration(ctx, uri) } }
    val installed = remember { Recorder.get(ctx).installed() }
    val model = (if (auto) installed.firstOrNull { it.id == ModelChoice.AUTO } else null) ?: ModelChoice.final(lang, installed)
    val estimate = duration?.let { d -> model?.let { m -> ModelChoice.RTF[m.id]?.let { d * it } } }

    // Ouverte en entier : avec 13 langues, « Transcrire » tombait sous le bord de l'écran.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.Card, dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 16.dp).size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.Border)) }) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(L("Transcrire un fichier", "Transcribe a file"), style = Type.Title.copy(fontSize = 26.sp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.Paper).border(1.dp, Ink.Rule, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Ink.Highlight), contentAlignment = Alignment.Center) { Icon(Icons.Music, null, Modifier.size(20.dp), tint = Ink.Text) }
                Column(Modifier.weight(1f)) {
                    Text(name, style = Type.Ui.copy(fontWeight = FontWeight(500)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(duration?.let { if (it > 0) clock((it * 1000).toLong()) else L("durée inconnue", "unknown length") } ?: "…", style = Type.Small.copy(fontSize = 12.sp))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(L("Langue parlée", "Spoken language"), style = Type.Small)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(L("Détecter", "Detect"), auto) { auto = true }
                    LANGUAGE_NAMES.forEach { (code, n) -> Pill(n, !auto && code == lang) { lang = code; auto = false } }
                }
            }
            Text(
                when {
                    model == null -> L("Aucun modèle installé pour cette langue : seul l'audio sera importé.", "No model installed for this language: only the audio will be imported.")
                    estimate != null && estimate >= 60 -> L("Transcription avec ${model.name}, environ %d minutes. Le fichier est copié dans Verbatim ; l'original n'est pas modifié.",
                        "Transcription with ${model.name}, about %d minutes. The file is copied into Verbatim; the original is left untouched.").format(Math.round(estimate / 60))
                    else -> L("Transcription avec ${model.name}, moins d'une minute. Le fichier est copié dans Verbatim ; l'original n'est pas modifié.",
                        "Transcription with ${model.name}, under a minute. The file is copied into Verbatim; the original is left untouched.")
                },
                style = Type.Small.copy(lineHeight = 20.sp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onDismiss, Modifier.weight(1f).height(52.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Ink.Border)) { Text(L("Annuler", "Cancel"), color = Ink.Text) }
                Button({ onConfirm(lang, auto && installed.any { it.id == ModelChoice.AUTO }) }, Modifier.weight(2f).height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = Ink.Accent, contentColor = Ink.OnAccent)) { Text(L("Transcrire", "Transcribe"), fontSize = 15.sp) }
            }
        }
    }
}

// --- Langues --------------------------------------------------------------------------------

@Composable
fun LanguagesScreen(vm: BenchViewModel, onBack: () -> Unit, onLab: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val models by vm.models.collectAsState()
    fun ui(id: String) = models.firstOrNull { it.spec.id == id }
    val used = models.filter { it.installed }.sumOf { it.spec.sizeBytes }
    var voiceSheet by remember { mutableStateOf<String?>(null) }
    voiceSheet?.let { VoiceSheet(it, vm, models) { voiceSheet = null } }
    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 32.dp)) {
        BareIconButton(Icons.Back, L("Retour", "Back"), onBack)
        Text(L("Langues", "Languages"), style = Type.Title, modifier = Modifier.padding(top = 8.dp))
        Text(L("Transcrire, traduire, lire à voix haute. Chaque élément s'installe à part ; tout reste sur le téléphone.",
            "Transcribe, translate, read aloud. Each part installs separately; everything stays on the phone."), style = Type.Small.copy(fontSize = 14.sp, lineHeight = 21.sp), modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
        LANGUAGE_NAMES.forEach { (code, name) ->
            val asr = listOfNotNull(ModelChoice.liveCandidate(code, vm.catalog), ModelChoice.finalCandidate(code, vm.catalog)).distinctBy { it.id }.mapNotNull { ui(it.id) }
            val mt = if (code == "en") null else listOfNotNull(ui("bergamot-$code-en"), ui("bergamot-en-$code"))
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(name, style = Type.Body.copy(fontSize = 19.sp), modifier = Modifier.weight(1f))
                    quality(code)?.let { Text(it, style = Type.Small.copy(fontSize = 12.sp)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Part(L("Transcription", "Transcription"), asr, vm, Modifier.weight(1f))
                    Part(L("Traduction", "Translation"), mt, vm, Modifier.weight(1f))
                    VoicePart(code, models, Modifier.weight(1f)) { voiceSheet = code }
                }
            }
            HorizontalDivider(color = Ink.Rule)
        }
        models.firstOrNull { it.spec.id == com.didyme.verbatim.recorder.SummaryService.MODEL }?.let { m ->
            Card(L("Résumé et traduction · Gemma 4 E2B", "Summary and translation · Gemma 4 E2B"), m,
                L("Résume un enregistrement après coup : réunion, note perso ou conversation, dans la langue de votre choix. Reprend aussi, phrase par phrase, les traductions de Bergamot.",
                    "Summarizes a recording afterwards: meeting, personal note or conversation, in the language of your choice. Also improves Bergamot's translations, sentence by sentence."), vm)
        }
        models.firstOrNull { it.spec.id == ChipGemma.ID && (it.installed || com.didyme.verbatim.engine.ModelStore.get(ctx).canInstall(it.spec)) }?.let { m ->
            Card(L("Traduction et résumé · Gemma, Tensor G6", "Translation and summary · Gemma, Tensor G6"), m,
                L("Le même Gemma, préparé pour la puce Tensor G6 de ce téléphone : il traduit les enregistrements et les conversations, et écrit les résumés. Voir les Réglages.",
                    "The same Gemma, prepared for this phone's Tensor G6 chip: it translates recordings and conversations, and writes the summaries. See Settings."), vm)
        }
        models.firstOrNull { it.spec.id == com.didyme.verbatim.engine.Llm.ID }?.let { gemma ->
            Card(L("Précision maximale · TranslateGemma", "Maximum accuracy · TranslateGemma"), gemma,
                L("Retraduit un enregistrement après coup, d'une langue à l'autre sans passer par l'anglais. Plusieurs secondes par phrase. Il peut aussi traduire les conversations : voir les Réglages.",
                    "Retranslates a recording afterwards, directly from one language to another without going through English. Several seconds per sentence. It can also translate conversations: see Settings."), vm)
        }
        models.firstOrNull { it.spec.id == ModelChoice.MAX_PRECISION }?.let { cohere ->
            Card(L("Précision maximale · Cohere", "Maximum accuracy · Cohere"), cohere,
                L("Transcription : environ trois fois moins d'erreurs que Parakeet, quatre à cinq fois plus lent. À lancer à la main depuis un enregistrement. Français, anglais, espagnol, allemand, italien, portugais, néerlandais, polonais.",
                    "Transcription with about three times fewer errors than Parakeet, but four to five times slower. Started by hand from a recording. French, English, Spanish, German, Italian, Portuguese, Dutch, Polish."), vm)
        }
        Text(L("Espace utilisé par les modèles : ", "Space used by models: ") + mo(used), style = Type.Small.copy(fontSize = 12.sp), modifier = Modifier.padding(top = 18.dp))
        Text(L("Tous les modèles (Labo) →", "All models (Lab) →"), style = Type.Small.copy(color = Ink.Accent), modifier = Modifier.padding(top = 10.dp).clickable(role = Role.Button, onClick = onLab).padding(vertical = 8.dp))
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
            uis == null -> Text(L("langue pivot", "pivot language"), style = small, modifier = pad)
            uis.isEmpty() -> Text("—", style = small, modifier = pad)
            todo.isEmpty() -> Text(L("installée", "installed"), style = small.copy(color = Ink.Ok), modifier = pad)
            todo.any { it.downloading || it.queued } -> {
                val pct = 100 * todo.sumOf { it.present } / todo.sumOf { it.spec.sizeBytes }.coerceAtLeast(1)
                // Un appui arrête (variante autonome : le partiel est effacé).
                Text((if (todo.any { it.downloading }) "%d %%".format(pct) else L("en attente", "waiting")) + L(" · arrêter", " · stop"), style = small.copy(color = Ink.Busy),
                    modifier = Modifier.clickable(role = Role.Button) { todo.forEach { vm.cancelDownload(it.spec) } }.padding(vertical = 6.dp))
            }
            else -> Text(
                (if (todo.any { it.present > 0 }) L("reprendre · ", "resume · ") else L("installer · ", "install · ")) + mo(todo.sumOf { it.spec.sizeBytes - it.present }),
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
    Column(modifier.clickable(role = Role.Button, onClickLabel = L("Choisir la voix", "Choose the voice"), onClick = onOpen), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(L("Voix", "Voice"), style = small)
        when {
            busy.isNotEmpty() -> {
                val pct = 100 * busy.sumOf { it.present } / busy.sumOf { it.spec.sizeBytes }.coerceAtLeast(1)
                Text(if (busy.any { it.downloading }) "%d %%".format(pct) else L("en attente", "waiting"), style = small.copy(color = Ink.Busy), modifier = Modifier.padding(vertical = 6.dp))
            }
            chosen != null && (espeak?.installed == true || !com.didyme.verbatim.engine.Speech.needsEspeak(chosen)) -> Text(modelName(chosen.name).substringBefore(" · "), style = small.copy(color = Ink.Ok), modifier = Modifier.padding(vertical = 6.dp))
            else -> Text(L("choisir · ", "choose · ") + voice.voices(lang).size, style = small.copy(color = Ink.Accent), modifier = Modifier.padding(vertical = 6.dp))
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
    // Les voix chinoises ont leur propre lexique : rien d'autre à installer.
    val espeak = models.firstOrNull { it.spec.id == com.didyme.verbatim.engine.Speech.ESPEAK }?.takeIf { voice.voices(lang).any(com.didyme.verbatim.engine.Speech::needsEspeak) }
    DisposableEffect(Unit) { onDispose { voice.stop() } }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Ink.Card, dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 16.dp).size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.Border)) }) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(L("Voix · ", "Voices · ") + (LANGUAGE_NAMES[lang] ?: lang), style = Type.Title.copy(fontSize = 26.sp))
            Text(
                L("La voix choisie lit les traductions et parle en mode conversation.", "The chosen voice reads translations and speaks in conversation mode.") +
                    if (espeak?.installed == false) L(" Les données de prononciation (${mo(espeak?.spec?.sizeBytes ?: 0)}) s'installent avec la première voix.",
                        " The pronunciation data (${mo(espeak?.spec?.sizeBytes ?: 0)}) installs with the first voice.") else "",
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
                        Text(modelName(spec.name), style = Type.Ui)
                        Text(mo(spec.sizeBytes) + if (spec.id == "piper-$lang") L(" · par défaut", " · default") else "", style = Type.Small.copy(fontSize = 12.sp))
                    }
                    when {
                        m.installed && espeak?.installed != false -> {
                            val playing = previewing == spec.id && speaking != null
                            Text(if (playing) L("Arrêter", "Stop") else L("Écouter", "Listen"), style = Type.Small.copy(color = Ink.Accent),
                                modifier = Modifier.clickable(role = Role.Button) { if (playing) voice.stop() else { previewing = spec.id; voice.preview(spec) } }.padding(8.dp))
                            if (!selected) Text(if (com.didyme.verbatim.engine.ModelStore.get(ctx).isLocal(spec)) L("Supprimer", "Delete") else L("Dans Réserve", "In Réserve"), style = Type.Small,
                                modifier = Modifier.clickable(role = Role.Button) { vm.delete(spec) }.padding(8.dp))
                        }
                        m.downloading || espeak?.downloading == true -> Text("%d %%".format((100 * m.present / spec.sizeBytes.coerceAtLeast(1)).toInt()), style = Type.Small.copy(color = Ink.Busy))
                        m.queued -> Text(L("en attente", "waiting"), style = Type.Small)
                        else -> Text(L("installer", "install"), style = Type.Small.copy(color = Ink.Accent),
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
 * Taux d'erreur par mot avec le modèle final. FR/EN/DE/PL/CS : mesuré ici (FLEURS, 20 phrases ; SK : 100).
 * Autres : chiffre publié par NVIDIA pour Parakeet v3 (FLEURS, texte normalisé — plus flatteur :
 * NVIDIA donne 5 % en français là où on mesure 10 %).
 */
private val MEASURED = mapOf("fr" to 10, "en" to 10, "de" to 6, "pl" to 9, "cs" to 25, "sk" to 19)
/** En chinois, écrit sans espaces, on compte les caractères et non les mots. */
private const val CHINESE_ERRORS = 7
private val NVIDIA = mapOf("es" to 3, "it" to 3, "pt" to 5, "nl" to 7, "uk" to 7, "ru" to 6)

private fun quality(lang: String): String? =
    if (lang == "zh") L("≈ $CHINESE_ERRORS % de caractères faux", "≈ $CHINESE_ERRORS% wrong characters")
    else MEASURED[lang]?.let { L("≈ $it % d'erreurs", "≈ $it% errors") } ?: NVIDIA[lang]?.let { L("≈ $it % (NVIDIA)", "≈ $it% (NVIDIA)") }

@Composable
private fun InstallAction(m: ModelUi, vm: BenchViewModel, compact: Boolean = false) {
    when {
        m.installed -> Text(L("installé", "installed"), style = Type.Small.copy(fontSize = 12.sp, color = Ink.Ok))
        m.downloading || m.queued -> Text(
            (if (m.downloading) "%d %%".format((100 * m.present / m.spec.sizeBytes.coerceAtLeast(1)).toInt()) else L("en attente", "waiting")) + L(" · arrêter", " · stop"),
            style = Type.Small.copy(fontSize = 12.sp, color = Ink.Busy),
            modifier = Modifier.clickable(role = Role.Button) { vm.cancelDownload(m.spec) }.padding(vertical = if (compact) 6.dp else 8.dp),
        )
        else -> Text(
            (if (m.present > 0) L("reprendre · ", "resume · ") else L("installer · ", "install · ")) + mo(m.spec.sizeBytes),
            style = Type.Small.copy(fontSize = 12.sp, color = Ink.Accent),
            modifier = Modifier.clickable(role = Role.Button) { vm.download(m.spec) }.padding(vertical = if (compact) 6.dp else 8.dp),
        )
    }
    m.error?.let { Text(it, style = Type.Small.copy(fontSize = 11.sp, color = Ink.Busy)) }
}

/** Un de ceux qui peuvent traduire les conversations ; pas encore installé, il mène à l'écran Langues. */
@Composable
private fun Choice(t: Translator, chosen: Translator, m: ModelUi?, text: String, enabled: Boolean, onInstall: () -> Unit, onPick: (Translator) -> Unit) =
    Choice(t.label, text, t == chosen, m, enabled, onInstall) { onPick(t) }

/** Une ligne à cocher ; [m] : le modèle qu'elle demande, proposé à l'installation s'il manque. */
@Composable
private fun Choice(title: String, text: String, on: Boolean, m: ModelUi?, enabled: Boolean, onInstall: () -> Unit, onPick: () -> Unit) {
    val missing = m != null && !m.installed
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .then(if (missing) Modifier.clickable(role = Role.Button, onClick = onInstall) else Modifier.selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = onPick))
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = Type.Ui.copy(color = if (enabled) Ink.Text else Ink.Muted))
            Text(text, style = Type.Small.copy(fontSize = 12.sp, lineHeight = 17.sp))
            if (missing) Text(L("À installer · ", "To install · ") + mo(m!!.spec.sizeBytes) + " →", style = Type.Small.copy(fontSize = 12.sp, color = Ink.Accent))
        }
        if (!missing) Box(Modifier.size(20.dp).clip(CircleShape).border(1.5.dp, if (on) Ink.Text else Ink.Border, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(Ink.Text))
        }
    }
    HorizontalDivider(color = Ink.Rule)
}

// --- Réglages -------------------------------------------------------------------------------

@Composable
fun SettingsScreen(vm: BenchViewModel, onBack: () -> Unit, onLanguages: () -> Unit, onLab: () -> Unit, onCaptions: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    val s by prefs.settings.collectAsState()
    val models by vm.models.collectAsState()
    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 32.dp)) {
        BareIconButton(Icons.Back, L("Retour", "Back"), onBack)
        Text(L("Réglages", "Settings"), style = Type.Title, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp))
        Section(L("Apparence", "Appearance"))
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to L("Système", "System"), "light" to L("Clair", "Light"), "dark" to L("Sombre", "Dark")).forEach { (k, label) ->
                Pill(label, s.theme == k) { prefs.update { it.copy(theme = k) } }
            }
        }
        HorizontalDivider(color = Ink.Rule)
        Section(L("Langue de l'interface", "App language"))
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val choice = Lang.parse(s.uiLang)
            // « Téléphone » dit ce qu'il donne ici : français ou anglais.
            listOf(
                Lang.Choice.AUTO to L("Téléphone", "Phone") + if (Lang.system() == "fr") " · FR" else " · EN",
                Lang.Choice.FR to "Français", Lang.Choice.EN to "English",
            ).forEach { (c, label) -> Pill(label, choice == c) { prefs.update { it.copy(uiLang = c.code) } } }
        }
        HorizontalDivider(color = Ink.Rule)
        Section(L("Enregistrement", "Recording"))
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(L("Langue parlée", "Spoken language"), style = Type.Ui, modifier = Modifier.weight(1f))
            LanguagePicker(s.language, s.autoLanguage) { l -> prefs.update { if (l == null) it.copy(autoLanguage = true) else it.copy(language = l, autoLanguage = false) } }
        }
        HorizontalDivider(color = Ink.Rule)
        Line(L("Qualité audio", "Audio quality"), L("Opus 24 kbit/s mono, environ 11 Mo par heure", "Opus 24 kbit/s mono, about 11 MB per hour"), L("Voix", "Voice"))
        Section(L("Sous-titres", "Captions"))
        Line(L("Aspect et position", "Look and position"), L("Le son des autres applis, sous-titré par-dessus elles", "The sound of other apps, captioned over them"), L("Régler", "Adjust"), onCaptions)
        Section(L("Transcription", "Transcription"))
        Toggle(L("Transcription finale automatique", "Automatic final transcription"), L("Après chaque enregistrement ou import", "After each recording or import"), s.autoFinal) { v -> prefs.update { it.copy(autoFinal = v) } }
        Toggle(L("Seulement en charge", "Only while charging"), L("Garde la batterie pour les longs enregistrements", "Saves battery for long recordings"), s.chargingOnly) { v -> prefs.update { it.copy(chargingOnly = v) } }
        Line(L("Langues et modèles", "Languages and models"), null, mo(models.filter { it.installed }.sumOf { it.spec.sizeBytes }), onLanguages)
        val translation = remember { com.didyme.verbatim.recorder.TranslationService.get(ctx) }
        val chip = models.firstOrNull { it.spec.id == ChipGemma.ID && (it.installed || translation.store.canInstall(it.spec)) }
        val precise = models.firstOrNull { it.spec.id == com.didyme.verbatim.engine.Llm.ID }
        val plain = models.firstOrNull { it.spec.id == com.didyme.verbatim.recorder.SummaryService.MODEL }
        // Au moins un des deux Gemma est là : lui seul peut reprendre les traductions. Sinon, on propose le meilleur pour ce téléphone.
        val gemma = listOfNotNull(chip, plain).let { all -> all.firstOrNull { it.installed } ?: all.firstOrNull() }
        gemma?.let { m ->
            Section(L("Traduction", "Translation"))
            val first = m.installed && s.gemmaFirst
            Choice(L("Gemma d'abord", "Gemma first"),
                L("Bergamot s'affiche tout de suite, puis Gemma remplace phrase par phrase", "Bergamot shows up at once, then Gemma replaces it sentence by sentence") +
                    (if (chip != null) L(". Sur le Tensor G6 si possible, sinon le Gemma ordinaire.", ". On the Tensor G6 when possible, otherwise the ordinary Gemma.") else ".") +
                    L(" Bergamot garde le tchèque, le slovaque et ce qui part vers l'ukrainien : il y est meilleur.", " Bergamot keeps Czech, Slovak and anything into Ukrainian, where it does better."),
                first, m, enabled = true, onLanguages) { prefs.update { it.copy(gemmaFirst = true) } }
            Choice(L("Bergamot seul", "Bergamot only"), L("Le plus rapide et le plus léger. Passe par l'anglais pour la plupart des langues.", "The fastest and lightest. Goes through English for most languages."),
                !first, null, enabled = true, onLanguages) { prefs.update { it.copy(gemmaFirst = false) } }
        }
        // Le Gemma ordinaire traduit les conversations tant que celui du Tensor G6 n'est pas installé.
        val ordinary = plain?.takeIf { it.installed && chip?.installed != true }
        if (chip != null || precise?.installed == true || ordinary != null) {
            Section("Conversation")
            Text(L("Qui traduit au début. On peut changer pendant la conversation.", "Who translates at first. You can switch during the conversation.") +
                    (if (chip != null || ordinary != null) L(" En tchèque, en slovaque et en ukrainien, Bergamot remplace Gemma au début.", " In Czech, Slovak and Ukrainian, Bergamot starts instead of Gemma.") else ""),
                style = Type.Small.copy(lineHeight = 19.sp), modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
            val chosen = Translator.of(s.talkEngine).takeIf { it in translation.translators() } ?: Translator.BERGAMOT
            fun pick(t: Translator) = prefs.update { it.copy(talkEngine = t.code) }
            chip?.let { m ->
                val blocked = m.installed && translation.chipBlocked()
                Choice(Translator.CHIP, chosen, m,
                    if (blocked) L("Mis de côté après deux arrêts brutaux. Il sera réessayé demain.", "Set aside after two crashes. It will be tried again tomorrow.")
                    else L("Répond vite, sans passer par l'anglais. Occupe environ 1,3 Go de mémoire.", "Answers fast, without going through English. Uses about 1.3 GB of memory."),
                    enabled = !blocked, onLanguages, ::pick)
            }
            ordinary?.let { m ->
                Choice("Gemma", L("Le Gemma ordinaire, sur le processeur. Traduit sans passer par l'anglais, plus lentement que Bergamot.", "The regular Gemma, on the processor. Translates without going through English, more slowly than Bergamot."),
                    chosen == Translator.CHIP, m, enabled = true, onLanguages) { pick(Translator.CHIP) }
            }
            precise?.let { m ->
                Choice(Translator.GEMMA, chosen, m, L("Fait pour traduire, mais plus lent. Occupe environ 2,5 Go de mémoire.", "Made for translation, but slower. Uses about 2.5 GB of memory."), enabled = true, onLanguages, ::pick)
            }
            Choice(Translator.BERGAMOT, chosen, null, L("Le plus léger. Passe par l'anglais pour la plupart des langues.", "The lightest. Goes through English for most languages."), enabled = true, onLanguages, ::pick)
        }
        Section(L("Résumé", "Summary"))
        val blocked = chip?.installed == true && translation.chipBlocked()
        // Avec le seul Gemma du Tensor G6, les deux autres choix demandent d'installer l'ordinaire.
        val other = plain.takeIf { chip?.installed == true }
        val onChip = chip?.installed == true && !blocked && (s.summaryChip || plain?.installed != true)
        chip?.let { m ->
            Choice("Tensor G6",
                if (blocked) L("Mis de côté après deux arrêts brutaux. Il sera réessayé demain.", "Set aside after two crashes. It will be tried again tomorrow.")
                else L("Les longs textes sont lus en plusieurs parties. En cas d'échec, le Gemma ordinaire prend la suite.", "Long texts are read in several parts. If it fails, the ordinary Gemma takes over."),
                onChip, m, enabled = !blocked, onLanguages) { prefs.update { it.copy(summaryChip = true) } }
        }
        Choice(L("Gemma, puce graphique (GPU)", "Gemma, graphics chip (GPU)"),
            L("Lit de plus longs passages d'un coup. Si des chiffres semblent altérés, passez au processeur.", "Reads longer passages at once. If figures look wrong, switch to the processor."),
            !onChip && s.summaryGpu, other, enabled = true, onLanguages) { prefs.update { it.copy(summaryChip = false, summaryGpu = true) } }
        Choice(L("Gemma, processeur (CPU)", "Gemma, processor (CPU)"),
            L("Plus lent, mais le plus sûr pour les chiffres. Prend environ 750 Mo de plus sur le téléphone.", "Slower, but the safest for figures. Takes about 750 MB more on the phone."),
            !onChip && !s.summaryGpu, other, enabled = true, onLanguages) { prefs.update { it.copy(summaryChip = false, summaryGpu = false) } }
        val kind = runCatching { com.didyme.verbatim.engine.SummaryKind.valueOf(s.summaryKind) }.getOrDefault(com.didyme.verbatim.engine.SummaryKind.MEETING)
        Line(L("Format proposé", "Default format"), null, kind.label) {
            val all = com.didyme.verbatim.engine.SummaryKind.entries
            prefs.update { it.copy(summaryKind = all[(all.indexOf(kind) + 1) % all.size].name) }
        }
        models.firstOrNull { it.spec.id == com.didyme.verbatim.recorder.SummaryService.MODEL }?.let { m ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(L("Modèle", "Model"), style = Type.Ui)
                    Text("Gemma 4 E2B" + (if (m.installed) L(", installé · ", ", installed · ") else " · ") + mo(m.spec.sizeBytes), style = Type.Small.copy(fontSize = 12.sp))
                }
                // Version autonome : Réserve n'est jamais nommée ici ; un modèle qu'elle prête n'a pas d'action.
                val local = m.installed && com.didyme.verbatim.engine.ModelStore.get(ctx).isLocal(m.spec)
                if (m.installed && (local || !BuildConfig.AUTONOMOUS)) {
                    Text(if (local) L("Supprimer", "Delete") else L("Gérer dans Réserve", "Manage in Réserve"), style = Type.Small.copy(fontSize = 14.sp),
                        modifier = Modifier.clickable(role = Role.Button) {
                            vm.delete(m.spec)
                            if (local) java.io.File(ctx.noBackupFilesDir, "litertlm-cache").deleteRecursively()
                        }.padding(vertical = 8.dp))
                }
                else if (!m.installed) InstallAction(m, vm, compact = true)
            }
            HorizontalDivider(color = Ink.Rule)
        }
        Section(L("Modèles et réseau", "Models and network"))
        if (!BuildConfig.AUTONOMOUS) {
            Line(L("Aucun accès au réseau", "No network access"), L("Les modèles sont rangés dans Réserve, qui les télécharge et les prête. Verbatim n'a pas la permission Réseau : rien de ce que vous enregistrez ne peut quitter le téléphone.",
                "Models are kept in Réserve, which downloads and lends them. Verbatim has no Network permission: nothing you record can leave the phone."), null)
        } else {
            Line(L("Téléchargement des modèles", "Model downloads"), L("Verbatim télécharge ses modèles depuis Hugging Face uniquement, et vérifie chaque fichier. Le réseau ne sert qu'à ça : rien de ce que vous enregistrez ne quitte le téléphone.",
                "Verbatim downloads its models from Hugging Face only, and checks every file. The network is used for nothing else: nothing you record leaves the phone."), null)
        }
        if (!BuildConfig.AUTONOMOUS) Line(L("Ouvrir Réserve", "Open Réserve"), null, null) { vm.openReserve() }
        Section(L("Labo", "Lab"))
        Line(L("Banc d'essai", "Test bench"), L("Vitesse, mémoire, chauffe et précision des modèles", "Model speed, memory, heat and accuracy"), L("Ouvrir", "Open"), onLab)
        Line("Version", null, BuildConfig.VERSION_NAME)
    }
}

@Composable
private fun Section(t: String) = Text(t.uppercase(), style = Type.Overline, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))

@Composable
internal fun Line(label: String, hint: String?, value: String?, onClick: (() -> Unit)? = null) {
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
internal fun Toggle(label: String, hint: String, value: Boolean, onChange: (Boolean) -> Unit) {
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
