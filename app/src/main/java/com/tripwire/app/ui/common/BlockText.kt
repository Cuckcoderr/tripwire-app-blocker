package com.tripwire.app.ui.common

import com.tripwire.app.core.policy.BlockReason
import com.tripwire.app.core.policy.Remaining
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

/** Neutral, never-shaming wording for blocks and allowances. */
object BlockText {

    fun headline(reason: BlockReason): String = when (reason) {
        BlockReason.HourlyLimit -> "Hourly limit reached"
        BlockReason.DailyLimit -> "Daily limit reached"
        BlockReason.OpenLimit -> "Open limit reached"
        is BlockReason.SharedBudget -> "${reason.groupName} shared budget reached"
        is BlockReason.Scheduled -> "${reason.name} block"
        is BlockReason.Manual -> "Blocked for now"
    }

    /** [seconds] for the block card, where someone is waiting for the exact moment. */
    fun availableAgain(until: ZonedDateTime, now: ZonedDateTime, seconds: Boolean = false): String =
        "Available again ${relative(until, now, seconds)}"

    fun blockedUntil(until: ZonedDateTime, now: ZonedDateTime): String = "Blocked until ${relative(until, now).removePrefix("at ")}"

    fun apps(count: Int): String = if (count == 1) "1 app" else "$count apps"

    fun remaining(r: Remaining): String = when (r) {
        is Remaining.MinutesThisHour -> "${r.minutes} min left this hour"
        is Remaining.MinutesToday -> "${r.minutes} min left today"
        is Remaining.OpensThisHour -> if (r.opens == 1) "1 open left this hour" else "${r.opens} opens left this hour"
        is Remaining.SharedTime -> "${r.minutes} min left ${if (r.daily) "today" else "this hour"} for ${r.groupName}"
    }

    /** "15:00", or "15:00:30" with [seconds]; follows the phone's 12/24-hour setting via the locale. */
    fun time(t: ZonedDateTime, seconds: Boolean = false): String =
        if (seconds) {
            // Round up, so the shown time is never before the real unlock.
            val shown = if (t.nano == 0) t else t.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1)
            shown.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM))
        } else {
            t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        }

    /** "15:00", "tomorrow at 00:00" or "Mon at 09:00". */
    fun relative(t: ZonedDateTime, now: ZonedDateTime, seconds: Boolean = false): String {
        val days = t.toLocalDate().toEpochDay() - now.toLocalDate().toEpochDay()
        return when {
            days <= 0L -> "at ${time(t, seconds)}"
            days == 1L -> "tomorrow at ${time(t, seconds)}"
            else -> "${t.format(DateTimeFormatter.ofPattern("EEE"))} at ${time(t, seconds)}"
        }
    }
}
