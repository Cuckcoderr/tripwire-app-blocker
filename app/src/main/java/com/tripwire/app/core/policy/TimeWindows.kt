package com.tripwire.app.core.policy

import java.time.LocalDate
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Clock-hour and day boundaries, in the zone of the given time. DST gaps resolve forward. */
object TimeWindows {

    /** The start of the clock hour containing [now]. */
    fun hourStart(now: ZonedDateTime): ZonedDateTime = now.truncatedTo(ChronoUnit.HOURS)

    /** The next :00 after [now]. */
    fun nextHour(now: ZonedDateTime): ZonedDateTime = hourStart(now).plusHours(1)

    /** The start of the "day" containing [now]. With a 03:00 day start, 01:00 belongs to yesterday. */
    fun dayStart(now: ZonedDateTime, dayStart: LocalTime, changedAt: Instant? = null): ZonedDateTime {
        val today = at(now, now.toLocalDate(), dayStart)
        val start = if (now.isBefore(today)) at(now, now.toLocalDate().minusDays(1), dayStart) else today
        val transition = changedAt?.atZone(now.zone)
        return if (transition != null && transition.isAfter(start) && !transition.isAfter(now)) transition else start
    }

    /** The next day start after [now]. */
    fun nextDayStart(now: ZonedDateTime, dayStart: LocalTime): ZonedDateTime {
        val today = at(now, now.toLocalDate(), dayStart)
        return if (now.isBefore(today)) today else at(now, now.toLocalDate().plusDays(1), dayStart)
    }

    /** [date] at [time] in the zone of [reference]. */
    fun at(reference: ZonedDateTime, date: LocalDate, time: LocalTime): ZonedDateTime =
        ZonedDateTime.of(date, time, reference.zone)
}
