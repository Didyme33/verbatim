package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import com.didyme.verbatim.plural
import com.didyme.verbatim.Lang
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.disabled
import com.didyme.verbatim.data.Settings
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.recorder.TranslationService
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.data.Recording
import com.didyme.verbatim.data.RecordingItem
import com.didyme.verbatim.data.RecordingState
import com.didyme.verbatim.data.SearchHit
import com.didyme.verbatim.data.searchAll
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.recorder.Processor
import com.didyme.verbatim.recorder.ProcessorState
import com.didyme.verbatim.recorder.Recorder
import com.didyme.verbatim.recorder.RecorderState
import com.didyme.verbatim.recorder.Captions
import com.didyme.verbatim.recorder.captionTarget
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    onOpen: (id: Long, atMs: Long?) -> Unit,
    onRecord: () -> Unit,
    onShowRecording: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    onLanguages: () -> Unit,
    onConversation: () -> Unit,
    onCaptions: () -> Unit,
    onCaptionSheet: () -> Unit,
    noModel: Boolean,
    installed: Int,
) {
    val ctx = LocalContext.current
    val dao = remember { LibraryDb.get(ctx).dao() }
    val prefs = remember { Prefs.get(ctx) }
    val settings by prefs.settings.collectAsState()
    val items by dao.items().collectAsState(initial = null)
    val proc by Processor.get(ctx).state.collectAsState()
    val rec by Recorder.get(ctx).state.collectAsState()
    var query by remember { mutableStateOf("") }
    var pairSheet by remember { mutableStateOf(false) }
    val empty = items?.isEmpty() == true
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    LaunchedEffect(query) {
        delay(150)
        hits = runCatching { dao.searchAll(query) }.getOrDefault(emptyList())
    }

    Column(Modifier.fillMaxSize().background(Ink.Paper)) {
        Column(Modifier.weight(1f).statusBarsPadding().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Verbatim", style = Type.Title.copy(fontSize = 34.sp), modifier = Modifier.weight(1f))
                BareIconButton(Icons.Import, L("Importer un fichier", "Import a file"), onImport)
                BareIconButton(Icons.Settings, L("Réglages", "Settings"), onSettings)
            }
            if (!empty) SearchField(query, { query = it }, Modifier.padding(top = 16.dp))

            if (rec.phase != RecorderState.Phase.IDLE) {
                Row(
                    Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.Highlight)
                        .clickable(role = Role.Button, onClick = onShowRecording).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Ink.Accent))
                    Text(L("Enregistrement en cours", "Recording in progress"), style = Type.Ui, modifier = Modifier.weight(1f))
                    Text(clock((rec.elapsedSec * 1000).toLong()), style = Type.Time.copy(fontSize = 13.sp, color = Ink.Text))
                }
            }

            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
                if (query.isNotBlank()) {
                    if (hits.isEmpty()) item { Text(L("Aucun résultat.", "No results."), style = Type.Small, modifier = Modifier.padding(top = 20.dp)) }
                    items(hits, key = { "${it.recordingId}-${it.startMs}" }) { h -> HitRow(h) { onOpen(h.recordingId, h.startMs) } }
                } else {
                    val list = items
                    if (empty) item { Welcome(noModel, onLanguages) }
                    var lastDay = ""
                    list?.forEach { it ->
                        val day = dayLabel(it.recording.createdAt)
                        if (day != lastDay) {
                            lastDay = day
                            item(key = "day-$day") { Text(day.uppercase(Lang.locale), style = Type.Overline, modifier = Modifier.padding(top = 18.dp, bottom = 2.dp)) }
                        }
                        item(key = it.recording.id) {
                            if (it.recording.conversationWith != null) ConversationRow(it) { onOpen(it.recording.id, null) }
                            else RecordingRow(it, proc) { onOpen(it.recording.id, null) }
                        }
                    }
                }
            }
        }
        Dock(
            settings, recording = rec.phase != RecorderState.Phase.IDLE,
            onRecord = if (rec.phase == RecorderState.Phase.IDLE) onRecord else onShowRecording, onConversation = onConversation,
            onLanguage = { l -> prefs.update { if (l == null) it.copy(autoLanguage = true) else it.copy(language = l, autoLanguage = false) } },
            onPair = { pairSheet = true }, onCaptions = onCaptions, onCaptionSheet = onCaptionSheet,
        )
    }
    if (pairSheet) PairSheet(
        settings.pair, installed, onPick = { mine, l -> prefs.update { it.withPair(mine, l) } },
        onStart = { pairSheet = false; onConversation() }, onInstall = { pairSheet = false; onLanguages() }, onDismiss = { pairSheet = false },
    )
}

