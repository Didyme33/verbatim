package com.didyme.verbatim.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.Icon as TileIcon
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.didyme.verbatim.CaptionTile
import com.didyme.verbatim.L
import com.didyme.verbatim.Lang
import com.didyme.verbatim.MainActivity
import com.didyme.verbatim.R
import com.didyme.verbatim.data.CaptionStyle
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.data.Settings
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.recorder.CaptionProblem
import com.didyme.verbatim.recorder.CaptionState
import com.didyme.verbatim.recorder.Captions
import com.didyme.verbatim.recorder.Recorder
import com.didyme.verbatim.recorder.TranslationService
import com.didyme.verbatim.recorder.captionTarget

// --- Les sous-titres --------------------------------------------------------------------------

private val Night = Color(0xFF1F1B16)
private val Cream = Color(0xFFD9CFBC)

private val CaptionStyle.Font.family get() = when (this) {
    CaptionStyle.Font.PLEX -> Type.Sans
    CaptionStyle.Font.SERIF -> Type.Serif
    CaptionStyle.Font.MONO -> Type.Mono
    CaptionStyle.Font.SYSTEM -> FontFamily.Default
}

/** La largeur des sous-titres, en dp : presque tout l'écran, sans s'étaler quand il est couché. */
fun captionWidth(c: Configuration) = minOf(c.screenWidthDp - 48, 580)

/** Ce qui se pose sur l'appli : le texte, un mot sur ce qui se passe, ou une simple pastille quand plus rien n'est dit. */
@Composable
fun Caption(s: CaptionState, style: CaptionStyle) {
    val screen = LocalConfiguration.current
    val wide = screen.screenWidthDp > screen.screenHeightDp
    val note = when (val p = s.problem) {
        CaptionProblem.Blocked -> L("Aucun son reçu : cette appli interdit peut-être de le capter.", "No sound coming through: this app may forbid capturing it.")
        CaptionProblem.NoModel -> s.from.let { if (it == null) L("Rien n’est installé pour détecter la langue.", "Nothing is installed to detect the language.") else langName(it) + L(" : transcription à installer.", ": transcription to install.") }
        is CaptionProblem.Failed -> L("Les sous-titres se sont arrêtés : ", "Captions stopped: ") + p.message
        is CaptionProblem.NoTranslation, null -> when {
            s.paused -> L("En pause", "Paused")
            !s.ready -> L("Chargement…", "Loading…")
            else -> null
        }
    }
    val original = s.original()
    val translated = s.translated()
    if (note == null && s.quiet) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(Night.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) { Icon(Icons.Captions, null, Modifier.size(22.dp), tint = Color.White) }
        return
    }
    val width = Modifier.width(captionWidth(screen).dp)
    if (note != null || original.isEmpty() && translated.isNullOrEmpty()) CaptionText(null, note ?: L("J’écoute…", "Listening…"), style, wide, width, quiet = true)
    else {
        val missing = (s.problem as? CaptionProblem.NoTranslation)?.let { langName(it.from) + " → " + langName(it.to) + L(" : à installer", ": to install") }
        CaptionText(
            if (missing != null) missing else original.takeIf { translated != null && (style.original || translated.isEmpty()) },
            if (missing != null) original else translated ?: original, style, wide, width,
        )
    }
}

/** L'original en petit au-dessus, le texte principal dessous ; chacun ne montre que ses dernières lignes. */
@Composable
fun CaptionText(above: String?, main: String, style: CaptionStyle, centered: Boolean, modifier: Modifier = Modifier, quiet: Boolean = false) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    val small = maxOf(12f, style.size * 0.7f)
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Night.copy(alpha = style.back / 100f)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (!above.isNullOrEmpty()) Tail(above, style.lines, TextStyle(fontFamily = style.font.family, fontSize = small.sp, lineHeight = (small * 1.35f).sp, color = Cream, textAlign = align))
        if (main.isNotEmpty()) Tail(main, if (quiet) 6 else style.lines, TextStyle(fontFamily = style.font.family, fontWeight = FontWeight(500), fontSize = style.size.sp, lineHeight = (style.size * 1.35f).sp, color = if (quiet) Cream else Color(style.color.rgb), textAlign = align))
    }
}

/** Les [lines] dernières lignes de [text] : ce qui précède défile vers le haut. */
@Composable
private fun Tail(text: String, lines: Int, style: TextStyle) {
    val max = with(LocalDensity.current) { style.lineHeight.toDp() * lines }
    Box(Modifier.fillMaxWidth().heightIn(max = max).clipToBounds()) {
        Text(text, style = style, modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Bottom, unbounded = true))
    }
}

