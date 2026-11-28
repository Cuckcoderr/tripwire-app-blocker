package com.tripwire.app.core.rules

import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.ManualBlock
import com.tripwire.app.core.policy.ScheduleEvaluator
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.policy.TimeWindows
import com.tripwire.app.core.settings.WatchSettings
import java.time.LocalTime
import java.time.ZonedDateTime

/** Result of an edit: the new state, and when the edit fully applies (null = immediately). */
data class Edit(val state: TripwireState, val appliesAt: ZonedDateTime?)

/**
 * Applies user edits so that tightening takes effect at once and loosening waits for the
 * affected rule to reset. All functions are pure.
 */
object ChangeGate {

    /** Valid range of each limit. */
    val HOURLY_MIN_RANGE = 1..59
    val DAILY_MIN_RANGE = 1..600
    val HOURLY_OPENS_RANGE = 1..60

    /**
     * Sets an app's limits. While the app is blocked ([appBlocked]), raising or removing a limit
     * waits until that limit resets (next hour, or next day start for the daily limit).
     */
    fun setAppLimits(state: TripwireState, pkg: String, new: AppLimits, now: ZonedDateTime, appBlocked: Boolean): Edit {
        val old = state.rules.apps[pkg] ?: AppLimits()
        var effective = old
        var latest: ZonedDateTime? = null
        val pending = state.pending.filterNot { it is PendingChange.Limit && it.pkg == pkg }.toMutableList()

        for (field in LimitField.entries) {
            val o = old.get(field)
            val n = new.get(field)?.coerceIn(rangeOf(field))
            if (appBlocked && loosens(o, n)) {
                val at = when (field) {
                    LimitField.DAILY_MIN -> TimeWindows.nextDayStart(now, state.rules.dayStart)
                    else -> TimeWindows.nextHour(now)
                }
                pending += PendingChange.Limit(pkg, field, n, at)
                latest = later(latest, at)
            } else {
                effective = effective.with(field, n)
            }
        }
        val apps = state.rules.apps.toMutableMap().apply { if (effective.isEmpty) remove(pkg) else put(pkg, effective) }
        return Edit(state.copy(rules = state.rules.copy(apps = apps), pending = pending), latest)
    }

    /**
     * Adds or updates a scheduled block. Editing a block that is running right now applies
     * immediately only if it still covers at least the same apps until at least the same time;
     * otherwise added apps apply now and the rest waits until the current run ends.
     */
    fun saveBlock(state: TripwireState, block: ScheduledBlock, now: ZonedDateTime): Edit {
        val old = state.rules.scheduledBlocks.firstOrNull { it.id == block.id }
        val pending = state.pending.filterNot { it is PendingChange.Block && it.blockId == block.id }
        val oldEnd = old?.takeIf { it.enabled }?.let { ScheduleEvaluator.activeUntil(it, now) }
        if (old == null || oldEnd == null) {
            return Edit(state.copy(rules = state.rules.copy(scheduledBlocks = replaceBlock(state, block)), pending = pending), null)
        }
        val newEnd = block.takeIf { it.enabled }?.let { ScheduleEvaluator.activeUntil(it, now) }
        val tightening = newEnd != null && !newEnd.isBefore(oldEnd) && block.apps.containsAll(old.apps)
        if (tightening) {
            return Edit(state.copy(rules = state.rules.copy(scheduledBlocks = replaceBlock(state, block)), pending = pending), null)
        }
        val holding = old.copy(apps = old.apps + block.apps)
        return Edit(
            state.copy(
                rules = state.rules.copy(scheduledBlocks = replaceBlock(state, holding)),
                pending = pending + PendingChange.Block(block.id, block, oldEnd),
            ),
            oldEnd,
        )
    }

    /** Deletes a scheduled block; a block running right now is deleted when its current run ends. */
    fun deleteBlock(state: TripwireState, blockId: String, now: ZonedDateTime): Edit {
        val old = state.rules.scheduledBlocks.firstOrNull { it.id == blockId } ?: return Edit(state, null)
        val pending = state.pending.filterNot { it is PendingChange.Block && it.blockId == blockId }
        val oldEnd = old.takeIf { it.enabled }?.let { ScheduleEvaluator.activeUntil(it, now) }
        return if (oldEnd == null) {
            Edit(state.copy(rules = state.rules.copy(scheduledBlocks = state.rules.scheduledBlocks - old), pending = pending), null)
        } else {
            Edit(state.copy(pending = pending + PendingChange.Block(blockId, null, oldEnd)), oldEnd)
        }
    }

