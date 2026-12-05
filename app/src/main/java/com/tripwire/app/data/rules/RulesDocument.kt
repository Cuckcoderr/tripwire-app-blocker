package com.tripwire.app.data.rules

import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.ManualBlock
import com.tripwire.app.core.policy.Rules
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.policy.SharedBudget
import com.tripwire.app.core.rules.ChangeGate.MAX_MANUAL_MINUTES
import com.tripwire.app.core.rules.FocusPreset
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.core.rules.PendingChange
import com.tripwire.app.core.rules.ThemeMode
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.rules.WatchField
import com.tripwire.app.core.settings.WatchSettings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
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
    val focusPresets: List<FocusPresetDto> = emptyList(),
    val pendingChanges: List<PendingChangeDto> = emptyList(),
    val groups: List<GroupDto> = emptyList(),
    /** Per app, when each limit (by [LimitField] name) was first set, in epoch ms. */
    val limitStarts: Map<String, Map<String, Long>> = emptyMap(),
    val sharedLimitStarts: Map<String, Map<String, Long>> = emptyMap(),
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
    val pauseAudio: Boolean = true,
    val dayStartChangedAtMs: Long? = null,
)

@Serializable
data class AppLimitsDto(val hourlyMin: Int? = null, val dailyMin: Int? = null, val hourlyOpens: Int? = null)

@Serializable
data class GroupDto(
    val id: String,
    val name: String,
    val apps: List<String> = emptyList(),
    val limits: AppLimitsDto = AppLimitsDto(),
    val sharedHourlyMin: Int? = null,
    val sharedDailyMin: Int? = null,
)

@Serializable
data class ScheduledBlockDto(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val apps: List<String> = emptyList(),
    val start: String,
    val end: String,
    val days: List<String> = emptyList(),
    val groups: List<String> = emptyList(),
)

@Serializable
data class ManualBlockDto(val id: String, val apps: List<String>, val endsAt: String, val label: String? = null)

@Serializable
data class FocusPresetDto(
    val id: String,
    val name: String,
    val minutes: Int,
    val apps: List<String> = emptyList(),
    val groupIds: List<String> = emptyList(),
)

@Serializable
sealed interface PendingChangeDto {
    val appliesAt: String

    /** Older format: one limit of one app. Read and converted; no longer written. */
    @Serializable @SerialName("limit")
    data class Limit(val pkg: String, val field: String, val value: Int?, override val appliesAt: String) : PendingChangeDto

    @Serializable @SerialName("limits")
    data class Limits(val pkg: String, val limits: AppLimitsDto, override val appliesAt: String) : PendingChangeDto

    @Serializable @SerialName("group")
    data class Group(val groupId: String, val group: GroupDto?, override val appliesAt: String) : PendingChangeDto

    @Serializable @SerialName("block")
    data class Block(val blockId: String, val block: ScheduledBlockDto?, override val appliesAt: String) : PendingChangeDto

    @Serializable @SerialName("watch")
    data class Watch(val field: String, val value: Int, override val appliesAt: String) : PendingChangeDto

    @Serializable @SerialName("dayStart")
    data class DayStart(val value: String, override val appliesAt: String) : PendingChangeDto
}

// --- Mapping. Unreadable entries are skipped rather than failing the whole document. --------

fun RulesDocument.toDomain(): TripwireState {
    val appLimits = apps.mapValues { (_, l) -> l.toDomain() }
    return TripwireState(
        rules = Rules(
            dayStart = parseTime(settings.dayStart) ?: LocalTime.MIDNIGHT,
            dayStartChangedAt = settings.dayStartChangedAtMs?.let(Instant::ofEpochMilli),
            apps = appLimits,
            scheduledBlocks = scheduledBlocks.mapNotNull { it.toDomain() },
            manualBlocks = manualBlocks.mapNotNull { m -> parseZoned(m.endsAt)?.let { ManualBlock(m.id, m.apps.toSet(), it, m.label) } },
            groups = groups.map { it.toDomain() },
        ),
        watch = WatchSettings(settings.pollIntervalSec, settings.blurInSec).coerced(),
        theme = enumOrNull<ThemeMode>(settings.theme) ?: ThemeMode.SYSTEM,
        pauseAudio = settings.pauseAudio,
        focusPresets = focusPresets.mapNotNull { it.toDomain() }.distinctBy { it.id },
        pending = pendingChanges.mapNotNull { it.toDomain(appLimits) },
        limitStarts = limitStarts.toLimitStarts(),
        sharedLimitStarts = sharedLimitStarts.toLimitStarts(),
    )
}

