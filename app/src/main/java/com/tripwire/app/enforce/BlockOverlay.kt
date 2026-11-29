package com.tripwire.app.enforce

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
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
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.get
import androidx.core.graphics.drawable.toDrawable
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * The windows that cover a blocked app.
 *
 * The system compositor blurs what is behind Tripwire's full-screen window (background blur),
 * under a faint tint so the card stays readable; the screen keeps most of its brightness, and
 * Tripwire never reads what is on screen. The blur grows evenly over the whole screen.
 *
 * Smoothness: the window keeps a fixed size, and each frame changes only its blur radius, which
 * is drawn with the window's next frame, without a round trip to the window manager, so every
 * frame lands on time. Frames follow the display (Choreographer), and the clock starts once the
 * window is on screen, so the start is never skipped.
 *
 * Without cross-window blur (Android 8–11, phones whose maker turned it off, battery saver; see
 * [BlurStatus]) Tripwire draws a frosted cover itself instead: soft colours taken from the
 * blocked app's icon, blurred inside Tripwire's own window (which works on every Android 12+
 * phone), fading in like fog. It stays light for most of the blur-in, so the app can still be
 * followed, and closes in the last part. Android can turn blur on or off at any moment, so the
 * window listens and switches between the two while it's up.
 *
 * Touches: for the first half of the blur-in the window lets touches through, so the app stays
 * usable while it fades. Android only passes touches through another app's overlay while the
 * overlay is at most 80% opaque, so the window is kept at that alpha until then; after that it
 * takes touches and returns to full alpha. Once fully covered, a card on top shows the app icon,
 * when it's available again and one button. [reverse] plays the same animation backwards and
 * keeps taking touches until the cover is gone.
 *
 * Main thread only.
 */
@MainThread
class BlockOverlay(private val context: Context) {

    private val wm = context.getSystemService(WindowManager::class.java)
    private var blur = canBlur(context)
    private var blurListener: Any? = null

    private var cover: Cover? = null
    private var card: View? = null

    /** How far the cover is, from 0 (clear) to 1 (fully covered). */
    private var progress = 0f

