package com.tripwire.app.core.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RepeatAttemptsTest {

    private val t0 = Instant.parse("2026-11-23T10:00:00Z")
    private fun at(min: Long) = t0.plusSeconds(min * 60)
    private val attempts = RepeatAttempts()

    @Test fun `first open in a block is not a repeat`() {
        assertFalse(attempts.isRepeat("social", at(0)))
    }

    @Test fun `opening again during the same block is a repeat`() {
        attempts.record("social", until = at(60))
        assertTrue(attempts.isRepeat("social", at(5)))
        assertTrue(attempts.isRepeat("social", at(59)))
    }

    @Test fun `after the block ends the next block blurs again`() {
        attempts.record("social", until = at(60))
        assertFalse(attempts.isRepeat("social", at(60)))
    }

    @Test fun `repeats are tracked per app`() {
        attempts.record("social", until = at(60))
        assertFalse(attempts.isRepeat("video", at(5)))
    }

    @Test fun `an extended block keeps the later end`() {
        attempts.record("social", until = at(60))
        attempts.record("social", until = at(30))
        assertTrue(attempts.isRepeat("social", at(45)))
        attempts.record("social", until = at(90))
        assertTrue(attempts.isRepeat("social", at(75)))
    }

    @Test fun `prune forgets ended blocks`() {
        attempts.record("social", until = at(60))
        attempts.prune(at(61))
        assertFalse(attempts.isRepeat("social", at(30))) // forgotten, even for an earlier time
    }
}
