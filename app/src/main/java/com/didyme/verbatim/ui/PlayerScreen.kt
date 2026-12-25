package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import com.didyme.verbatim.Lang
import android.content.Intent
import android.media.MediaPlayer
import android.media.PlaybackParams
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Pass
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.data.RecordingState
import com.didyme.verbatim.data.SegmentRow
import com.didyme.verbatim.engine.Chinese
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.Peaks
import com.didyme.verbatim.engine.Translator
import com.didyme.verbatim.recorder.Processor
import com.didyme.verbatim.recorder.Recorder
import com.didyme.verbatim.recorder.TranslationService
import com.didyme.verbatim.recorder.VoiceService
import com.didyme.verbatim.recorder.SummaryService
import com.didyme.verbatim.data.TranslationRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ouvre un élément de la bibliothèque : un enregistrement, ou une conversation gardée (sans son). */
@Composable
fun PlayerScreen(id: Long, startAtMs: Long?, onBack: () -> Unit, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    val rec by remember(id) { LibraryDb.get(ctx).dao().observe(id) }.collectAsState(initial = null)
    BackHandler(onBack = onBack)
    val r = rec ?: return
    if (r.conversationWith != null) KeptConversation(r, startAtMs, onBack, onLanguages) else RecordingPlayer(id, startAtMs, onBack, onLanguages)
}