    /**
     * Adds the window, still clear and letting touches through. [backdrop] (the blocked app's
     * icon) colours the frosted cover. Returns false if Android refused (no overlay permission).
     */
    fun show(backdrop: Drawable? = null): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val c = runCatching { Cover(backdrop) }.getOrNull() ?: return false
        if (!c.show(0f)) return false
        cover = c
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listenForBlur()
        return true
    }

    /** Switches between blur and plain cover when Android turns blur on or off (battery saver, heat). */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun listenForBlur() {
        val listener = java.util.function.Consumer<Boolean> { enabled ->
            if (enabled != blur) {
                blur = enabled
                cover?.setMode(enabled)
                cover?.frame(progress)
            }
        }
        // Called right away with the current state, then on every change, on the main thread.
        wm.addCrossWindowBlurEnabledListener(context.mainExecutor, listener)
        blurListener = listener
    }

    private fun stopListeningForBlur() {
        val l = blurListener ?: return
        blurListener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("UNCHECKED_CAST")
            runCatching { wm.removeCrossWindowBlurEnabledListener(l as java.util.function.Consumer<Boolean>) }
        }
    }

    /** Animates to fully covered over [totalMs] (0 covers at once). */
    suspend fun play(totalMs: Long) {
        cover?.let { awaitFirstFrame(it.root) }
        animate(from = progress, to = 1f, totalMs)
        cover?.finishTakingTouches()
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
        stopListeningForBlur()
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
        cover?.let {
            if (t >= TAKE_TOUCHES_AT) it.takeTouches()
            it.frame(t)
        }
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
     * behind, drawn with the window's own frames) is only available on a full Window. Everything
     * is drawn as the window's background, which always fills the whole window, bars included.
     */
    private inner class Cover(backdrop: Drawable?) {
        // Background blur needs a translucent window.
        private val dialog = Dialog(ContextThemeWrapper(context, android.R.style.Theme_Translucent_NoTitleBar))
        private val window = dialog.window!!
        val root: View get() = window.decorView

        /** The tint over the blur. Changing its alpha each frame is cheap; a new background would rebuild the blur layer. */
        private val tint = coverColor().toDrawable()

        /** Tripwire's own cover, used when the compositor can't blur. */
        private val frost = FrostDrawable(coverColor(), backdrop?.let(::averageColor) ?: accentColors(isNight()).first, backdrop?.let(::softIcon), isNight())

        private var passingTouches = true

        /** Window alpha: below 1 while touches pass through, and on the way back to 1. */
        private var windowAlpha = PASS_THROUGH_ALPHA
        private var rampStart = -1L

        init {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
            // An empty full-size view, so the window fills the screen (it would shrink to nothing).
            dialog.setContentView(View(context), ViewGroup.LayoutParams(MATCH, MATCH))
            window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.addFlags(OVERLAY_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            window.setWindowAnimations(0)
            window.setElevation(0f)
            window.setGravity(Gravity.TOP or Gravity.START)
            window.attributes = window.attributes.apply { x = 0; y = 0; alpha = windowAlpha; fitEdges(this) }
            window.setLayout(MATCH, MATCH)
            // Reach the screen edges: the listener replaces the padding the decor would add for the system bars.
            root.setOnApplyWindowInsetsListener { _, insets -> insets }
            tint.alpha = 0
            frost.alpha = 0
            setMode(blur)
        }

        fun setMode(blurred: Boolean) {
            if (!blurred && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setBackgroundBlurRadius(0)
            window.setBackgroundDrawable(if (blurred) tint else frost)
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

        /** Stops letting touches through; the window then returns to full alpha over a few frames. */
        fun takeTouches() {
            if (!passingTouches) return
            passingTouches = false
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            rampStart = SystemClock.uptimeMillis()
        }

        /** Covered: takes touches at full alpha, even if the animation was too short to get there. */
        fun finishTakingTouches() {
            takeTouches()
            setWindowAlpha(1f)
            frame(progress)
        }

        fun frame(t: Float) {
            if (rampStart >= 0) {
                val f = ((SystemClock.uptimeMillis() - rampStart) / ALPHA_RAMP_MS.toFloat()).coerceIn(0f, 1f)
                setWindowAlpha(PASS_THROUGH_ALPHA + (1f - PASS_THROUGH_ALPHA) * f)
            }
            val s = ease(t)
            if (blur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Blur strength looks roughly logarithmic in the radius, so the radius grows with
                // the square: the blur builds evenly instead of jumping at the start.
                window.setBackgroundBlurRadius((MAX_BLUR_PX * s * s).roundToInt())
                tint.alpha = (BLUR_TINT * s * 255).roundToInt()
            } else {
                // Divided by the window alpha, so raising the window alpha doesn't make the fog jump.
                frost.alpha = ((haze(t) / windowAlpha).coerceIn(0f, 1f) * 255).roundToInt()
            }
        }

        private fun setWindowAlpha(a: Float) {
            if (a == windowAlpha) return
            windowAlpha = a
            if (a >= 1f) rampStart = -1L
            window.attributes = window.attributes.apply { alpha = a }
        }
    }

    /**
     * The frosted cover: a gradient in the blocked app's colour, two very large, very soft
     * patches of its icon, and a milky layer on top. The softness comes from blurring a tiny copy
     * of the icon and scaling it up, so it costs nothing per frame and looks the same everywhere.
     */
    private class FrostDrawable(base: Int, color: Int, private val icon: Bitmap?, dark: Boolean) : Drawable() {
        private val gradient = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(mix(base, color, 0.45f), mix(base, color, 0.15f), mix(base, color, 0.35f)),
        )
        private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val milkColor = withAlpha(base, if (dark) 0x8C else 0x99)
        private val milkPaint = Paint()
        private val dst = RectF()
        private var alpha255 = 255

        override fun draw(canvas: Canvas) {
            if (alpha255 == 0) return
            val b = bounds
            gradient.bounds = b
            gradient.alpha = alpha255
            gradient.draw(canvas)
            icon?.let {
                val size = minOf(b.width(), b.height()) * 1.5f
                iconPaint.alpha = (alpha255 * 0.8f).roundToInt()
                dst.set(b.left - size * 0.3f, b.top - size * 0.2f, b.left + size * 0.7f, b.top + size * 0.8f)
                canvas.drawBitmap(it, null, dst, iconPaint)
                dst.set(b.right - size * 0.7f, b.bottom - size * 0.8f, b.right + size * 0.3f, b.bottom + size * 0.2f)
                canvas.drawBitmap(it, null, dst, iconPaint)
            }
            milkPaint.color = withAlpha(milkColor, Color.alpha(milkColor) * alpha255 / 255)
            canvas.drawRect(b, milkPaint)
        }

        override fun setAlpha(alpha: Int) {
            if (alpha != alpha255) {
                alpha255 = alpha
                invalidateSelf()
            }
        }

        override fun getAlpha(): Int = alpha255

        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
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
        /** Touches pass through until this far into the blur-in. */
        private const val TAKE_TOUCHES_AT = 0.5f
        /** The most opaque an overlay can be while Android still passes touches to the app below. */
        private const val PASS_THROUGH_ALPHA = 0.8f
        private const val ALPHA_RAMP_MS = 250L
        private const val SOFT_ICON_PX = 48
        private const val SOFT_ICON_RADIUS = 4
        /** How strong the tint over the blur gets, from 0 to 1. */
        private const val BLUR_TINT = 0.2f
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

        /**
         * How opaque the frosted cover is at [t]: light for most of the blur-in (18% half way,
         * about 54% at 70%), so the app can still be followed, then closing in the last part.
         */
        private fun haze(t: Float): Float = Math.pow(ease(t).toDouble(), 2.5).toFloat()

        /**
         * A tiny, heavily blurred copy of [d] with transparent margins, which looks like a soft
         * glow when scaled up to the screen.
         */
        private fun softIcon(d: Drawable): Bitmap? = runCatching {
            val n = SOFT_ICON_PX
            val pad = n / 4
            val bmp = createBitmap(n, n)
            val c = Canvas(bmp)
            val icon = d.constantState?.newDrawable()?.mutate() ?: d
            icon.setBounds(pad, pad, n - pad, n - pad)
            icon.draw(c)
            val px = IntArray(n * n)
            bmp.getPixels(px, 0, n, 0, 0, n, n)
            repeat(3) { boxBlur(px, n, SOFT_ICON_RADIUS) }
            bmp.setPixels(px, 0, n, 0, 0, n, n)
            bmp
        }.getOrNull()

        /** One horizontal and one vertical box-blur pass, weighting colour by alpha. */
        private fun boxBlur(px: IntArray, n: Int, r: Int) {
            val tmp = IntArray(px.size)
            for (pass in 0..1) {
                val src = if (pass == 0) px else tmp
                val out = if (pass == 0) tmp else px
                for (line in 0 until n) for (i in 0 until n) {
                    var a = 0L; var rr = 0L; var g = 0L; var b = 0L; var cnt = 0
                    for (k in -r..r) {
                        val j = i + k
                        if (j < 0 || j >= n) { cnt++; continue }
                        val c = if (pass == 0) src[line * n + j] else src[j * n + line]
                        val ca = Color.alpha(c)
                        a += ca; rr += Color.red(c) * ca; g += Color.green(c) * ca; b += Color.blue(c) * ca; cnt++
                    }
                    val v = if (a == 0L) 0 else Color.argb((a / cnt).toInt(), (rr / a).toInt(), (g / a).toInt(), (b / a).toInt())
                    if (pass == 0) out[line * n + i] = v else out[i * n + line] = v
                }
            }
        }

        /** The average colour of a drawable's visible pixels. */
        private fun averageColor(d: Drawable): Int? = runCatching {
            val bmp = d.toBitmap(16, 16)
            var r = 0L
            var g = 0L
            var b = 0L
            var n = 0L
            for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
                val c = bmp[x, y]
                if (Color.alpha(c) < 128) continue
                r += Color.red(c); g += Color.green(c); b += Color.blue(c); n++
            }
            if (n == 0L) null else Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        }.getOrNull()

        private fun mix(a: Int, b: Int, f: Float): Int = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * f).roundToInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * f).roundToInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).roundToInt(),
        )

        private fun withAlpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a shl 24)

        /** True when the system turned animations off; the cover then appears without animating. */
        fun reduceMotion(context: Context): Boolean =
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

        private fun canBlur(context: Context): Boolean = BlurSupport.status(context).isOn
    }
}
