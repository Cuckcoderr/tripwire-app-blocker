package com.tripwire.app.core.policy

import java.time.ZonedDateTime

/**
 * Decides whether an app is allowed right now.
 *
 * A pure function of its inputs: no Android, no I/O, no clock access. All blocking
 * rules live behind this interface, so the watcher and enforcer never make decisions.
 */
interface PolicyEngine {
    fun decide(rules: Rules, usage: UsageSnapshot, pkg: String, now: ZonedDateTime): BlockDecision
}

sealed interface BlockDecision {
    /**
     * Allowed.
     *
     * @property tightest the allowance closest to running out, or null if the app has no limits.
     * @property nextCheckAt the earliest moment this decision could change if the app stays in
     *   front (a time limit running out or a scheduled block starting), or null if nothing is
     *   coming. The watcher polls at this moment if it falls before its regular 5 s poll.
     */
    data class Allowed(
        val tightest: Remaining?,
        val nextCheckAt: ZonedDateTime? = null,
    ) : BlockDecision

    /** Blocked by [reason] until [until], the latest end time of all active reasons. */
    data class Blocked(val reason: BlockReason, val until: ZonedDateTime) : BlockDecision
}

/** How much of a limit is left, for the Status screen ("6 min left this hour"). */
sealed interface Remaining {
    data class MinutesThisHour(val minutes: Int) : Remaining
    data class MinutesToday(val minutes: Int) : Remaining
    data class OpensThisHour(val opens: Int) : Remaining
    data class SharedTime(val groupName: String, val minutes: Int, val daily: Boolean) : Remaining
}

sealed interface BlockReason {
    data object HourlyLimit : BlockReason
    data object DailyLimit : BlockReason
    data object OpenLimit : BlockReason
    data class SharedBudget(val groupName: String) : BlockReason
    data class Scheduled(val blockId: String, val name: String) : BlockReason
    data class Manual(val blockId: String) : BlockReason
}
