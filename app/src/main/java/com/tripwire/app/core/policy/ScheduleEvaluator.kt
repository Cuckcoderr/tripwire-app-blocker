package com.tripwire.app.core.policy

import java.time.ZonedDateTime

/** Applies scheduled (weekly) and manual blocks. */
internal object ScheduleEvaluator {

    /** Scheduled and manual blocks covering [pkg] at [now], each with its end time. */
    fun activeBlocks(rules: Rules, pkg: String, now: ZonedDateTime): List<ActiveReason> {
        val scheduled = rules.scheduledBlocks
            .filter { it.enabled && pkg in rules.appsOf(it) }
            .mapNotNull { block -> activeUntil(block, now)?.let { ActiveReason(BlockReason.Scheduled(block.id, block.name), it) } }
        val manual = rules.manualBlocks
            .filter { pkg in it.apps && now.isBefore(it.endsAt) }
            .map { ActiveReason(BlockReason.Manual(it.id), it.endsAt) }
        return scheduled + manual
    }

    /** The next start of any enabled scheduled block covering [pkg], within the next 8 days. */
    fun nextStart(rules: Rules, pkg: String, now: ZonedDateTime): ZonedDateTime? =
        rules.scheduledBlocks
            .filter { it.enabled && it.start != it.end && pkg in rules.appsOf(it) }
            .mapNotNull { nextStart(it, now) }
            .minOrNull()

    /**
     * When [block] ends if it is active at [now], else null.
     *
     * A block runs from start to end on each chosen weekday. If end is not after start it
     * runs past midnight and belongs to the day it starts: Monday 23:00–06:00 covers
     * Monday 23:00 to Tuesday 06:00. Start is inclusive, end exclusive.
     *
     * A block with equal start and end (24 hours) is invalid and never active; the editor
     * rejects it, and this guards against one loaded from an old or edited rules file.
     */
    internal fun activeUntil(block: ScheduledBlock, now: ZonedDateTime): ZonedDateTime? {
        if (block.start == block.end) return null
        val today = now.toLocalDate()
        // A block that started yesterday can still be running (overnight); check it first,
        // then today's occurrence.
        for (startDate in listOf(today.minusDays(1), today)) {
            if (startDate.dayOfWeek !in block.days) continue
            val start = TimeWindows.at(now, startDate, block.start)
            val endDate = if (block.end.isAfter(block.start)) startDate else startDate.plusDays(1)
            val end = TimeWindows.at(now, endDate, block.end)
            if (!now.isBefore(start) && now.isBefore(end)) return end
        }
        return null
    }

    private fun nextStart(block: ScheduledBlock, now: ZonedDateTime): ZonedDateTime? =
        (0L..7L).asSequence()
            .map { now.toLocalDate().plusDays(it) }
            .filter { it.dayOfWeek in block.days }
            .map { TimeWindows.at(now, it, block.start) }
            .firstOrNull { it.isAfter(now) }
}
