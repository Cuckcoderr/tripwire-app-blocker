package com.tripwire.app.core.rules

import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.ManualBlock
import com.tripwire.app.core.policy.Rules
import com.tripwire.app.core.policy.ScheduleEvaluator
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.policy.SharedBudget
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

    /** Most groups a user can create. */
    const val MAX_GROUPS = 20
    const val MAX_MANUAL_MINUTES = 12 * 60

    /**
     * Sets an app's own limits ([new] empty removes them, so its groups' limits apply again).
     * While the app is blocked ([appBlocked]), any limit that ends up looser waits until the next
     * day start; tighter ones apply at once.
     */
    fun setAppLimits(state: TripwireState, pkg: String, new: AppLimits, now: ZonedDateTime, appBlocked: Boolean): Edit {
        val target = new.clamped()
        val pending = state.pending.filterNot { it is PendingChange.Limits && it.pkg == pkg }
        val withTarget = state.rules.withAppLimits(pkg, target)
        val oldEffective = state.rules.limitsFor(pkg) ?: AppLimits()
        val newEffective = withTarget.limitsFor(pkg) ?: AppLimits()
        val loosened = LimitField.entries.filter { loosens(oldEffective.get(it), newEffective.get(it)) }
        if (!appBlocked || loosened.isEmpty()) return Edit(state.copy(rules = withTarget, pending = pending), null)

        // Keep the loosened limits at their current values until the day starts again.
        val holding = loosened.fold(newEffective) { l, f -> l.with(f, oldEffective.get(f)) }
        val at = TimeWindows.nextDayStart(now, state.rules.dayStart)
        return Edit(
            state.copy(rules = state.rules.withAppLimits(pkg, holding), pending = pending + PendingChange.Limits(pkg, target, at)),
            at,
        )
    }

    /**
     * Adds or updates a group. A change that could give more time in an app (removing apps,
     * raising or removing a limit) waits until the next day start if the group is in force and
     * any of its apps is blocked right now ([blockedApps]); added apps and tighter limits apply now.
     */
    fun saveGroup(state: TripwireState, group: AppGroup, now: ZonedDateTime, blockedApps: Set<String>): Edit {
        val g = group.copy(
            limits = group.limits.clamped(),
            sharedBudget = SharedBudget(
                group.sharedBudget.hourlyMin?.coerceIn(HOURLY_MIN_RANGE),
                group.sharedBudget.dailyMin?.coerceIn(DAILY_MIN_RANGE),
            ),
        )
        val old = state.rules.groups.firstOrNull { it.id == g.id }
        val pending = state.pending.filterNot { it is PendingChange.Group && it.groupId == g.id }
        val looser = old != null && (
            !g.apps.containsAll(old.apps) ||
                LimitField.entries.any { loosens(old.limits.get(it), g.limits.get(it)) } ||
                loosens(old.sharedBudget.hourlyMin, g.sharedBudget.hourlyMin) ||
                loosens(old.sharedBudget.dailyMin, g.sharedBudget.dailyMin)
            )
        if (old == null || !looser || !mustWait(state, old, blockedApps)) {
            return Edit(state.copy(rules = state.rules.withGroup(g), pending = pending), null)
        }
        val holding = old.copy(
            name = g.name,
            apps = old.apps + g.apps,
            limits = LimitField.entries.fold(g.limits) { l, f -> if (loosens(old.limits.get(f), g.limits.get(f))) l.with(f, old.limits.get(f)) else l },
            sharedBudget = SharedBudget(
                hourlyMin = stricter(old.sharedBudget.hourlyMin, g.sharedBudget.hourlyMin),
                dailyMin = stricter(old.sharedBudget.dailyMin, g.sharedBudget.dailyMin),
            ),
        )
        val at = TimeWindows.nextDayStart(now, state.rules.dayStart)
        return Edit(state.copy(rules = state.rules.withGroup(holding), pending = pending + PendingChange.Group(g.id, g, at)), at)
    }

    /** Deletes a group, waiting until the next day start under the same rule as [saveGroup]. */
    fun deleteGroup(state: TripwireState, groupId: String, now: ZonedDateTime, blockedApps: Set<String>): Edit {
        val old = state.rules.groups.firstOrNull { it.id == groupId } ?: return Edit(state, null)
        val pending = state.pending.filterNot { it is PendingChange.Group && it.groupId == groupId }
        if (!mustWait(state, old, blockedApps)) return Edit(state.copy(rules = state.rules.withoutGroup(groupId), pending = pending), null)
        val at = TimeWindows.nextDayStart(now, state.rules.dayStart)
        return Edit(state.copy(pending = pending + PendingChange.Group(groupId, null, at)), at)
    }

    /** A group is in force if it has limits or is used by an enabled scheduled block. */
    private fun mustWait(state: TripwireState, group: AppGroup, blockedApps: Set<String>): Boolean {
        val inForce = !group.limits.isEmpty || !group.sharedBudget.isEmpty ||
            state.rules.scheduledBlocks.any { it.enabled && group.id in it.groups }
        return inForce && group.apps.any { it in blockedApps }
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
        val tightening = newEnd != null && !newEnd.isBefore(oldEnd) && state.rules.appsOf(block).containsAll(state.rules.appsOf(old))
        if (tightening) {
            return Edit(state.copy(rules = state.rules.copy(scheduledBlocks = replaceBlock(state, block)), pending = pending), null)
        }
        val holding = old.copy(apps = old.apps + block.apps, groups = old.groups + block.groups)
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

    fun startManualBlock(
        state: TripwireState,
        id: String,
        apps: Set<String>,
        minutes: Int,
        now: ZonedDateTime,
        label: String? = null,
    ): Edit {
        if (apps.isEmpty() || minutes !in 1..MAX_MANUAL_MINUTES) return Edit(state, null)
        return addManualBlock(state, ManualBlock(id, apps, now.plusMinutes(minutes.toLong()), label))
    }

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

    /** The blur blocks the app either way, so this applies at once. */
    fun setPauseAudio(state: TripwireState, on: Boolean): Edit = Edit(state.copy(pauseAudio = on), null)

    /** Applies pending changes that are due and drops finished manual blocks. Returns [state] itself if nothing changed. */
    fun applyDue(state: TripwireState, now: ZonedDateTime): TripwireState {
        val (due, waiting) = state.pending.partition { !it.appliesAt.isAfter(now) }
        val expired = state.rules.manualBlocks.filter { !now.isBefore(it.endsAt) }
        if (due.isEmpty() && expired.isEmpty()) return state

        var s = state.copy(pending = waiting, rules = state.rules.copy(manualBlocks = state.rules.manualBlocks - expired.toSet()))
        for (change in due.sortedBy { it.appliesAt.toInstant() }) {
            s = when (change) {
                is PendingChange.Limits -> s.copy(rules = s.rules.withAppLimits(change.pkg, change.limits))
                is PendingChange.Group -> s.copy(rules = change.group?.let { s.rules.withGroup(it) } ?: s.rules.withoutGroup(change.groupId))
                is PendingChange.Block -> {
                    val blocks = change.block?.let { replaceBlock(s, it) }
                        ?: s.rules.scheduledBlocks.filterNot { it.id == change.blockId }
                    s.copy(rules = s.rules.copy(scheduledBlocks = blocks))
                }
                is PendingChange.Watch -> s.copy(watch = s.watch.with(change.field, change.value))
                is PendingChange.DayStart -> s.copy(
                    rules = s.rules.copy(dayStart = change.value, dayStartChangedAt = change.appliesAt.toInstant()),
                )
            }
        }
        return trackLimitStarts(state, s, now)
    }

    /**
     * Notes in [after] when each limit started, compared with [before]. A limit that is newly
     * set (none of that kind applied to the app before, even if one was removed earlier) starts
     * counting at [now], so usage before it doesn't count. Changing an existing limit, tighter
     * or looser, keeps counting the whole hour or day. A removed limit forgets its start.
     * Returns [after] itself if nothing changed.
     */
    fun trackLimitStarts(before: TripwireState, after: TripwireState, now: ZonedDateTime): TripwireState {
        if (before.rules.apps == after.rules.apps && before.rules.groups == after.rules.groups &&
            before.limitStarts == after.limitStarts && before.sharedLimitStarts == after.sharedLimitStarts
        ) return after
        val nowMs = now.toInstant().toEpochMilli()
        val starts = after.limitStarts.toMutableMap()
        for (pkg in before.rules.limitedApps() + after.rules.limitedApps() + after.limitStarts.keys) {
            val old = before.rules.limitsFor(pkg)
            val new = after.rules.limitsFor(pkg)
            val app = starts[pkg].orEmpty().toMutableMap()
            for (f in LimitField.entries) {
                when {
                    new?.get(f) == null -> app.remove(f)
                    old?.get(f) == null -> app[f] = nowMs
                }
            }
            if (app.isEmpty()) starts.remove(pkg) else starts[pkg] = app
        }
        val oldGroups = before.rules.groups.associateBy { it.id }
        val sharedStarts = buildMap {
            for (group in after.rules.groups) {
                val fields = buildMap {
                    for (field in listOf(LimitField.HOURLY_MIN, LimitField.DAILY_MIN)) {
                        if (group.sharedBudget.get(field) == null) continue
                        if (oldGroups[group.id]?.sharedBudget?.get(field) == null) {
                            put(field, nowMs)
                        } else {
                            after.sharedLimitStarts[group.id]?.get(field)?.let { put(field, it) }
                        }
                    }
                }
                if (fields.isNotEmpty()) put(group.id, fields)
            }
        }
        return if (starts == after.limitStarts && sharedStarts == after.sharedLimitStarts) after
        else after.copy(limitStarts = starts, sharedLimitStarts = sharedStarts)
    }

    /** Apps with a limit of their own or from a group. */
    private fun Rules.limitedApps(): Set<String> =
        apps.keys + groups.filterNot { it.limits.isEmpty }.flatMap { it.apps }

    fun rangeOf(field: LimitField): IntRange = when (field) {
        LimitField.HOURLY_MIN -> HOURLY_MIN_RANGE
        LimitField.DAILY_MIN -> DAILY_MIN_RANGE
        LimitField.HOURLY_OPENS -> HOURLY_OPENS_RANGE
    }

    private fun loosens(old: Int?, new: Int?): Boolean = old != null && (new == null || new > old)

    private fun stricter(old: Int?, new: Int?): Int? = if (loosens(old, new)) old else new

    private fun AppLimits.clamped() = AppLimits(
        hourlyMin = hourlyMin?.coerceIn(HOURLY_MIN_RANGE),
        dailyMin = dailyMin?.coerceIn(DAILY_MIN_RANGE),
        hourlyOpens = hourlyOpens?.coerceIn(HOURLY_OPENS_RANGE),
    )

    private fun Rules.withAppLimits(pkg: String, limits: AppLimits): Rules =
        copy(apps = apps.toMutableMap().apply { if (limits.isEmpty) remove(pkg) else put(pkg, limits) })

    private fun Rules.withGroup(group: AppGroup): Rules {
        val i = groups.indexOfFirst { it.id == group.id }
        return copy(groups = if (i < 0) groups + group else groups.toMutableList().apply { set(i, group) })
    }

    /** Removes the group, and its id from blocks that used it. */
    private fun Rules.withoutGroup(groupId: String): Rules = copy(
        groups = groups.filterNot { it.id == groupId },
        scheduledBlocks = scheduledBlocks.map { if (groupId in it.groups) it.copy(groups = it.groups - groupId) else it },
    )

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
