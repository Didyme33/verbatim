package com.didyme.verbatim.ui

import com.didyme.verbatim.L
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
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.data.Recording
import com.didyme.verbatim.data.RecordingItem
import com.didyme.verbatim.data.RecordingState
import com.didyme.verbatim.data.SearchHit
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.recorder.Processor
import com.didyme.verbatim.recorder.ProcessorState
import com.didyme.verbatim.recorder.Recorder
import com.didyme.verbatim.recorder.RecorderState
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
    noModel: Boolean,
) {
    val ctx = LocalContext.current
    val dao = remember { LibraryDb.get(ctx).dao() }
    val prefs = remember { Prefs.get(ctx) }
    val settings by prefs.settings.collectAsState()
    val items by dao.items().collectAsState(initial = null)
    val proc by Processor.get(ctx).state.collectAsState()
    val rec by Recorder.get(ctx).state.collectAsState()
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    LaunchedEffect(query) {
        delay(150)
        // Syntaxe FTS4 : lettres et chiffres seulement, chaque mot en préfixe.
        val q = query.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.joinToString(" ") { "$it*" }
        hits = if (q.isEmpty()) emptyList() else runCatching { dao.search(q) }.getOrDefault(emptyList())
    }

    Box(Modifier.fillMaxSize().background(Ink.Paper)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Verbatim", style = Type.Title.copy(fontSize = 34.sp), modifier = Modifier.weight(1f))
                BareIconButton(Icons.Conversation, L("Mode conversation", "Conversation mode"), onConversation)
                BareIconButton(Icons.Settings, L("Réglages", "Settings"), onSettings)
            }
            SearchField(query, { query = it }, Modifier.padding(top = 16.dp))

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

            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 12.dp, bottom = 120.dp)) {
                if (query.isNotBlank()) {
                    if (hits.isEmpty()) item { Text(L("Aucun résultat.", "No results."), style = Type.Small, modifier = Modifier.padding(top = 20.dp)) }
                    items(hits, key = { "${it.recordingId}-${it.startMs}" }) { h -> HitRow(h) { onOpen(h.recordingId, h.startMs) } }
                } else {
                    val list = items
                    if (list != null && list.isEmpty()) item { EmptyState(noModel, onLanguages) }
                    var lastDay = ""
                    list?.forEach { it ->
                        val day = dayLabel(it.recording.createdAt)
                        if (day != lastDay) {
                            lastDay = day
                            item(key = "day-$day") { Text(day.uppercase(Lang.locale), style = Type.Overline, modifier = Modifier.padding(top = 18.dp, bottom = 2.dp)) }
                        }
                        item(key = it.recording.id) { RecordingRow(it, proc) { onOpen(it.recording.id, null) } }
                    }
                }
            }
        }

        // Barre du bas : langue, Enregistrer, Importer.
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Ink.Paper).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 20.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LanguagePicker(settings.language, settings.autoLanguage) { l -> prefs.update { if (l == null) it.copy(autoLanguage = true) else it.copy(language = l, autoLanguage = false) } }
            Row(
                Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(28.dp)).background(Ink.Accent)
                    .clickable(role = Role.Button, onClick = if (rec.phase == RecorderState.Phase.IDLE) onRecord else onShowRecording),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Ink.OnAccent))
                Spacer(Modifier.width(10.dp))
                Text(if (rec.phase == RecorderState.Phase.IDLE) L("Enregistrer", "Record") else L("Reprendre la vue", "Back to recording"), style = Type.Ui.copy(color = Ink.OnAccent, fontSize = 16.sp, fontWeight = FontWeight(500)))
            }
            RoundIconButton(Icons.Import, L("Importer un fichier", "Import a file"), onClick = onImport)
        }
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
            if (value.isEmpty()) Text(L("Rechercher dans les transcriptions", "Search transcripts"), style = Type.Ui.copy(color = Ink.Muted))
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
        DropdownMenu(open, { open = false }, modifier = Modifier.background(Ink.Card)) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(L("Détecter la langue", "Detect the language"), style = Type.Ui.copy(fontWeight = if (auto) FontWeight(600) else FontWeight(400)))
                        Text(L("Suit les changements de langue", "Follows language changes"), style = Type.Small.copy(fontSize = 12.sp))
                    }
                },
                onClick = { onPick(null); open = false },
            )
            HorizontalDivider(color = Ink.Rule)
            LANGUAGE_NAMES.forEach { (code, name) ->
                DropdownMenuItem(text = { Text(name, style = Type.Ui.copy(fontWeight = if (!auto && code == language) FontWeight(600) else FontWeight(400))) }, onClick = { onPick(code); open = false })
            }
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

@Composable
private fun EmptyState(noModel: Boolean, onLanguages: () -> Unit) {
    Column(Modifier.padding(top = 48.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(L("Rien pour l'instant.", "Nothing yet."), style = Type.Body)
        Text(L("Enregistrez, ou partagez un fichier audio vers Verbatim : le texte apparaît ici et devient cherchable.", "Record, or share an audio file to Verbatim: the text appears here and becomes searchable."), style = Type.Small.copy(fontSize = 14.sp, lineHeight = 21.sp))
        if (noModel) Text(
            L("Installer une langue d'abord →", "Install a language first →"), style = Type.Ui.copy(color = Ink.Accent),
            modifier = Modifier.clickable(role = Role.Button, onClick = onLanguages).padding(vertical = 8.dp),
        )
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
