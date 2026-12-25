package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.recorder.Recorder
import com.didyme.verbatim.recorder.RecorderState.Phase

/**
 * Enregistrement en cours (maquette « Carnet — enregistrement »). Avec une langue de traduction,
 * l'écran se partage : original en haut, traduction en bas (maquette « Enregistrement + traduction live »).
 */
@Composable
fun RecordingScreen(onBack: () -> Unit, onFinished: (Long) -> Unit, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    val recorder = remember { Recorder.get(ctx) }
    val prefs = remember { com.didyme.verbatim.data.Prefs.get(ctx) }
    val s by recorder.state.collectAsState()
    var picker by remember { mutableStateOf(false) }
    fun pickTarget(l: String?) { recorder.setTranslateTo(l); prefs.update { it.copy(translateTo = l) } }
    val targetPill: @Composable () -> Unit = {
        Box {
            TranslatePill(s.language, s.translateTo) { picker = true }
            TargetMenu(picker, { picker = false }, s.language, s.translateTo, allowNone = true, onPick = ::pickTarget, onInstall = onLanguages, includeSource = s.auto)
        }
    }
    val list = rememberLazyListState()
    var sawActive by remember { mutableStateOf(false) }
    var flash by remember { mutableLongStateOf(0L) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    BackHandler(onBack = onBack)
    LaunchedEffect(s.phase, s.recordingId) {
        if (s.phase != Phase.IDLE) sawActive = true
        else if (sawActive) s.recordingId?.let(onFinished) ?: onBack()
    }
    LaunchedEffect(s.lines.size, s.partial.isNotEmpty()) { if (s.lines.isNotEmpty() || s.partial.isNotEmpty()) list.animateScrollToItem(maxOf(0, s.lines.size)) }
    if (s.translateTo != null) { TranslatedRecording(s, recorder, onBack, targetPill); return }
    val modelName = when {
        s.model == null -> L("sans live", "no live text")
        s.auto -> L("langue détectée · Parakeet", "detected language · Parakeet") + if (s.partialModel != null) " + Kroko" else ""
        s.model!!.startsWith("kroko") -> "live · Kroko"
        s.model!!.startsWith("parakeet") -> "live · Parakeet"
        s.model == com.didyme.verbatim.engine.ModelChoice.CHINESE -> "live · SenseVoice"
        else -> "live · ${s.model}"
    }

    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            BareIconButton(Icons.Back, L("Retour à la bibliothèque (l'enregistrement continue)", "Back to the library (recording continues)"), onBack)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (s.phase == Phase.PAUSED) Ink.Muted else Ink.Accent))
                Spacer(Modifier.width(8.dp))
                Text(if (s.phase == Phase.PAUSED) L("En pause", "Paused") else if (s.phase == Phase.STOPPING) L("Finalisation", "Finishing") else L("Enregistrement", "Recording"), style = Type.Small)
            }
            targetPill()
        }

        Row(Modifier.fillMaxWidth().padding(top = 24.dp), verticalAlignment = Alignment.Bottom) {
            Text(clock((s.elapsedSec * 1000).toLong()), style = Type.Title.copy(fontSize = 56.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(400)), modifier = Modifier.weight(1f))
            Text(modelName, style = Type.Small.copy(fontSize = 12.sp), modifier = Modifier.padding(bottom = 10.dp))
        }

        val windowMs = Recorder.RECENT_PEAKS * com.didyme.verbatim.engine.Peaks.SECONDS_PER_PEAK * 1000
        val nowMs = (s.elapsedSec * 1000).toLong()
        LiveWave(
            s.peaks, Recorder.RECENT_PEAKS,
            s.bookmarks.filter { nowMs - it < windowMs }.map { 1f - (nowMs - it) / windowMs },
            Modifier.padding(top = 18.dp).fillMaxWidth().height(72.dp).semantics { contentDescription = L("Forme d'onde des 10 dernières secondes", "Waveform of the last 10 seconds") })
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("−10 s", L("−7,5 s", "−7.5 s"), "−5 s", L("−2,5 s", "−2.5 s")).forEach { Text(it, style = Type.Time.copy(fontSize = 10.sp)) }
            Text(L("maintenant", "now"), style = Type.Time.copy(fontSize = 10.sp, color = Ink.Accent))
        }
        HorizontalDivider(Modifier.padding(top = 18.dp), color = Ink.Rule)

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            if (s.model != null && !s.liveReady) item { Text(L("Chargement du modèle… l'audio est déjà enregistré.", "Loading the model… the audio is already being recorded."), style = Type.Small) }
            if (s.model == null) item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(L("Aucun modèle de transcription installé pour le ${langName(s.language).lowercase()} : l'audio est enregistré ; une fois la langue installée, vous pourrez le transcrire depuis l'enregistrement (Retranscrire, dans son menu).",
                        "No transcription model installed for ${langName(s.language)}: the audio is recorded; once the language is installed, you can transcribe it from the recording (Retranscribe, in its menu)."), style = Type.Small)
                    Text(if (com.didyme.verbatim.BuildConfig.AUTONOMOUS) L("Installer la langue →", "Install the language →") else L("Installer la langue avec Réserve →", "Install the language with Réserve →"), style = Type.Ui.copy(color = Ink.Accent),
                        modifier = Modifier.clickable(role = Role.Button, onClick = onLanguages).padding(vertical = 8.dp))
                }
            }
            itemsIndexed(s.lines) { i, line ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(clock((line.startSec * 1000).toLong()), style = Type.Time)
                        if (s.auto) LanguageChange(line.lang, s.lines.getOrNull(i - 1)?.lang, first = i == 0)
                        // Repères posés pendant cette phrase ou juste avant la suivante.
                        val next = s.lines.getOrNull(i + 1)?.startSec?.times(1000)?.toLong() ?: Long.MAX_VALUE
                        if (s.bookmarks.any { it >= (line.startSec * 1000).toLong() && it < next }) Icon(Icons.BookmarkFilled, L("Repère", "Bookmark"), Modifier.size(11.dp), tint = Ink.Accent)
                    }
                    Text(line.text, style = Type.Body.copy(fontSize = 21.sp, lineHeight = 30.sp))
                }
            }
            if (s.partial.isNotBlank()) item {
                Text(s.partial, style = Type.Body.copy(fontSize = 21.sp, lineHeight = 30.sp, color = Ink.Faint, fontStyle = FontStyle.Italic))
            }
            if (s.lagSec > 3) item { Text(L("Le texte a %.0f s de retard ; l'audio, lui, est complet.", "The text is %.0f s behind; the audio itself is complete.").format(s.lagSec), style = Type.Small.copy(color = Ink.Busy)) }
            s.error?.let { e -> item { Text(e, style = Type.Small.copy(color = Ink.Busy)) } }
        }

        // Confirmation brève d'un repère.
        LaunchedEffect(flash) { if (flash != 0L) { kotlinx.coroutines.delay(1800); flash = 0L } }
        Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
            if (flash != 0L) Text(L("Repère ajouté à ", "Bookmark added at ") + clock(s.bookmarks.lastOrNull() ?: 0), style = Type.Small.copy(color = Ink.Accent))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            val paused = s.phase == Phase.PAUSED
            RoundIconButton(if (paused) Icons.Play else Icons.Pause, if (paused) L("Reprendre", "Resume") else "Pause") { recorder.pause(!paused) }
            Box(
                Modifier.size(80.dp).clip(CircleShape).background(Ink.Accent).clickable(role = Role.Button, onClickLabel = L("Arrêter", "Stop"), enabled = s.phase != Phase.STOPPING) { recorder.stop() }
                    .semantics { contentDescription = L("Arrêter", "Stop") },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).background(Ink.OnAccent)) }
            Box(contentAlignment = Alignment.TopEnd) {
                RoundIconButton(if (s.bookmarks.isNotEmpty()) Icons.BookmarkFilled else Icons.Bookmark, L("Ajouter un repère (${s.bookmarks.size} posés)", "Add a bookmark (${s.bookmarks.size} so far)")) {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    recorder.bookmark()
                    flash = System.currentTimeMillis()
                }
                if (s.bookmarks.isNotEmpty()) Box(
                    Modifier.size(20.dp).clip(CircleShape).background(Ink.Accent), contentAlignment = Alignment.Center,
                ) { Text("${s.bookmarks.size}", style = Type.Time.copy(fontSize = 10.sp, color = Ink.OnAccent)) }
            }
        }
    }
}