// --- Le panneau qui s'ouvre d'un appui ----------------------------------------------------------

@Composable
fun CaptionPanel(s: CaptionState, prefs: Settings, actions: CaptionWindows.Actions, onClose: () -> Unit, onSize: (Int) -> Unit) {
    val ctx = LocalContext.current
    val recorder = remember { Recorder.get(ctx) }
    val service = remember { TranslationService.get(ctx) }
    /** La liste ouverte : langue parlée (vrai), langue d'arrivée (faux), aucune (null). */
    var picking by remember { mutableStateOf<Boolean?>(null) }
    val shape = RoundedCornerShape(24.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Ink.Card).border(1.dp, Ink.Border, shape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(L("Glissez les sous-titres où vous voulez.", "Drag the captions wherever you like."), style = Type.Small.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
            BareIconButton(Icons.Settings, L("Réglages des sous-titres", "Caption settings")) { onClose(); actions.open(MainActivity.CAPTION_STYLE) }
            BareIconButton(Icons.Close, L("Fermer", "Close"), onClose)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val spoken = s.from?.let(::langName) ?: s.heard?.let { langName(it) + L(", détecté", ", detected") } ?: L("Détectée", "Detected")
            Field(spoken, L("Langue parlée : ", "Spoken language: ") + spoken, Modifier.weight(1f), picking == true) { picking = if (picking == true) null else true }
            Icon(Icons.Arrow, null, Modifier.size(16.dp), tint = Ink.Text)
            val to = s.to?.let(::langName) ?: L("Sans traduction", "No translation")
            Field(to, L("Traduction : ", "Translation: ") + to, Modifier.weight(1f), picking == false) { picking = if (picking == false) null else false }
        }
        val side = picking
        if (side != null) LazyColumn(Modifier.heightIn(max = 260.dp)) {
            items(listOf<String?>(null) + LANGUAGE_NAMES.keys) { code ->
                val on = code == if (side) s.from else s.to
                val ok = remember(code, side, s.from) { code == null || if (side) Captions.model(code, recorder) != null else Captions.canTranslate(s.from, code, service) }
                val name = code?.let(::langName) ?: if (side) L("Détecter la langue", "Detect the language") else L("Sans traduction", "No translation")
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 46.dp).selectable(on, role = Role.RadioButton) {
                        picking = null
                        if (!ok) { onClose(); actions.open(MainActivity.LANGUAGES) } else if (side) actions.speak(code) else actions.translateTo(code)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, style = Type.Ui.copy(fontSize = 16.sp, fontWeight = FontWeight(if (on) 600 else 400)), modifier = Modifier.weight(1f))
                    if (!ok) Text(L("à installer", "to install"), style = Type.Small.copy(color = Ink.Busy))
                    if (on) Icon(Icons.Check, null, Modifier.padding(start = 10.dp).size(20.dp), tint = Ink.Text)
                }
                HorizontalDivider(color = Ink.Rule)
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SizeButton(14, L("Texte plus petit", "Smaller text"), prefs.captions.size > CaptionStyle.SIZES.first) { onSize(-2) }
            SizeButton(22, L("Texte plus grand", "Larger text"), prefs.captions.size < CaptionStyle.SIZES.last) { onSize(2) }
            PanelButton(if (s.paused) L("Reprendre", "Resume") else L("Pause", "Pause"), false, Modifier.weight(1f)) { actions.pause(!s.paused) }
            PanelButton(L("Arrêter", "Stop"), true, Modifier.weight(1f), actions.stop)
        }
    }
}

@Composable
private fun SizeButton(size: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(52.dp, 48.dp).clip(shape).background(Ink.Well).border(1.dp, Ink.Border, shape).clickable(enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Text("A", style = Type.Ui.copy(fontSize = size.sp, fontWeight = FontWeight(600), color = if (enabled) Ink.Text else Ink.Faint)) }
}

