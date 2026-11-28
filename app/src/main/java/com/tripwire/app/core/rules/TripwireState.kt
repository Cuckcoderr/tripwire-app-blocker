package com.tripwire.app.core.rules

import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.Rules
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.settings.WatchSettings
import java.time.LocalTime
import java.time.ZonedDateTime

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class LimitField { HOURLY_MIN, DAILY_MIN, HOURLY_OPENS }

enum class WatchField { POLL_INTERVAL, BLUR_IN }

/** A loosening edit held back until the rule it affects resets. */
sealed interface PendingChange {
    val appliesAt: ZonedDateTime

    /** Set one limit of one app ([value] null removes it). */
    data class Limit(val pkg: String, val field: LimitField, val value: Int?, override val appliesAt: ZonedDateTime) : PendingChange

    /** Replace a scheduled block ([block] null deletes it). */
    data class Block(val blockId: String, val block: ScheduledBlock?, override val appliesAt: ZonedDateTime) : PendingChange

    /** Set one timing setting. */
    data class Watch(val field: WatchField, val value: Int, override val appliesAt: ZonedDateTime) : PendingChange

    /** Change the day-start time. */
    data class DayStart(val value: LocalTime, override val appliesAt: ZonedDateTime) : PendingChange
}

/** Everything the user has configured, plus edits waiting to apply. */
data class TripwireState(
    val rules: Rules = Rules(),
    val watch: WatchSettings = WatchSettings(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val pending: List<PendingChange> = emptyList(),
) {
    /** Apps with at least one limit or included in at least one enabled or manual block. */
    val guardedApps: Set<String>
        get() = buildSet {
            addAll(rules.apps.keys)
            rules.scheduledBlocks.filter { it.enabled }.forEach { addAll(it.apps) }
            rules.manualBlocks.forEach { addAll(it.apps) }
        }

    /** True when there is nothing to enforce, so the watcher can stay idle. */
    val hasNothingToGuard: Boolean get() = guardedApps.isEmpty()
}

internal fun AppLimits.get(field: LimitField): Int? = when (field) {
    LimitField.HOURLY_MIN -> hourlyMin
    LimitField.DAILY_MIN -> dailyMin
    LimitField.HOURLY_OPENS -> hourlyOpens
}

internal fun AppLimits.with(field: LimitField, value: Int?): AppLimits = when (field) {
    LimitField.HOURLY_MIN -> copy(hourlyMin = value)
    LimitField.DAILY_MIN -> copy(dailyMin = value)
    LimitField.HOURLY_OPENS -> copy(hourlyOpens = value)
}

internal val AppLimits.isEmpty: Boolean get() = hourlyMin == null && dailyMin == null && hourlyOpens == null