/** Écran partagé : original au-dessus, traduction (fond teinté) en dessous, commandes sur la teinte. */
@Composable
private fun TranslatedRecording(s: com.didyme.verbatim.recorder.RecorderState, recorder: Recorder, onBack: () -> Unit, targetPill: @Composable () -> Unit) {
    val top = rememberLazyListState()
    val bottom = rememberLazyListState()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var flash by remember { mutableLongStateOf(0L) }
    LaunchedEffect(s.lines.size, s.partial.isNotEmpty()) { if (s.lines.isNotEmpty() || s.partial.isNotEmpty()) top.animateScrollToItem(maxOf(0, s.lines.size)) }
    LaunchedEffect(s.lines.size, s.translations.size) { if (s.lines.isNotEmpty()) bottom.animateScrollToItem(maxOf(0, s.lines.size)) }
    val target = s.translateTo ?: return
    val ctx = LocalContext.current
    val svc = remember { com.didyme.verbatim.recorder.TranslationService.get(ctx) }
    val ready = remember(target, s.language) { s.language == target || svc.canTranslate(s.language, target) }
    /** Langue détectée : les langues parlées qui se traduisent vers la cible. */
    val spoken = s.lines.mapNotNull { it.lang }.distinct()
    val ok = remember(target, spoken) { spoken.filter { it == target || svc.canTranslate(it, target) }.toSet() }

    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            BareIconButton(Icons.Back, L("Retour à la bibliothèque (l'enregistrement continue)", "Back to the library (recording continues)"), onBack)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (s.phase == Phase.PAUSED) Ink.Muted else Ink.Accent))
                Spacer(Modifier.width(8.dp))
                Text(clock((s.elapsedSec * 1000).toLong()), style = Type.Time.copy(fontSize = 15.sp, color = Ink.Text))
            }
            targetPill()
        }
        val windowMs = Recorder.RECENT_PEAKS * com.didyme.verbatim.engine.Peaks.SECONDS_PER_PEAK * 1000
        val nowMs = (s.elapsedSec * 1000).toLong()
        LiveWave(
            s.peaks, Recorder.RECENT_PEAKS, s.bookmarks.filter { nowMs - it < windowMs }.map { 1f - (nowMs - it) / windowMs },
            Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp).fillMaxWidth().height(40.dp).semantics { contentDescription = L("Forme d'onde des 10 dernières secondes", "Waveform of the last 10 seconds") },
        )

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = top, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom)) {
            if (s.model != null && !s.liveReady) item { Text(L("Chargement du modèle… l'audio est déjà enregistré.", "Loading the model… the audio is already being recorded."), style = Type.Small) }
            itemsIndexed(s.lines) { i, line ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(clock((line.startSec * 1000).toLong()), style = Type.Time)
                        if (s.auto) LanguageChange(line.lang, s.lines.getOrNull(i - 1)?.lang, first = i == 0)
                    }
                    Text(line.text, style = Type.Body.copy(fontSize = 20.sp, lineHeight = 29.sp))
                }
            }
            if (s.partial.isNotBlank()) item { Text(s.partial, style = Type.Body.copy(fontSize = 20.sp, lineHeight = 29.sp, color = Ink.Faint, fontStyle = FontStyle.Italic)) }
            if (s.lagSec > 3) item { Text(L("Le texte a %.0f s de retard ; l'audio, lui, est complet.", "The text is %.0f s behind; the audio itself is complete.").format(s.lagSec), style = Type.Small.copy(color = Ink.Busy)) }
            s.error?.let { e -> item { Text(e, style = Type.Small.copy(color = Ink.Busy)) } }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HorizontalDivider(Modifier.weight(1f), color = Ink.Border)
            Text((langName(target) + L(" · hors ligne", " · offline")).uppercase(), style = Type.Overline)
            HorizontalDivider(Modifier.weight(1f), color = Ink.Border)
        }

        Column(Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp).background(Ink.Tint)) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = bottom, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom)) {
                if (!ready && !s.auto) item { Text(L("Modèles de traduction manquants pour cette paire : à installer dans Langues.", "Translation models missing for this pair: install them in Languages."), style = Type.Small.copy(color = Ink.Busy)) }
                itemsIndexed(s.lines) { i, line ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(clock((line.startSec * 1000).toLong()), style = Type.Time)
                        val t = s.translations[i]
                        val from = line.lang ?: s.language
                        val noModel = t == null && from != target && from !in ok
                        if (noModel) Text("${langName(from)} → ${langName(target)}" + L(" : modèle à installer", ": model to install"), style = Type.Small.copy(color = Ink.Faint))
                        else Text(t ?: "…", style = Type.Body.copy(fontSize = 20.sp, lineHeight = 29.sp, fontStyle = FontStyle.Italic, color = if (t != null) Ink.Text else Ink.Faint))
                    }
                }
                item { Text(L("Chaque phrase est traduite dès qu'elle est terminée.", "Each sentence is translated as soon as it ends."), style = Type.Small.copy(fontSize = 12.sp)) }
            }
            LaunchedEffect(flash) { if (flash != 0L) { kotlinx.coroutines.delay(1800); flash = 0L } }
            Box(Modifier.fillMaxWidth().height(22.dp), contentAlignment = Alignment.Center) {
                if (flash != 0L) Text(L("Repère ajouté à ", "Bookmark added at ") + clock(s.bookmarks.lastOrNull() ?: 0), style = Type.Small.copy(color = Ink.Accent))
            }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 36.dp, end = 36.dp, bottom = 22.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                val paused = s.phase == Phase.PAUSED
                RoundIconButton(if (paused) Icons.Play else Icons.Pause, if (paused) L("Reprendre", "Resume") else "Pause", size = 52.dp) { recorder.pause(!paused) }
                Box(
                    Modifier.size(72.dp).clip(CircleShape).background(Ink.Accent).clickable(role = Role.Button, onClickLabel = L("Arrêter", "Stop"), enabled = s.phase != Phase.STOPPING) { recorder.stop() }
                        .semantics { contentDescription = L("Arrêter", "Stop") },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).background(Ink.OnAccent)) }
                RoundIconButton(if (s.bookmarks.isNotEmpty()) Icons.BookmarkFilled else Icons.Bookmark, L("Ajouter un repère (${s.bookmarks.size} posés)", "Add a bookmark (${s.bookmarks.size} so far)"), size = 52.dp) {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    recorder.bookmark()
                    flash = System.currentTimeMillis()
                }
            }
        }
    }
}

/**
 * Langue détectée : le nom de la langue à côté de l'heure, à la première phrase et à chaque
 * changement (« 0:42 · ANGLAIS »).
 */
@Composable
fun LanguageChange(lang: String?, previous: String?, first: Boolean) {
    if (lang == null || (!first && lang == previous)) return
    Text("· " + langName(lang).uppercase(), style = Type.Time.copy(color = if (first) Ink.Muted else Ink.Accent), modifier = Modifier.semantics { contentDescription = L("En ${langName(lang).lowercase()}", "In ${langName(lang)}") })
}
