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
    /** Allowed. [tightest] is the allowance closest to running out, or null if the app has no limits. */
    data class Allowed(val tightest: Remaining?) : BlockDecision

    /** Blocked by [reason] until [until], the latest end time of all active reasons. */
    data class Blocked(val reason: BlockReason, val until: ZonedDateTime) : BlockDecision
}

/** How much of a limit is left, for the Status screen ("6 min left this hour"). */
sealed interface Remaining {
    data class MinutesThisHour(val minutes: Int) : Remaining
    data class MinutesToday(val minutes: Int) : Remaining
    data class OpensThisHour(val opens: Int) : Remaining
}

sealed interface BlockReason {
    data object HourlyLimit : BlockReason
    data object DailyLimit : BlockReason
    data object OpenLimit : BlockReason
    data class Scheduled(val blockId: String, val name: String) : BlockReason
    data class Manual(val blockId: String) : BlockReason
}
