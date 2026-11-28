package com.tripwire.app.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

class WatchSettingsTest {

    @Test fun `defaults are 5 s poll and 10 s blur, 15 s worst case`() {
        val s = WatchSettings()
        assertEquals(Duration.ofSeconds(5), s.pollInterval)
        assertEquals(Duration.ofSeconds(10), s.blurIn)
        assertEquals(Duration.ofSeconds(15), s.worstCaseDelay)
    }

    @Test fun `out-of-range values are clamped`() {
        assertEquals(WatchSettings(1, 0), WatchSettings(pollIntervalSec = 0, blurInSec = -5).coerced())
        assertEquals(WatchSettings(30, 30), WatchSettings(pollIntervalSec = 99, blurInSec = 99).coerced())
    }

    @Test fun `longer poll or blur is loosening`() {
        val now = WatchSettings(5, 10)
        assertTrue(now.isLoosenedBy(WatchSettings(6, 10)))
        assertTrue(now.isLoosenedBy(WatchSettings(5, 11)))
        assertTrue(now.isLoosenedBy(WatchSettings(2, 20))) // mixed: any increase counts
    }

    @Test fun `shorter or equal values are not loosening`() {
        val now = WatchSettings(5, 10)
        assertFalse(now.isLoosenedBy(WatchSettings(5, 10)))
        assertFalse(now.isLoosenedBy(WatchSettings(1, 0)))
    }
}
