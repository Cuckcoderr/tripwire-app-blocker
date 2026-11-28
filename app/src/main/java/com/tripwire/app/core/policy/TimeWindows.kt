package com.tripwire.app.core.policy

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Clock-hour and day boundaries, in the zone of the given time. DST gaps resolve forward. */
internal object TimeWindows {

    /** The next :00 after [now]. */
    fun nextHour(now: ZonedDateTime): ZonedDateTime =
        now.truncatedTo(ChronoUnit.HOURS).plusHours(1)

    /** The next day start after [now]. With a 03:00 day start, 01:00 is still "yesterday". */
    fun nextDayStart(now: ZonedDateTime, dayStart: LocalTime): ZonedDateTime {
        val today = at(now, now.toLocalDate(), dayStart)
        return if (now.isBefore(today)) today else at(now, now.toLocalDate().plusDays(1), dayStart)
    }

    /** [date] at [time] in the zone of [reference]. */
    fun at(reference: ZonedDateTime, date: LocalDate, time: LocalTime): ZonedDateTime =
        ZonedDateTime.of(date, time, reference.zone)
}
