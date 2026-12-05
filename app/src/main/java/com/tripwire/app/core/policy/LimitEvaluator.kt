package com.tripwire.app.core.policy

import java.time.ZonedDateTime

/** Applies an app's hourly time, daily time and hourly open limits. */
internal object LimitEvaluator {

    private const val MS_PER_MIN = 60_000L

    data class Result(
        /** Limits that are used up, each with when it resets. */
        val reasons: List<ActiveReason>,
        /** Allowance closest to running out, or null if the app has no limits. */
        val tightest: Remaining?,
        /** When a time limit would run out if the app stays in front. */
        val runsOutAt: ZonedDateTime?,
    )

    fun evaluate(
        limits: AppLimits?,
        usage: UsageSnapshot,
        rules: Rules,
        now: ZonedDateTime,
        groupName: String? = null,
    ): Result {
        if (limits == null) return Result(emptyList(), null, null)

        // What is left of each limit; null when that limit isn't set. Zero or less means used up.
        val hourLeftMs = limits.hourlyMin?.let { it * MS_PER_MIN - usage.msThisHour }
        val dayLeftMs = limits.dailyMin?.let { it * MS_PER_MIN - usage.msToday }
        val opensLeft = limits.hourlyOpens?.let { it - usage.opensThisHour }

        val reasons = buildList {
            val shared = groupName?.let { BlockReason.SharedBudget(it) }
            if (hourLeftMs != null && hourLeftMs <= 0) add(ActiveReason(shared ?: BlockReason.HourlyLimit, TimeWindows.nextHour(now)))
            if (dayLeftMs != null && dayLeftMs <= 0) add(ActiveReason(shared ?: BlockReason.DailyLimit, TimeWindows.nextDayStart(now, rules.dayStart)))
            if (opensLeft != null && opensLeft <= 0) add(ActiveReason(BlockReason.OpenLimit, TimeWindows.nextHour(now)))
        }

        // Time allowances are what run out during use, so the smaller one is shown;
        // the open allowance is shown only for apps without a time limit.
        val hour = hourLeftMs?.takeIf { it > 0 }
        val day = dayLeftMs?.takeIf { it > 0 }
        val tightest: Remaining? = when {
            hour != null && (day == null || hour <= day) -> {
                val minutes = ceilMinutes(hour)
                if (groupName == null) Remaining.MinutesThisHour(minutes) else Remaining.SharedTime(groupName, minutes, daily = false)
            }
            day != null -> {
                val minutes = ceilMinutes(day)
                if (groupName == null) Remaining.MinutesToday(minutes) else Remaining.SharedTime(groupName, minutes, daily = true)
            }
            opensLeft != null && opensLeft > 0 -> Remaining.OpensThisHour(opensLeft)
            else -> null
        }

        val runsOutAt = listOfNotNull(hour, day).minOrNull()?.let { now.plusNanos(it * 1_000_000) }

        return Result(reasons, tightest, runsOutAt)
    }

    private fun ceilMinutes(ms: Long): Int = ((ms + MS_PER_MIN - 1) / MS_PER_MIN).toInt()
}

/** One active reason to block, and when it ends. */
internal data class ActiveReason(val reason: BlockReason, val until: ZonedDateTime)
