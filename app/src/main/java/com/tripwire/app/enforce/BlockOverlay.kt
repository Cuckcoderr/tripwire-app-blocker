package com.tripwire.app.enforce

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import androidx.core.graphics.drawable.toDrawable
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * The windows that cover a blocked app.
 *
 * Nothing is painted over the app: the system compositor blurs what is behind Tripwire's
 * full-screen window (background blur), so the screen keeps its brightness, and Tripwire never
 * reads what is on screen. The blur grows evenly over the whole screen.
 *
 * Smoothness: the window keeps a fixed size, and each frame changes only its blur radius, which
 * is drawn with the window's next frame, without a round trip to the window manager, so every
 * frame lands on time. Frames follow the display (Choreographer), and the clock starts once the
 * window is on screen, so the start is never skipped.
 *
 * Without cross-window blur (Android 8–11, some devices, battery saver) the window is a plain
 * cover that fades in instead. Once fully covered, a card on top shows the app icon, when it's
 * available again and one button. The window takes touches from the start. [reverse] plays the
 * same animation backwards.
 *
 * Main thread only.
 */
@MainThread
class BlockOverlay(private val context: Context) {

    private val wm = context.getSystemService(WindowManager::class.java)
    private val blur = canBlur(context)

    private var cover: Cover? = null
    private var card: View? = null

    /** How far the cover is, from 0 (clear) to 1 (fully covered). */
    private var progress = 0f

