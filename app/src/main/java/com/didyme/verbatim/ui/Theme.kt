package com.didyme.verbatim.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.didyme.verbatim.R

/** Une palette « Carnet » : papier, encre, un seul accent. */
data class Palette(
    val paper: Color, val card: Color, val border: Color, val rule: Color,
    val text: Color, val muted: Color, val faint: Color, val future: Color, val snippet: Color, val zoomFuture: Color,
    val accent: Color, val onAccent: Color, val busy: Color, val ok: Color, val highlight: Color, val well: Color,
    /** Fond du panneau de traduction (maquette phase 2, 07/10/2026). */
    val tint: Color,
    val dark: Boolean,
)

/** Maquette validée le 26/09/2026. */
val CarnetLight = Palette(
    paper = Color(0xFFF6F1E7), card = Color(0xFFFBF8F1), border = Color(0xFFD9CFBC), rule = Color(0xFFE2D9C8),
    text = Color(0xFF1F1B16), muted = Color(0xFF6B6358), faint = Color(0xFF8E8576), future = Color(0xFFCFC4B0),
    snippet = Color(0xFF4A443B), zoomFuture = Color(0xFFB7AB95),
    accent = Color(0xFFC2410C), onAccent = Color(0xFFFBF8F1), busy = Color(0xFF9A3412), ok = Color(0xFF2F5D50),
    highlight = Color(0xFFEFE3CC), well = Color(0xFFF3ECDF), tint = Color(0xFFEFE7D8), dark = false,
)

/**
 * Le même carnet, de nuit (maquette du 26/09/2026) : brun très sombre plutôt que noir, texte crème,
 * vermillon éclairci ; texte foncé sur l'accent. Contrastes calculés : texte 14,9:1, gris 6,7:1,
 * accent 5,4:1, texte provisoire 4,5:1.
 */
val CarnetDark = Palette(
    paper = Color(0xFF16130F), card = Color(0xFF221E18), border = Color(0xFF3D362C), rule = Color(0xFF2E2821),
    text = Color(0xFFEDE6D8), muted = Color(0xFFA39A8A), faint = Color(0xFF857C6D), future = Color(0xFF4A4238),
    snippet = Color(0xFFC4BBAA), zoomFuture = Color(0xFF5E5548),
    accent = Color(0xFFE0662E), onAccent = Color(0xFF16130F), busy = Color(0xFFE8915F), ok = Color(0xFF7FB8A4),
    highlight = Color(0xFF33291B), well = Color(0xFF16130F), tint = Color(0xFF1E1A15), dark = true,
)

/**
 * Couleurs courantes. Lues comme un état Compose : changer de palette recompose et redessine
 * tout ce qui les utilise, formes d'onde comprises.
 */
object Ink {
    var palette by mutableStateOf(CarnetLight)
    val Paper get() = palette.paper
    val Card get() = palette.card
    val Border get() = palette.border
    val Rule get() = palette.rule
    val Text get() = palette.text
    val Muted get() = palette.muted
    val Faint get() = palette.faint
    val Future get() = palette.future
    val Snippet get() = palette.snippet
    val ZoomFuture get() = palette.zoomFuture
    val Accent get() = palette.accent
    val OnAccent get() = palette.onAccent
    val Busy get() = palette.busy
    val Ok get() = palette.ok
    val Highlight get() = palette.highlight
    val Well get() = palette.well
    val Tint get() = palette.tint
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun variable(res: Int, weight: Int, style: FontStyle = FontStyle.Normal) =
    Font(res, FontWeight(weight), style, variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

object Type {
    val Serif = FontFamily(
        variable(R.font.newsreader, 400), variable(R.font.newsreader, 500),
        variable(R.font.newsreader_italic, 400, FontStyle.Italic),
    )
    val Sans = FontFamily(variable(R.font.plex_sans, 400), variable(R.font.plex_sans, 500), variable(R.font.plex_sans, 600))
    val Mono = FontFamily(Font(R.font.plex_mono))

    val Title get() = TextStyle(fontFamily = Serif, fontWeight = FontWeight(500), fontSize = 30.sp, color = Ink.Text)
    val Body get() = TextStyle(fontFamily = Serif, fontSize = 20.sp, lineHeight = 29.sp, color = Ink.Text)
    val Ui get() = TextStyle(fontFamily = Sans, fontSize = 15.sp, color = Ink.Text)
    val Small get() = TextStyle(fontFamily = Sans, fontSize = 13.sp, color = Ink.Muted)
    val Time get() = TextStyle(fontFamily = Mono, fontSize = 11.sp, color = Ink.Muted)
    val Overline get() = TextStyle(fontFamily = Sans, fontSize = 12.sp, letterSpacing = 1.sp, color = Ink.Muted)
}

@Composable
fun VerbatimTheme(dark: Boolean, content: @Composable () -> Unit) {
    Ink.palette = if (dark) CarnetDark else CarnetLight
    val p = Ink.palette
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(
            primary = p.text, onPrimary = p.card, secondary = p.accent, background = p.paper, surface = p.card,
            onSurface = p.text, onBackground = p.text, surfaceVariant = p.well, outline = p.border, error = p.busy,
            surfaceContainer = p.card, surfaceContainerHigh = p.card, surfaceContainerLow = p.card,
        ) else lightColorScheme(
            primary = p.text, onPrimary = p.card, secondary = p.accent, background = p.paper, surface = p.card,
            onSurface = p.text, onBackground = p.text, surfaceVariant = p.well, outline = p.border, error = p.busy,
            surfaceContainer = p.card, surfaceContainerHigh = p.card, surfaceContainerLow = p.card,
        ),
        typography = MaterialTheme.typography.run {
            copy(
                bodyLarge = bodyLarge.copy(fontFamily = Type.Sans), bodyMedium = bodyMedium.copy(fontFamily = Type.Sans),
                labelLarge = labelLarge.copy(fontFamily = Type.Sans), titleLarge = titleLarge.copy(fontFamily = Type.Serif),
                headlineSmall = headlineSmall.copy(fontFamily = Type.Serif),
            )
        },
        content = content,
    )
}

fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
