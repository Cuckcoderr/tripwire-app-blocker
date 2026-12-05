package com.tripwire.app.enforce

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.annotation.MainThread
import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.service.ProtectionHealth
import com.tripwire.app.system.InstalledApps
import com.tripwire.app.ui.common.BlockText
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Covers a blocked app with a [BlockOverlay]: the blur builds up, then a card with the app icon,
 * when it's available again and Go home. The blur stays until the user leaves, or until the block
 * ends, when it plays backwards over as long as it took to come in, and the app can be used again.
 *
 * If the app was allowed when it came to the front and the limit ran out (or a block started)
 * while in use, the blur takes the user's blur-in time. If it was already blocked when it came
 * to the front, it blurs in fast.
 *
 * Once fully covered, Tripwire takes audio focus if media blocking is enabled.
 *
 * Main thread only.
 */
@Singleton
class BlockEnforcer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val apps: InstalledApps,
    private val audio: AudioPause,
) {

    private var overlay: BlockOverlay? = null
    private var job: Job? = null
    private var releasing: BlockOverlay? = null
    private var releaseJob: Job? = null
    private var scope: CoroutineScope? = null
    private var coverMs = 0L
    private var leftPkg: String? = null
    private var leftAt = 0L

    @Volatile private var target: String? = null

    /** Set by the watcher: called when the user may have left the blocked app, to check right away. */
    var onCheckNow: (() -> Unit)? = null

    /** True while an app is being covered; the watcher then checks the foreground app more often. */
    val isActive: Boolean get() = target != null

    /** Prefer an existing cover when another split-screen app is also blocked. */
    val activePackage: String? get() = target

    /**
     * Covers [pkg]. [blockedOnArrival]: the app was already blocked when it came to the front,
     * so it blurs in fast; otherwise the limit ran out during use and it takes [blurIn].
     */
    @MainThread
    fun enforce(
        scope: CoroutineScope,
        pkg: String,
        decision: BlockDecision.Blocked,
        blurIn: Duration,
        pauseAudio: Boolean,
        blockedOnArrival: Boolean,
    ) {
        if (target == pkg) {
            // Media may start after the cover appears, or Android may have taken focus back.
            if (job?.isCompleted == true) updateAudio(pauseAudio)
            return
        }
        // Just pressed Go home: usage events may still show the app in front for a moment.
        if (pkg == leftPkg && SystemClock.uptimeMillis() - leftAt < LEAVE_GRACE_MS) return

        cancel()
        this.scope = scope
        val o = BlockOverlay(context)
        val shown = o.show(apps.icon(pkg))
        ProtectionHealth.overlayRefused.value = !shown
        if (!shown) return
        overlay = o
        target = pkg

        val blurMs = when {
            BlockOverlay.reduceMotion(context) -> 0L
            blockedOnArrival -> minOf(blurIn.toMillis(), FAST_BLUR_MS)
            else -> blurIn.toMillis()
        }
        coverMs = blurMs
        val info = BlockText.availableAgain(decision.until, ZonedDateTime.now(decision.until.zone), seconds = true)
        job = scope.launch {
            o.play(blurMs)
            updateAudio(pauseAudio)
            ProtectionHealth.overlayRefused.value = !o.showCard(
                apps.icon(pkg), info, "Go home", onButton = { goHome(pkg) }, onFocusLost = { onCheckNow?.invoke() },
            )
        }
    }

    @MainThread
    private fun updateAudio(enabled: Boolean) {
        if (enabled) audio.pause() else audio.resume()
    }

    /** A cover whose block has ended while the app is still active plays backwards. */
    @MainThread
    fun releaseAll() {
        if (target != null) release()
    }

    /** Remove the cover immediately when the blocked app leaves the set of active apps. */
    @MainThread
    fun onActiveApps(packages: Collection<String>) {
        val t = target ?: return
        if (t !in packages) cancel()
    }

    @MainThread
    fun cancel() {
        job?.cancel()
        job = null
        overlay?.dismiss()
        overlay = null
        target = null
        releaseJob?.cancel()
        releaseJob = null
        releasing?.dismiss()
        releasing = null
        audio.resumeAfterLeaving()
    }

    /** The block ended while the app was covered: uncover it with the same animation, backwards. */
    private fun release() {
        val o = overlay
        val s = scope
        job?.cancel()
        job = null
        overlay = null
        target = null
        if (o == null || s == null || BlockOverlay.reduceMotion(context)) {
            o?.dismiss()
            audio.resume()
            return
        }
        releasing = o
        releaseJob = s.launch {
            try {
                // Clears the same way it came in, but never so fast it looks like it just vanished.
                o.reverse(maxOf(coverMs, MIN_UNBLUR_MS))
            } finally {
                o.dismiss()
                if (releasing === o) {
                    releasing = null
                    audio.resume()
                }
            }
        }
    }

    private fun goHome(pkg: String) {
        leftPkg = pkg
        leftAt = SystemClock.uptimeMillis()
        // Allowed from the background while the overlay is visible.
        runCatching {
            context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        cancel()
    }

    private companion object {
        const val FAST_BLUR_MS = 1_000L
        const val MIN_UNBLUR_MS = 1_500L
        const val LEAVE_GRACE_MS = 1_500L
    }
}
