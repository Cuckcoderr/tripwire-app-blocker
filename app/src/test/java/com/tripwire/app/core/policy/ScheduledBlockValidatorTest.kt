package com.tripwire.app.core.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek.MONDAY
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduledBlockValidatorTest {

    private fun block(start: String, end: String, days: Set<java.time.DayOfWeek> = setOf(MONDAY), apps: Set<String> = setOf("a")) =
        ScheduledBlock("b1", "Study", true, apps, LocalTime.parse(start), LocalTime.parse(end), days)

    @Test fun `normal block is valid without confirmation`() {
        val r = ScheduledBlockValidator.validate(block("17:00", "21:00"))
        assertTrue(r.isValid)
        assertFalse(r.needsSecondConfirmation)
        assertEquals(Duration.ofHours(4), r.duration)
    }

    @Test fun `same start and end is rejected as a 24-hour block`() {
        val r = ScheduledBlockValidator.validate(block("09:00", "09:00"))
        assertEquals(listOf(ScheduledBlockValidator.Error.TwentyFourHours), r.errors)
        assertNull(r.duration)
        assertFalse(r.needsSecondConfirmation)
    }

    @Test fun `exactly 16 hours needs no second confirmation`() {
        val r = ScheduledBlockValidator.validate(block("06:00", "22:00"))
        assertTrue(r.isValid)
        assertFalse(r.needsSecondConfirmation)
    }

    @Test fun `over 16 hours needs a second confirmation`() {
        assertTrue(ScheduledBlockValidator.validate(block("06:00", "22:01")).needsSecondConfirmation)
    }

    @Test fun `overnight duration wraps past midnight`() {
        val r = ScheduledBlockValidator.validate(block("23:00", "07:00"))
        assertEquals(Duration.ofHours(8), r.duration)
        assertFalse(r.needsSecondConfirmation)
        // 18:00 to 12:00 next day is 18 hours.
        assertTrue(ScheduledBlockValidator.validate(block("18:00", "12:00")).needsSecondConfirmation)
    }

    @Test fun `23 hours 59 minutes is the longest allowed block`() {
        val r = ScheduledBlockValidator.validate(block("09:00", "08:59"))
        assertTrue(r.isValid)
        assertTrue(r.needsSecondConfirmation)
    }

    @Test fun `missing days and apps are errors`() {
        val r = ScheduledBlockValidator.validate(block("17:00", "21:00", days = emptySet(), apps = emptySet()))
        assertEquals(listOf(ScheduledBlockValidator.Error.NoDays, ScheduledBlockValidator.Error.NoApps), r.errors)
        assertFalse(r.needsSecondConfirmation)
    }

    @Test fun `engine never activates a 24-hour block loaded from storage`() {
        val rules = Rules(scheduledBlocks = listOf(block("09:00", "09:00")))
        val now = ZonedDateTime.of(2026, 11, 23, 12, 0, 0, 0, ZoneId.of("Asia/Kolkata")) // Monday
        val d = DefaultPolicyEngine().decide(rules, UsageSnapshot("a", 0, 0, 0), "a", now)
        assertTrue(d is BlockDecision.Allowed)
        assertNull((d as BlockDecision.Allowed).nextCheckAt)
    }
}
