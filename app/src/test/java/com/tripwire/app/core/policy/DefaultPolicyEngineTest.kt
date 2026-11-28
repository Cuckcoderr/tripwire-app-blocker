package com.tripwire.app.core.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class DefaultPolicyEngineTest {

    private val engine = DefaultPolicyEngine()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val app = "com.example.social"
    private val other = "com.example.maps"
    private val weekdays = setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY)

    // 2026-11-23 is a Monday.
    private fun at(day: Int, hour: Int, minute: Int = 0, zoneId: ZoneId = zone, month: Int = 11) =
        ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, zoneId)

    private fun usage(minThisHour: Long = 0, minToday: Long = 0, opens: Int = 0) =
        UsageSnapshot(app, minThisHour * 60_000, minToday * 60_000, opens)

    private fun decide(rules: Rules, now: ZonedDateTime, usage: UsageSnapshot = usage(), pkg: String = app) =
        engine.decide(rules, usage, pkg, now)

    private fun limits(hourly: Int? = null, daily: Int? = null, opens: Int? = null, dayStart: LocalTime = LocalTime.MIDNIGHT) =
        Rules(dayStart = dayStart, apps = mapOf(app to AppLimits(hourly, daily, opens)))

    private fun block(start: String, end: String, days: Set<java.time.DayOfWeek> = weekdays, enabled: Boolean = true) =
        ScheduledBlock("b1", "Study", enabled, setOf(app), LocalTime.parse(start), LocalTime.parse(end), days)

    private fun assertBlocked(decision: BlockDecision, reason: BlockReason, until: ZonedDateTime) {
        assertTrue("expected Blocked but was $decision", decision is BlockDecision.Blocked)
        decision as BlockDecision.Blocked
        assertEquals(reason, decision.reason)
        assertEquals(until.toInstant(), decision.until.toInstant())
    }

    private fun assertAllowed(decision: BlockDecision): BlockDecision.Allowed {
        assertTrue("expected Allowed but was $decision", decision is BlockDecision.Allowed)
        return decision as BlockDecision.Allowed
    }

    // --- No rules -------------------------------------------------------------------------

    @Test fun `app without rules is allowed with nothing to show`() {
        val d = assertAllowed(decide(Rules(), at(23, 14)))
        assertNull(d.tightest)
        assertNull(d.nextCheckAt)
    }

    // --- Hourly time limit (F1) -----------------------------------------------------------

    @Test fun `hourly limit reached blocks until next hour`() {
        assertBlocked(decide(limits(hourly = 15), at(23, 14, 20), usage(minThisHour = 15)), BlockReason.HourlyLimit, at(23, 15))
    }

    @Test fun `hourly limit not reached shows minutes left rounded up`() {
        val u = UsageSnapshot(app, msThisHour = 9 * 60_000 + 30_000, msToday = 0, opensThisHour = 0) // 9.5 min used
        val d = assertAllowed(decide(limits(hourly = 15), at(23, 14, 20), u))
        assertEquals(Remaining.MinutesThisHour(6), d.tightest)
    }

    // --- Daily time limit (F2) ------------------------------------------------------------

    @Test fun `daily limit reached blocks until midnight by default`() {
        assertBlocked(decide(limits(daily = 60), at(23, 20), usage(minToday = 60)), BlockReason.DailyLimit, at(24, 0))
    }

    @Test fun `daily limit uses configured day start - before it, day ends today`() {
        val rules = limits(daily = 60, dayStart = LocalTime.of(3, 0))
        assertBlocked(decide(rules, at(24, 1), usage(minToday = 60)), BlockReason.DailyLimit, at(24, 3))
    }

    @Test fun `daily limit uses configured day start - after it, day ends tomorrow`() {
        val rules = limits(daily = 60, dayStart = LocalTime.of(3, 0))
        assertBlocked(decide(rules, at(23, 22), usage(minToday = 60)), BlockReason.DailyLimit, at(24, 3))
    }

    @Test fun `hourly larger than daily - daily wins`() {
        assertBlocked(decide(limits(hourly = 50, daily = 30), at(23, 10, 40), usage(minThisHour = 30, minToday = 30)), BlockReason.DailyLimit, at(24, 0))
    }

    // --- Hourly open limit (F3) -----------------------------------------------------------

    @Test fun `the open that reaches the limit is allowed`() {
        val d = assertAllowed(decide(limits(opens = 4), at(23, 15, 10), usage(opens = 3)))
        assertEquals(Remaining.OpensThisHour(1), d.tightest)
    }

    @Test fun `the open after the limit is blocked until next hour`() {
        assertBlocked(decide(limits(opens = 4), at(23, 15, 10), usage(opens = 4)), BlockReason.OpenLimit, at(23, 16))
    }

    // --- Tightest allowance and next check ------------------------------------------------

    @Test fun `tightest is the smaller time allowance`() {
        val d = assertAllowed(decide(limits(hourly = 15, daily = 60), at(23, 14), usage(minThisHour = 2, minToday = 50)))
        assertEquals(Remaining.MinutesToday(10), d.tightest)
    }

    @Test fun `time allowance is shown over opens`() {
        val d = assertAllowed(decide(limits(hourly = 15, opens = 4), at(23, 14), usage(minThisHour = 5, opens = 3)))
        assertEquals(Remaining.MinutesThisHour(10), d.tightest)
    }

    @Test fun `next check is when the time limit runs out`() {
        val d = assertAllowed(decide(limits(hourly = 15), at(23, 14, 0), usage(minThisHour = 12)))
        assertEquals(at(23, 14, 3).toInstant(), d.nextCheckAt?.toInstant())
    }

    @Test fun `next check is when a scheduled block starts, if sooner`() {
        val rules = limits(daily = 600).copy(scheduledBlocks = listOf(block("17:00", "21:00")))
        val d = assertAllowed(decide(rules, at(23, 16, 58)))
        assertEquals(at(23, 17).toInstant(), d.nextCheckAt?.toInstant())
    }

    // --- Scheduled blocks (F4, F5) --------------------------------------------------------

    @Test fun `scheduled block is active between start and end`() {
        val rules = Rules(scheduledBlocks = listOf(block("17:00", "21:00")))
        assertBlocked(decide(rules, at(23, 18)), BlockReason.Scheduled("b1", "Study"), at(23, 21))
    }

    @Test fun `start is inclusive and end is exclusive`() {
        val rules = Rules(scheduledBlocks = listOf(block("17:00", "21:00")))
        assertBlocked(decide(rules, at(23, 17)), BlockReason.Scheduled("b1", "Study"), at(23, 21))
        assertAllowed(decide(rules, at(23, 21)))
    }

    @Test fun `scheduled block does not apply on other weekdays`() {
        val rules = Rules(scheduledBlocks = listOf(block("17:00", "21:00")))
        assertAllowed(decide(rules, at(28, 18))) // Saturday
    }

    @Test fun `disabled block and apps outside the block are allowed`() {
        assertAllowed(decide(Rules(scheduledBlocks = listOf(block("17:00", "21:00", enabled = false))), at(23, 18)))
        assertAllowed(decide(Rules(scheduledBlocks = listOf(block("17:00", "21:00"))), at(23, 18), pkg = other))
    }

    @Test fun `overnight block runs past midnight and belongs to the day it starts`() {
        val rules = Rules(scheduledBlocks = listOf(block("23:00", "06:00", days = setOf(MONDAY))))
        assertBlocked(decide(rules, at(23, 23, 30)), BlockReason.Scheduled("b1", "Study"), at(24, 6)) // Mon night
        assertBlocked(decide(rules, at(24, 5)), BlockReason.Scheduled("b1", "Study"), at(24, 6)) // Tue morning
        assertAllowed(decide(rules, at(24, 23, 30))) // Tue night: Tuesday not chosen
        assertAllowed(decide(rules, at(23, 5))) // Mon morning: Sunday not chosen
    }

    // --- Manual blocks (F6) ---------------------------------------------------------------

    @Test fun `manual block is active until it ends`() {
        val rules = Rules(manualBlocks = listOf(ManualBlock("m7", setOf(app), at(23, 17))))
        assertBlocked(decide(rules, at(23, 16, 30)), BlockReason.Manual("m7"), at(23, 17))
        assertAllowed(decide(rules, at(23, 17)))
    }

    // --- Precedence -----------------------------------------------------------------------

    @Test fun `the reason that ends last is shown`() {
        val rules = limits(hourly = 15).copy(
            scheduledBlocks = listOf(block("14:00", "18:00")),
            manualBlocks = listOf(ManualBlock("m7", setOf(app), at(23, 16))),
        )
        assertBlocked(decide(rules, at(23, 14, 30), usage(minThisHour = 15)), BlockReason.Scheduled("b1", "Study"), at(23, 18))
    }

    // --- Daylight saving time -------------------------------------------------------------

    @Test fun `next hour skips the DST gap`() {
        val ny = ZoneId.of("America/New_York") // 2026-03-08: 02:00 jumps to 03:00
        val now = ZonedDateTime.of(2026, 3, 8, 1, 30, 0, 0, ny)
        val d = engine.decide(limits(hourly = 15), usage(minThisHour = 15), app, now) as BlockDecision.Blocked
        assertEquals(ZonedDateTime.of(2026, 3, 8, 3, 0, 0, 0, ny).toInstant(), d.until.toInstant())
    }

    // --- Groups ----------------------------------------------------------------------------

    @Test fun `a group's limit applies to each app in it`() {
        val rules = Rules(groups = listOf(AppGroup("g", "Social", setOf(app, other), AppLimits(hourlyMin = 10))))
        assertBlocked(decide(rules, at(23, 14, 30), usage(minThisHour = 10)), BlockReason.HourlyLimit, at(23, 15))
        assertBlocked(decide(rules, at(23, 14, 30), usage(minThisHour = 10), pkg = other), BlockReason.HourlyLimit, at(23, 15))
    }

    @Test fun `an app's own limits win over its groups'`() {
        val rules = Rules(
            apps = mapOf(app to AppLimits(dailyMin = 60)),
            groups = listOf(AppGroup("g", "Social", setOf(app), AppLimits(hourlyMin = 10))),
        )
        assertAllowed(decide(rules, at(23, 14, 30), usage(minThisHour = 20, minToday = 20)))
    }

    @Test fun `across groups the most generous limit wins`() {
        val rules = Rules(groups = listOf(
            AppGroup("a", "A", setOf(app), AppLimits(hourlyMin = 10)),
            AppGroup("b", "B", setOf(app), AppLimits(hourlyMin = 30, dailyMin = 60)),
        ))
        assertEquals(AppLimits(hourlyMin = 30, dailyMin = 60), rules.limitsFor(app))
        assertAllowed(decide(rules, at(23, 14, 30), usage(minThisHour = 20, minToday = 20)))
    }

    @Test fun `a block covers the apps of its groups, including ones added later`() {
        val group = AppGroup("g", "Social", setOf(other))
        val rules = Rules(scheduledBlocks = listOf(block("09:00", "17:00").copy(apps = emptySet(), groups = setOf("g"))), groups = listOf(group))
        assertBlocked(decide(rules, at(23, 10), pkg = other), BlockReason.Scheduled("b1", "Study"), at(23, 17))
        assertAllowed(decide(rules, at(23, 10)))
        val later = rules.copy(groups = listOf(group.copy(apps = setOf(other, app))))
        assertBlocked(decide(later, at(23, 10)), BlockReason.Scheduled("b1", "Study"), at(23, 17))
    }
}
