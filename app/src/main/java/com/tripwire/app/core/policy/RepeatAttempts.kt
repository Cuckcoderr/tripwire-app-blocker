package com.tripwire.app.core.policy

import java.time.Instant

/**
 * Remembers which apps have already been blocked during their current block, so a repeat
 * open skips the blur-in and shows the solid block page straight away.
 *
 * The first open in a block gets the gradual blur. Leaving during the blur still counts, so
 * stepping out and back in can't buy another blur. Kept in memory: a restart of the watcher
 * gives one more blur, which is harmless.
 */
class RepeatAttempts {

    private val blockedUntil = mutableMapOf<String, Instant>()

    /** True if [pkg] was already blocked in a block that is still running at [now]. */
    fun isRepeat(pkg: String, now: Instant): Boolean = blockedUntil[pkg]?.isAfter(now) == true

    /** Records that [pkg] is being blocked until [until]. An extended block keeps the later end. */
    fun record(pkg: String, until: Instant) {
        val current = blockedUntil[pkg]
        if (current == null || until.isAfter(current)) blockedUntil[pkg] = until
    }

    /** Forgets blocks that have ended. */
    fun prune(now: Instant) {
        blockedUntil.values.removeAll { !it.isAfter(now) }
    }
}
