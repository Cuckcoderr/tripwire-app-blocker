package com.tripwire.app.core.usage

import com.tripwire.app.core.policy.UsageSnapshot

/** A simplified Android usage event. */
data class UsageEvent(val ts: Long, val pkg: String?, val type: Type) {
    enum class Type {
        /** An activity of [pkg] came to the front. */
        RESUMED,

        /** An activity of [pkg] left the front. */
        PAUSED,

        /** Screen turned off, keyguard shown or device shutting down: nothing is in front. */
        SCREEN_OFF,
    }
}

/**
 * Turns usage events into foreground sessions and counted opens. Pure and not thread-safe;
 * the caller serialises access.
 *
 * - An **open** is a guarded app coming to the front after at least [graceMs] away (in another
 *   app or with the screen off). Returning sooner continues the same session.
 * - An open attempted while the app is blocked is not counted.
 */
class UsageLedger(private val graceMs: Long = 10_000) {

    private data class Interval(val start: Long, val end: Long)

    private val sessions = mutableMapOf<String, MutableList<Interval>>()
    private val opens = mutableMapOf<String, MutableList<Long>>()
    private val lastLeft = mutableMapOf<String, Long>()
    private val sessionOpen = mutableMapOf<String, Long>()

    /** The app in front, or null (screen off, or nothing tracked yet). */
    var current: String? = null
        private set

    /** When [current] came to the front (epoch ms). */
    var currentSince = 0L
        private set

    /** Adds previously counted opens (e.g. loaded from storage). */
    fun restoreOpens(pkg: String, timestamps: Collection<Long>) {
        opens.getOrPut(pkg) { mutableListOf() }.addAll(timestamps)
    }

    /**
     * Processes one event (events must arrive in time order).
     *
     * @param isGuarded whether an app has rules, so its opens are counted.
     * @param canCount false while replaying events whose opens were already counted.
     * @param isBlockedAt whether the app is blocked at the moment it comes to the front.
     * @return the timestamp of a newly counted open, or null.
     */
    fun process(
        event: UsageEvent,
        isGuarded: (String) -> Boolean,
        canCount: Boolean,
        isBlockedAt: (pkg: String, ts: Long) -> Boolean,
    ): Long? {
        when (event.type) {
            UsageEvent.Type.RESUMED -> {
                val pkg = event.pkg ?: return null
                if (current == pkg) return null
                leave(event.ts)
                return enter(pkg, event.ts, isGuarded, canCount, isBlockedAt)
            }
            UsageEvent.Type.PAUSED -> if (event.pkg != null && current == event.pkg) leave(event.ts)
            UsageEvent.Type.SCREEN_OFF -> leave(event.ts)
        }
        return null
    }

    /**
     * Usage of [pkg] up to [nowMs]: time in front since [hourFromMs] and since [dayFromMs], and
     * opens since [opensFromMs]. These are the hour and day starts, or later when a limit was
     * set during the hour or day, so earlier use doesn't count against it.
     */
    fun snapshot(pkg: String, nowMs: Long, hourFromMs: Long, dayFromMs: Long, opensFromMs: Long = hourFromMs): UsageSnapshot {
        val inFront = current == pkg
        fun foreground(from: Long): Long {
            val closed = sessions[pkg].orEmpty().sumOf { overlap(it.start, it.end, from, nowMs) }
            return closed + if (inFront) overlap(currentSince, nowMs, from, nowMs) else 0
        }
        // The open that started the session being decided doesn't count against it.
        val excluded = if (inFront) sessionOpen[pkg] else null
        val opensThisHour = opens[pkg].orEmpty().count { it in opensFromMs..nowMs && it != excluded }
        return UsageSnapshot(pkg, foreground(hourFromMs), foreground(dayFromMs), opensThisHour)
    }

    /** Forgets sessions and opens that ended before [cutoffMs]. */
    fun prune(cutoffMs: Long) {
        sessions.values.forEach { list -> list.removeAll { it.end < cutoffMs } }
        opens.values.forEach { list -> list.removeAll { it < cutoffMs } }
        sessions.values.removeAll { it.isEmpty() }
        opens.values.removeAll { it.isEmpty() }
    }

    private fun leave(ts: Long) {
        val pkg = current ?: return
        if (ts > currentSince) sessions.getOrPut(pkg) { mutableListOf() }.add(Interval(currentSince, ts))
        lastLeft[pkg] = ts
        current = null
    }

    private fun enter(
        pkg: String,
        ts: Long,
        isGuarded: (String) -> Boolean,
        canCount: Boolean,
        isBlockedAt: (String, Long) -> Boolean,
    ): Long? {
        val away = lastLeft[pkg]?.let { ts - it }
        val isNewSession = away == null || away >= graceMs
        var counted: Long? = null

        if (isNewSession) {
            sessionOpen.remove(pkg)
            if (isGuarded(pkg) && !isBlockedAt(pkg, ts)) {
                if (canCount) {
                    opens.getOrPut(pkg) { mutableListOf() }.add(ts)
                    counted = ts
                }
                // During replay the open was counted earlier; still remember it for this session.
                if (canCount || opens[pkg]?.contains(ts) == true) sessionOpen[pkg] = ts
            }
        }
        current = pkg
        currentSince = ts
        return counted
    }

    private fun overlap(start: Long, end: Long, from: Long, to: Long): Long =
        (minOf(end, to) - maxOf(start, from)).coerceAtLeast(0)
}