/**
 * Les deux gestes de l'appli, au même rang (maquette « Accueil A », 24/12/2026) : enregistrer, converser.
 * Chaque bouton porte sa langue dessous ; quand la place manque (grand texte, petit écran), ils passent l'un sous l'autre,
 * et la langue à côté de l'action, pour laisser de la place à la liste.
 */
@Composable
private fun Dock(s: Settings, recording: Boolean, onRecord: () -> Unit, onConversation: () -> Unit, onLanguage: (String?) -> Unit, onPair: () -> Unit, onCaptions: () -> Unit, onCaptionSheet: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val (mine, theirs) = s.pair
    val wide = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 315f
    val record: @Composable (Modifier) -> Unit = { m ->
        Tile(
            m, wide, Ink.Accent, Ink.OnAccent, if (recording) L("En cours", "Recording") else L("Enregistrer", "Record"), enabled = true, onRecord,
            icon = { Box(Modifier.padding(horizontal = 2.dp).size(12.dp).clip(CircleShape).background(Ink.OnAccent)) },
            chipLabel = L("Langue parlée : ", "Spoken language: ") + if (s.autoLanguage) L("détectée", "detected") else langName(s.language), onChip = { menu = true },
            menu = { LanguageMenu(menu, { menu = false }, s.language, s.autoLanguage, onLanguage) },
        ) { Text(if (wide) (if (s.autoLanguage) "AUTO" else s.language.uppercase()) else if (s.autoLanguage) L("Langue auto", "Auto language") else langName(s.language), style = Type.Ui.copy(fontSize = 14.sp, color = Ink.OnAccent), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    val talk: @Composable (Modifier) -> Unit = { m ->
        Tile(
            m, wide, Ink.Text, Ink.Paper, L("Converser", "Converse"), enabled = !recording, onConversation,
            icon = { Icon(Icons.Conversation, null, Modifier.size(22.dp), tint = Ink.Paper) },
            chipLabel = L("Langues : ", "Languages: ") + langName(mine) + ", " + langName(theirs), onChip = onPair,
        ) {
            Text(mine.uppercase(), style = Type.Ui.copy(fontSize = 14.sp, color = Ink.Paper))
            Icon(Icons.Swap, null, Modifier.size(14.dp), tint = Ink.Paper)
            Text(theirs.uppercase(), style = Type.Ui.copy(fontSize = 14.sp, color = Ink.Paper))
        }
    }
    Column(Modifier.fillMaxWidth().background(Ink.Paper).navigationBarsPadding()) {
        HorizontalDivider(color = Ink.Rule)
        val pad = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp)
        CaptionRow(s, enabled = !recording, onCaptions, onCaptionSheet)
        if (wide) Column(pad, verticalArrangement = Arrangement.spacedBy(10.dp)) { record(Modifier.fillMaxWidth()); talk(Modifier.fillMaxWidth()) }
        else Row(pad, horizontalArrangement = Arrangement.spacedBy(12.dp)) { record(Modifier.weight(1f)); talk(Modifier.weight(1f)) }
    }
}

/** Le troisième geste, plus discret (maquette « V-Accueil », 25/12/2026) : sous-titrer le son du téléphone. */
@Composable
private fun CaptionRow(s: Settings, enabled: Boolean, onStart: () -> Unit, onSheet: () -> Unit) {
    val running by Captions.state.collectAsState()
    val on = running != null
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp).graphicsLayer(alpha = if (enabled) 1f else 0.4f).fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 56.dp)
            .clip(shape).background(if (on) Ink.Highlight else Ink.Card).border(1.dp, Ink.Text, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(enabled = enabled, role = Role.Button, onClick = onStart).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Captions, null, Modifier.size(24.dp), tint = Ink.Text)
            Text(if (on) L("Arrêter les sous-titres", "Stop captions") else L("Sous-titrer", "Caption"), style = Type.Ui.copy(fontSize = 17.sp, fontWeight = FontWeight(500)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!on) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.Border))
            val to = s.captionTarget
            Row(
                Modifier.fillMaxHeight().clickable(enabled = enabled, role = Role.Button, onClick = onSheet)
                    .clearAndSetSemantics {
                        contentDescription = L("Langues des sous-titres : ", "Caption languages: ") + (s.captionLang?.let(::langName) ?: L("détectée", "detected")) + (to?.let { L(", traduite en ", ", translated into ") + langName(it) } ?: "")
                        role = Role.Button; if (enabled) onClick(L("Changer", "Change")) { onSheet(); true } else disabled()
                    }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(s.captionLang?.uppercase() ?: "Auto", style = Type.Ui.copy(fontSize = 14.sp))
                if (to != null) { Icon(Icons.Arrow, null, Modifier.size(14.dp), tint = Ink.Text); Text(to.uppercase(), style = Type.Ui.copy(fontSize = 14.sp)) }
                Icon(Icons.ChevronDown, null, Modifier.size(14.dp), tint = Ink.Text)
            }
        }
    }
}