    /** Adds the window, still clear. Returns false if Android refused (no overlay permission). */
    fun show(): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val c = runCatching { Cover() }.getOrNull() ?: return false
        if (!c.show(0f)) return false
        cover = c
        return true
    }

    /** Animates to fully covered over [totalMs] (0 covers at once). */
    suspend fun play(totalMs: Long) {
        cover?.let { awaitFirstFrame(it.root) }
        animate(from = progress, to = 1f, totalMs)
    }

    /**
     * Fades the card out and plays the cover backwards to clear over [totalMs], then removes
     * everything. The cover keeps taking touches until it's gone: Android dims an overlay that
     * lets touches through to another app.
     */
    suspend fun reverse(totalMs: Long) {
        fadeOutCard()
        animate(from = progress, to = 0f, (totalMs * progress).toLong())
        dismiss()
    }

    /** Shows the card. [onFocusLost] fires when something else takes the screen, e.g. Home. */
    fun showCard(icon: Drawable?, info: String, button: String, onButton: () -> Unit, onFocusLost: () -> Unit): Boolean {
        if (card != null) return true
        val dark = isNight()
        val onSurface = if (dark) 0xFFE6E1E5.toInt() else 0xFF1C1B1F.toInt()
        val (accent, onAccent) = accentColors(dark)

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(28), dp(28), dp(24))
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(if (dark) 0xF21E1E22.toInt() else 0xF2FFFFFF.toInt())
            }
        }
        icon?.let {
            panel.addView(
                ImageView(context).apply { setImageDrawable(it); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
                LinearLayout.LayoutParams(dp(64), dp(64)),
            )
        }
        panel.addView(
            TextView(context).apply {
                text = info
                gravity = Gravity.CENTER
                setTextColor(onSurface)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) },
        )
        panel.addView(
            Button(context).apply {
                text = button
                isAllCaps = false
                stateListAnimator = null
                minWidth = dp(160)
                minHeight = dp(48)
                setPadding(dp(24), 0, dp(24), 0)
                setTextColor(onAccent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = RippleDrawable(
                    ColorStateList.valueOf(0x33FFFFFF),
                    GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(accent) },
                    null,
                )
                setOnClickListener { onButton() }
            },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(20) },
        )

        val root = CardRoot(context, onBack = onButton, onFocusLost = onFocusLost).apply {
            addView(panel, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER).apply { marginStart = dp(32); marginEnd = dp(32) })
        }
        // Focusable, so Back reaches the card instead of the app underneath.
        val lp = windowParams().apply {
            flags = flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        }
        // Fades in over the finished blur rather than popping up.
        panel.alpha = 0f
        panel.scaleX = CARD_START_SCALE
        panel.scaleY = CARD_START_SCALE
        return runCatching { wm.addView(root, lp) }
            .onSuccess {
                card = root
                panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(CARD_FADE_MS).setInterpolator(DecelerateInterpolator()).start()
            }
            .isSuccess
    }

    fun dismiss() {
        removeCard()
        cover?.dismiss()
        cover = null
    }

    // --- Animation ---------------------------------------------------------------------------

    /** One step per display frame, timed by the frame clock; still runs with system animations off. */
    private suspend fun animate(from: Float, to: Float, totalMs: Long) {
        if (totalMs <= 0 || from == to) {
            apply(to)
            return
        }
        var start = -1L
        while (true) {
            val frameNs = awaitFrame()
            if (start < 0) start = frameNs
            val f = ((frameNs - start) / 1_000_000f / totalMs).coerceIn(0f, 1f)
            apply(from + (to - from) * f)
            if (f >= 1f) break
        }
    }

    private fun apply(t: Float) {
        progress = t
        cover?.frame(t)
    }

    /** Waits until the window has drawn its first frame (at most [FIRST_FRAME_TIMEOUT_MS]). */
    private suspend fun awaitFirstFrame(view: View) {
        withTimeoutOrNull(FIRST_FRAME_TIMEOUT_MS) { firstFrame(view) }
        awaitFrame()
    }

    private suspend fun firstFrame(view: View) {
        if (!view.isAttachedToWindow) {
            suspendCancellableCoroutine<Unit> { c ->
                val listener = object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        v.removeOnAttachStateChangeListener(this)
                        if (c.isActive) c.resume(Unit)
                    }

                    override fun onViewDetachedFromWindow(v: View) = Unit
                }
                view.addOnAttachStateChangeListener(listener)
                c.invokeOnCancellation { view.removeOnAttachStateChangeListener(listener) }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            suspendCancellableCoroutine<Unit> { c ->
                view.viewTreeObserver.registerFrameCommitCallback { if (c.isActive) c.resume(Unit) }
                view.invalidate()
            }
        } else {
            awaitFrame()
            awaitFrame()
        }
    }

    // --- Windows ---------------------------------------------------------------------------

    private fun fadeOutCard() {
        val c = card ?: return
        c.animate().alpha(0f).setDuration(CARD_FADE_MS).withEndAction { if (card === c) removeCard() }.start()
    }

    private fun removeCard() {
        card?.let { runCatching { wm.removeViewImmediate(it) } }
        card = null
    }

    /**
     * The full-screen cover window. A dialog window, because background blur (blurring what's
     * behind, drawn with the window's own frames) is only available on a full Window.
     */
    private inner class Cover {
        // Background blur needs a translucent window.
        private val dialog = Dialog(ContextThemeWrapper(context, android.R.style.Theme_Translucent_NoTitleBar))
        private val window = dialog.window!!
        val root: View get() = window.decorView

        init {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
            dialog.setContentView(View(context).apply { isClickable = true }, ViewGroup.LayoutParams(MATCH, MATCH))
            window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.addFlags(OVERLAY_FLAGS)
            window.setWindowAnimations(0)
            window.setElevation(0f)
            window.setGravity(Gravity.TOP or Gravity.START)
            window.attributes = window.attributes.apply { x = 0; y = 0; fitEdges(this) }
            window.setLayout(MATCH, MATCH)
            // Reach the screen edges: the listener replaces the padding the decor would add for the system bars.
            root.setOnApplyWindowInsetsListener { _, insets -> insets }
            window.setBackgroundDrawable((if (blur) Color.TRANSPARENT else coverColor()).toDrawable())
        }

        fun show(t: Float): Boolean {
            frame(t)
            if (runCatching { dialog.show() }.isFailure) return false
            frame(t) // the blur radius only takes effect once the window is attached
            return true
        }

        fun dismiss() {
            runCatching { dialog.dismiss() }
        }

        fun frame(t: Float) {
            val s = ease(t)
            // Blur strength looks roughly logarithmic in the radius, so the radius grows with
            // the square: the blur builds evenly instead of jumping at the start.
            if (blur) window.setBackgroundBlurRadius((MAX_BLUR_PX * s * s).roundToInt()) else root.alpha = s
        }
    }

    private fun windowParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        OVERLAY_FLAGS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        fitEdges(this)
    }

    /** Lets a window cover the status bar, navigation bar and display cutout too. */
    private fun fitEdges(lp: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.fitInsetsTypes = 0
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /** The phone's dark mode; not the app's theme setting, since the card sits over other apps. */
    private fun isNight(): Boolean =
        Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun coverColor(): Int = if (isNight()) 0xFF0E0E0E.toInt() else 0xFFF3F2EE.toInt()

    private fun accentColors(dark: Boolean): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // The wallpaper-based accent, like the rest of the system.
            if (dark) context.getColor(android.R.color.system_accent1_200) to context.getColor(android.R.color.system_accent1_800)
            else context.getColor(android.R.color.system_accent1_600) to context.getColor(android.R.color.system_accent1_0)
        } else {
            0xFF3D5AFE.toInt() to 0xFFFFFFFF.toInt()
        }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

    /** Root of the card window: Back and losing focus are reported instead of reaching the app. */
    @SuppressLint("ViewConstructor")
    private class CardRoot(context: Context, private val onBack: () -> Unit, private val onFocusLost: () -> Unit) : FrameLayout(context) {
        private var backCallback: Any? = null

        init { isClickable = true }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (!hasWindowFocus) onFocusLost()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerBack()
        }

        override fun onDetachedFromWindow() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) unregisterBack()
            super.onDetachedFromWindow()
        }

        // Android 13+ delivers Back (including the gesture) through callbacks, not key events.
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private fun registerBack() {
            val cb = OnBackInvokedCallback { onBack() }
            findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCallback = cb
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private fun unregisterBack() {
            (backCallback as? OnBackInvokedCallback)?.let { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it) }
            backCallback = null
        }
    }

    companion object {
        private const val MAX_BLUR_PX = 120
        private const val FIRST_FRAME_TIMEOUT_MS = 400L
        private const val CARD_FADE_MS = 250L
        private const val CARD_START_SCALE = 0.96f
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val OVERLAY_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        /** Starts slowly, speeds up, settles slowly (smoothstep). */
        private fun ease(t: Float): Float = t * t * (3 - 2 * t)

        /** True when the system turned animations off; the cover then appears without animating. */
        fun reduceMotion(context: Context): Boolean =
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

        private fun canBlur(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                context.getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled
    }
}
