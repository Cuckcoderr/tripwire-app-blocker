package com.tripwire.app.core.policy

import java.time.Duration
import java.time.LocalTime

/**
 * Checks a scheduled block before it is saved.
 *
 * - Same start and end time (a 24-hour block) is rejected: it would block the apps all day,
 *   every chosen day, with no way out.
 * - Blocks longer than 16 hours are allowed but need a second confirmation from the user.
 */
object ScheduledBlockValidator {

    /** Blocks longer than this need a second confirmation. */
    val CONFIRM_ABOVE: Duration = Duration.ofHours(16)

    sealed interface Error {
        /** Start equals end, which would mean a 24-hour block. */
        data object TwentyFourHours : Error
        data object NoDays : Error
        data object NoApps : Error
    }

    data class Result(
        val errors: List<Error>,
        /** Length of the block (end before start runs past midnight), or null if start equals end. */
        val duration: Duration?,
    ) {
        val isValid: Boolean get() = errors.isEmpty()

        /** True when the block is valid but longer than 16 hours, so the user must confirm twice. */
        val needsSecondConfirmation: Boolean get() = isValid && duration != null && duration > CONFIRM_ABOVE
    }

    fun validate(block: ScheduledBlock): Result {
        val duration = duration(block.start, block.end)
        val errors = buildList {
            if (duration == null) add(Error.TwentyFourHours)
            if (block.days.isEmpty()) add(Error.NoDays)
            if (block.apps.isEmpty() && block.groups.isEmpty()) add(Error.NoApps)
        }
        return Result(errors, duration)
    }

    /** Length from [start] to [end], wrapping past midnight; null if they are equal. */
    fun duration(start: LocalTime, end: LocalTime): Duration? {
        if (start == end) return null
        val d = Duration.between(start, end)
        return if (d.isNegative) d.plusDays(1) else d
    }
}
