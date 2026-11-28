package com.tripwire.app.enforce

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import androidx.annotation.MainThread
import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.core.policy.RepeatAttempts
import com.tripwire.app.ui.common.BlockText
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shows the gradual block: an untouchable overlay that blurs and fades in over the blur-in
 * duration, then the solid [BlockActivity].
 *
 * The blur is drawn by the system compositor (blur-behind), so Tripwire never reads what is on
 * screen. Without cross-window blur (Android 8–11, low-end devices, battery saver) or with
 * reduce-motion on, a scrim fades in instead.
 *
 * Main thread only.
 */
@Singleton
class BlockEnforcer @Inject constructor(@ApplicationContext private val context: Context) {

    private enum class Phase { BLURRING, SOLID }

    private val wm = context.getSystemService(WindowManager::class.java)
    private var overlay: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var job: Job? = null
    private var target: String? = null
    private var phase: Phase? = null
    private var solidAt = 0L
    private val attempts = RepeatAttempts()

    /**
     * Starts (or continues) blocking [pkg].
     *
     * While the blur is running, repeated calls for the same app are ignored. Once the solid page
     * has been shown, the app being in front again means the user came back to it (possibly
     * between two checks, unseen), so it is blocked again.
     *
     * The first open during a block blurs in; any later open before that block ends (including
     * after leaving mid-blur) goes straight to the solid block page.
     */
    @MainThread
    fun enforce(scope: CoroutineScope, pkg: String, decision: BlockDecision.Blocked, blurIn: Duration, now: ZonedDateTime) {
        if (target == pkg) {
            if (phase == Phase.BLURRING) return
            // Allow time for the block page itself to come to the front.
            if (phase == Phase.SOLID && SystemClock.uptimeMillis() - solidAt < SOLID_SETTLE_MS) return
        }
        cancel()
        target = pkg
        phase = Phase.BLURRING
        val headline = BlockText.headline(decision.reason)
        val untilMs = decision.until.toInstant().toEpochMilli()

        attempts.prune(now.toInstant())
        val repeat = attempts.isRepeat(pkg, now.toInstant())
        attempts.record(pkg, decision.until.toInstant())
        val blurMs = if (repeat) 0L else blurIn.toMillis()

        // A repeat open covers the app at once; the overlay must still be visible so Android
        // allows the block page to start from the background.
        val shown = showOverlay(opaque = blurMs == 0L)
        job = scope.launch {
            if (shown && blurMs > 0) animate(blurMs)
            phase = Phase.SOLID
            solidAt = SystemClock.uptimeMillis()
            context.startActivity(BlockActivity.intent(context, pkg, headline, untilMs))
            // Keep the overlay a moment so the activity appears over it without a flash.
            delay(600)
            removeOverlay()
        }
    }

    /** Call with the app now in front; leaving the blocked app cancels the blur. */
    @MainThread
    fun onForeground(pkg: String?) {
        val t = target ?: return
        if (pkg == t || pkg == context.packageName) return
        cancel()
    }

    @MainThread
    fun cancel() {
        job?.cancel()
        job = null
        removeOverlay()
        target = null
        phase = null
    }

    private suspend fun animate(totalMs: Long) {
        val view = overlay ?: return
        val lp = params ?: return
        val blur = canBlur()
        val start = SystemClock.uptimeMillis()
        // A time-based loop rather than an Animator, so it still runs when system animations are off.
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val t = ((SystemClock.uptimeMillis() - start).toFloat() / totalMs).coerceIn(0f, 1f)
            val eased = t * t * t // slow at first, then faster
            lp.alpha = eased
            if (blur) lp.blurBehindRadius = (eased * MAX_BLUR_PX).toInt()
            runCatching { wm.updateViewLayout(view, lp) }.onFailure { return }
            if (t >= 1f) break
            delay(FRAME_MS)
        }
    }

    private fun showOverlay(opaque: Boolean): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val view = View(context).apply { setBackgroundColor(scrimColor()) }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            alpha = if (opaque) 1f else 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (canBlur()) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                blurBehindRadius = 0
            }
        }
        return runCatching { wm.addView(view, lp) }
            .onSuccess { overlay = view; params = lp }
            .isSuccess
    }

    private fun removeOverlay() {
        overlay?.let { runCatching { wm.removeViewImmediate(it) } }
        overlay = null
        params = null
    }

    private fun canBlur(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm.isCrossWindowBlurEnabled && !reduceMotion()

    private fun reduceMotion(): Boolean =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private fun scrimColor(): Int {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return if (night) 0xFF0E0E0E.toInt() else 0xFFF3F2EE.toInt()
    }

    private companion object {
        const val MAX_BLUR_PX = 120
        const val FRAME_MS = 32L
        const val SOLID_SETTLE_MS = 2_000L
    }
}
