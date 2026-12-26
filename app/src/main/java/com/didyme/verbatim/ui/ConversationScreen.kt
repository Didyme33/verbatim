package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import com.didyme.verbatim.Lang
import com.didyme.verbatim.plural
import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.engine.Translator
import com.didyme.verbatim.recorder.Conversation
import com.didyme.verbatim.recorder.ConversationState
import com.didyme.verbatim.recorder.LiveGemma
import com.didyme.verbatim.recorder.ready
import com.didyme.verbatim.recorder.Said
import com.didyme.verbatim.recorder.TranslationService
import com.didyme.verbatim.recorder.Turn
import kotlinx.coroutines.launch

/** Libellés du mode conversation dans la langue de chaque moitié : parler, écoute, traitement. */
private val WORDS = mapOf(
    "fr" to Triple("Parler", "J'écoute… touchez pour terminer", "Traduction…"),
    "en" to Triple("Speak", "Listening… tap to finish", "Translating…"),
    "es" to Triple("Hablar", "Escuchando… toque para terminar", "Traduciendo…"),
    "de" to Triple("Sprechen", "Ich höre zu… zum Beenden tippen", "Übersetzung…"),
    "it" to Triple("Parla", "Ascolto… tocca per finire", "Traduzione…"),
    "pt" to Triple("Falar", "Ouvindo… toque para terminar", "Traduzindo…"),
    "nl" to Triple("Spreek", "Ik luister… tik om te stoppen", "Vertalen…"),
    "pl" to Triple("Mów", "Słucham… dotknij, aby zakończyć", "Tłumaczenie…"),
    "cs" to Triple("Mluvte", "Poslouchám… klepnutím ukončíte", "Překládám…"),
    "sk" to Triple("Hovorte", "Počúvam… ťuknutím ukončíte", "Prekladám…"),
    "uk" to Triple("Говоріть", "Слухаю… торкніться, щоб завершити", "Перекладаю…"),
    "ru" to Triple("Говорите", "Слушаю… нажмите, чтобы закончить", "Перевожу…"),
    "zh" to Triple("说话", "正在听…… 点按结束", "正在翻译……"),
)

/** Mode conversation (maquette « Mode conversation ») : moi en bas, l'interlocuteur en haut, retourné. */
@Composable
fun ConversationScreen(onBack: () -> Unit, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    val settings by prefs.settings.collectAsState()
    val session = remember { Conversation.open(ctx) }
    // L'écran s'en va (Langues, thème changé) : le micro se referme, la conversation reste.
    DisposableEffect(Unit) { onDispose { session.pause() } }
    // Posé entre deux personnes, le téléphone se croit souvent couché ; couché, il n'y aurait plus la place des phrases.
    DisposableEffect(Unit) {
        val activity = ctx as? Activity
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    val s by session.state.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val translation = remember { TranslationService.get(ctx) }
    val live by translation.live.collectAsState()
    val translators = remember(live, s.shown.size) { translation.translators() }
    val choice = translators.size > 1
    val chip = remember(live) { translation.chipInstalled() }
    val engine = (s.engine ?: Translator.starting(Translator.of(settings.talkEngine), settings.pair.first, settings.pair.second)).takeIf { it in translators } ?: Translator.BERGAMOT
    fun close() { session.close(); onBack() }
    // Rien n'a été dit : rien à demander.
    fun leave() { if (s.said.isEmpty()) close() else { session.pause(); asking = true } }
    BackHandler(onBack = ::leave)

    val (mine, theirs) = settings.pair
    // Un Gemma n'occupe la mémoire que tant que l'écran se voit : appli en arrière-plan, Android la fermerait
    // pour la reprendre, et la conversation serait perdue.
    LifecycleStartEffect(engine, mine, theirs) {
        session.hold(engine, mine, theirs)
        onStopOrDispose { }
    }
    LifecycleStartEffect(Unit) { onStopOrDispose { session.release() } }
    // Ce qui manque, recalculé au retour de l'écran Langues.
    val missingMine = remember(mine, theirs, s.shown.size) { session.missing(mine, theirs) }
    val missingTheirs = remember(mine, theirs, s.shown.size) { session.missing(theirs, mine) }

    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding().navigationBarsPadding()) {
        Half(
            side = 1, lang = theirs, other = mine, s = s, signed = choice, missing = missingTheirs, primary = false,
            modifier = Modifier.weight(1f).fillMaxWidth().graphicsLayer(rotationZ = 180f).background(Ink.Tint),
            onMic = { session.toggle(1, theirs, mine, settings.speakAloud, engine) }, onReplay = { session.replay(1) }, onLanguages = onLanguages,
        )
        val progress = (live[engine] as? LiveGemma.Loading)?.percent
        Column(
            Modifier.fillMaxWidth().heightIn(min = if (choice) 126.dp else 60.dp).drawBehind {
                if (progress != null) drawRect(Ink.Accent, Offset(0f, size.height - 3.dp.toPx()), Size(size.width * progress / 100f, 3.dp.toPx()))
            }.padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                BareIconButton(Icons.Close, L("Fermer la conversation", "Close the conversation"), ::leave)
                Box {
                    Row(
                        Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(Ink.Card).border(1.dp, Ink.Border, RoundedCornerShape(17.dp))
                            .clickable(role = Role.Button, onClickLabel = L("Changer la langue de l'interlocuteur", "Change the other person's language")) { menu = true }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(langName(mine), style = Type.Ui.copy(fontSize = 13.sp))
                        Icon(Icons.Swap, null, Modifier.size(14.dp), tint = Ink.Text)
                        Text(langName(theirs), style = Type.Ui.copy(fontSize = 13.sp))
                    }
                    TargetMenu(menu, { menu = false }, mine, theirs, allowNone = false, onPick = { l -> if (l != null) prefs.update { it.withPair(mine = false, l) } }, onInstall = onLanguages)
                }
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Switch) { prefs.update { it.copy(speakAloud = !it.speakAloud) } }
                        .semantics { contentDescription = if (settings.speakAloud) L("Lecture à voix haute activée", "Read aloud on") else L("Lecture à voix haute coupée", "Read aloud off") },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (settings.speakAloud) Icons.Speaker else Icons.SpeakerOff, null, Modifier.size(22.dp), tint = if (settings.speakAloud) Ink.Accent else Ink.Muted) }
            }
            if (choice) {
                TranslatorSwitch(translators, engine, chip) { e ->
                    if (e != engine || live[e] is LiveGemma.Failed) session.use(e, mine, theirs, settings.speakAloud)
                }
                TranslatorStatus(live[engine], engine, chip, writing = s.shown.values.any { it.writing } || s.redo && s.working != null, redo = s.redo)
            }
        }
        HorizontalDivider(color = Ink.Border)
        Half(
            side = 0, lang = mine, other = theirs, s = s, signed = choice, missing = missingMine, primary = true,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            onMic = { session.toggle(0, mine, theirs, settings.speakAloud, engine) }, onReplay = { session.replay(0) }, onLanguages = onLanguages,
        )
    }
    if (asking) KeepSheet(
        s.said, onKeep = { scope.launch { if (session.keep()) close() else asking = false } }, onDrop = ::close, onContinue = { asking = false },
    )
}