/** Lecture d'un enregistrement : texte synchronisé, formes d'onde réelles, repères. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordingPlayer(id: Long, startAtMs: Long?, onBack: () -> Unit, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { LibraryDb.get(ctx).dao() }
    val recorder = remember { Recorder.get(ctx) }
    val processor = remember { Processor.get(ctx) }
    val scope = rememberCoroutineScope()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val rec by dao.observe(id).collectAsState(initial = null)
    val live by dao.segments(id, Pass.LIVE).collectAsState(initial = emptyList())
    val final by dao.segments(id, Pass.FINAL).collectAsState(initial = emptyList())
    val marks by dao.bookmarks(id).collectAsState(initial = emptyList())
    val proc by processor.state.collectAsState()
    var showLive by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SegmentRow?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val svc = remember { TranslationService.get(ctx) }
    val voice = remember { VoiceService.get(ctx) }
    val gemma by svc.gemma.collectAsState()
    val speaking by voice.speaking.collectAsState()
    /** Vue du texte : "original", "translation" ou "side" (côte à côte). */
    var view by rememberSaveable(id) { mutableStateOf("side") }
    /** Onglet : "text" (transcription, traduction) ou "summary". */
    var tab by rememberSaveable(id) { mutableStateOf("text") }
    val summary by dao.summary(id).collectAsState(initial = null)
    var targetMenu by remember { mutableStateOf(false) }
    var filling by remember { mutableStateOf(false) }
    var refill by remember { mutableIntStateOf(0) }
    /** Reprises par Gemma arrêtées ou relancées ici : pour relire leur état. */
    var stops by remember { mutableIntStateOf(0) }
    val refineJob by svc.refining.collectAsState()
    val gemmaFirst = Prefs.get(ctx).settings.collectAsState().value.gemmaFirst
    var speakStart by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { voice.stop() } }
    BackHandler(onBack = onBack)
    val r = rec ?: return
    val target = r.translateTo
    val trans by remember(id, target) { if (target != null) dao.translations(id, target) else kotlinx.coroutines.flow.flowOf(emptyList()) }
        .collectAsState(initial = emptyList<TranslationRow>())
    val byId = remember(trans) { trans.associateBy { it.segmentId } }
    val mode = if (target == null) "original" else view
    fun setTarget(l: String?) { voice.stop(); scope.launch { dao.setTranslateTo(id, l) } }

    val audio = File(recorder.audioDir, r.audioFile)
    val ready = audio.exists() && !(r.state == RecordingState.ENCODING && !r.imported)
    val peaks = remember(r.id, r.state, r.durationMs) { Peaks.read(recorder.peaksFile(r.id)) }
    val player = remember(r.audioFile, ready) {
        if (ready) runCatching { MediaPlayer().apply { setDataSource(audio.path); prepare(); startAtMs?.let { seekTo(it, MediaPlayer.SEEK_CLOSEST) } } }.getOrNull() else null
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    var pos by remember(player) { mutableLongStateOf(startAtMs ?: 0L) }
    var playing by remember(player) { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    val duration = (player?.duration?.toLong() ?: r.durationMs).coerceAtLeast(1)
    LaunchedEffect(player, playing) {
        while (playing && player != null) { pos = player.currentPosition.toLong(); if (!player.isPlaying) playing = false; delay(50) }
    }
    fun seek(ms: Long) { val t = ms.coerceIn(0, duration); player?.seekTo(t, MediaPlayer.SEEK_CLOSEST); pos = t }
    fun toggle() {
        val p = player ?: return
        if (p.isPlaying) { p.pause(); playing = false } else { p.playbackParams = PlaybackParams().setSpeed(speed); p.start(); playing = true }
    }

    val segs = if ((showLive || final.isEmpty())) live else final
    val pass = if (showLive || final.isEmpty()) Pass.LIVE else Pass.FINAL
    /** Langues parlées, dans l'ordre d'apparition (langue détectée), sinon celle de l'enregistrement. */
    val langs = remember(segs) { segs.mapNotNull { it.lang }.distinct() }.ifEmpty { listOf(r.language) }
    val mixed = langs.size > 1
    /** Langues dont la traduction vers la cible est impossible (modèles manquants). */
    val untranslatable = remember(langs, target) { if (target == null) emptySet() else langs.filter { it != target && !svc.canTranslate(it, target) }.toSet() }
    // Traduction (Bergamot) des segments qui n'en ont pas encore : rapide, faite d'office. Gemma la reprend ensuite.
    LaunchedEffect(target, pass, segs.size, refill, gemmaFirst) {
        if (target == null) return@LaunchedEffect
        if (svc.canTranslateAny(langs, target)) {
            filling = true
            runCatching { svc.fill(id, pass, r.language, target) }
            filling = false
        }
        if (segs.isNotEmpty()) svc.refine(id, pass, r.language, target, open = true)
    }
    val refining = refineJob?.takeIf { it.recordingId == id && it.lang == target }
    val refineStopped = remember(target, stops) { target != null && svc.refineStopped(id, target) }
    val summaryHash = remember(final, live) { SummaryService.sourceHash(final.ifEmpty { live }.map { it.text }) }
    val spokenIdx = if (tab == "text") speaking?.let { speakStart + it } else null
    val currentIdx = spokenIdx ?: segs.indexOfLast { it.startMs <= pos }.takeIf { it >= 0 && pos <= segs[it].endMs + 400 }
    val list = rememberLazyListState()
    LaunchedEffect(currentIdx) { if ((playing || spokenIdx != null) && currentIdx != null) list.animateScrollToItem(maxOf(0, currentIdx - 1)) }
    fun speakSummary() {
        val sum = summary ?: return
        if (speaking != null) { voice.stop(); return }
        if (!voice.canSpeak(sum.lang)) { onLanguages(); return }
        player?.let { if (it.isPlaying) { it.pause(); playing = false } }
        voice.speak(summaryPlain(sum).split("\n").filter { it.isNotBlank() }, sum.lang)
    }
    fun speakTranslation() {
        val tgt = target ?: return
        if (speaking != null) { voice.stop(); return }
        if (!voice.canSpeak(tgt)) { onLanguages(); return }
        player?.let { if (it.isPlaying) { it.pause(); playing = false } }
        speakStart = (segs.indexOfLast { it.startMs <= pos }).coerceAtLeast(0)
        voice.speak(segs.drop(speakStart).map { byId[it.id]?.text ?: "" }, tgt)
    }
    LaunchedEffect(startAtMs, segs.size) { if (startAtMs != null && segs.isNotEmpty()) list.scrollToItem(maxOf(0, segs.indexOfLast { it.startMs <= startAtMs } - 1)) }

    Column(Modifier.fillMaxSize().background(Ink.Paper)) {
        Column(Modifier.statusBarsPadding().padding(start = 24.dp, end = 24.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BareIconButton(Icons.Back, L("Retour", "Back"), onBack)
                Spacer(Modifier.weight(1f))
                Box {
                    BareIconButton(Icons.More, L("Plus d'actions", "More actions")) { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(L("Renommer", "Rename")) }, { menu = false; renaming = true })
                        // Cohere transcrit dans une seule langue : pas pour un enregistrement qui en mêle plusieurs.
                        val cohere = !mixed && recorder.installed().any { it.id == ModelChoice.MAX_PRECISION && r.language in it.languages }
                        // Rien à proposer pour une langue que Cohere ne connaît pas (chinois, tchèque…).
                        if (mixed || recorder.catalog.any { it.id == ModelChoice.MAX_PRECISION && r.language in it.languages }) DropdownMenuItem(
                            { Text(if (cohere) L("Retranscrire en précision maximale", "Retranscribe at maximum accuracy") else L("Précision maximale : installer Cohere", "Maximum accuracy: install Cohere")) },
                            { menu = false; if (cohere) scope.launch { processor.retranscribe(id, ModelChoice.MAX_PRECISION) } else onLanguages() },
                        )
                        DropdownMenuItem({ Text(L("Retranscrire", "Retranscribe") + " (${modelLabel(if (r.autoLanguage) ModelChoice.AUTO else ModelChoice.final(r.language, recorder.installed())?.id ?: ModelChoice.AUTO)})") }, { menu = false; scope.launch { processor.retranscribe(id, null) } })
                        DropdownMenuItem({ Text(L("Partager le texte", "Share the text")) }, { menu = false; shareText(ctx, r.title, segs) })
                        summary?.let { sum -> DropdownMenuItem({ Text(L("Partager le résumé", "Share the summary")) }, { menu = false; shareSummary(ctx, r.title, sum) }) }
                        // Reprise arrêtée : la ligne du haut propose de la reprendre, la précision maximale reste ici.
                        if (target != null && refineStopped && svc.gemmaInstalled()) DropdownMenuItem({ Text(L("Retraduire en précision max.", "Retranslate at max. accuracy")) }, { menu = false; svc.retranslateMax(id, pass, r.language, target) })
                        if (target != null && byId.isNotEmpty()) DropdownMenuItem({ Text(L("Partager le texte bilingue", "Share the bilingual text")) }, { menu = false; shareBilingual(ctx, r.title, segs, byId) })
                        DropdownMenuItem({ Text(L("Partager l'audio", "Share the audio")) }, { menu = false; shareAudio(ctx, audio, r.title) })
                        DropdownMenuItem({ Text(L("Supprimer", "Delete"), color = Ink.Busy) }, { menu = false; confirmDelete = true })
                    }
                }
            }
            Column {
                Text(r.title, style = Type.Title.copy(fontSize = 28.sp, lineHeight = 32.sp), modifier = Modifier.clickable(onClickLabel = L("Renommer", "Rename")) { renaming = true })
                Text(
                    "%s · %s · %s".format(SimpleDateFormat(L("d MMM, HH:mm", "MMM d, HH:mm"), Lang.locale).format(Date(r.createdAt)), clock(r.durationMs), langs.joinToString(" + ") { LANGUAGE_NAMES[it] ?: it }),
                    style = Type.Small, modifier = Modifier.padding(top = 6.dp),
                )
            }
            Row(Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Ink.Border, RoundedCornerShape(16.dp))) {
                Segment(L("Texte", "Text"), tab == "text") { tab = "text"; voice.stop() }
                Segment(L("Résumé", "Summary"), tab == "summary") { tab = "summary"; voice.stop() }
            }
            if (tab == "text") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (final.isNotEmpty() && live.isNotEmpty()) {
                    Row(Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Ink.Border, RoundedCornerShape(16.dp))) {
                        Segment(L("Finale · ", "Final · ") + writtenBy(r.finalModel, final), !showLive) { showLive = false }
                        Segment("Live · ${writtenBy(r.liveModel, live)}", showLive) { showLive = true }
                    }
                } else Text(
                    when {
                        final.isNotEmpty() -> L("Transcription finale · ", "Final transcription · ") + writtenBy(r.finalModel, final)
                        r.liveModel != null -> L("Texte live · ", "Live text · ") + writtenBy(r.liveModel, live)
                        else -> L("Aucun modèle installé pour cette langue", "No model installed for this language")
                    },
                    style = Type.Small.copy(fontSize = 12.sp),
                )
                Spacer(Modifier.weight(1f))
                val (label, busy) = stateLabel(r, proc)
                if (busy) Text(label, style = Type.Small.copy(fontSize = 12.sp, color = Ink.Busy))
            }
            if (target == null) Box {
                Row(
                    Modifier.height(32.dp).clickable(role = Role.Button, onClickLabel = L("Traduire ce texte", "Translate this text")) { targetMenu = true },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Arrow, null, Modifier.size(14.dp), tint = Ink.Text)
                    Text(L("Traduire…", "Translate…"), style = Type.Ui.copy(fontSize = 13.sp))
                }
                TargetMenu(targetMenu, { targetMenu = false }, r.language, null, allowNone = false, onPick = ::setTarget, onInstall = onLanguages, includeSource = mixed)
            } else {
                Row(Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Ink.Border, RoundedCornerShape(16.dp))) {
                    Segment("Original", mode == "original") { view = "original" }
                    Segment(L("Traduction", "Translation"), mode == "translation") { view = "translation" }
                    Segment(L("Côte à côte", "Side by side"), mode == "side") { view = "side" }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Row(
                            Modifier.height(32.dp).clickable(role = Role.Button, onClickLabel = L("Changer la langue de traduction", "Change the translation language")) { targetMenu = true },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Arrow, null, Modifier.size(14.dp), tint = Ink.Text)
                            val shownIds = remember(segs) { segs.mapTo(HashSet()) { it.id } }
                            val by = when {
                                filling -> L("traduction…", "translating…")
                                refining?.failed == true -> L("Gemma a échoué", "Gemma failed")
                                refining != null -> (if (refining.chip) "Tensor G6" else "Gemma") + " · ${refining.done} / ${refining.total}"
                                else -> Translator.nameOf(trans.filter { it.segmentId in shownIds }.map { it.engine })
                            }
                            Text("${langName(target)} · $by", style = Type.Ui.copy(fontSize = 13.sp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Icon(Icons.ChevronDown, null, Modifier.size(14.dp), tint = Ink.Text)
                        }
                        TargetMenu(targetMenu, { targetMenu = false }, r.language, target, allowNone = true, onPick = ::setTarget, onInstall = onLanguages, includeSource = mixed)
                    }
                    val job = gemma?.takeIf { it.recordingId == id }
                    when {
                        job?.error != null -> Text(L("Échec : ", "Failed: ") + job.error, style = Type.Small.copy(fontSize = 12.sp, color = Ink.Busy), maxLines = 1,
                            modifier = Modifier.clickable { svc.clearMaxError() })
                        job != null -> Text(L("Précision max. ${job.done}/${job.total} · arrêter", "Max. accuracy ${job.done}/${job.total} · stop"), style = Type.Small.copy(fontSize = 12.sp, color = Ink.Busy),
                            modifier = Modifier.clickable(role = Role.Button) { svc.cancelMax() }.padding(vertical = 8.dp))
                        refining != null || refineStopped -> Text(
                            if (refining == null) L("Reprendre", "Resume") else if (refining.failed) L("Réessayer", "Retry") else L("Arrêter", "Stop"),
                            style = Type.Small.copy(fontSize = 12.sp, color = Ink.Accent, textDecoration = TextDecoration.Underline),
                            modifier = Modifier.clickable(role = Role.Button) {
                                if (refining == null || refining.failed) svc.resumeRefine(id, pass, r.language, target) else svc.stopRefine(id, target)
                                stops++
                            }.padding(vertical = 8.dp),
                        )
                        else -> Text(
                            if (svc.gemmaInstalled()) L("Précision max.", "Max. accuracy") else L("Précision max. : installer", "Max. accuracy: install"),
                            style = Type.Small.copy(fontSize = 12.sp, color = Ink.Accent, textDecoration = TextDecoration.Underline),
                            modifier = Modifier.clickable(role = Role.Button) {
                                if (svc.gemmaInstalled()) svc.retranslateMax(id, pass, r.language, target) else onLanguages()
                            }.padding(vertical = 8.dp),
                        )
                    }
                }
            }
            if (marks.isNotEmpty()) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                marks.forEach { m ->
                    Row(
                        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Card).border(1.dp, Ink.Border, RoundedCornerShape(16.dp))
                            .combinedClickable(
                                onClickLabel = L("Aller au repère", "Go to bookmark"), onLongClickLabel = L("Supprimer le repère", "Delete the bookmark"),
                                onLongClick = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); scope.launch { dao.deleteBookmark(m.id) } },
                            ) { seek(m.atMs); if (!playing) toggle() }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.BookmarkFilled, null, Modifier.size(12.dp), tint = Ink.Accent)
                        Text(clock(m.atMs), style = Type.Time.copy(fontSize = 12.sp, color = Ink.Text))
                    }
                }
            }
            }
            Box {
                HorizontalDivider(color = Ink.Rule)
                refining?.takeIf { tab == "text" && !it.failed }?.let { Box(Modifier.fillMaxWidth(it.done.toFloat() / it.total).height(3.dp).background(Ink.Accent)) }
            }
        }

        if (tab == "summary") SummaryPane(r, summary, summaryHash, hasText = final.isNotEmpty() || live.isNotEmpty(), onLanguages = onLanguages, modifier = Modifier.weight(1f))
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (segs.isEmpty()) item { Text(if (r.state == RecordingState.DONE) L("Aucune parole détectée.", "No speech detected.") else L("Le texte arrive…", "The text is on its way…"), style = Type.Small, modifier = Modifier.padding(top = 12.dp)) }
            items(segs, key = { it.id }) { seg ->
                val current = segs.getOrNull(currentIdx ?: -1)?.id == seg.id
                val next = segs.getOrNull(segs.indexOf(seg) + 1)?.startMs ?: Long.MAX_VALUE
                val marked = marks.any { it.atMs >= seg.startMs && it.atMs < next } || (segs.firstOrNull() == seg && marks.any { it.atMs < seg.startMs })
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (current) Ink.Highlight else Ink.Paper)
                        .combinedClickable(onClickLabel = L("Lire à partir d'ici", "Play from here"), onLongClickLabel = L("Corriger le texte", "Correct the text"), onLongClick = { editing = seg }) { seek(seg.startMs); if (!playing) toggle() }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(clock(seg.startMs), style = Type.Time.copy(color = if (current) Ink.Accent else Ink.Muted))
                        if (mixed) segs.indexOf(seg).let { k -> LanguageChange(seg.lang, segs.getOrNull(k - 1)?.lang, first = k == 0) }
                        if (marked) Icon(Icons.BookmarkFilled, L("Repère", "Bookmark"), Modifier.size(11.dp), tint = Ink.Accent)
                    }
                    val tr = byId[seg.id]?.text
                    val from = seg.lang ?: r.language
                    // Langue détectée : une phrase déjà dans la langue d'arrivée ne se répète pas côte à côte.
                    val same = from == target
                    val noModel = from in untranslatable
                    val waiting = if (noModel) "${langName(from)} → ${langName(target)}" + L(" : modèle à installer", ": model to install") else "…"
                    if (mode != "translation") Text(
                        if (current && spokenIdx == null) underlineCurrentWord(seg, pos) else buildAnnotatedString { append(seg.text) },
                        style = Type.Body.copy(fontSize = if (mode == "side") 18.sp else 19.sp, lineHeight = if (mode == "side") 26.sp else 28.sp),
                    )
                    if (mode == "translation") Text(tr ?: waiting, style = if (tr == null && noModel) Type.Small.copy(color = Ink.Faint) else Type.Body.copy(fontSize = 19.sp, lineHeight = 28.sp, color = if (tr != null) Ink.Text else Ink.Faint))
                    if (mode == "side" && !same) Text(tr ?: waiting, style = if (tr == null && noModel) Type.Small.copy(color = Ink.Faint) else Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp, fontStyle = FontStyle.Italic, color = if (tr != null) Ink.Snippet else Ink.Faint))
                }
            }
        }

        // Lecteur : vue d'ensemble, zoom ±6 s, commandes.
        Column(
            Modifier.fillMaxWidth().background(Ink.Card).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HorizontalDivider(Modifier.offset(y = (-14).dp), color = Ink.Rule)
            OverviewWave(peaks, pos.toFloat() / duration, marks.map { it.atMs.toFloat() / duration }, { seek((it * duration).toLong()) }, Modifier.fillMaxWidth().height(34.dp))
            ZoomWave(peaks, pos, marks.map { it.atMs }, { seek(pos + it) }, Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(8.dp)).background(Ink.Well))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clock(pos), style = Type.Time.copy(fontSize = 12.sp)); Text("−" + clock(duration - pos), style = Type.Time.copy(fontSize = 12.sp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp, 44.dp).clickable(role = Role.Button, onClickLabel = L("Changer la vitesse", "Change the speed")) {
                    speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size]
                    player?.let { if (it.isPlaying) it.playbackParams = PlaybackParams().setSpeed(speed) }
                }, contentAlignment = Alignment.Center) { Text(speedLabel(speed), style = Type.Ui.copy(fontSize = 13.sp)) }
                BareIconButton(Icons.Back10, L("Reculer de 10 secondes", "Back 10 seconds")) { seek(pos - 10_000) }
                Box(
                    Modifier.size(64.dp).clip(CircleShape).background(if (player != null) Ink.Text else Ink.Future)
                        .clickable(role = Role.Button, enabled = player != null) { toggle() }.semantics { contentDescription = if (playing) "Pause" else L("Lire", "Play") },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (playing) Icons.Pause else Icons.Play, null, Modifier.size(24.dp), tint = Ink.Card) }
                BareIconButton(Icons.Fwd10, L("Avancer de 10 secondes", "Forward 10 seconds")) { seek(pos + 10_000) }
                if (tab == "summary") { if (summary != null) BareIconButton(
                    if (speaking != null) Icons.SpeakerOff else Icons.Speaker,
                    if (speaking != null) L("Arrêter la lecture à voix haute", "Stop reading aloud") else L("Écouter le résumé à voix haute", "Listen to the summary"), ::speakSummary,
                ) } else if (target != null && mode != "original") BareIconButton(
                    if (speaking != null) Icons.SpeakerOff else Icons.Speaker,
                    if (speaking != null) L("Arrêter la lecture à voix haute", "Stop reading aloud") else L("Écouter la traduction à voix haute", "Listen to the translation"), ::speakTranslation,
                )
                BareIconButton(Icons.Bookmark, L("Ajouter un repère ici", "Add a bookmark here")) {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    // Pas de doublon à moins d'une seconde d'un repère existant.
                    if (marks.none { kotlin.math.abs(it.atMs - pos) < 1000 }) scope.launch { dao.insert(com.didyme.verbatim.data.Bookmark(recordingId = id, atMs = pos)) }
                }
            }
        }
    }

    if (renaming) TextDialog(L("Renommer", "Rename"), r.title, onDismiss = { renaming = false }) { t -> renaming = false; scope.launch { dao.rename(id, t.trim().ifEmpty { r.title }) } }
    editing?.let { seg -> TextDialog(L("Corriger le texte", "Correct the text"), seg.text, multiline = true, onDismiss = { editing = null }) { t ->
        editing = null
        // La traduction de l'ancien texte n'est plus valable : effacée puis refaite.
        scope.launch { dao.editSegment(seg.id, t.trim()); dao.clearTranslation(seg.id); refill++ }
    } }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(L("Supprimer « ${r.title} » ?", "Delete “${r.title}”?")) },
        text = { Text(L("L'audio et le texte seront effacés du téléphone.", "The audio and text will be erased from the phone.")) },
        confirmButton = { TextButton({ confirmDelete = false; player?.release(); scope.launch { audio.delete(); recorder.peaksFile(id).delete(); dao.delete(id); onBack() } }) { Text(L("Supprimer", "Delete"), color = Ink.Busy) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(L("Annuler", "Cancel")) } },
        containerColor = Ink.Card,
    )
}

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)
private fun speedLabel(s: Float) = if (s == s.toInt().toFloat()) "%d×".format(s.toInt()) else "%s×".format(s.toString().replace(".", L(",", ".")))