fun TripwireState.toDocument(): RulesDocument = RulesDocument(
    settings = SettingsDto(
        dayStart = rules.dayStart.toString(),
        dayStartChangedAtMs = rules.dayStartChangedAt?.toEpochMilli(),
        theme = theme.name,
        pollIntervalSec = watch.pollIntervalSec,
        blurInSec = watch.blurInSec,
        pauseAudio = pauseAudio,
    ),
    apps = rules.apps.mapValues { (_, l) -> l.toDto() },
    scheduledBlocks = rules.scheduledBlocks.map { it.toDto() },
    manualBlocks = rules.manualBlocks.map { ManualBlockDto(it.id, it.apps.sorted(), it.endsAt.toString(), it.label) },
    focusPresets = focusPresets.map { FocusPresetDto(it.id, it.name, it.minutes, it.apps.sorted(), it.groupIds.sorted()) },
    pendingChanges = pending.map { it.toDto() },
    groups = rules.groups.map { it.toDto() },
    limitStarts = limitStarts.mapValues { (_, m) -> m.mapKeys { it.key.name } },
    sharedLimitStarts = sharedLimitStarts.mapValues { (_, m) -> m.mapKeys { it.key.name } },
)

private fun FocusPresetDto.toDomain(): FocusPreset? {
    if (id.isBlank() || name.isBlank() || minutes !in 1..MAX_MANUAL_MINUTES) return null
    return FocusPreset(id, name, minutes, apps.toSet(), groupIds.toSet())
}

private fun AppLimitsDto.toDomain() = AppLimits(hourlyMin, dailyMin, hourlyOpens)
private fun AppLimits.toDto() = AppLimitsDto(hourlyMin, dailyMin, hourlyOpens)
private fun GroupDto.toDomain() = AppGroup(id, name, apps.toSet(), limits.toDomain(), SharedBudget(sharedHourlyMin, sharedDailyMin))
private fun AppGroup.toDto() = GroupDto(id, name, apps.sorted(), limits.toDto(), sharedBudget.hourlyMin, sharedBudget.dailyMin)

private fun Map<String, Map<String, Long>>.toLimitStarts(): Map<String, Map<LimitField, Long>> =
    mapValues { (_, m) -> m.mapNotNull { (f, ms) -> enumOrNull<LimitField>(f)?.let { it to ms } }.toMap() }
        .filterValues { it.isNotEmpty() }

private fun ScheduledBlockDto.toDomain(): ScheduledBlock? {
    val s = parseTime(start) ?: return null
    val e = parseTime(end) ?: return null
    return ScheduledBlock(id, name, enabled, apps.toSet(), s, e, days.mapNotNull { enumOrNull<DayOfWeek>(it) }.toSet(), groups.toSet())
}

private fun ScheduledBlock.toDto() = ScheduledBlockDto(
    id = id, name = name, enabled = enabled, apps = apps.sorted(),
    start = start.toString(), end = end.toString(), days = days.sorted().map { it.name }, groups = groups.sorted(),
)

private fun PendingChangeDto.toDomain(apps: Map<String, AppLimits>): PendingChange? {
    val at = parseZoned(appliesAt) ?: return null
    return when (this) {
        is PendingChangeDto.Limit -> enumOrNull<LimitField>(field)?.let { f ->
            val current = apps[pkg] ?: AppLimits()
            PendingChange.Limits(pkg, when (f) {
                LimitField.HOURLY_MIN -> current.copy(hourlyMin = value)
                LimitField.DAILY_MIN -> current.copy(dailyMin = value)
                LimitField.HOURLY_OPENS -> current.copy(hourlyOpens = value)
            }, at)
        }
        is PendingChangeDto.Limits -> PendingChange.Limits(pkg, limits.toDomain(), at)
        is PendingChangeDto.Group -> PendingChange.Group(groupId, group?.toDomain(), at)
        is PendingChangeDto.Block -> PendingChange.Block(blockId, block?.toDomain(), at)
        is PendingChangeDto.Watch -> enumOrNull<WatchField>(field)?.let { PendingChange.Watch(it, value, at) }
        is PendingChangeDto.DayStart -> parseTime(value)?.let { PendingChange.DayStart(it, at) }
    }
}

private fun PendingChange.toDto(): PendingChangeDto = when (this) {
    is PendingChange.Limits -> PendingChangeDto.Limits(pkg, limits.toDto(), appliesAt.toString())
    is PendingChange.Group -> PendingChangeDto.Group(groupId, group?.toDto(), appliesAt.toString())
    is PendingChange.Block -> PendingChangeDto.Block(blockId, block?.toDto(), appliesAt.toString())
    is PendingChange.Watch -> PendingChangeDto.Watch(field.name, value, appliesAt.toString())
    is PendingChange.DayStart -> PendingChangeDto.DayStart(value.toString(), appliesAt.toString())
}

private fun parseTime(s: String): LocalTime? = runCatching { LocalTime.parse(s) }.getOrNull()
private fun parseZoned(s: String): ZonedDateTime? = runCatching { ZonedDateTime.parse(s) }.getOrNull()
private inline fun <reified E : Enum<E>> enumOrNull(s: String): E? = enumValues<E>().firstOrNull { it.name == s }
