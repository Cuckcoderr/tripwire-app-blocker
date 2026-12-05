package com.tripwire.app.core.policy

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

/** Per-app limits. A null value means no limit of that kind. */
data class AppLimits(
    /** Max minutes in each clock hour (1–59). */
    val hourlyMin: Int? = null,
    /** Max minutes per day (1–600). */
    val dailyMin: Int? = null,
    /** Max opens in each clock hour (1–60). */
    val hourlyOpens: Int? = null,
) {
    val isEmpty: Boolean get() = hourlyMin == null && dailyMin == null && hourlyOpens == null
}

/**
 * A named set of apps used in limits and blocks. It can set an individual allowance for
 * each member and a shared time budget across all its members. An app can be in several groups.
 */
data class AppGroup(
    val id: String,
    val name: String,
    val apps: Set<String>,
    val limits: AppLimits = AppLimits(),
    val sharedBudget: SharedBudget = SharedBudget(),
)

/** One allowance for the combined time in a group's apps. */
data class SharedBudget(val hourlyMin: Int? = null, val dailyMin: Int? = null) {
    val isEmpty: Boolean get() = hourlyMin == null && dailyMin == null
}

/** A repeating block between two times on chosen weekdays. End before start runs past midnight. */
data class ScheduledBlock(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val apps: Set<String>,
    val start: LocalTime,
    val end: LocalTime,
    val days: Set<DayOfWeek>,
    /** Groups whose apps are blocked too; follows later changes to those groups. */
    val groups: Set<String> = emptySet(),
)

/** A one-off block started by the user that ends at a fixed instant. */
data class ManualBlock(
    val id: String,
    val apps: Set<String>,
    val endsAt: ZonedDateTime,
    val label: String? = null,
)

/** Everything the policy engine needs to know about the user's rules. */
data class Rules(
    /** When the "day" starts for daily limits (00:00–06:00). */
    val dayStart: LocalTime = LocalTime.MIDNIGHT,
    val apps: Map<String, AppLimits> = emptyMap(),
    val scheduledBlocks: List<ScheduledBlock> = emptyList(),
    val manualBlocks: List<ManualBlock> = emptyList(),
    val groups: List<AppGroup> = emptyList(),
    /** The last reset when a pending day-start change took effect. */
    val dayStartChangedAt: Instant? = null,
) {
    /**
     * The limits that apply to [pkg]. The app's own limits win if it has any. Otherwise each
     * limit is the most generous one among the app's groups that set it.
     */
    fun limitsFor(pkg: String): AppLimits? {
        apps[pkg]?.takeUnless { it.isEmpty }?.let { return it }
        return groupLimitsFor(pkg)
    }

    /** What [pkg]'s groups alone would allow (ignoring its own limits), or null if none set limits. */
    fun groupLimitsFor(pkg: String): AppLimits? {
        val all = groups.filter { pkg in it.apps }.map { it.limits }
        fun most(of: (AppLimits) -> Int?) = all.mapNotNull(of).maxOrNull()
        return AppLimits(most { it.hourlyMin }, most { it.dailyMin }, most { it.hourlyOpens }).takeUnless { it.isEmpty }
    }

    /** Each applicable shared budget must have time left, including when [pkg] has own limits. */
    fun sharedGroupsFor(pkg: String): List<AppGroup> =
        groups.filter { pkg in it.apps && !it.sharedBudget.isEmpty }

    /** Every app [block] covers: its own apps plus the current apps of its groups. */
    fun appsOf(block: ScheduledBlock): Set<String> =
        block.apps + groups.filter { it.id in block.groups }.flatMap { it.apps }
}

/** Usage of one app, as measured from Android usage events. */
data class UsageSnapshot(
    val pkg: String,
    /** Foreground time in the current clock hour, including the current session. */
    val msThisHour: Long,
    /** Foreground time since the current day start, including the current session. */
    val msToday: Long,
    /**
     * Counted opens in the current clock hour, NOT including the session being decided.
     * So with a limit of 4, the 4th open is allowed (3 prior opens) and the 5th is blocked.
     * Attempted opens while blocked are never counted.
     */
    val opensThisHour: Int,
    val sharedUsage: Map<String, GroupUsage> = emptyMap(),
)

data class GroupUsage(val msThisHour: Long, val msToday: Long)
