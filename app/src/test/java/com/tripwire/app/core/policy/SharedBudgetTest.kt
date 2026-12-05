package com.tripwire.app.core.policy

import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.usage.UsageEvent
import com.tripwire.app.core.usage.UsageLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalTime
import java.time.ZonedDateTime

class SharedBudgetTest {
    private val now = ZonedDateTime.parse("2026-12-05T02:45:00+05:30[Asia/Kolkata]")
    private val minute = 60_000L
    private val group = AppGroup("g", "Social", setOf("a", "b"), sharedBudget = SharedBudget(hourlyMin = 10, dailyMin = 30))
    private val rules = Rules(
        dayStart = LocalTime.of(3, 0),
        groups = listOf(group),
        apps = mapOf("b" to AppLimits(hourlyMin = 45)),
    )
    private val engine = DefaultPolicyEngine()

    @Test fun `shared time blocks all members including an app with its own limit`() {
        val total = mapOf(group.id to GroupUsage(10 * minute, 30 * minute))
        for (pkg in group.apps) {
            val decision = engine.decide(rules, UsageSnapshot(pkg, 0, 0, 0, total), pkg, now)
            assertEquals(BlockDecision.Blocked(BlockReason.SharedBudget("Social"), now.plusMinutes(15)), decision)
        }
        assertEquals(BlockDecision.Allowed(null), engine.decide(rules, UsageSnapshot("other", 0, 0, 0, total), "other", now))
    }

    @Test fun `daily shared allowance resets at the configured day start`() {
        val at = now.plusHours(1)
        val total = mapOf(group.id to GroupUsage(2 * minute, 30 * minute))
        val decision = engine.decide(rules, UsageSnapshot("a", 0, 0, 0, total), "a", at)
        assertEquals(BlockDecision.Blocked(BlockReason.SharedBudget("Social"), at.plusDays(1).withHour(3).withMinute(0)), decision)
    }

    @Test fun `each shared pool applies and the earliest allowance is displayed`() {
        val second = AppGroup("g2", "News", setOf("b"), sharedBudget = SharedBudget(dailyMin = 20))
        val total = mapOf(group.id to GroupUsage(6 * minute, 25 * minute), second.id to GroupUsage(0, 18 * minute))
        val decision = engine.decide(rules.copy(groups = listOf(group, second)), UsageSnapshot("b", 0, 0, 0, total), "b", now)
        assertEquals(BlockDecision.Allowed(Remaining.SharedTime("News", 2, daily = true), now.plusMinutes(2)), decision)
    }

    @Test fun `shared elapsed time aggregates disjoint use and counts concurrent panes once`() {
        val ledger = UsageLedger()
        fun event(minutes: Long, pkg: String, type: UsageEvent.Type) {
            ledger.process(UsageEvent(minutes * minute, pkg, type, pkg), { true }, true) { _, _ -> false }
        }
        event(0, "a", UsageEvent.Type.RESUMED)
        event(5, "a", UsageEvent.Type.PAUSED)
        event(10, "b", UsageEvent.Type.RESUMED)
        event(12, "a", UsageEvent.Type.RESUMED)
        event(15, "b", UsageEvent.Type.PAUSED)

        val total = ledger.groupUsage(group.apps, 20 * minute, hourFromMs = 11 * minute, dayFromMs = 2 * minute)
        assertEquals(GroupUsage(9 * minute, 13 * minute), total)
    }

    @Test fun `shared budgets get independent fair starts and loosen after the day resets`() {
        val before = TripwireState(rules.copy(groups = listOf(group.copy(sharedBudget = SharedBudget()))))
        val added = ChangeGate.saveGroup(before, group, now, emptySet())
        val started = ChangeGate.trackLimitStarts(before, added.state, now)
        val start = now.toInstant().toEpochMilli()
        assertEquals(mapOf(LimitField.HOURLY_MIN to start, LimitField.DAILY_MIN to start), started.sharedLimitStarts[group.id])
        assertEquals(group.apps, started.guardedApps)

        val edit = ChangeGate.saveGroup(started, group.copy(sharedBudget = SharedBudget(hourlyMin = 5)), now, setOf("a"))
        val reset = now.plusMinutes(15)
        assertEquals(reset, edit.appliesAt)
        assertEquals(SharedBudget(hourlyMin = 5, dailyMin = 30), edit.state.rules.groups.single().sharedBudget)
        val after = ChangeGate.applyDue(edit.state, reset)
        assertEquals(SharedBudget(hourlyMin = 5), after.rules.groups.single().sharedBudget)
        assertEquals(mapOf(LimitField.HOURLY_MIN to start), after.sharedLimitStarts[group.id])
        assertNull(ChangeGate.saveGroup(before, group, now, emptySet()).appliesAt)
    }
}
