package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.data.Recording
import com.didyme.verbatim.data.SummaryRow
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.engine.SummaryKind
import com.didyme.verbatim.engine.SummaryText
import com.didyme.verbatim.recorder.SummaryService

/** Le texte du résumé, à plat (partage, copie, lecture à voix haute). */
fun summaryPlain(s: SummaryRow) = SummaryText.plain(SummaryText.parse(s.text, s.lang))

fun shareSummary(ctx: Context, title: String, s: SummaryRow) {
    val subject = title + L(" — résumé", " — summary")
    val body = "$subject\n\n${summaryPlain(s)}"
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body), L("Partager le résumé", "Share the summary")))
}

/**
 * Onglet « Résumé » du lecteur : choix du format, écriture au fil de l'eau, résumé rangé en base.
 * [segsHash] = empreinte du texte affiché, pour signaler un résumé devenu obsolète.
 */
@Composable
fun SummaryPane(r: Recording, summary: SummaryRow?, segsHash: Long, hasText: Boolean, onLanguages: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val svc = remember { SummaryService.get(ctx) }
    val prefs = remember { Prefs.get(ctx) }
    val settings by prefs.settings.collectAsState()
    val job by svc.job.collectAsState()
    val mine = job?.takeIf { it.recordingId == r.id }
    var choosing by remember(r.id) { mutableStateOf(false) }
    val lang0 = summary?.lang ?: r.language.takeIf { it in LANGUAGE_NAMES } ?: "fr"
    var lang by remember(r.id, summary?.lang) { mutableStateOf(lang0) }
    val talk = r.conversationWith != null
    var kind by remember(r.id, summary?.kind) { mutableStateOf(summary?.kind?.let { runCatching { SummaryKind.valueOf(it) }.getOrNull() } ?: if (talk) SummaryKind.CONVERSATION else runCatching { SummaryKind.valueOf(settings.summaryKind) }.getOrDefault(SummaryKind.MEETING)) }
    fun start(k: SummaryKind = kind, gpu: Boolean? = null) { choosing = false; svc.start(r.id, k, lang, gpu) }

    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when {
            mine?.error != null -> {
                Text(L("Le résumé a échoué.", "The summary failed."), style = Type.Body.copy(fontSize = 19.sp))
                Text(mine.error, style = Type.Small.copy(fontSize = 12.sp, color = Ink.Busy))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    LinkButton(L("Réessayer", "Try again")) { svc.clearError(); start(mine.kind) }
                    if (mine.gpu) LinkButton(L("Réessayer sur le CPU", "Try again on the CPU")) { svc.clearError(); start(mine.kind, gpu = false) }
                }
                if (mine.gpu) Text(L("Si le GPU échoue souvent, choisissez CPU dans Réglages › Résumé.", "If the GPU fails often, choose CPU in Settings › Summary."), style = Type.Small.copy(fontSize = 12.sp))
            }
            mine != null -> Progress(mine.text, mine.progress, mine.step, mine.steps, mine.relay, onStop = svc::stop)
            job != null && summary == null -> Text(L("Un autre résumé est en cours ; celui-ci pourra être lancé ensuite.", "Another summary is in progress; this one can be started afterwards."), style = Type.Small)
            summary != null && !choosing -> Done(r, summary, stale = summary.sourceHash != segsHash, onRedo = { choosing = true }, onKind = { k -> kind = k; start(k) })
            else -> Start(talk, kind, { kind = it; if (!talk) prefs.update { s -> s.copy(summaryKind = it.name) } }, lang, { lang = it }, hasText, svc.installed(), busy = job != null, onStart = { start() }, onInstall = onLanguages,
                onCancel = if (summary != null) ({ choosing = false }) else null)
        }
    }
}

