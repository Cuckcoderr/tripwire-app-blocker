package com.tripwire.app.data.rules

import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.ManualBlock
import com.tripwire.app.core.policy.Rules
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.core.rules.PendingChange
import com.tripwire.app.core.rules.ThemeMode
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.rules.WatchField
import com.tripwire.app.core.settings.WatchSettings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * On-disk form of [TripwireState]: one versioned JSON document. Every field has a default,
 * so older files load safely; [schemaVersion] drives future migrations.
 */
@Serializable
data class RulesDocument(
    val schemaVersion: Int = CURRENT_SCHEMA,
    val settings: SettingsDto = SettingsDto(),
    val apps: Map<String, AppLimitsDto> = emptyMap(),
    val scheduledBlocks: List<ScheduledBlockDto> = emptyList(),
    val manualBlocks: List<ManualBlockDto> = emptyList(),
    val pendingChanges: List<PendingChangeDto> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA = 1
    }
}

@Serializable
data class SettingsDto(
    val dayStart: String = "00:00",
    val theme: String = "SYSTEM",
    val pollIntervalSec: Int = WatchSettings.DEFAULT_POLL_SEC,
    val blurInSec: Int = WatchSettings.DEFAULT_BLUR_SEC,
)

@Serializable
data class AppLimitsDto(val hourlyMin: Int? = null, val dailyMin: Int? = null, val hourlyOpens: Int? = null)

@Serializable
data class ScheduledBlockDto(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val apps: List<String> = emptyList(),
    val start: String,
    val end: String,
    val days: List<String> = emptyList(),
)

@Serializable
data class ManualBlockDto(val id: String, val apps: List<String>, val endsAt: String)

@Serializable
sealed interface PendingChangeDto {
    val appliesAt: String

    @Serializable @SerialName("limit")
    data class Limit(val pkg: String, val field: String, val value: Int?, override val appliesAt: String) : PendingChangeDto

    @Serializable @SerialName("block")
    data class Block(val blockId: String, val block: ScheduledBlockDto?, override val appliesAt: String) : PendingChangeDto

    @Serializable @SerialName("watch")
    data class Watch(val field: String, val value: Int, override val appliesAt: String) : PendingChangeDto

    @Serializable @SerialName("dayStart")
    data class DayStart(val value: String, override val appliesAt: String) : PendingChangeDto
}

// --- Mapping. Unreadable entries are skipped rather than failing the whole document. --------

fun RulesDocument.toDomain(): TripwireState = TripwireState(
    rules = Rules(
        dayStart = parseTime(settings.dayStart) ?: LocalTime.MIDNIGHT,
        apps = apps.mapValues { (_, l) -> AppLimits(l.hourlyMin, l.dailyMin, l.hourlyOpens) },
        scheduledBlocks = scheduledBlocks.mapNotNull { it.toDomain() },
        manualBlocks = manualBlocks.mapNotNull { m -> parseZoned(m.endsAt)?.let { ManualBlock(m.id, m.apps.toSet(), it) } },
    ),
    watch = WatchSettings(settings.pollIntervalSec, settings.blurInSec).coerced(),
    theme = enumOrNull<ThemeMode>(settings.theme) ?: ThemeMode.SYSTEM,
    pending = pendingChanges.mapNotNull { it.toDomain() },
)

fun TripwireState.toDocument(): RulesDocument = RulesDocument(
    settings = SettingsDto(
        dayStart = rules.dayStart.toString(),
        theme = theme.name,
        pollIntervalSec = watch.pollIntervalSec,
        blurInSec = watch.blurInSec,
    ),
    apps = rules.apps.mapValues { (_, l) -> AppLimitsDto(l.hourlyMin, l.dailyMin, l.hourlyOpens) },
    scheduledBlocks = rules.scheduledBlocks.map { it.toDto() },
    manualBlocks = rules.manualBlocks.map { ManualBlockDto(it.id, it.apps.sorted(), it.endsAt.toString()) },
    pendingChanges = pending.map { it.toDto() },
)

private fun ScheduledBlockDto.toDomain(): ScheduledBlock? {
    val s = parseTime(start) ?: return null
    val e = parseTime(end) ?: return null
    return ScheduledBlock(id, name, enabled, apps.toSet(), s, e, days.mapNotNull { enumOrNull<DayOfWeek>(it) }.toSet())
}

private fun ScheduledBlock.toDto() = ScheduledBlockDto(
    id = id, name = name, enabled = enabled, apps = apps.sorted(),
    start = start.toString(), end = end.toString(), days = days.sorted().map { it.name },
)

private fun PendingChangeDto.toDomain(): PendingChange? {
    val at = parseZoned(appliesAt) ?: return null
    return when (this) {
        is PendingChangeDto.Limit -> enumOrNull<LimitField>(field)?.let { PendingChange.Limit(pkg, it, value, at) }
        is PendingChangeDto.Block -> PendingChange.Block(blockId, block?.toDomain(), at)
        is PendingChangeDto.Watch -> enumOrNull<WatchField>(field)?.let { PendingChange.Watch(it, value, at) }
        is PendingChangeDto.DayStart -> parseTime(value)?.let { PendingChange.DayStart(it, at) }
    }
}

private fun PendingChange.toDto(): PendingChangeDto = when (this) {
    is PendingChange.Limit -> PendingChangeDto.Limit(pkg, field.name, value, appliesAt.toString())
    is PendingChange.Block -> PendingChangeDto.Block(blockId, block?.toDto(), appliesAt.toString())
    is PendingChange.Watch -> PendingChangeDto.Watch(field.name, value, appliesAt.toString())
    is PendingChange.DayStart -> PendingChangeDto.DayStart(value.toString(), appliesAt.toString())
}

private fun parseTime(s: String): LocalTime? = runCatching { LocalTime.parse(s) }.getOrNull()
private fun parseZoned(s: String): ZonedDateTime? = runCatching { ZonedDateTime.parse(s) }.getOrNull()
private inline fun <reified E : Enum<E>> enumOrNull(s: String): E? = enumValues<E>().firstOrNull { it.name == s }
