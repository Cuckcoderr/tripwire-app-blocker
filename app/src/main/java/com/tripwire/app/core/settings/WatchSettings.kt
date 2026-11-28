package com.tripwire.app.core.settings

import java.time.Duration

/**
 * User-adjustable timing for how blocks are enforced.
 *
 * Worst case, a blocked app can be used for [pollIntervalSec] + [blurInSec] seconds before
 * the solid block page covers it.
 */
data class WatchSettings(
    /** How often the watcher checks which app is in front while the screen is on. */
    val pollIntervalSec: Int = DEFAULT_POLL_SEC,
    /** How long the blur-in takes before the solid block page. 0 shows the page instantly. */
    val blurInSec: Int = DEFAULT_BLUR_SEC,
) {
    val pollInterval: Duration get() = Duration.ofSeconds(pollIntervalSec.toLong())
    val blurIn: Duration get() = Duration.ofSeconds(blurInSec.toLong())

    /** Longest time a blocked app can stay usable: detection plus blur-in. */
    val worstCaseDelay: Duration get() = pollInterval.plus(blurIn)

    /** These settings with every value clamped into its allowed range, e.g. after loading a file. */
    fun coerced(): WatchSettings = WatchSettings(
        pollIntervalSec = pollIntervalSec.coerceIn(POLL_RANGE_SEC),
        blurInSec = blurInSec.coerceIn(BLUR_RANGE_SEC),
    )

    /**
     * True if moving from these settings to [next] gives more time in blocked apps.
     * Loosening changes apply at the next day start; tightening applies immediately.
     */
    fun isLoosenedBy(next: WatchSettings): Boolean =
        next.pollIntervalSec > pollIntervalSec || next.blurInSec > blurInSec

    companion object {
        const val DEFAULT_POLL_SEC = 5
        const val DEFAULT_BLUR_SEC = 10
        val POLL_RANGE_SEC = 1..30
        val BLUR_RANGE_SEC = 0..30
    }
}
