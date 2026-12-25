package com.didyme.verbatim.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.didyme.verbatim.engine.Peaks
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

// --- Icônes (tracés de la maquette, trait 1,8) -----------------------------------------

private fun strokeIcon(vararg paths: String, fill: Boolean = false): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        for (d in paths) addPath(
            pathData = PathParser().parsePathString(d).toNodes(),
            fill = if (fill) SolidColor(Color.Black) else null,
            stroke = if (fill) null else SolidColor(Color.Black),
            strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

object Icons {
    val Back = strokeIcon("M15 5l-7 7 7 7")
    val Search = strokeIcon("M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14z", "M20 20l-4-4")
    /** Roue crantée : huit dents autour d'un moyeu. */
    val Settings = strokeIcon("M10.34 5.1L10.66 2.49L13.34 2.49L13.66 5.1A7.1 7.1 0 0 1 15.71 5.95L17.78 4.33L19.67 6.22L18.05 8.29A7.1 7.1 0 0 1 18.9 10.34L21.51 10.66L21.51 13.34L18.9 13.66A7.1 7.1 0 0 1 18.05 15.71L19.67 17.78L17.78 19.67L15.71 18.05A7.1 7.1 0 0 1 13.66 18.9L13.34 21.51L10.66 21.51L10.34 18.9A7.1 7.1 0 0 1 8.29 18.05L6.22 19.67L4.33 17.78L5.95 15.71A7.1 7.1 0 0 1 5.1 13.66L2.49 13.34L2.49 10.66L5.1 10.34A7.1 7.1 0 0 1 5.95 8.29L4.33 6.22L6.22 4.33L8.29 5.95A7.1 7.1 0 0 1 10.34 5.1z", "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z")
    val More = strokeIcon("M5 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0-3.2zM12 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0-3.2zM19 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0-3.2z", fill = true)
    val Pause = strokeIcon("M9 6v12M15 6v12")
    val Play = strokeIcon("M8 5l11 7-11 7z", fill = true)
    val Bookmark = strokeIcon("M7 4h10v16l-5-4-5 4z")
    val BookmarkFilled = strokeIcon("M7 4h10v16l-5-4-5 4z", fill = true)
    val Import = strokeIcon("M12 16V4M7 9l5-5 5 5M5 20h14")
    val Back10 = strokeIcon("M4 12a8 8 0 1 0 2.3-5.7M4 4v4h4")
    val Fwd10 = strokeIcon("M20 12a8 8 0 1 1-2.3-5.7M20 4v4h-4")
    val Music = strokeIcon("M9 18V5l11-2v13", "M6 15a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M17 13a3 3 0 1 0 0 6a3 3 0 1 0 0-6z")
    val Close = strokeIcon("M6 6l12 12M18 6L6 18")
    val Speaker = strokeIcon("M4 10v4h4l5 4V6L8 10z", "M16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12")
    val SpeakerOff = strokeIcon("M4 10v4h4l5 4V6L8 10z", "M17 9l5 6M22 9l-5 6")
    val Mic = strokeIcon("M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3z", "M5 11a7 7 0 0 0 14 0M12 18v3")
    val Arrow = strokeIcon("M5 12h14M13 6l6 6-6 6")
    val Check = strokeIcon("M5 12l5 5 9-10")
    val Swap = strokeIcon("M7 7h12l-3-3M17 17H5l3 3")
    val ChevronDown = strokeIcon("M6 9l6 6 6-6")
    /** Un écran sous-titré. */
    val Captions = strokeIcon("M6 5h12a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3z", "M7 11h4M14 11h3M7 15h7M17 15h0.01")
    val Conversation = strokeIcon("M4 5h11v8H8l-4 3z", "M15 9h5v8l-3-2h-6v-2")
}

@Composable
fun RoundIconButton(icon: ImageVector, label: String, size: Dp = 56.dp, filled: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (filled) Ink.Text else Ink.Card)
            .then(if (filled) Modifier else Modifier.border(1.dp, Ink.Border, CircleShape))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = if (filled) Ink.Card else Ink.Text) }
}

@Composable
fun BareIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = Ink.Text) }
}

@Composable
fun Pill(text: String, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.height(36.dp).clip(RoundedCornerShape(18.dp))
            .background(if (selected) Ink.Text else Ink.Card)
            .border(1.dp, if (selected) Ink.Text else Ink.Border, RoundedCornerShape(18.dp))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.Ui.copy(fontSize = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp), color = if (selected) Ink.Card else Ink.Text)) }
}

// --- Formes d'onde ---------------------------------------------------------------------------