/** Qui traduit : un appui change, et la dernière phrase est reprise (maquette « V-Switch »). */
@Composable
private fun TranslatorSwitch(translators: List<Translator>, chosen: Translator, chip: Boolean, onPick: (Translator) -> Unit) {
    // En très grands caractères, la rangée défile plutôt que de couper les noms.
    Row(Modifier.clip(RoundedCornerShape(19.dp)).background(Ink.Card).border(1.dp, Ink.Border, RoundedCornerShape(19.dp)).horizontalScroll(rememberScrollState())) {
        for (t in translators) {
            val on = t == chosen
            Box(
                Modifier.heightIn(min = 38.dp).clip(RoundedCornerShape(19.dp)).background(if (on) Ink.Text else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onPick(t) }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(t.title(chip), style = Type.Ui.copy(fontSize = 13.sp, color = if (on) Ink.Paper else Ink.Text), maxLines = 1) }
        }
    }
}

/** Où en est celui qu'on a choisi : il se charge, il est prêt, il traduit, ou Bergamot le remplace. */
@Composable
private fun TranslatorStatus(live: LiveGemma?, chosen: Translator, chip: Boolean, writing: Boolean, redo: Boolean) {
    val (text, busy) = when {
        live is LiveGemma.Failed -> (if (live.memory) L("Mémoire insuffisante, Bergamot traduit", "Not enough memory, using Bergamot")
            else L("En échec, Bergamot traduit", "Failed, using Bergamot")) to true
        live is LiveGemma.Loading -> (live.percent?.let { L("Se charge · $it %", "Loading · $it%") } ?: L("Se charge…", "Loading…")).let {
            if (redo) it.removeSuffix("…") + L(", puis reprend la phrase", ", then redoes the sentence") else it
        } to true
        writing -> L("Traduit…", "Translating…") to true
        live == LiveGemma.Plain && chip -> L("Tensor G6 en échec, Gemma ordinaire", "Tensor G6 failed, using regular Gemma") to true
        live.ready || chosen == Translator.BERGAMOT -> L("Prêt", "Ready") to false
        else -> "" to false
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (writing) Box(Modifier.size(7.dp).clip(CircleShape).background(Ink.Accent))
        Text(text, style = Type.Small.copy(fontSize = 12.sp, color = if (busy) Ink.Busy else Ink.Muted), maxLines = 1)
    }
}

/** « en français et en slovaque » / “in French and Slovak”. */
private fun inLanguages(codes: List<String>): String {
    val names = codes.map { L("en ", "") + langName(it).let { n -> if (Lang.french) n.lowercase() else n } }
    return L("", "in ") + if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString(", ") + L(" et ", " and ") + names.last()
}

