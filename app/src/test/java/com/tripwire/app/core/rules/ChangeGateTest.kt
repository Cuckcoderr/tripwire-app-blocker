package com.tripwire.app.core.rules

import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.ManualBlock
import com.tripwire.app.core.policy.Rules
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.settings.WatchSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek.MONDAY
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ChangeGateTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val app = "social"
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone) // 23 = Monday

    private val base = TripwireState(rules = Rules(apps = mapOf(app to AppLimits(hourlyMin = 15, dailyMin = 60, hourlyOpens = 4))))

    // --- App limits ------------------------------------------------------------------------

    @Test fun `tightening applies immediately even while blocked`() {
        val e = ChangeGate.setAppLimits(base, app, AppLimits(10, 30, 2), at(23, 14, 20), appBlocked = true)
        assertEquals(AppLimits(10, 30, 2), e.state.rules.apps[app])
        assertNull(e.appliesAt)
    }

    @Test fun `loosening while not blocked applies immediately`() {
        val e = ChangeGate.setAppLimits(base, app, AppLimits(30, 90, 8), at(23, 14, 20), appBlocked = false)
        assertEquals(AppLimits(30, 90, 8), e.state.rules.apps[app])
        assertNull(e.appliesAt)
    }

    @Test fun `loosening while blocked waits for the next day start, hourly limits too`() {
        val e = ChangeGate.setAppLimits(base, app, AppLimits(30, 90, 4), at(23, 14, 20), appBlocked = true)
        assertEquals(base.rules.apps[app], e.state.rules.apps[app])
        assertEquals(at(24, 0), e.appliesAt)
        // Not at the next hour, even though the hourly limit resets then.
        assertEquals(base.rules.apps[app], ChangeGate.applyDue(e.state, at(23, 15)).rules.apps[app])
        val daily = ChangeGate.applyDue(e.state, at(24, 0))
        assertEquals(AppLimits(30, 90, 4), daily.rules.apps[app])
        assertTrue(daily.pending.isEmpty())
    }

    @Test fun `a mixed edit applies the tighter part now`() {
        val e = ChangeGate.setAppLimits(base, app, AppLimits(30, 45, 4), at(23, 14), appBlocked = true)
        assertEquals(AppLimits(15, 45, 4), e.state.rules.apps[app])
        assertEquals(PendingChange.Limits(app, AppLimits(30, 45, 4), at(24, 0)), e.state.pending.single())
    }

    @Test fun `removing all limits while blocked removes the app at reset`() {
        val e = ChangeGate.setAppLimits(base, app, AppLimits(), at(23, 14), appBlocked = true)
        assertEquals(base.rules.apps[app], e.state.rules.apps[app])
        assertNull(ChangeGate.applyDue(e.state, at(24, 0)).rules.apps[app])
    }

    @Test fun `a newer edit replaces a waiting one`() {
        val first = ChangeGate.setAppLimits(base, app, AppLimits(30, 60, 4), at(23, 14), appBlocked = true)
        val second = ChangeGate.setAppLimits(first.state, app, AppLimits(15, 60, 4), at(23, 14, 5), appBlocked = true)
        assertTrue(second.state.pending.isEmpty())
    }

    @Test fun `limits are clamped to their ranges`() {
        val e = ChangeGate.setAppLimits(TripwireState(), app, AppLimits(500, 5000, 0), at(23, 9), appBlocked = false)
        assertEquals(AppLimits(59, 600, 1), e.state.rules.apps[app])
    }

    // --- Groups ----------------------------------------------------------------------------

    private val social = AppGroup("g1", "Social", setOf(app, "video"), AppLimits(hourlyMin = 10))
    private val grouped = TripwireState(rules = Rules(groups = listOf(social)))

    @Test fun `own limits looser than the group's wait while blocked`() {
        val e = ChangeGate.setAppLimits(grouped, app, AppLimits(hourlyMin = 30), at(23, 14), appBlocked = true)
        assertEquals(AppLimits(hourlyMin = 10), e.state.rules.limitsFor(app))
        assertEquals(AppLimits(hourlyMin = 30), ChangeGate.applyDue(e.state, at(24, 0)).rules.limitsFor(app))
    }

    @Test fun `removing an app from a group in force waits if it is blocked`() {
        val e = ChangeGate.saveGroup(grouped, social.copy(apps = setOf("video")), at(23, 14), blockedApps = setOf(app))
        assertEquals(at(24, 0), e.appliesAt)
        assertTrue(app in e.state.rules.groups.single().apps)
        assertNull(ChangeGate.applyDue(e.state, at(24, 0)).rules.limitsFor(app))
    }

    @Test fun `adding apps and tightening a group apply at once`() {
        val e = ChangeGate.saveGroup(grouped, social.copy(apps = social.apps + "chat", limits = AppLimits(hourlyMin = 5)), at(23, 14), setOf(app))
        assertNull(e.appliesAt)
        assertEquals(AppLimits(hourlyMin = 5), e.state.rules.limitsFor("chat"))
    }

    @Test fun `a group with no limits and no blocks changes at once`() {
        val plain = TripwireState(rules = Rules(groups = listOf(social.copy(limits = AppLimits()))))
        assertNull(ChangeGate.deleteGroup(plain, "g1", at(23, 14), setOf(app)).appliesAt)
    }

    @Test fun `deleting a group removes it from blocks`() {
        val s = TripwireState(rules = Rules(groups = listOf(social), scheduledBlocks = listOf(study.copy(groups = setOf("g1")))))
        val e = ChangeGate.deleteGroup(s, "g1", at(23, 9), blockedApps = emptySet())
        assertTrue(e.state.rules.groups.isEmpty())
        assertTrue(e.state.rules.scheduledBlocks.single().groups.isEmpty())
    }

    // --- Scheduled blocks ------------------------------------------------------------------

    private val study = ScheduledBlock("b1", "Study", true, setOf(app), LocalTime.of(17, 0), LocalTime.of(21, 0), setOf(MONDAY))
    private val withBlock = TripwireState(rules = Rules(scheduledBlocks = listOf(study)))

    @Test fun `editing an inactive block applies immediately`() {
        val e = ChangeGate.saveBlock(withBlock, study.copy(end = LocalTime.of(18, 0)), at(23, 10))
        assertEquals(LocalTime.of(18, 0), e.state.rules.scheduledBlocks.single().end)
        assertNull(e.appliesAt)
    }

    @Test fun `extending an active block applies immediately`() {
        val e = ChangeGate.saveBlock(withBlock, study.copy(end = LocalTime.of(22, 0), apps = setOf(app, "video")), at(23, 18))
        assertEquals(LocalTime.of(22, 0), e.state.rules.scheduledBlocks.single().end)
        assertNull(e.appliesAt)
    }

    @Test fun `shortening an active block waits for the current run to end, but added apps apply now`() {
        val e = ChangeGate.saveBlock(withBlock, study.copy(end = LocalTime.of(19, 0), apps = setOf(app, "video")), at(23, 18))
        val held = e.state.rules.scheduledBlocks.single()
        assertEquals(LocalTime.of(21, 0), held.end)
        assertEquals(setOf(app, "video"), held.apps)
        assertEquals(at(23, 21), e.appliesAt)
        assertEquals(LocalTime.of(19, 0), ChangeGate.applyDue(e.state, at(23, 21)).rules.scheduledBlocks.single().end)
    }

    @Test fun `disabling or deleting an active block waits for the current run to end`() {
        val disabled = ChangeGate.setBlockEnabled(withBlock, "b1", false, at(23, 18))
        assertTrue(disabled.state.rules.scheduledBlocks.single().enabled)
        assertEquals(at(23, 21), disabled.appliesAt)

        val deleted = ChangeGate.deleteBlock(withBlock, "b1", at(23, 18))
        assertEquals(1, deleted.state.rules.scheduledBlocks.size)
        assertTrue(ChangeGate.applyDue(deleted.state, at(23, 21)).rules.scheduledBlocks.isEmpty())
    }

    @Test fun `deleting an inactive block is immediate`() {
        assertTrue(ChangeGate.deleteBlock(withBlock, "b1", at(23, 10)).state.rules.scheduledBlocks.isEmpty())
    }

    // --- Manual blocks, settings -----------------------------------------------------------

    @Test fun `finished manual blocks are dropped`() {
        val s = ChangeGate.addManualBlock(TripwireState(), ManualBlock("m1", setOf(app), at(23, 17))).state
        assertEquals(1, ChangeGate.applyDue(s, at(23, 16)).rules.manualBlocks.size)
        assertTrue(ChangeGate.applyDue(s, at(23, 17)).rules.manualBlocks.isEmpty())
    }

    @Test fun `longer timing waits until the next day start, shorter applies now`() {
        val e = ChangeGate.setWatch(TripwireState(), WatchSettings(pollIntervalSec = 2, blurInSec = 20), at(23, 14))
        assertEquals(WatchSettings(2, 10), e.state.watch)
        assertEquals(at(24, 0), e.appliesAt)
        assertEquals(WatchSettings(2, 20), ChangeGate.applyDue(e.state, at(24, 0)).watch)
    }

    @Test fun `day start change applies at the next day start`() {
        val e = ChangeGate.setDayStart(TripwireState(), LocalTime.of(4, 0), at(23, 14))
        assertEquals(LocalTime.MIDNIGHT, e.state.rules.dayStart)
        assertEquals(LocalTime.of(4, 0), ChangeGate.applyDue(e.state, at(24, 0)).rules.dayStart)
    }

    @Test fun `applyDue returns the same state when nothing is due`() {
        assertTrue(ChangeGate.applyDue(base, at(23, 9)) === base)
    }

    // --- Limit starts ------------------------------------------------------------------------

    private fun ms(t: ZonedDateTime) = t.toInstant().toEpochMilli()

    @Test fun `a newly set limit starts counting now`() {
        val now = at(23, 10, 40)
        val after = ChangeGate.setAppLimits(TripwireState(), app, AppLimits(hourlyMin = 15), now, appBlocked = false).state
        val s = ChangeGate.trackLimitStarts(TripwireState(), after, now)
        assertEquals(mapOf(LimitField.HOURLY_MIN to ms(now)), s.limitStarts[app])
    }

    @Test fun `changing an existing limit keeps its start, adding another kind starts that one`() {
        val first = at(23, 9)
        val s1 = ChangeGate.trackLimitStarts(TripwireState(), ChangeGate.setAppLimits(TripwireState(), app, AppLimits(hourlyMin = 15), first, false).state, first)
        val later = at(23, 10)
        val s2 = ChangeGate.trackLimitStarts(s1, ChangeGate.setAppLimits(s1, app, AppLimits(hourlyMin = 10, dailyMin = 60), later, false).state, later)
        assertEquals(mapOf(LimitField.HOURLY_MIN to ms(first), LimitField.DAILY_MIN to ms(later)), s2.limitStarts[app])
    }

    @Test fun `turning a limit off and on again starts it afresh`() {
        val first = at(23, 9)
        val s1 = ChangeGate.trackLimitStarts(TripwireState(), ChangeGate.setAppLimits(TripwireState(), app, AppLimits(dailyMin = 60), first, false).state, first)
        val off = ChangeGate.trackLimitStarts(s1, ChangeGate.setAppLimits(s1, app, AppLimits(), at(23, 10), false).state, at(23, 10))
        assertNull(off.limitStarts[app])
        val again = at(25, 12)
        val on = ChangeGate.trackLimitStarts(off, ChangeGate.setAppLimits(off, app, AppLimits(dailyMin = 60), again, false).state, again)
        assertEquals(mapOf(LimitField.DAILY_MIN to ms(again)), on.limitStarts[app])
    }

    @Test fun `joining a group with limits starts them`() {
        val now = at(23, 11)
        val before = TripwireState(rules = Rules(groups = listOf(social.copy(apps = setOf("video")))))
        val after = ChangeGate.saveGroup(before, social, now, emptySet()).state
        val s = ChangeGate.trackLimitStarts(before, after, now)
        assertEquals(mapOf(LimitField.HOURLY_MIN to ms(now)), s.limitStarts[app])
        assertNull(s.limitStarts["video"]) // already limited by the group
    }
}