/** Le modèle qui a écrit [segs] : en langue détectée, SenseVoice écrit le chinois à la place de Parakeet. */
private fun writtenBy(id: String?, segs: List<SegmentRow>): String {
    val chinese = if (id == ModelChoice.AUTO) segs.count { it.lang == Chinese.CODE } else 0
    return if (chinese == 0) modelLabel(id) else if (chinese == segs.size) modelLabel(ModelChoice.CHINESE) else "${modelLabel(id)} + ${modelLabel(ModelChoice.CHINESE)}"
}

private fun modelLabel(id: String?) = when {
    id == null -> "—"
    id.startsWith("kroko") -> "Kroko"
    id.startsWith("parakeet") -> "Parakeet"
    id == ModelChoice.CHINESE -> "SenseVoice"
    id.startsWith("cohere") -> "Cohere"
    id.startsWith("canary") -> "Canary"
    else -> id
}

@Composable
internal fun Segment(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(30.dp).background(if (selected) Ink.Text else Ink.Card).clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Ui.copy(fontSize = 12.sp, color = if (selected) Ink.Card else Ink.Text)) }
}

/**
 * Mot en cours souligné. Faute d'horodatage par mot (à venir), on répartit la durée du segment
 * au prorata du nombre de caractères : juste à un mot près sur une diction régulière.
 */
