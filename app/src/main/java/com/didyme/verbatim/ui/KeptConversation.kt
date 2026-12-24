package com.didyme.verbatim.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.didyme.verbatim.L
import com.didyme.verbatim.Lang
import com.didyme.verbatim.data.LibraryDb
import com.didyme.verbatim.data.Phrase
import com.didyme.verbatim.data.Recording
import com.didyme.verbatim.plural
import com.didyme.verbatim.recorder.SummaryService
import kotlinx.coroutines.launch

/** Nom de langue au milieu d'une phrase : minuscule en français, majuscule en anglais. */
private fun inline(lang: String) = langName(lang).let { if (Lang.french) it.lowercase() else it }

private fun who(p: Phrase) = if (p.side == 0) L("Vous", "You") else L("En face", "The other person") + " · " + inline(p.lang)

/** Une conversation gardée (maquette « K-Read ») : chacun sa colonne, ma langue en grand, l'autre en italique. */
@Composable
fun KeptConversation(r: Recording, startAtMs: Long?, onBack: () -> Unit, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { LibraryDb.get(ctx).dao() }
    val scope = rememberCoroutineScope()
    val loaded by remember(r.id) { dao.phrases(r.id) }.collectAsState(initial = null)
    val phrases = loaded.orEmpty()
    val summary by remember(r.id) { dao.summary(r.id) }.collectAsState(initial = null)
    var tab by rememberSaveable(r.id) { mutableStateOf("text") }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    // Depuis la recherche : aller à la phrase trouvée.
    LaunchedEffect(loaded != null) { phrases.indexOfFirst { it.startMs == startAtMs }.let { if (it > 0) list.scrollToItem(it) } }

    Column(Modifier.fillMaxSize().background(Ink.Paper)) {
        Column(Modifier.statusBarsPadding().padding(start = 24.dp, end = 24.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BareIconButton(Icons.Back, L("Retour", "Back"), onBack)
                Spacer(Modifier.weight(1f))
                Box {
                    BareIconButton(Icons.More, L("Plus d'actions", "More actions")) { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(L("Renommer", "Rename")) }, { menu = false; renaming = true })
                        DropdownMenuItem({ Text(L("Partager le texte", "Share the text")) }, { menu = false; shareConversation(ctx, r.title, phrases) })
                        summary?.let { sum -> DropdownMenuItem({ Text(L("Partager le résumé", "Share the summary")) }, { menu = false; shareSummary(ctx, r.title, sum) }) }
                        DropdownMenuItem({ Text(L("Supprimer", "Delete"), color = Ink.Busy) }, { menu = false; confirmDelete = true })
                    }
                }
            }
            Column {
                Text(r.title, style = Type.Title.copy(fontSize = 28.sp, lineHeight = 32.sp), modifier = Modifier.clickable(onClickLabel = L("Renommer", "Rename")) { renaming = true })
                val langs = (listOfNotNull(r.language, r.conversationWith) + phrases.map { it.lang }).distinct().map(::inline)
                Text(
                    listOf(
                        dayLabel(r.createdAt).replaceFirstChar { it.uppercase() }, plural(phrases.size, "phrase", "sentence"),
                        (langs.dropLast(1).joinToString(", ") + L(" et ", " and ") + langs.last()).replaceFirstChar { it.uppercase() },
                    ).joinToString(" · "),
                    style = Type.Small, modifier = Modifier.padding(top = 6.dp),
                )
            }
            Row(Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Ink.Border, RoundedCornerShape(16.dp))) {
                Segment(L("Texte", "Text"), tab == "text") { tab = "text" }
                Segment(L("Résumé", "Summary"), tab == "summary") { tab = "summary" }
            }
            HorizontalDivider(color = Ink.Rule)
        }
        val hash = remember(phrases) { SummaryService.sourceHash(phrases.map { it.mine }) }
        Box(Modifier.weight(1f).navigationBarsPadding()) {
            if (tab == "summary") SummaryPane(r, summary, hash, hasText = phrases.isNotEmpty(), onLanguages = onLanguages, modifier = Modifier.fillMaxSize())
            else LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(phrases, key = { it.id }) { Bubble(it, found = it.startMs == startAtMs) }
            }
        }
    }

    if (renaming) TextDialog(L("Renommer", "Rename"), r.title, onDismiss = { renaming = false }) { t -> renaming = false; scope.launch { dao.rename(r.id, t.trim().ifEmpty { r.title }) } }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(L("Supprimer « ${r.title} » ?", "Delete “${r.title}”?")) },
        text = { Text(L("Le texte sera effacé du téléphone.", "The text will be erased from the phone.")) },
        confirmButton = { TextButton({ confirmDelete = false; scope.launch { dao.delete(r.id); onBack() } }) { Text(L("Supprimer", "Delete"), color = Ink.Busy) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(L("Annuler", "Cancel")) } },
        containerColor = Ink.Card,
    )
}

/** Une phrase : les miennes à droite sur fond clair, celles d'en face à gauche ; [found] = trouvée par la recherche. */
@Composable
private fun Bubble(p: Phrase, found: Boolean) {
    val me = p.side == 0
    val shape = RoundedCornerShape(16.dp)
    val back = if (found) Ink.Highlight else if (me) Ink.Card else Ink.Tint
    Box(Modifier.fillMaxWidth(), contentAlignment = if (me) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth(0.84f).clip(shape).background(back).border(1.dp, if (me) Ink.Border else back, shape).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(who(p), style = Type.Small.copy(fontSize = 12.sp))
            Text(p.mine, style = Type.Body.copy(fontSize = 18.sp, lineHeight = 25.sp))
            p.theirs?.let { Text(it, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 21.sp, fontStyle = FontStyle.Italic, color = Ink.Muted)) }
        }
    }
}

private fun shareConversation(ctx: Context, title: String, phrases: List<Phrase>) {
    val body = phrases.joinToString("\n\n") { p -> who(p) + L(" : ", ": ") + p.mine + (p.theirs?.let { "\n$it" } ?: "") }
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, "$title\n\n$body"), L("Partager le texte", "Share the text")))
}
