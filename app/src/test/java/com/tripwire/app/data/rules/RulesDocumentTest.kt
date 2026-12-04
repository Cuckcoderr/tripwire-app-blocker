package com.tripwire.app.data.rules

import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.ManualBlock
import com.tripwire.app.core.policy.Rules
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.core.rules.PendingChange
import com.tripwire.app.core.rules.ThemeMode
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.settings.WatchSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class RulesDocumentTest {

    private val at = ZonedDateTime.of(2026, 11, 23, 17, 0, 0, 0, ZoneId.of("Asia/Kolkata"))

    private val state = TripwireState(
        rules = Rules(
            dayStart = LocalTime.of(3, 0),
            dayStartChangedAt = at.minusDays(1).toInstant(),
            apps = mapOf("social" to AppLimits(15, 60, 4)),
            scheduledBlocks = listOf(
                ScheduledBlock("b1", "Study", true, setOf("social", "video"), LocalTime.of(17, 0), LocalTime.of(21, 0), setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), setOf("g1")),
            ),
            manualBlocks = listOf(ManualBlock("m1", setOf("social"), at)),
            groups = listOf(AppGroup("g1", "Social", setOf("social", "video"), AppLimits(hourlyMin = 10))),
        ),
        watch = WatchSettings(3, 12),
        theme = ThemeMode.DARK,
        pauseAudio = false,
        pending = listOf(
            PendingChange.Limits("social", AppLimits(15, 90, 4), at.plusHours(7)),
            PendingChange.Group("g1", AppGroup("g1", "Social", setOf("social"), AppLimits(dailyMin = 30)), at.plusHours(7)),
            PendingChange.Block("b1", null, at.plusHours(4)),
        ),
        limitStarts = mapOf("social" to mapOf(LimitField.HOURLY_MIN to 1_000L, LimitField.HOURLY_OPENS to 2_000L)),
    )

    @Test fun `state survives a JSON round trip`() = runTest {
        val out = ByteArrayOutputStream()
        RulesSerializer.writeTo(state.toDocument(), out)
        val read = RulesSerializer.readFrom(ByteArrayInputStream(out.toByteArray()))
        assertEquals(state, read.toDomain())
    }

    @Test fun `missing fields fall back to defaults and unknown fields are ignored`() = runTest {
        val json = """{"schemaVersion":1,"settings":{"futureFlag":true},"apps":{"a":{"dailyMin":30}}}"""
        val s = RulesSerializer.readFrom(ByteArrayInputStream(json.encodeToByteArray())).toDomain()
        assertEquals(AppLimits(dailyMin = 30), s.rules.apps["a"])
        assertEquals(WatchSettings(), s.watch)
        assertEquals(LocalTime.MIDNIGHT, s.rules.dayStart)
    }

    @Test fun `bad values are skipped or clamped instead of failing`() = runTest {
        val json = """{"settings":{"dayStart":"nonsense","pollIntervalSec":999,"theme":"NEON"},
            "scheduledBlocks":[{"id":"x","name":"bad","start":"25:00","end":"10:00"}]}"""
        val s = RulesSerializer.readFrom(ByteArrayInputStream(json.encodeToByteArray())).toDomain()
        assertEquals(LocalTime.MIDNIGHT, s.rules.dayStart)
        assertEquals(30, s.watch.pollIntervalSec)
        assertEquals(ThemeMode.SYSTEM, s.theme)
        assertEquals(true, s.pauseAudio)
        assertEquals(emptyList<ScheduledBlock>(), s.rules.scheduledBlocks)
    }

    @Test fun `an older one-limit pending change is read as the app's full target`() = runTest {
        val json = """{"apps":{"a":{"hourlyMin":10,"dailyMin":60}},
            "pendingChanges":[{"type":"limit","pkg":"a","field":"DAILY_MIN","value":90,"appliesAt":"2026-11-24T00:00+05:30[Asia/Kolkata]"}]}"""
        val s = RulesSerializer.readFrom(ByteArrayInputStream(json.encodeToByteArray())).toDomain()
        assertEquals(AppLimits(hourlyMin = 10, dailyMin = 90), (s.pending.single() as PendingChange.Limits).limits)
    }
}