    fun setBlockEnabled(state: TripwireState, blockId: String, enabled: Boolean, now: ZonedDateTime): Edit {
        val old = state.rules.scheduledBlocks.firstOrNull { it.id == blockId } ?: return Edit(state, null)
        return saveBlock(state, old.copy(enabled = enabled), now)
    }

    /** Manual blocks only ever tighten, so they start immediately. */
    fun addManualBlock(state: TripwireState, block: ManualBlock): Edit =
        Edit(state.copy(rules = state.rules.copy(manualBlocks = state.rules.manualBlocks + block)), null)

    /** Longer check interval or blur-in waits until the next day start; shorter applies at once. */
    fun setWatch(state: TripwireState, new: WatchSettings, now: ZonedDateTime): Edit {
        val target = new.coerced()
        var effective = state.watch
        val at = TimeWindows.nextDayStart(now, state.rules.dayStart)
        var latest: ZonedDateTime? = null
        val pending = state.pending.filterNot { it is PendingChange.Watch }.toMutableList()

        fun handle(field: WatchField, old: Int, n: Int) {
            if (n > old) {
                pending += PendingChange.Watch(field, n, at)
                latest = at
            } else {
                effective = effective.with(field, n)
            }
        }
        handle(WatchField.POLL_INTERVAL, state.watch.pollIntervalSec, target.pollIntervalSec)
        handle(WatchField.BLUR_IN, state.watch.blurInSec, target.blurInSec)
        return Edit(state.copy(watch = effective, pending = pending), latest)
    }

    /** Changing the day start can lengthen today's daily allowance, so it applies at the next day start. */
    fun setDayStart(state: TripwireState, value: LocalTime, now: ZonedDateTime): Edit {
        val pending = state.pending.filterNot { it is PendingChange.DayStart }
        if (value == state.rules.dayStart) return Edit(state.copy(pending = pending), null)
        val at = TimeWindows.nextDayStart(now, state.rules.dayStart)
        return Edit(state.copy(pending = pending + PendingChange.DayStart(value, at)), at)
    }

    fun setTheme(state: TripwireState, theme: ThemeMode): Edit = Edit(state.copy(theme = theme), null)

    /** Applies pending changes that are due and drops finished manual blocks. Returns [state] itself if nothing changed. */
    fun applyDue(state: TripwireState, now: ZonedDateTime): TripwireState {
        val (due, waiting) = state.pending.partition { !it.appliesAt.isAfter(now) }
        val expired = state.rules.manualBlocks.filter { !now.isBefore(it.endsAt) }
        if (due.isEmpty() && expired.isEmpty()) return state

        var s = state.copy(pending = waiting, rules = state.rules.copy(manualBlocks = state.rules.manualBlocks - expired.toSet()))
        for (change in due.sortedBy { it.appliesAt.toInstant() }) {
            s = when (change) {
                is PendingChange.Limit -> {
                    val limits = (s.rules.apps[change.pkg] ?: AppLimits()).with(change.field, change.value)
                    val apps = s.rules.apps.toMutableMap().apply { if (limits.isEmpty) remove(change.pkg) else put(change.pkg, limits) }
                    s.copy(rules = s.rules.copy(apps = apps))
                }
                is PendingChange.Block -> {
                    val blocks = change.block?.let { replaceBlock(s, it) }
                        ?: s.rules.scheduledBlocks.filterNot { it.id == change.blockId }
                    s.copy(rules = s.rules.copy(scheduledBlocks = blocks))
                }
                is PendingChange.Watch -> s.copy(watch = s.watch.with(change.field, change.value))
                is PendingChange.DayStart -> s.copy(rules = s.rules.copy(dayStart = change.value))
            }
        }
        return s
    }

    fun rangeOf(field: LimitField): IntRange = when (field) {
        LimitField.HOURLY_MIN -> HOURLY_MIN_RANGE
        LimitField.DAILY_MIN -> DAILY_MIN_RANGE
        LimitField.HOURLY_OPENS -> HOURLY_OPENS_RANGE
    }

    private fun loosens(old: Int?, new: Int?): Boolean = old != null && (new == null || new > old)

    private fun later(a: ZonedDateTime?, b: ZonedDateTime): ZonedDateTime = if (a == null || b.isAfter(a)) b else a

    private fun replaceBlock(state: TripwireState, block: ScheduledBlock): List<ScheduledBlock> {
        val blocks = state.rules.scheduledBlocks
        val i = blocks.indexOfFirst { it.id == block.id }
        return if (i < 0) blocks + block else blocks.toMutableList().apply { set(i, block) }
    }

    private fun WatchSettings.with(field: WatchField, value: Int): WatchSettings = when (field) {
        WatchField.POLL_INTERVAL -> copy(pollIntervalSec = value)
        WatchField.BLUR_IN -> copy(blurInSec = value)
    }.coerced()
}
