package com.tripwire.app.core.policy

import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.TripwireState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime
import java.time.ZonedDateTime

class DayStartTransitionTest {
    private val noon = ZonedDateTime.parse("2026-12-04T12:00+05:30[Asia/Kolkata]")
    private val target = LocalTime.of(3, 0)

    @Test fun `moving the reset earlier starts a fresh window at the old cutoff`() {
        verifyTransition(LocalTime.of(6, 0), noon.plusDays(2).with(target))
    }

    @Test fun `moving the reset later starts a short window at the old cutoff`() {
        verifyTransition(LocalTime.MIDNIGHT, noon.plusDays(1).with(target))
    }

    private fun verifyTransition(old: LocalTime, nextReset: ZonedDateTime) {
        val initial = TripwireState(rules = Rules(dayStart = old))
        val edit = ChangeGate.setDayStart(initial, target, noon)
        val oldReset = requireNotNull(edit.appliesAt)
        assertEquals(old, ChangeGate.applyDue(edit.state, oldReset.minusSeconds(1)).rules.dayStart)

        // Simulate a watcher that first checks after the reset, for example after waking.
        val wake = oldReset.plusMinutes(30)
        val rules = ChangeGate.applyDue(edit.state, wake).rules
        assertEquals(oldReset, TimeWindows.dayStart(wake, rules.dayStart, rules.dayStartChangedAt))
        assertEquals(nextReset, TimeWindows.nextDayStart(wake, rules.dayStart))
        assertEquals(nextReset, TimeWindows.dayStart(nextReset, rules.dayStart, rules.dayStartChangedAt))
    }
}