@Composable
private fun PanelButton(text: String, filled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier.heightIn(min = 48.dp).clip(shape).background(if (filled) Ink.Text else Ink.Card).border(1.dp, Ink.Text, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Ui.copy(fontWeight = FontWeight(500), color = if (filled) Ink.Card else Ink.Text), maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Une case qui dit un choix et ouvre sa liste. */
@Composable
private fun Field(text: String, label: String, modifier: Modifier = Modifier, open: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.heightIn(min = 48.dp).clip(shape).background(Ink.Well).border(1.dp, if (open) Ink.Text else Ink.Border, shape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Text(text, style = Type.Ui, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Icon(Icons.ChevronDown, null, Modifier.size(14.dp), tint = Ink.Text)
    }
}

// --- Avant de commencer --------------------------------------------------------------------------

/** « Sous-titrer le téléphone » : les langues, le raccourci, et ce qu'Android demande. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptionSheet(installed: Int, onStart: () -> Unit, onInstall: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    val s by prefs.settings.collectAsState()
    val recorder = remember { Recorder.get(ctx) }
    val service = remember { TranslationService.get(ctx) }
    var overlay by remember { mutableStateOf(AndroidSettings.canDrawOverlays(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { overlay = AndroidSettings.canDrawOverlays(ctx) }
    fun allow() = ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
    val to = s.captionTarget
    val ready = remember(installed, s.captionLang, to) { Captions.ready(s, recorder, service) }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.Card, dragHandle = null) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L("Sous-titrer le téléphone", "Caption the phone"), style = Type.Title.copy(fontSize = 24.sp), modifier = Modifier.weight(1f))
                BareIconButton(Icons.Close, L("Fermer", "Close"), onDismiss)
            }
            Text(L("Le son d’une vidéo, d’un podcast ou d’un jeu s’écrit par-dessus l’appli. Rien n’est enregistré.", "The sound of a video, a podcast or a game is written over the app. Nothing is recorded."),
                style = Type.Small.copy(fontSize = 14.sp, lineHeight = 21.sp), modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            Entry(L("Langue parlée", "Spoken language"), L("Choisissez-la si elle est mal reconnue.", "Choose it if it isn’t recognized properly.")) {
                LanguageField(s.captionLang?.let(::langName) ?: L("Détectée", "Detected"), L("Langue parlée", "Spoken language"), L("Détecter la langue", "Detect the language"), s.captionLang,
                    { Captions.model(it, recorder) != null }) { l -> prefs.update { it.copy(captionLang = l) } }
            }
            Entry(L("Traduire", "Translate"), L("Sous l’original, en plus grand.", "Below the original, larger.")) {
                Switch(s.captionTranslate, { on -> prefs.update { it.copy(captionTranslate = on) } }, colors = SwitchDefaults.colors(checkedTrackColor = Ink.Text, checkedThumbColor = Ink.Card, uncheckedTrackColor = Ink.Future, uncheckedThumbColor = Ink.Card, uncheckedBorderColor = Color.Transparent))
            }
            if (to != null) Entry(L("Vers", "Into"), if (ready) L("Modèles présents, hors ligne", "Models present, offline") else L("Modèles à installer", "Models to install")) {
                LanguageField(langName(to), L("Langue de la traduction", "Translation language"), null, to, { Captions.canTranslate(s.captionLang, it, service) }) { l -> prefs.update { it.copy(captionTo = l) } }
            }
            if (!overlay) Entry(L("Afficher par-dessus les applis", "Display over other apps"), L("Pour poser les sous-titres", "To place the captions")) { SmallButton(L("Autoriser", "Allow"), ::allow) }
            if (Build.VERSION.SDK_INT >= 33) Entry(L("Raccourci", "Shortcut"), L("Une tuile dans les Réglages rapides", "A tile in Quick Settings")) {
                SmallButton(L("Ajouter", "Add")) {
                    ctx.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(ctx, CaptionTile::class.java), ctx.getString(R.string.captions), TileIcon.createWithResource(ctx, R.drawable.ic_captions), ctx.mainExecutor) { r ->
                        if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) Toast.makeText(ctx, L("La tuile y est déjà", "The tile is already there"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            Text(L("Android demande votre accord à chaque fois. Les appels, et les applis qui l’interdisent comme Chrome, ne peuvent pas être sous-titrés.", "Android asks for your consent each time. Calls, and apps that forbid it such as Chrome, can’t be captioned."),
                style = Type.Small.copy(lineHeight = 19.sp), modifier = Modifier.padding(top = 14.dp))
            Row(
                Modifier.padding(top = 16.dp).fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(Ink.Text)
                    .clickable(role = Role.Button, onClick = { if (!ready) onInstall() else if (!overlay) allow() else onStart() }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            ) {
                if (ready) Icon(Icons.Captions, null, Modifier.size(20.dp), tint = Ink.Paper)
                Text(if (ready) L("Commencer", "Start") else L("Installer ces langues", "Install these languages"), style = Type.Ui.copy(fontSize = 16.sp, fontWeight = FontWeight(500), color = Ink.Paper))
            }
        }
    }
}

@Composable
private fun Entry(title: String, hint: String, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Type.Ui.copy(fontSize = 16.sp))
            Text(hint, style = Type.Small.copy(lineHeight = 18.sp))
        }
        end()
    }
    HorizontalDivider(color = Ink.Rule)
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.heightIn(min = 44.dp).clip(shape).border(1.dp, Ink.Text, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Type.Ui.copy(fontSize = 14.sp, fontWeight = FontWeight(500)))
    }
}

/** Une case et sa liste de langues ; [none] : le choix « aucune en particulier », s'il existe. */
@Composable
private fun LanguageField(text: String, label: String, none: String?, chosen: String?, ready: (String) -> Boolean, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Field(text, "$label : $text", open = open) { open = true }
        DropdownMenu(open, { open = false }, modifier = Modifier.background(Ink.Card)) {
            @Composable fun choice(code: String?, name: String, ok: Boolean) = DropdownMenuItem(
                text = {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, style = Type.Ui.copy(fontWeight = FontWeight(if (code == chosen) 600 else 400)))
                        if (!ok) Text(L("à installer", "to install"), style = Type.Small.copy(fontSize = 12.sp, color = Ink.Busy))
                    }
                },
                onClick = { open = false; onPick(code) },
            )
            if (none != null) { choice(null, none, true); HorizontalDivider(color = Ink.Rule) }
            LANGUAGE_NAMES.forEach { (code, name) -> choice(code, name, remember(code) { ready(code) }) }
        }
    }
}

