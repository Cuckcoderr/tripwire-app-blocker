package com.tripwire.app.core.usage

import com.tripwire.app.core.policy.GroupUsage
import com.tripwire.app.core.policy.UsageSnapshot

/** A simplified Android usage event. */
data class UsageEvent(val ts: Long, val pkg: String?, val type: Type, val activity: String? = null) {
    enum class Type {
        /** An activity of [pkg] came to the front. */
        RESUMED,

        /** An activity of [pkg] left the front. */
        PAUSED,
        /** An activity of [pkg] is no longer visible (also clears a missed pause). */
        STOPPED,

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
    private val resumedActivities = mutableMapOf<String, MutableSet<String>>()
    private val activeSince = linkedMapOf<String, Long>()

    /** Apps with a resumed activity, most recent session first. */
    val activePackages: List<String> get() = activeSince.keys.toList().asReversed()

    /** The app with the most recent active session, or null when none is active. */
    val current: String? get() = activeSince.keys.lastOrNull()

    fun activeSince(pkg: String): Long? = activeSince[pkg]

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
                if (event.activity == null) {
                    // Older Android versions report a single foreground app. Also fall back
                    // to that behavior when an event does not identify the activity.
                    activeSince.keys.filter { it != pkg }.forEach { leave(it, event.ts) }
                } else {
                    resumedActivities.getOrPut(pkg) { mutableSetOf() }.add(event.activity)
                }
                if (pkg !in activeSince) return enter(pkg, event.ts, isGuarded, canCount, isBlockedAt)
            }
            UsageEvent.Type.PAUSED, UsageEvent.Type.STOPPED -> {
                val pkg = event.pkg ?: return null
                val activities = resumedActivities[pkg]
                if (event.activity == null) {
                    leave(pkg, event.ts)
                } else if (activities != null) {
                    activities.remove(event.activity)
                    if (activities.isEmpty()) leave(pkg, event.ts)
                } else {
                    // The package entered on an event without activity metadata.
                    leave(pkg, event.ts)
                }
            }
            UsageEvent.Type.SCREEN_OFF -> activeSince.keys.toList().forEach { leave(it, event.ts) }
        }
        return null
    }

    /**
     * Usage of [pkg] up to [nowMs]: time in front since [hourFromMs] and since [dayFromMs], and
     * opens since [opensFromMs]. These are the hour and day starts, or later when a limit was
     * set during the hour or day, so earlier use doesn't count against it.
     */
    fun snapshot(pkg: String, nowMs: Long, hourFromMs: Long, dayFromMs: Long, opensFromMs: Long = hourFromMs): UsageSnapshot {
        val since = activeSince[pkg]
        fun foreground(from: Long): Long {
            val closed = sessions[pkg].orEmpty().sumOf { overlap(it.start, it.end, from, nowMs) }
            return closed + if (since != null) overlap(since, nowMs, from, nowMs) else 0
        }
        // The open that started the session being decided doesn't count against it.
        val excluded = if (since != null) sessionOpen[pkg] else null
        val opensThisHour = opens[pkg].orEmpty().count { it in opensFromMs..nowMs && it != excluded }
        return UsageSnapshot(pkg, foreground(hourFromMs), foreground(dayFromMs), opensThisHour)
    }

    /** Combined time in the group's apps, counting simultaneous sessions only once. */
    fun groupUsage(packages: Set<String>, nowMs: Long, hourFromMs: Long, dayFromMs: Long): GroupUsage {
        val firstWindowStart = minOf(hourFromMs, dayFromMs)
        val intervals = buildList {
            for (pkg in packages) {
                sessions[pkg].orEmpty().filterTo(this) { it.end > firstWindowStart }
                activeSince[pkg]?.let { add(Interval(it, nowMs)) }
            }
        }.sortedBy { it.start }
        var hour = 0L
        var day = 0L
        var coveredUntil = firstWindowStart
        for (interval in intervals) {
            val start = maxOf(interval.start, coveredUntil)
            val end = minOf(interval.end, nowMs)
            if (end <= start) continue
            hour += overlap(start, end, hourFromMs, nowMs)
            day += overlap(start, end, dayFromMs, nowMs)
            coveredUntil = end
        }
        return GroupUsage(hour, day)
    }

    /** Forgets sessions and opens that ended before [cutoffMs]. */
    fun prune(cutoffMs: Long) {
        sessions.values.forEach { list -> list.removeAll { it.end < cutoffMs } }
        opens.values.forEach { list -> list.removeAll { it < cutoffMs } }
        sessions.values.removeAll { it.isEmpty() }
        opens.values.removeAll { it.isEmpty() }
    }

    private fun leave(pkg: String, ts: Long) {
        resumedActivities.remove(pkg)
        val since = activeSince.remove(pkg) ?: return
        if (ts > since) sessions.getOrPut(pkg) { mutableListOf() }.add(Interval(since, ts))
        lastLeft[pkg] = ts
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
        activeSince[pkg] = ts
        return counted
    }

    private fun overlap(start: Long, end: Long, from: Long, to: Long): Long =
        (minOf(end, to) - maxOf(start, from)).coerceAtLeast(0)
}
