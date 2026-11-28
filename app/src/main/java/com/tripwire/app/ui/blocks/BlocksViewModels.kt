package com.tripwire.app.ui.blocks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.policy.ScheduleEvaluator
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.policy.ScheduledBlockValidator
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.PendingChange
import com.tripwire.app.core.time.TimeSource
import com.tripwire.app.data.rules.RulesRepository
import com.tripwire.app.system.AppInfo
import com.tripwire.app.system.InstalledApps
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject

data class BlockCard(
    val block: ScheduledBlock,
    val activeUntil: ZonedDateTime?,
    val pendingAt: ZonedDateTime?,
    /** Every app covered, including those of its groups. */
    val apps: List<String>,
    val groupNames: List<String>,
)

/** Starting points offered when adding a block. */
enum class BlockTemplate(val label: String, val start: LocalTime, val end: LocalTime, val days: Set<DayOfWeek>) {
    WORK("Work", LocalTime.of(9, 0), LocalTime.of(18, 0), WEEKDAYS),
    STUDY("Study", LocalTime.of(17, 0), LocalTime.of(21, 0), WEEKDAYS),
    BEDTIME("Bedtime", LocalTime.of(23, 0), LocalTime.of(7, 0), DayOfWeek.entries.toSet()),
    CUSTOM("", LocalTime.of(9, 0), LocalTime.of(10, 0), WEEKDAYS),
}

private val WEEKDAYS get() = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

@HiltViewModel
class BlocksViewModel @Inject constructor(private val rules: RulesRepository, private val time: TimeSource) : ViewModel() {

    val cards: StateFlow<List<BlockCard>?> = rules.state.map { s ->
        val now = time.now()
        s.rules.scheduledBlocks.map { b ->
            BlockCard(
                block = b,
                activeUntil = if (b.enabled) ScheduleEvaluator.activeUntil(b, now) else null,
                pendingAt = s.pending.filterIsInstance<PendingChange.Block>().firstOrNull { it.blockId == b.id }?.appliesAt,
                apps = s.rules.appsOf(b).sorted(),
                groupNames = s.rules.groups.filter { it.id in b.groups }.map { it.name },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { rules.edit { s, now -> ChangeGate.setBlockEnabled(s, id, enabled, now) } }
    }

    companion object {
        const val MAX_BLOCKS = 20
    }
}

@HiltViewModel
class EditBlockViewModel @Inject constructor(private val rules: RulesRepository, private val installed: InstalledApps) : ViewModel() {

    suspend fun apps(): List<AppInfo> = installed.blockable()

    suspend fun groups(): List<AppGroup> = rules.state.first().rules.groups.sortedBy { it.name.lowercase() }

    suspend fun load(blockId: String?, template: String?): ScheduledBlock {
        blockId?.let { id -> rules.state.first().rules.scheduledBlocks.firstOrNull { it.id == id }?.let { return it } }
        val t = BlockTemplate.entries.firstOrNull { it.name == template } ?: BlockTemplate.CUSTOM
        return ScheduledBlock(UUID.randomUUID().toString(), t.label, true, emptySet(), t.start, t.end, t.days)
    }

    suspend fun blockCount(): Int = rules.state.first().rules.scheduledBlocks.size

    fun validate(block: ScheduledBlock): ScheduledBlockValidator.Result = ScheduledBlockValidator.validate(block)

    /** Saves the block. Returns when the change fully applies, or null if it applied now. */
    suspend fun save(block: ScheduledBlock): ZonedDateTime? =
        rules.edit { s, now -> ChangeGate.saveBlock(s, block.copy(name = block.name.trim().ifEmpty { "Block" }), now) }.appliesAt

    suspend fun delete(blockId: String): ZonedDateTime? = rules.edit { s, now -> ChangeGate.deleteBlock(s, blockId, now) }.appliesAt
}