/** Un mot, ou un caractère chinois avec la ponctuation qui le suit. */
private val WORD = Regex("[\\u3400-\\u9FFF][\\u3000-\\u303F\\uFF00-\\uFFEF]*|[^\\s\\u3400-\\u9FFF]+")

private fun underlineCurrentWord(seg: SegmentRow, pos: Long) = buildAnnotatedString {
    val f = ((pos - seg.startMs).toFloat() / (seg.endMs - seg.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
    val target = (f * seg.text.length).toInt()
    val words = WORD.findAll(seg.text).toList()
    val w = words.firstOrNull { target <= it.range.last } ?: words.lastOrNull()
    if (w == null) { append(seg.text); return@buildAnnotatedString }
    append(seg.text.substring(0, w.range.first))
    withStyle(SpanStyle(textDecoration = TextDecoration.Underline, color = Ink.Text)) { append(w.value) }
    append(seg.text.substring(w.range.last + 1))
}

@Composable
fun TextDialog(title: String, initial: String, multiline: Boolean = false, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = Type.Title.copy(fontSize = 22.sp)) },
        text = { OutlinedTextField(text, { text = it }, singleLine = !multiline, textStyle = if (multiline) Type.Body.copy(fontSize = 17.sp) else Type.Ui, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton({ onConfirm(text) }) { Text(L("Enregistrer", "Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(L("Annuler", "Cancel")) } },
        containerColor = Ink.Card,
    )
}

private fun shareText(ctx: android.content.Context, title: String, segs: List<SegmentRow>) {
    val body = segs.joinToString("\n\n") { "[${clock(it.startMs)}] ${it.text}" }
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, "$title\n\n$body"), L("Partager le texte", "Share the text")))
}

private fun shareBilingual(ctx: android.content.Context, title: String, segs: List<SegmentRow>, byId: Map<Long, TranslationRow>) {
    val body = segs.joinToString("\n\n") { s -> "[${clock(s.startMs)}] ${s.text}" + (byId[s.id]?.let { "\n${it.text}" } ?: "") }
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, "$title\n\n$body"), L("Partager le texte bilingue", "Share the bilingual text")))
}

private fun shareAudio(ctx: android.content.Context, file: File, title: String) {
    if (!file.exists()) return
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    val type = if (file.extension == "ogg") "audio/ogg" else "audio/*"
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), L("Partager l'audio", "Share the audio")))
}