/** En fermant : garder ou non (maquette « K-Close »). Balayer la feuille ou revenir en arrière, c'est continuer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeepSheet(said: List<Said>, onKeep: () -> Unit, onDrop: () -> Unit, onContinue: () -> Unit) {
    var keeping by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onContinue, modifier = Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.Card, dragHandle = null) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(L("Garder cette conversation ?", "Keep this conversation?"), style = Type.Title.copy(fontSize = 24.sp, lineHeight = 30.sp))
            Text(
                plural(said.size, "phrase", "sentence") + ", " + inLanguages(said.sortedBy { it.side }.flatMap { if (it.side == 0) listOf(it.lang, it.to) else listOf(it.to, it.lang) }.distinct()) + ". " +
                    L("Seul le texte est gardé, avec ses traductions : les voix ne sont pas enregistrées.", "Only the text is kept, with its translations: voices are not recorded."),
                style = Type.Ui.copy(lineHeight = 22.sp, color = Ink.Snippet), modifier = Modifier.padding(bottom = 10.dp),
            )
            SheetButton(L("Garder", "Keep"), 52.dp, Modifier.background(Ink.Text), Ink.Paper, enabled = !keeping) { keeping = true; onKeep() }
            SheetButton(L("Ne pas garder", "Don't keep"), 48.dp, Modifier.border(1.dp, Ink.Border, RoundedCornerShape(24.dp)), Ink.Text, enabled = !keeping, onDrop)
            SheetButton(L("Continuer la conversation", "Continue the conversation"), 48.dp, Modifier, Ink.Muted, enabled = !keeping, onContinue)
        }
    }
}

@Composable
private fun SheetButton(text: String, height: Dp, look: Modifier, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = height).clip(RoundedCornerShape(26.dp)).then(look).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Ui.copy(fontSize = 16.sp, fontWeight = FontWeight(500), color = color), textAlign = TextAlign.Center) }
}

/** Une moitié : la dernière phrase de l'autre traduite en [lang] (grande), l'original (petit), le micro. */
@Composable
private fun Half(
    side: Int, lang: String, other: String, s: ConversationState, missing: List<String>, primary: Boolean, signed: Boolean, modifier: Modifier,
    onMic: () -> Unit, onReplay: () -> Unit, onLanguages: () -> Unit,
) {
    val (speak, listening, working) = WORDS[lang] ?: WORDS.getValue("en")
    val turn: Turn? = s.shown[side]
    val active = s.listening == side
    Column(modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(langName(lang).uppercase(), style = Type.Overline, modifier = Modifier.weight(1f))
            if (turn != null && !turn.writing) BareIconButton(Icons.Speaker, L("Réécouter", "Play again"), onReplay)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Une longue phrase défile ; ce qui suit reste en vue.
            if (turn != null) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    buildAnnotatedString { append(turn.translated); if (turn.writing) withStyle(SpanStyle(color = Ink.Accent)) { append("▏") } },
                    style = Type.Body.copy(fontSize = 26.sp, lineHeight = 35.sp),
                )
                Text(turn.original, style = Type.Body.copy(fontSize = 16.sp, lineHeight = 22.sp, fontStyle = FontStyle.Italic, color = Ink.Muted))
            }
            // Le nom seul en face, dont les libellés ne sont pas traduits.
            if (turn != null && signed && !turn.writing) {
                val by = Translator.name(turn.engine)
                Text(if (side == 0) L("Traduit par $by", "Translated by $by") else by, style = Type.Small.copy(fontSize = 12.sp))
            }
            when {
                active -> Text(listening, style = Type.Small.copy(color = Ink.Accent))
                s.working == side -> Text(working, style = Type.Small)
                s.working == 1 - side -> Text(WORDS[lang]?.third ?: "…", style = Type.Small)
            }
            if (missing.isNotEmpty()) Text(
                L("À installer : ", "To install: ") + missing.joinToString(", ") + " →",
                style = Type.Small.copy(color = Ink.Accent), modifier = Modifier.clickable(role = Role.Button, onClick = onLanguages).padding(vertical = 6.dp),
            )
            if (side == 0) s.error?.let { Text(it, style = Type.Small.copy(color = Ink.Busy)) }
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val size = if (primary) 80.dp else 72.dp
            val ring = (6 + 18 * s.level.coerceIn(0f, 1f)).dp
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size + 24.dp)) {
                if (active) Box(Modifier.size(size + ring).clip(CircleShape).background(Ink.Highlight))
                val enabled = missing.isEmpty() && s.working == null
                Box(
                    Modifier.size(size).graphicsLayer(alpha = if (enabled || active) 1f else 0.4f).clip(CircleShape)
                        .background(if (primary || active) Ink.Accent else Ink.Card)
                        .then(if (primary || active) Modifier else Modifier.border(1.dp, Ink.Border, CircleShape))
                        .clickable(role = Role.Button, enabled = enabled) { onMic() }
                        .semantics { contentDescription = if (active) L("Terminer la phrase", "End the sentence") else "$speak (${langName(lang)})" },
                    contentAlignment = Alignment.Center,
                ) {
                    if (active) Box(Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).background(Ink.OnAccent))
                    else Icon(Icons.Mic, null, Modifier.size(28.dp), tint = if (primary) Ink.OnAccent else Ink.Text)
                }
            }
            Text(speak, style = Type.Small)
        }
    }
}
