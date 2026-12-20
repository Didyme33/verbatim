package com.didyme.verbatim.ui

import com.didyme.verbatim.L
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.recorder.TranslationService

fun langName(code: String?) = code?.let { LANGUAGE_NAMES[it] ?: it } ?: ""

/** Pastille « Français → Anglais » (ou « Français » sans traduction) qui ouvre le choix de la langue d'arrivée. */
@Composable
fun TranslatePill(source: String, target: String?, label: String = L("Choisir la langue de traduction", "Choose the translation language"), onClick: () -> Unit) {
    Row(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Card).border(1.dp, Ink.Border, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(langName(source), style = Type.Ui.copy(fontSize = 13.sp))
        Icon(Icons.Arrow, null, Modifier.size(14.dp), tint = if (target != null) Ink.Text else Ink.Muted)
        Text(if (target != null) langName(target) else L("Traduire", "Translate"), style = Type.Ui.copy(fontSize = 13.sp, color = if (target != null) Ink.Text else Ink.Muted))
    }
}

/**
 * Menu des langues d'arrivée depuis [source]. Une langue dont les modèles manquent affiche leur taille ;
 * la choisir mène à l'écran Langues ([onInstall]).
 */
@Composable
fun TargetMenu(expanded: Boolean, onDismiss: () -> Unit, source: String, current: String?, allowNone: Boolean, onPick: (String?) -> Unit, onInstall: () -> Unit, includeSource: Boolean = false) {
    val ctx = LocalContext.current
    val svc = remember { TranslationService.get(ctx) }
    DropdownMenu(expanded, onDismiss, modifier = Modifier.background(Ink.Card)) {
        if (allowNone) {
            DropdownMenuItem(
                text = { Text(L("Pas de traduction", "No translation"), style = Type.Ui.copy(fontWeight = if (current == null) FontWeight(600) else FontWeight(400))) },
                onClick = { onDismiss(); onPick(null) },
            )
            HorizontalDivider(color = Ink.Rule)
        }
        // Langue détectée : la langue en cours peut aussi être la langue d'arrivée (les autres s'y traduisent).
        LANGUAGE_NAMES.keys.filter { includeSource || it != source }.forEach { code ->
            val missing = remember(code, expanded) { svc.missing(source, code) }
            DropdownMenuItem(
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(langName(code), style = Type.Ui.copy(fontWeight = if (code == current) FontWeight(600) else FontWeight(400)), modifier = Modifier.weight(1f))
                        if (missing.isNotEmpty()) Text(L("installer · ", "install · ") + com.didyme.verbatim.sizeLabel(missing.sumOf { it.sizeBytes }), style = Type.Small.copy(fontSize = 12.sp, color = Ink.Accent))
                    }
                },
                onClick = { onDismiss(); if (missing.isEmpty()) onPick(code) else onInstall() },
            )
        }
    }
}
