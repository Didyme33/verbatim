package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.recorder.Conversation
import com.didyme.verbatim.recorder.ConversationState
import com.didyme.verbatim.recorder.Turn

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
)

/** Mode conversation (maquette « Mode conversation ») : moi en bas, l'interlocuteur en haut, retourné. */
@Composable
fun ConversationScreen(onBack: () -> Unit, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    val settings by prefs.settings.collectAsState()
    val session = remember { Conversation(ctx) }
    DisposableEffect(Unit) { onDispose { session.close() } }
    val s by session.state.collectAsState()
    var menu by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    val mine = settings.language
    val theirs = settings.conversationLang.takeIf { it != mine } ?: if (mine == "en") "fr" else "en"
    // Ce qui manque, recalculé au retour de l'écran Langues.
    val missingMine = remember(mine, theirs, s.shown.size) { session.missing(mine, theirs) }
    val missingTheirs = remember(mine, theirs, s.shown.size) { session.missing(theirs, mine) }

    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding().navigationBarsPadding()) {
        Half(
            side = 1, lang = theirs, other = mine, s = s, missing = missingTheirs, primary = false,
            modifier = Modifier.weight(1f).fillMaxWidth().graphicsLayer(rotationZ = 180f).background(Ink.Tint),
            onMic = { session.toggle(1, theirs, mine, settings.speakAloud) }, onReplay = { session.replay(1, theirs) }, onLanguages = onLanguages,
        )
        Row(
            Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BareIconButton(Icons.Close, L("Fermer la conversation", "Close the conversation"), onBack)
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
                TargetMenu(menu, { menu = false }, mine, theirs, allowNone = false, onPick = { l -> if (l != null) prefs.update { it.copy(conversationLang = l) } }, onInstall = onLanguages)
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Switch) { prefs.update { it.copy(speakAloud = !it.speakAloud) } }
                    .semantics { contentDescription = if (settings.speakAloud) L("Lecture à voix haute activée", "Read aloud on") else L("Lecture à voix haute coupée", "Read aloud off") },
                contentAlignment = Alignment.Center,
            ) { Icon(if (settings.speakAloud) Icons.Speaker else Icons.SpeakerOff, null, Modifier.size(22.dp), tint = if (settings.speakAloud) Ink.Accent else Ink.Muted) }
        }
        HorizontalDivider(color = Ink.Border)
        Half(
            side = 0, lang = mine, other = theirs, s = s, missing = missingMine, primary = true,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            onMic = { session.toggle(0, mine, theirs, settings.speakAloud) }, onReplay = { session.replay(0, mine) }, onLanguages = onLanguages,
        )
    }
}

/** Une moitié : la dernière phrase de l'autre traduite en [lang] (grande), l'original (petit), le micro. */
@Composable
private fun Half(
    side: Int, lang: String, other: String, s: ConversationState, missing: List<String>, primary: Boolean, modifier: Modifier,
    onMic: () -> Unit, onReplay: () -> Unit, onLanguages: () -> Unit,
) {
    val (speak, listening, working) = WORDS[lang] ?: WORDS.getValue("en")
    val turn: Turn? = s.shown[side]
    val active = s.listening == side
    Column(modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(langName(lang).uppercase(), style = Type.Overline, modifier = Modifier.weight(1f))
            if (turn != null) BareIconButton(Icons.Speaker, L("Réécouter", "Play again"), onReplay)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (turn != null) {
                Text(turn.translated, style = Type.Body.copy(fontSize = 26.sp, lineHeight = 35.sp))
                Text(turn.original, style = Type.Body.copy(fontSize = 16.sp, lineHeight = 22.sp, fontStyle = FontStyle.Italic, color = Ink.Muted))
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
