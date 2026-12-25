package com.didyme.verbatim.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.didyme.verbatim.L
import com.didyme.verbatim.data.CaptionStyle
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.recorder.Captions
import kotlin.math.abs

/**
 * Les fenêtres posées sur l'appli qu'on regarde : les sous-titres (un appui ouvre le panneau, un glissement les
 * déplace) et le panneau. Tout se fait sur le fil principal.
 */
class CaptionWindows(private val context: Context, private val actions: Actions) {
    class Actions(
        val speak: (String?) -> Unit,
        val translateTo: (String?) -> Unit,
        val pause: (Boolean) -> Unit,
        val stop: () -> Unit,
        /** Ouvre un écran de Verbatim (une action de MainActivity). */
        val open: (String) -> Unit,
    )

    private val wm = context.getSystemService(WindowManager::class.java)
    private val prefs = Prefs.get(context)
    private val density get() = context.resources.displayMetrics.density
    private val width get() = (context.resources.configuration.screenWidthDp * density).toInt()
    private val height get() = (context.resources.configuration.screenHeightDp * density).toInt()
    private val owner = Owner()

    private val box = Grip(context).apply {
        contentDescription = L("Sous-titres. Appuyer pour les régler.", "Captions. Tap to adjust them.")
        setOnClickListener { if (panel == null) openPanel() else closePanel() }
        content(this) {
            val s by Captions.state.collectAsState()
            val p by prefs.settings.collectAsState()
            s?.let { Caption(it, p.captions) }
        }
    }
    private val params = LayoutParams(
        LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT,
    ).apply { title = "Verbatim, sous-titres"; windowAnimations = 0 }
    private var panel: View? = null
    private var shown = false

    fun show() {
        owner.start()
        place()
        wm.addView(box, params)
        shown = true
    }

    /** L'écran a tourné, ou la place a changé. */
    fun layout() {
        place()
        if (shown) wm.updateViewLayout(box, params)
    }

    /** Traduit la place choisie en position de la fenêtre ; le panneau ouvert, les sous-titres restent au-dessus de lui. */
    private fun place() {
        val s = prefs.settings.value.captions
        params.gravity = Gravity.CENTER_HORIZONTAL or if (s.place == CaptionStyle.Place.TOP) Gravity.TOP else Gravity.BOTTOM
        val free = s.place == CaptionStyle.Place.FREE
        params.x = if (free) (s.x * width).toInt().let { x -> ((width - box.width) / 2).coerceAtLeast(0).let { x.coerceIn(-it, it) } } else 0
        params.y = if (free) (s.y * height).toInt().coerceIn(0, (height - box.height).coerceAtLeast(0)) else (28 * density).toInt()
        val under = panel?.height ?: 0
        if (under > 0 && s.place != CaptionStyle.Place.TOP) params.y = maxOf(params.y, under + (30 * density).toInt())
    }

    private fun drag(dx: Float, dy: Float) {
        val s = prefs.settings.value.captions
        val top = params.gravity and Gravity.TOP == Gravity.TOP
        // Depuis le haut, la place se compte vers le bas : elle devient libre, comptée depuis le bas.
        val y = if (top) height - params.y - box.height - dy else params.y - dy
        val room = ((width - box.width) / 2f).coerceAtLeast(0f)
        prefs.update { it.copy(captions = s.copy(place = CaptionStyle.Place.FREE, x = (params.x + dx).coerceIn(-room, room) / width, y = y.coerceIn(0f, (height - box.height).coerceAtLeast(0).toFloat()) / height)) }
        layout()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun openPanel() {
        if (panel != null || !shown) return
        val v = FrameLayout(context)
        content(v) {
            val s by Captions.state.collectAsState()
            val p by prefs.settings.collectAsState()
            s?.let { CaptionPanel(it, p, actions, ::closePanel) { by -> prefs.update { q -> q.copy(captions = q.captions.resized(by)) } } }
        }
        v.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE && !onBox(e)) { closePanel(); true } else false }
        v.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) v.post(::layout) }
        wm.addView(v, LayoutParams(
            minOf(width - (24 * density).toInt(), (520 * density).toInt()), LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (12 * density).toInt()
            title = "Verbatim, panneau des sous-titres"
        })
        panel = v
    }

    /** Un appui sur nos propres sous-titres : c'est à eux de répondre. */
    private fun onBox(e: MotionEvent): Boolean {
        val p = IntArray(2).also(box::getLocationOnScreen)
        return e.rawX >= p[0] && e.rawX < p[0] + box.width && e.rawY >= p[1] && e.rawY < p[1] + box.height
    }

    private fun closePanel() {
        panel?.let { wm.removeView(it) } ?: return
        panel = null
        layout()
    }

    fun close() {
        if (!shown) return
        closePanel()
        shown = false
        wm.removeView(box)
        owner.stop()
    }

    private fun content(v: FrameLayout, content: @Composable () -> Unit) {
        v.setViewTreeLifecycleOwner(owner)
        v.setViewTreeSavedStateRegistryOwner(owner)
        v.addView(ComposeView(context).apply {
            setContent {
                val s by prefs.settings.collectAsState()
                VerbatimTheme(when (s.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }) { content() }
            }
        })
    }

    /** Prend tous les gestes : la fenêtre bouge sous le doigt, seules les coordonnées de l'écran sont stables. */
    private inner class Grip(context: Context) : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var x0 = 0f; private var y0 = 0f
        private var lastX = 0f; private var lastY = 0f
        private var moving = false

        override fun onInterceptTouchEvent(e: MotionEvent) = true

        /** Android essaie d'abord une largeur de boîte de dialogue, trop étroite pour nous : on lui demande toute la place. */
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, h)
            if (MeasureSpec.getSize(w) < captionWidth(context.resources.configuration) * density) setMeasuredDimension(measuredWidth or MEASURED_STATE_TOO_SMALL, measuredHeight)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; lastX = x0; lastY = y0; moving = false }
                MotionEvent.ACTION_MOVE -> {
                    if (!moving && (abs(e.rawX - x0) > slop || abs(e.rawY - y0) > slop)) moving = true
                    if (moving) { drag(e.rawX - lastX, e.rawY - lastY); lastX = e.rawX; lastY = e.rawY }
                }
                MotionEvent.ACTION_UP -> if (!moving) performClick()
            }
            return true
        }
    }

    /** Compose demande un cycle de vie, qu'un service n'a pas. */
    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry get() = saved.savedStateRegistry
        fun start() { saved.performRestore(Bundle()); registry.currentState = Lifecycle.State.RESUMED }
        fun stop() { registry.currentState = Lifecycle.State.DESTROYED }
    }
}
