package com.tripwire.app.core.usage

import com.tripwire.app.core.usage.UsageEvent.Type.PAUSED
import com.tripwire.app.core.usage.UsageEvent.Type.RESUMED
import com.tripwire.app.core.usage.UsageEvent.Type.SCREEN_OFF
import com.tripwire.app.core.usage.UsageEvent.Type.STOPPED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageLedgerTest {

    private val app = "social"
    private val other = "maps"
    private val min = 60_000L
    private val ledger = UsageLedger()
    private val counted = mutableListOf<Long>()

    private fun feed(
        ts: Long,
        pkg: String?,
        type: UsageEvent.Type,
        blocked: Boolean = false,
        canCount: Boolean = true,
        activity: String? = null,
    ) {
        ledger.process(UsageEvent(ts, pkg, type, activity), { it == app }, canCount) { _, _ -> blocked }?.let(counted::add)
    }

    private fun snap(now: Long, hourStart: Long = 0, dayStart: Long = 0) = ledger.snapshot(app, now, hourFromMs = hourStart, dayFromMs = dayStart)

    @Test fun `foreground time includes closed and current sessions`() {
        feed(0, app, RESUMED)
        feed(5 * min, other, RESUMED)
        feed(10 * min, app, RESUMED)
        assertEquals(8 * min, snap(now = 13 * min).msThisHour)
        assertEquals(app, ledger.current)
    }

    @Test fun `session crossing the hour counts toward each hour separately`() {
        feed(55 * min, app, RESUMED) // 10:55
        feed(65 * min, other, RESUMED) // 11:05
        val s = snap(now = 70 * min, hourStart = 60 * min, dayStart = 0)
        assertEquals(5 * min, s.msThisHour)
        assertEquals(10 * min, s.msToday)
    }

    @Test fun `screen off ends the session`() {
        feed(0, app, RESUMED)
        feed(2 * min, null, SCREEN_OFF)
        assertNull(ledger.current)
        assertEquals(2 * min, snap(now = 10 * min).msThisHour)
    }

    @Test fun `a split-screen pane keeps its time and current open after the other pane resumes`() {
        feed(0, app, RESUMED, activity = "Player")
        feed(min, other, RESUMED, activity = "Map")

        assertEquals(listOf(other, app), ledger.activePackages)
        assertEquals(0L, ledger.activeSince(app))
        assertEquals(2 * min, snap(now = 2 * min).msThisHour)
        assertEquals(0, snap(now = 2 * min).opensThisHour)

        feed(2 * min, app, PAUSED, activity = "Player")

        assertEquals(listOf(other), ledger.activePackages)
        assertEquals(2 * min, snap(now = 3 * min).msThisHour)
        assertEquals(1, snap(now = 3 * min).opensThisHour)
    }

    @Test fun `a stopped activity only removes its own pane even if the pause was missed`() {
        feed(0, app, RESUMED, activity = "Player")
        feed(min, app, RESUMED, activity = "Player")
        feed(2 * min, app, RESUMED, activity = "Feed")
        feed(3 * min, other, RESUMED, activity = "Map")
        feed(4 * min, app, STOPPED, activity = "Player")
        feed(4 * min, app, STOPPED, activity = "Player")
        assertEquals(listOf(other, app), ledger.activePackages)

        feed(5 * min, app, STOPPED, activity = "Feed")
        assertEquals(listOf(other), ledger.activePackages)
        assertEquals(5 * min, snap(now = 6 * min).msToday)
        assertEquals(listOf(0L), counted)
    }

    @Test fun `screen off clears all the split-screen panes until they resume`() {
        feed(0, app, RESUMED, activity = "Player")
        feed(min, other, RESUMED, activity = "Map")
        feed(2 * min, null, SCREEN_OFF)
        assertEquals(emptyList<String>(), ledger.activePackages)

        feed(4 * min, other, RESUMED, activity = "Map")
        assertEquals(listOf(other), ledger.activePackages)
        assertEquals(2 * min, snap(now = 5 * min).msThisHour)
    }

    @Test fun `returning within 10 s continues the same session`() {
        feed(0, app, RESUMED)
        feed(60_000, other, RESUMED)
        feed(65_000, app, RESUMED) // 5 s away
        assertEquals(listOf(0L), counted)
    }

    @Test fun `returning after 10 s or more is a new open`() {
        feed(0, app, RESUMED)
        feed(60_000, other, RESUMED)
        feed(70_000, app, RESUMED) // exactly 10 s away
        assertEquals(listOf(0L, 70_000L), counted)
    }

    @Test fun `activity change inside the same app is not an open`() {
        feed(0, app, RESUMED)
        feed(30_000, app, PAUSED)
        feed(30_050, app, RESUMED)
        assertEquals(listOf(0L), counted)
    }

    @Test fun `unguarded apps are never counted`() {
        feed(0, other, RESUMED)
        assertEquals(emptyList<Long>(), counted)
    }

    @Test fun `an attempted open while blocked is not counted`() {
        feed(0, app, RESUMED, blocked = true)
        assertEquals(emptyList<Long>(), counted)
        assertEquals(0, snap(now = 1_000).opensThisHour)
    }

    @Test fun `the current session's own open is excluded from opens this hour`() {
        feed(0, app, RESUMED)
        feed(60_000, other, RESUMED)
        feed(120_000, app, RESUMED) // 2nd open, still in front
        assertEquals(1, snap(now = 130_000).opensThisHour)
        feed(140_000, other, RESUMED) // left: both opens count
        assertEquals(2, snap(now = 150_000).opensThisHour)
    }

    @Test fun `replayed opens are not counted again`() {
        ledger.restoreOpens(app, listOf(0L))
        feed(0, app, RESUMED, canCount = false)
        assertEquals(emptyList<Long>(), counted)
        assertEquals(0, snap(now = 1_000).opensThisHour) // the restored open started this session
    }

    @Test fun `prune drops old sessions and opens`() {
        feed(0, app, RESUMED)
        feed(min, other, RESUMED)
        ledger.prune(cutoffMs = 2 * min)
        val s = snap(now = 3 * min)
        assertEquals(0, s.msThisHour)
        assertEquals(0, s.opensThisHour)
    }

    @Test fun `usage before a limit's start doesn't count`() {
        feed(0, app, RESUMED)                 // 10:00, used 15 min
        feed(15 * min, other, RESUMED)
        feed(40 * min, app, RESUMED)          // 10:40, limit set at 10:40
        val s = ledger.snapshot(app, nowMs = 50 * min, hourFromMs = 40 * min, dayFromMs = 0, opensFromMs = 40 * min)
        assertEquals(10 * min, s.msThisHour)
        assertEquals(25 * min, s.msToday)
        assertEquals(0, s.opensThisHour)
    }

    @Test fun `usage after a reset excludes the portion of an ongoing session before it`() {
        feed(0, app, RESUMED)
        assertEquals(3 * min, snap(5 * min, dayStart = 2 * min).msToday)
    }
}