/** Un gros bouton en deux zones : l'action, et la langue avec laquelle elle démarre ([wide] : côte à côte). */
@Composable
private fun Tile(
    modifier: Modifier, wide: Boolean, back: Color, front: Color, label: String, enabled: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit,
    chipLabel: String, onChip: () -> Unit, menu: @Composable () -> Unit = {}, chip: @Composable RowScope.() -> Unit,
) {
    val action: @Composable (Modifier) -> Unit = { m ->
        Row(
            m.heightIn(min = if (wide) 64.dp else 72.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon()
            Text(label, style = Type.Ui.copy(fontSize = 17.sp, fontWeight = FontWeight(500), color = front), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val language: @Composable (Modifier) -> Unit = { m ->
        Box {
            Row(
                m.heightIn(min = if (wide) 64.dp else 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onChip)
                    .clearAndSetSemantics { contentDescription = chipLabel; role = Role.Button; if (enabled) onClick(L("Changer", "Change")) { onChip(); true } else disabled() }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                chip()
                if (!wide) Spacer(Modifier.weight(1f))
                Icon(Icons.ChevronDown, null, Modifier.size(14.dp), tint = front)
            }
            menu()
        }
    }
    val shape = modifier.graphicsLayer(alpha = if (enabled) 1f else 0.4f).clip(RoundedCornerShape(20.dp)).background(back)
    val line = front.copy(alpha = 0.3f)
    if (wide) Row(shape, verticalAlignment = Alignment.CenterVertically) {
        action(Modifier.weight(1f)); Box(Modifier.size(1.dp, 64.dp).background(line)); language(Modifier)
    } else Column(shape) {
        action(Modifier.fillMaxWidth()); HorizontalDivider(color = line); language(Modifier.fillMaxWidth())
    }
}

/**
 * Les deux langues de la conversation. On touche un côté, puis une langue ; « à installer » tient compte
 * de tout ce qu'il faut pour se comprendre (transcription des deux langues, traduction dans les deux sens).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PairSheet(pair: Pair<String, String>, installed: Int, onPick: (mine: Boolean, lang: String) -> Unit, onStart: () -> Unit, onInstall: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val svc = remember { TranslationService.get(ctx) }
    val recorder = remember { Recorder.get(ctx) }
    var side by remember { mutableStateOf(false) } // true : ma langue ; false : celle d'en face
    val (mine, theirs) = pair
    fun ready(a: String, b: String) = listOf(a, b).all { ModelChoice.final(it, recorder.installed()) != null } && svc.canTranslate(a, b) && svc.canTranslate(b, a)
    val other = if (side) theirs else mine
    val states = remember(other, installed) { LANGUAGE_NAMES.keys.associateWith { it == other || ready(it, other) } }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.Card, dragHandle = null) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L("Langues de la conversation", "Conversation languages"), style = Type.Title.copy(fontSize = 24.sp), modifier = Modifier.weight(1f))
                BareIconButton(Icons.Close, L("Fermer", "Close"), onDismiss)
            }
            Row(Modifier.padding(top = 12.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SideBox(L("Vous", "You"), mine, side, Modifier.weight(1f)) { side = true }
                SideBox(L("En face", "The other person"), theirs, !side, Modifier.weight(1f)) { side = false }
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(LANGUAGE_NAMES.entries.toList(), key = { it.key }) { (code, name) ->
                    val on = code == if (side) mine else theirs
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(on, role = Role.RadioButton) { onPick(side, code) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name, style = Type.Ui.copy(fontSize = 16.sp, fontWeight = FontWeight(if (on) 600 else 400)), modifier = Modifier.weight(1f))
                        if (states[code] == false) Text(L("à installer", "to install"), style = Type.Small.copy(color = Ink.Busy))
                        if (on) Icon(Icons.Check, null, Modifier.padding(start = 10.dp).size(20.dp), tint = Ink.Text)
                    }
                    HorizontalDivider(color = Ink.Rule)
                }
            }
            val ok = states[if (side) mine else theirs] != false
            Row(
                Modifier.padding(top = 18.dp).fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(Ink.Text)
                    .clickable(role = Role.Button, onClick = if (ok) onStart else onInstall),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            ) {
                if (ok) Icon(Icons.Conversation, null, Modifier.size(20.dp), tint = Ink.Paper)
                Text(if (ok) L("Converser", "Converse") else L("Installer ces langues", "Install these languages"), style = Type.Ui.copy(fontSize = 16.sp, fontWeight = FontWeight(500), color = Ink.Paper))
            }
        }
    }
}

@Composable
private fun SideBox(label: String, lang: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.heightIn(min = 60.dp).clip(shape).background(if (on) Ink.Paper else Ink.Card).border(if (on) 2.dp else 1.dp, if (on) Ink.Text else Ink.Border, shape)
            .selectable(on, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label, style = Type.Small.copy(fontSize = 12.sp))
        Text(langName(lang), style = Type.Ui.copy(fontSize = 16.sp, fontWeight = FontWeight(if (on) 600 else 400)), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(12.dp)).background(Ink.Card).border(1.dp, Ink.Border, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Search, null, Modifier.size(18.dp), tint = Ink.Muted)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(L("Rechercher dans les transcriptions", "Search transcripts"), style = Type.Ui.copy(color = Ink.Muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(value, onChange, singleLine = true, textStyle = Type.Ui, cursorBrush = SolidColor(Ink.Accent), modifier = Modifier.fillMaxWidth())
        }
        if (value.isNotEmpty()) Box(Modifier.size(32.dp).clip(CircleShape).clickable { onChange("") }, contentAlignment = Alignment.Center) {
            Icon(Icons.Close, L("Effacer", "Clear"), Modifier.size(16.dp), tint = Ink.Muted)
        }
    }
}

/** Langue parlée : détectée ([auto], choix `null`) ou imposée. */
@Composable
fun LanguagePicker(language: String, auto: Boolean, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier.height(56.dp).clip(RoundedCornerShape(28.dp)).background(Ink.Card).border(1.dp, Ink.Border, RoundedCornerShape(28.dp))
                .clickable(role = Role.Button, onClickLabel = L("Choisir la langue parlée", "Choose the spoken language")) { open = true }.padding(horizontal = 16.dp)
                .semantics { contentDescription = L("Langue parlée : ", "Spoken language: ") + if (auto) L("détectée", "detected") else (LANGUAGE_NAMES[language] ?: language) },
            contentAlignment = Alignment.Center,
        ) { Text(if (auto) "AUTO" else language.uppercase(), style = Type.Ui.copy(fontSize = 14.sp)) }
        LanguageMenu(open, { open = false }, language, auto, onPick)
    }
}

@Composable
private fun LanguageMenu(open: Boolean, onDismiss: () -> Unit, language: String, auto: Boolean, onPick: (String?) -> Unit) {
    DropdownMenu(open, onDismiss, modifier = Modifier.background(Ink.Card)) {
        DropdownMenuItem(
            text = {
                Column {
                    Text(L("Détecter la langue", "Detect the language"), style = Type.Ui.copy(fontWeight = if (auto) FontWeight(600) else FontWeight(400)))
                    Text(L("Suit les changements de langue", "Follows language changes"), style = Type.Small.copy(fontSize = 12.sp))
                }
            },
            onClick = { onPick(null); onDismiss() },
        )
        HorizontalDivider(color = Ink.Rule)
        LANGUAGE_NAMES.forEach { (code, name) ->
            DropdownMenuItem(text = { Text(name, style = Type.Ui.copy(fontWeight = if (!auto && code == language) FontWeight(600) else FontWeight(400))) }, onClick = { onPick(code); onDismiss() })
        }
    }
}

@Composable
private fun RecordingRow(item: RecordingItem, proc: ProcessorState, onClick: () -> Unit) {
    val r = item.recording
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(r.title, style = Type.Body.copy(lineHeight = 25.sp), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(clock(r.durationMs), style = Type.Time.copy(fontSize = 12.sp))
        }
        item.snippet?.let { Text(it, style = Type.Ui.copy(fontSize = 14.sp, lineHeight = 20.sp, color = Ink.Snippet), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                SimpleDateFormat("HH:mm", Lang.locale).format(Date(r.createdAt)) + " · " + r.language.uppercase() + if (r.imported) L(" · importé", " · imported") else "",
                style = Type.Small.copy(fontSize = 12.sp),
            )
            val (label, busy) = stateLabel(r, proc)
            Text(label, style = Type.Small.copy(fontSize = 12.sp, color = if (busy) Ink.Busy else Ink.Muted))
        }
    }
    HorizontalDivider(color = Ink.Rule)
}

/** Une conversation gardée : son icône, son nombre de phrases, ses deux langues (maquette « K-Library »). */
@Composable
private fun ConversationRow(item: RecordingItem, onClick: () -> Unit) {
    val r = item.recording
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Conversation, L("Conversation", "Conversation"), Modifier.size(18.dp), tint = Ink.Text)
            Text(r.title, style = Type.Body.copy(lineHeight = 25.sp), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(plural(item.phrases, "phrase", "sentence"), style = Type.Time.copy(fontSize = 12.sp))
        }
        item.snippet?.let { Text(it, style = Type.Ui.copy(fontSize = 14.sp, lineHeight = 20.sp, color = Ink.Snippet), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        Text(
            SimpleDateFormat("HH:mm", Lang.locale).format(Date(r.createdAt)) + " · " + r.language.uppercase() + L(" et ", " and ") + r.conversationWith.orEmpty().uppercase(),
            style = Type.Small.copy(fontSize = 12.sp),
        )
    }
    HorizontalDivider(color = Ink.Rule)
}

fun stateLabel(r: Recording, proc: ProcessorState): Pair<String, Boolean> {
    val current = proc.recordingId == r.id
    val pct = "%d %%".format((proc.progress * 100).toInt())
    val step = Processor.stepName(proc.step).lowercase()
    return when (r.state) {
        RecordingState.RECORDING -> L("enregistrement", "recording") to true
        RecordingState.ENCODING -> (if (current) "$step $pct" else L("en attente", "waiting")) to true
        RecordingState.TRANSCRIBING -> (if (current && proc.step == Processor.TRANSCRIPTION) "$step $pct" else if (current) step else L("en attente", "waiting")) to true
        RecordingState.DONE -> (if (r.finalModel != null) L("transcrit", "transcribed") else L("texte live", "live text")) to false
        RecordingState.INTERRUPTED -> L("interrompu", "interrupted") to true
        RecordingState.FAILED -> L("échec", "failed") to true
    }
}

@Composable
private fun HitRow(h: SearchHit, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${h.title} · ${clock(h.startMs)}", style = Type.Small.copy(fontSize = 12.sp))
        Text(h.text, style = Type.Body.copy(fontSize = 17.sp, lineHeight = 24.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    HorizontalDivider(color = Ink.Rule)
}

/** Bibliothèque vide : ce que l'appli sait faire (maquette « Accueil A, première ouverture »). */
@Composable
private fun Welcome(noModel: Boolean, onLanguages: () -> Unit) {
    Column(Modifier.padding(top = 16.dp)) {
        Text(L("Tout se passe sur le téléphone. Rien n'est envoyé ailleurs.", "Everything happens on the phone. Nothing is sent anywhere."), style = Type.Body.copy(fontSize = 22.sp, lineHeight = 31.sp), modifier = Modifier.padding(bottom = 20.dp))
        Feature(Ink.Accent, L("Enregistrer", "Record"), L("Une réunion, un cours, une idée. Le texte s'écrit pendant que vous parlez, puis se relit, se traduit et se résume.",
            "A meeting, a class, an idea. The text appears while you speak; review, translate and summarize it afterwards.")) { Box(Modifier.size(12.dp).clip(CircleShape).background(Ink.OnAccent)) }
        Feature(Ink.Text, L("Converser", "Converse"), L("Face à face, chacun dans sa langue. Verbatim traduit et lit la phrase à voix haute.",
            "Face to face, each in their own language. Verbatim translates and reads the sentence aloud.")) { Icon(Icons.Conversation, null, Modifier.size(22.dp), tint = Ink.Paper) }
        Feature(Ink.Text, L("Sous-titrer", "Caption"), L("Le son d'une vidéo ou d'un podcast s'écrit par-dessus l'appli, traduit si vous voulez.",
            "The sound of a video or a podcast is written over the app, translated if you like.")) { Icon(Icons.Captions, null, Modifier.size(22.dp), tint = Ink.Paper) }
        Feature(Ink.Muted, L("Importer", "Import"), L("Un fichier audio ou vidéo du téléphone, transcrit de la même façon.",
            "An audio or video file from the phone, transcribed the same way.")) { Icon(Icons.Import, null, Modifier.size(20.dp), tint = Ink.Paper) }
        HorizontalDivider(color = Ink.Rule)
        if (noModel) Box(
            Modifier.padding(top = 18.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).border(1.dp, Ink.Text, RoundedCornerShape(24.dp))
                .clickable(role = Role.Button, onClick = onLanguages),
            contentAlignment = Alignment.Center,
        ) { Text(L("Installer une langue d'abord", "Install a language first"), style = Type.Ui.copy(fontWeight = FontWeight(500))) }
    }
}

@Composable
private fun Feature(back: Color, title: String, text: String, icon: @Composable () -> Unit) {
    HorizontalDivider(color = Ink.Rule)
    Row(Modifier.padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(back), contentAlignment = Alignment.Center) { icon() }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = Type.Title.copy(fontSize = 21.sp))
            Text(text, style = Type.Ui.copy(fontSize = 14.sp, lineHeight = 21.sp, color = Ink.Snippet))
        }
    }
}

fun dayLabel(ms: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val now = Calendar.getInstance()
    fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    if (same(c, now)) return L("Aujourd'hui", "Today")
    now.add(Calendar.DAY_OF_YEAR, -1)
    if (same(c, now)) return L("Hier", "Yesterday")
    return SimpleDateFormat(L("EEEE d MMMM", "EEEE, MMMM d"), Lang.locale).format(Date(ms))
}