// --- Réglages ------------------------------------------------------------------------------------

@Composable
fun CaptionSettingsScreen(onBack: () -> Unit, onSettings: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val prefs = remember { Prefs.get(ctx) }
    val all by prefs.settings.collectAsState()
    val s = all.captions
    fun set(f: (CaptionStyle) -> CaptionStyle) = prefs.update { it.copy(captions = f(it.captions)) }
    Column(Modifier.fillMaxSize().background(Ink.Paper).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp)) {
            BareIconButton(Icons.Back, L("Retour", "Back"), onBack)
            Text(L("Sous-titres", "Captions"), style = Type.Title, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            // L'aperçu reste en vue pendant qu'on règle.
            Preview(all)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
            Label(L("Position", "Position"))
            Segments(listOf(CaptionStyle.Place.TOP to L("En haut", "Top"), CaptionStyle.Place.BOTTOM to L("En bas", "Bottom"), CaptionStyle.Place.FREE to L("Libre", "Free")), s.place) { p -> set { it.copy(place = p) } }
            if (s.place == CaptionStyle.Place.FREE) Text(L("Glissez-les pendant la lecture : ils restent où vous les laissez.", "Drag them while playing: they stay where you leave them."), style = Type.Small.copy(lineHeight = 19.sp), modifier = Modifier.padding(top = 8.dp))
            Label(L("Texte", "Text"))
            Segments(CaptionStyle.Font.entries.map { it to when (it) { CaptionStyle.Font.PLEX -> "Plex"; CaptionStyle.Font.SERIF -> "Serif"; CaptionStyle.Font.MONO -> "Mono"; CaptionStyle.Font.SYSTEM -> L("Système", "System") } }, s.font, { it.family }) { f -> set { it.copy(font = f) } }
            Spacer(Modifier.height(8.dp))
            Slide(L("Taille", "Size"), "${s.size}", s.size, CaptionStyle.SIZES) { v -> set { it.copy(size = v) } }
            Slide(L("Fond", "Background"), "${s.back} %", s.back, 0..100) { v -> set { it.copy(back = v / 5 * 5) } }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(L("Couleur", "Color"), style = Type.Ui, modifier = Modifier.weight(1f))
                CaptionStyle.Color.entries.forEach { c ->
                    val name = when (c) { CaptionStyle.Color.WHITE -> L("Blanc", "White"); CaptionStyle.Color.YELLOW -> L("Jaune", "Yellow"); CaptionStyle.Color.GREEN -> L("Vert", "Green"); CaptionStyle.Color.BLUE -> L("Bleu", "Blue") }
                    Box(
                        Modifier.size(48.dp).border(2.dp, if (c == s.color) Ink.Text else Color.Transparent, CircleShape).padding(4.dp).clip(CircleShape).background(Night)
                            .selectable(c == s.color, role = Role.RadioButton) { set { it.copy(color = c) } }.semantics { contentDescription = name },
                        contentAlignment = Alignment.Center,
                    ) { Text("A", style = Type.Ui.copy(fontSize = 18.sp, fontWeight = FontWeight(600), color = Color(c.rgb))) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(L("Lignes affichées", "Lines shown"), style = Type.Ui, modifier = Modifier.weight(1f))
                Segments((1..3).map { it to "$it" }, s.lines, modifier = Modifier.width(168.dp)) { n -> set { it.copy(lines = n) } }
            }
            Label(L("Traduction", "Translation"))
            HorizontalDivider(color = Ink.Rule)
            Toggle(L("Garder le texte d'origine", "Keep the original text"), L("Au-dessus de la traduction, plus petit", "Above the translation, smaller"), s.original) { v -> set { it.copy(original = v) } }
            Line(L("Qui traduit", "Who translates"), L("Suit le réglage « Traduction » de Verbatim", "Follows Verbatim’s “Translation” setting"), if (all.gemmaFirst) L("Gemma d'abord", "Gemma first") else L("Bergamot seul", "Bergamot only"), onSettings)
        }
    }
}