/** Repère : petit triangle d'accent pointant vers l'onde, et un trait fin sur toute la hauteur. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.mark(x: Float, top: Float, bottom: Float, line: Boolean) {
    val w = 5.dp.toPx()
    val path = androidx.compose.ui.graphics.Path().apply { moveTo(x - w, top); lineTo(x + w, top); lineTo(x, top + w * 1.4f); close() }
    drawPath(path, Ink.Accent)
    if (line) drawLine(Ink.Accent.copy(alpha = 0.55f), Offset(x, top), Offset(x, bottom), 1.dp.toPx())
}

/**
 * Onde de l'enregistrement en cours : une barre = une crête réelle de 80 ms (en dB),
 * la plus récente collée au bord droit, repérée par le trait d'accent.
 */
@Composable
fun LiveWave(peaks: ByteArray, capacity: Int, marks: List<Float> = emptyList(), modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val step = size.width / capacity
        val bar = step * 0.72f
        val mid = size.height / 2
        val start = capacity - peaks.size
        for (i in peaks.indices) {
            val h = maxOf(2f, Peaks.level(peaks[i]) * size.height)
            val x = (start + i) * step
            drawRoundRect(Ink.Text, Offset(x, mid - h / 2), Size(bar, h), CornerRadius(bar / 2))
        }
        drawRect(Ink.Accent, Offset(size.width - 2.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
        for (m in marks) mark(m * size.width, 0f, size.height, line = true)
        drawRect(Brush.horizontalGradient(listOf(Ink.Paper, Ink.Paper.copy(alpha = 0f)), 0f, 40.dp.toPx()), size = Size(40.dp.toPx(), size.height))
    }
}

/**
 * Vue d'ensemble d'un enregistrement : les crêtes regroupées par colonne (maximum), la partie
 * lue en encre. Toucher ou glisser déplace la lecture.
 */
@Composable
fun OverviewWave(peaks: ByteArray, progress: Float, bookmarks: List<Float>, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val seek = rememberUpdatedState(onSeek)
    val columns = 110
    val cols = remember(peaks) {
        FloatArray(columns) { c ->
            if (peaks.isEmpty()) 0f else {
                val a = c * peaks.size / columns; val b = maxOf(a + 1, (c + 1) * peaks.size / columns)
                var m = 0f; for (i in a until minOf(b, peaks.size)) m = maxOf(m, Peaks.level(peaks[i])); m
            }
        }
    }
    Canvas(
        modifier
            .pointerInput(Unit) { detectTapGestures { seek.value((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> seek.value((ch.position.x / size.width).coerceIn(0f, 1f)) } },
    ) {
        val step = size.width / columns
        val band = 9.dp.toPx() // bande du haut réservée aux repères
        val waveH = size.height - band
        val mid = band + waveH / 2
        for (c in 0 until columns) {
            val h = maxOf(2f, cols[c] * waveH)
            drawRect(if ((c + 0.5f) / columns <= progress) Ink.Text else Ink.Future, Offset(c * step, mid - h / 2), Size(step * 0.7f, h))
        }
        for (b in bookmarks) mark(b * size.width, 0f, size.height, line = false)
        drawRect(Ink.Accent, Offset(progress * size.width - 1.dp.toPx(), band - 2f), Size(2.dp.toPx(), waveH + 4f))
    }
}

/**
 * Zoom autour de la tête de lecture : ±6 s, une barre par crête (80 ms). Glisser fait défiler
 * l'audio sous la tête de lecture ; [onScrub] reçoit le décalage en millisecondes.
 */
@Composable
fun ZoomWave(peaks: ByteArray, positionMs: Long, marksMs: List<Long>, onScrub: (Long) -> Unit, modifier: Modifier = Modifier) {
    val scrub = rememberUpdatedState(onScrub)
    val half = 75 // 75 × 80 ms = 6 s de chaque côté
    Canvas(
        modifier.pointerInput(Unit) {
            detectHorizontalDragGestures { ch, drag ->
                ch.consume()
                val msPerPx = (2 * half * Peaks.SECONDS_PER_PEAK * 1000f) / size.width
                scrub.value((-drag * msPerPx).toLong())
            }
        },
    ) {
        val step = size.width / (2 * half)
        val mid = size.height / 2
        val center = positionMs / (Peaks.SECONDS_PER_PEAK * 1000f)
        val first = center - half
        for (k in 0 until 2 * half + 1) {
            val i = (first + k).toInt()
            if (i < 0 || i >= peaks.size) continue
            val x = (i - first) * step
            val h = maxOf(2f, Peaks.level(peaks[i]) * size.height * 0.9f)
            drawRoundRect(if (i < center) Ink.Text else Ink.ZoomFuture, Offset(x, mid - h / 2), Size(step * 0.7f, h), CornerRadius(1f))
        }
        val msWindow = 2 * half * Peaks.SECONDS_PER_PEAK * 1000f
        for (m in marksMs) {
            val x = size.width / 2 + (m - positionMs) / msWindow * size.width
            if (x in 0f..size.width) mark(x, 0f, size.height, line = true)
        }
        drawRect(Ink.Accent, Offset(size.width / 2 - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }
}