@Composable
private fun Start(talk: Boolean, kind: SummaryKind, onKind: (SummaryKind) -> Unit, lang: String, onLang: (String) -> Unit, hasText: Boolean, installed: Boolean, busy: Boolean, onStart: () -> Unit, onInstall: () -> Unit, onCancel: (() -> Unit)?) {
    Text(if (talk) L("Quel genre de résumé ?", "What kind of summary?") else L("Quel genre d'enregistrement ?", "What kind of recording?"), style = Type.Title.copy(fontSize = 22.sp))
    SummaryKind.entries.forEach { k ->
        val on = k == kind
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) Ink.Card else Ink.Paper)
                .border(if (on) 1.5.dp else 1.dp, if (on) Ink.Text else Ink.Border, RoundedCornerShape(12.dp))
                .clickable(role = Role.RadioButton) { onKind(k) }.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.padding(top = 2.dp).size(18.dp).clip(CircleShape).border(1.6.dp, Ink.Text, CircleShape), contentAlignment = Alignment.Center) {
                if (on) Box(Modifier.size(8.dp).clip(CircleShape).background(Ink.Text))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(k.label, style = Type.Ui.copy(fontWeight = FontWeight(500)))
                Text(k.hint, style = Type.Small)
            }
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(L("Langue du résumé", "Summary language"), style = Type.Ui, modifier = Modifier.weight(1f))
        var open by remember { mutableStateOf(false) }
        Box {
            Row(
                Modifier.height(44.dp).clickable(role = Role.Button, onClickLabel = L("Choisir la langue du résumé", "Choose the summary language")) { open = true },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(langName(lang), style = Type.Small.copy(fontSize = 14.sp))
                Icon(Icons.ChevronDown, null, Modifier.size(14.dp), tint = Ink.Muted)
            }
            DropdownMenu(open, { open = false }) {
                LANGUAGE_NAMES.forEach { (code, name) ->
                    DropdownMenuItem({ Text(name, style = Type.Ui.copy(fontWeight = if (code == lang) FontWeight(600) else FontWeight(400))) }, { onLang(code); open = false })
                }
            }
        }
    }
    HorizontalDivider(color = Ink.Rule)
    Spacer(Modifier.height(8.dp))
    when {
        !hasText -> Text(L("Pas encore de texte à résumer.", "No text to summarize yet."), style = Type.Small)
        !installed -> {
            BigButton(L("Installer le modèle de résumé", "Install the summary model"), outlined = true, onClick = onInstall)
            Text(L("Gemma 4 E2B, 2,6 Go, à installer une fois dans Langues.", "Gemma 4 E2B, 2.6 GB, installed once in Languages."), style = Type.Small.copy(fontSize = 12.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        else -> {
            BigButton(L("Résumer", "Summarize"), enabled = !busy, onClick = onStart)
            onCancel?.let { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LinkButton(L("Annuler, garder le résumé actuel", "Cancel, keep the current summary"), onClick = it) } }
            Text(if (busy) L("Un autre résumé est en cours.", "Another summary is in progress.") else L("Gemma 4 E2B sur le téléphone. Rien ne quitte l'appareil.", "Gemma 4 E2B on the phone. Nothing leaves the device."),
                style = Type.Small.copy(fontSize = 12.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Progress(text: String, progress: Float, step: Int, steps: Int, relay: String?, onStop: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(if (text.isEmpty()) L("Lecture du texte…", "Reading the text…") else L("Écriture du résumé…", "Writing the summary…"), style = Type.Ui.copy(fontSize = 13.sp), modifier = Modifier.weight(1f))
            if (steps > 1) Text(L("Partie $step sur $steps", "Part $step of $steps"), style = Type.Time.copy(fontSize = 12.sp))
        }
        LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)), color = Ink.Accent, trackColor = Ink.Rule, drawStopIndicator = {})
        relay?.let { Text(it, style = Type.Small.copy(fontSize = 12.sp)) }
    }
    if (text.isNotEmpty()) Text(text, style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp))
    BigButton(L("Arrêter", "Stop"), outlined = true, onClick = onStop)
    Text(L("Vous pouvez quitter cet écran : le résumé continue et s'affichera ici.", "You can leave this screen: the summary keeps going and will show up here."), style = Type.Small.copy(fontSize = 12.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Done(r: Recording, s: SummaryRow, stale: Boolean, onRedo: () -> Unit, onKind: (SummaryKind) -> Unit) {
    val ctx = LocalContext.current
    val sections = remember(s.text, s.lang) { SummaryText.parse(s.text, s.lang) }
    val kind = runCatching { SummaryKind.valueOf(s.kind) }.getOrDefault(SummaryKind.MEETING)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        var open by remember { mutableStateOf(false) }
        Box(Modifier.weight(1f)) {
            Row(
                Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Card).border(1.dp, Ink.Border, RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button, onClickLabel = L("Changer le format du résumé", "Change the summary format")) { open = true }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(kind.label, style = Type.Ui.copy(fontSize = 13.sp))
                Icon(Icons.ChevronDown, null, Modifier.size(14.dp), tint = Ink.Text)
            }
            DropdownMenu(open, { open = false }) {
                SummaryKind.entries.forEach { k ->
                    DropdownMenuItem({ Text(k.label, style = Type.Ui.copy(fontWeight = if (k == kind) FontWeight(600) else FontWeight(400))) }, { open = false; if (k != kind) onKind(k) })
                }
            }
        }
        Text((if (s.engine == SummaryService.CHIP) "Tensor G6" else "Gemma 4 · ${s.engine.uppercase()}") + " · %.0f s".format(s.seconds), style = Type.Time)
    }
    if (stale) Text(L("Le texte a changé depuis ce résumé.", "The text has changed since this summary."), style = Type.Small.copy(fontSize = 12.sp, color = Ink.Busy),
        modifier = Modifier.clickable(role = Role.Button, onClickLabel = L("Refaire le résumé", "Redo the summary"), onClick = onRedo).padding(vertical = 4.dp))
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            sections.forEach { sec ->
                // Actions (Réunion) et À faire (Note) ressortent, comme la phrase en cours dans le texte.
                val strong = sec.heading == 3 || sec.heading == 5
                Column(
                    Modifier.then(if (strong) Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Ink.Highlight).padding(horizontal = 10.dp, vertical = 8.dp) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // Le titre « Résumé » est implicite : le paragraphe d'ouverture se lit sans.
                    if (sec.title != null && sec.heading != 0) Text(sec.title.uppercase(), style = Type.Overline.copy(fontWeight = FontWeight(600), color = if (strong) Ink.Accent else Ink.Muted))
                    sec.paragraphs.forEach { p ->
                        Text(p, style = Type.Body.copy(fontSize = if (sec.heading == 4) 21.sp else 18.sp, lineHeight = 26.sp, fontWeight = if (sec.heading == 4) FontWeight(500) else FontWeight(400)))
                    }
                    sec.bullets.forEach { b ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("•", style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp))
                            Text(b, style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp))
                        }
                    }
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        LinkButton(L("Refaire le résumé", "Redo the summary"), accent = true, onClick = onRedo)
        LinkButton(L("Copier", "Copy")) {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(L("Résumé", "Summary"), summaryPlain(s)))
        }
        LinkButton(L("Partager", "Share")) { shareSummary(ctx, r.title, s) }
    }
    Text(if (r.conversationWith != null) L("Résumé automatique, hors ligne : vérifiez noms, chiffres et dates.", "Automatic offline summary: check names, figures and dates.")
        else L("Résumé automatique, hors ligne. Les personnes ne sont pas identifiées : vérifiez noms, chiffres et dates.", "Automatic offline summary. Speakers are not identified: check names, figures and dates."), style = Type.Small.copy(fontSize = 12.sp, lineHeight = 17.sp))
}

@Composable
private fun LinkButton(text: String, accent: Boolean = false, onClick: () -> Unit) {
    Text(text, style = Type.Ui.copy(fontSize = 13.sp, color = if (accent) Ink.Accent else Ink.Text, textDecoration = TextDecoration.Underline),
        modifier = Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick).wrapContentHeight())
}

@Composable
private fun BigButton(text: String, outlined: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp))
            .then(if (outlined) Modifier.border(1.5.dp, Ink.Text, RoundedCornerShape(26.dp)) else Modifier.background(if (enabled) Ink.Accent else Ink.Future))
            .clickable(role = Role.Button, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Ui.copy(fontSize = 16.sp, fontWeight = FontWeight(500), color = if (outlined) Ink.Text else Ink.OnAccent)) }
}