@Composable
private fun Label(t: String) = Text(t, style = Type.Small.copy(fontWeight = FontWeight(500)), modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Slide(label: String, value: String, v: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = Type.Ui, maxLines = 1, modifier = Modifier.width(92.dp))
        Slider(v.toFloat(), { onChange(it.toInt()) }, Modifier.weight(1f).semantics { contentDescription = label }, valueRange = range.first.toFloat()..range.last.toFloat(),
            thumb = { Box(Modifier.size(22.dp).clip(CircleShape).background(Ink.Text)) },
            track = { st ->
                val part = (st.value - st.valueRange.start) / (st.valueRange.endInclusive - st.valueRange.start)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Ink.Future)) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Ink.Text)) }
            })
        Text(value, style = Type.Time.copy(fontSize = 13.sp, textAlign = TextAlign.End), modifier = Modifier.width(46.dp))
    }
}

/** Des choix côte à côte, un seul retenu. */
@Composable
private fun <T> Segments(options: List<Pair<T, String>>, chosen: T, family: (T) -> FontFamily = { Type.Sans }, modifier: Modifier = Modifier.fillMaxWidth(), onPick: (T) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.height(IntrinsicSize.Min).clip(shape).background(Ink.Card).border(1.dp, Ink.Border, shape)) {
        options.forEach { (k, label) ->
            val on = k == chosen
            Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).background(if (on) Ink.Text else Color.Transparent).selectable(on, role = Role.RadioButton) { onPick(k) }.padding(horizontal = 4.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text(label, style = Type.Ui.copy(fontFamily = family(k), color = if (on) Ink.Card else Ink.Text, textAlign = TextAlign.Center))
            }
        }
    }
}

/** Un bateau sur la mer, et les sous-titres tels qu'ils seront. */
@Composable
private fun Preview(all: Settings) {
    val s = all.captions
    Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFFA9C6D2))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            fun shape(c: Long, vararg p: Float) = drawPath(Path().apply { moveTo(p[0] * w, p[1] * h); for (i in 2 until p.size step 2) lineTo(p[i] * w, p[i + 1] * h); close() }, Color(c))
            drawCircle(Color(0xFFF3E2B3), h * 0.1f, Offset(0.77f * w, 0.23f * h))
            shape(0xFF5F7F86, 0f, .52f, .14f, .36f, .28f, .47f, .42f, .27f, .6f, .48f, .75f, .36f, 1f, .52f, 1f, .7f, 0f, .7f)
            shape(0xFF48666B, 0f, .56f, .19f, .47f, .4f, .55f, .62f, .48f, 1f, .57f, 1f, .7f, 0f, .7f)
            drawRect(Color(0xFF2F6478), Offset(0f, 0.63f * h), Size(w, 0.37f * h))
            drawRect(Color(0xFFC2410C), Offset(0.555f * w, 0.45f * h), Size(0.028f * w, 0.14f * h))
            drawRect(Color(0xFFFBF8F1), Offset(0.42f * w, 0.5f * h), Size(0.12f * w, 0.1f * h))
            drawRect(Color(0xFFFBF8F1), Offset(0.38f * w, 0.57f * h), Size(0.22f * w, 0.13f * h))
            shape(0xFFFBF8F1, .3f, .69f, .69f, .69f, .64f, .82f, .35f, .82f)
        }
        val to = all.captionTarget
        val here = L("Voici ce que cela donnera.", "This is how it will look.")
        CaptionText(
            (if (Lang.french) "This is how it will look." else "Voici ce que cela donnera.").takeIf { to != null && s.original }, here, s, centered = false,
            Modifier.padding(12.dp).fillMaxWidth().align(when (s.place) { CaptionStyle.Place.TOP -> Alignment.TopCenter; CaptionStyle.Place.BOTTOM -> Alignment.BottomCenter; CaptionStyle.Place.FREE -> Alignment.Center }),
        )
    }
}
