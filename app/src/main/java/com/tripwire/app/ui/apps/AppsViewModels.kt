package com.tripwire.app.ui.apps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.core.policy.PolicyEngine
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.PendingChange
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.time.TimeSource
import com.tripwire.app.data.rules.RulesRepository
import com.tripwire.app.data.usage.UsageRepository
import com.tripwire.app.system.AppInfo
import com.tripwire.app.system.InstalledApps
import com.tripwire.app.ui.common.searchApps
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject

data class AppRow(
    val app: AppInfo,
    /** The app's own limits, or null. */
    val own: AppLimits?,
    /** What its groups would allow, or null if none of its groups set limits. */
    val fromGroups: AppLimits?,
    val groupNames: List<String>,
    val blockCount: Int,
    val sharedGroupNames: List<String>,
)

data class GroupRow(val group: AppGroup, val pendingAt: ZonedDateTime?)

@HiltViewModel
class AppsViewModel @Inject constructor(rules: RulesRepository, installed: InstalledApps) : ViewModel() {

    val query = MutableStateFlow("")
    private val apps = flow { emit(installed.blockable()) }

    /** Apps with limits (own or from a group) first, then the rest; narrowed by the search. */
    val rows: StateFlow<List<AppRow>?> = combine(apps, rules.state, query) { list, state, q ->
        searchApps(list, q).map { app ->
            AppRow(
                app = app,
                own = state.rules.apps[app.pkg],
                fromGroups = state.rules.groupLimitsFor(app.pkg),
                groupNames = state.rules.groups.filter { app.pkg in it.apps && !it.limits.isEmpty }.map { it.name },
                blockCount = state.rules.scheduledBlocks.count { app.pkg in state.rules.appsOf(it) },
                sharedGroupNames = state.rules.sharedGroupsFor(app.pkg).map { it.name },
            )
        }.sortedBy { it.own == null && it.fromGroups == null && it.sharedGroupNames.isEmpty() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val groups: StateFlow<List<GroupRow>> = rules.state.map { s ->
        s.rules.groups.sortedBy { it.name.lowercase() }.map { g ->
            GroupRow(g, s.pending.filterIsInstance<PendingChange.Group>().firstOrNull { it.groupId == g.id }?.appliesAt)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

data class LimitsUi(
    val label: String = "",
    val own: AppLimits = AppLimits(),
    /** A looser setting waiting for the next day start, and when it applies. */
    val pending: AppLimits? = null,
    val pendingAt: ZonedDateTime? = null,
    val groupLimits: AppLimits? = null,
    val groupNames: List<String> = emptyList(),
    val blockNames: List<String> = emptyList(),
    val sharedGroups: List<AppGroup> = emptyList(),
)

@HiltViewModel
class AppLimitsViewModel @Inject constructor(
    private val rules: RulesRepository,
    private val usage: UsageRepository,
    private val engine: PolicyEngine,
    private val installed: InstalledApps,
    private val time: TimeSource,
) : ViewModel() {

    fun ui(pkg: String): Flow<LimitsUi> = rules.state.map { s ->
        val waiting = s.pending.filterIsInstance<PendingChange.Limits>().firstOrNull { it.pkg == pkg }
        LimitsUi(
            label = installed.label(pkg),
            own = s.rules.apps[pkg] ?: AppLimits(),
            pending = waiting?.limits,
            pendingAt = waiting?.appliesAt,
            groupLimits = s.rules.groupLimitsFor(pkg),
            groupNames = s.rules.groups.filter { pkg in it.apps && !it.limits.isEmpty }.map { it.name },
            blockNames = s.rules.scheduledBlocks.filter { pkg in s.rules.appsOf(it) }.map { it.name },
            sharedGroups = s.rules.sharedGroupsFor(pkg),
        )
    }

    /** Saves the limits. Returns when a loosening applies, or null if everything applied now. */
    suspend fun save(pkg: String, limits: AppLimits): ZonedDateTime? {
        val blocked = blockedNow(rules.current(), setOf(pkg), usage, engine, time)
        return rules.edit { s, n -> ChangeGate.setAppLimits(s, pkg, limits, n, appBlocked = pkg in blocked) }.appliesAt
    }
}

@HiltViewModel
class GroupViewModel @Inject constructor(
    private val rules: RulesRepository,
    private val usage: UsageRepository,
    private val engine: PolicyEngine,
    private val installed: InstalledApps,
    private val time: TimeSource,
) : ViewModel() {

    suspend fun apps(): List<AppInfo> = installed.blockable()

    /** The group to edit, or a new empty one. */
    suspend fun load(groupId: String?): AppGroup {
        val s = rules.state.first()
        groupId?.let { id -> s.rules.groups.firstOrNull { it.id == id }?.let { g ->
            // Show what the user last asked for, even if part of it is still waiting.
            return s.pending.filterIsInstance<PendingChange.Group>().firstOrNull { it.groupId == id }?.group ?: g
        } }
        return AppGroup(UUID.randomUUID().toString(), "", emptySet())
    }

    fun pendingAt(groupId: String): Flow<ZonedDateTime?> =
        rules.state.map { s -> s.pending.filterIsInstance<PendingChange.Group>().firstOrNull { it.groupId == groupId }?.appliesAt }

    suspend fun canCreate(): Boolean = rules.state.first().rules.groups.size < ChangeGate.MAX_GROUPS

    /** Saves the group. Returns when a loosening applies, or null if everything applied now. */
    suspend fun save(group: AppGroup): ZonedDateTime? {
        val state = rules.current()
        val old = state.rules.groups.firstOrNull { it.id == group.id }
        val blocked = blockedNow(state, old?.apps.orEmpty(), usage, engine, time)
        val named = group.copy(name = group.name.trim().ifEmpty { "Group" })
        return rules.edit { s, now -> ChangeGate.saveGroup(s, named, now, blocked) }.appliesAt
    }

    suspend fun delete(groupId: String): ZonedDateTime? {
        val state = rules.current()
        val old = state.rules.groups.firstOrNull { it.id == groupId } ?: return null
        val blocked = blockedNow(state, old.apps, usage, engine, time)
        return rules.edit { s, now -> ChangeGate.deleteGroup(s, groupId, now, blocked) }.appliesAt
    }
}

/** Which of [apps] are blocked right now. */
private suspend fun blockedNow(
    state: TripwireState,
    apps: Set<String>,
    usage: UsageRepository,
    engine: PolicyEngine,
    time: TimeSource,
): Set<String> {
    if (apps.isEmpty()) return emptySet()
    val now = time.now()
    usage.refresh(state, now)
    return apps.filterTo(mutableSetOf()) { engine.decide(state.rules, usage.snapshot(state, it, now), it, now) is BlockDecision.Blocked }
}
