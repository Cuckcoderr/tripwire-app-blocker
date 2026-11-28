package com.tripwire.app.core.policy

import java.time.DayOfWeek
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
)

/** A repeating block between two times on chosen weekdays. End before start runs past midnight. */
data class ScheduledBlock(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val apps: Set<String>,
    val start: LocalTime,
    val end: LocalTime,
    val days: Set<DayOfWeek>,
)

/** A one-off block started by the user that ends at a fixed instant. */
data class ManualBlock(
    val id: String,
    val apps: Set<String>,
    val endsAt: ZonedDateTime,
)

/** Everything the policy engine needs to know about the user's rules. */
data class Rules(
    /** When the "day" starts for daily limits (00:00–06:00). */
    val dayStart: LocalTime = LocalTime.MIDNIGHT,
    val apps: Map<String, AppLimits> = emptyMap(),
    val scheduledBlocks: List<ScheduledBlock> = emptyList(),
    val manualBlocks: List<ManualBlock> = emptyList(),
)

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
)
