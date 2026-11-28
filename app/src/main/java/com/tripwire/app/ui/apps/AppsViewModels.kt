package com.tripwire.app.ui.apps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.core.policy.PolicyEngine
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.PendingChange
import com.tripwire.app.core.time.TimeSource
import com.tripwire.app.data.rules.RulesRepository
import com.tripwire.app.data.usage.UsageRepository
import com.tripwire.app.system.AppInfo
import com.tripwire.app.system.InstalledApps
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.ZonedDateTime
import javax.inject.Inject

data class AppRow(val app: AppInfo, val limits: AppLimits?, val blockCount: Int)

@HiltViewModel
class AppsViewModel @Inject constructor(rules: RulesRepository, installed: InstalledApps) : ViewModel() {

    val query = MutableStateFlow("")
    private val apps = flow { emit(installed.blockable()) }

    /** Apps with rules first, then the rest; filtered by the search query. */
    val rows: StateFlow<List<AppRow>?> = combine(apps, rules.state, query) { list, state, q ->
        list.filter { q.isBlank() || it.label.contains(q, ignoreCase = true) }
            .map { app -> AppRow(app, state.rules.apps[app.pkg], state.rules.scheduledBlocks.count { app.pkg in it.apps }) }
            .sortedBy { it.limits == null }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

data class LimitsUi(
    val label: String = "",
    val limits: AppLimits = AppLimits(),
    val blockNames: List<String> = emptyList(),
    val pendingAt: ZonedDateTime? = null,
)

@HiltViewModel
class AppLimitsViewModel @Inject constructor(
    private val rules: RulesRepository,
    private val usage: UsageRepository,
    private val engine: PolicyEngine,
    private val installed: InstalledApps,
    private val time: TimeSource,
) : ViewModel() {

    fun ui(pkg: String): kotlinx.coroutines.flow.Flow<LimitsUi> = rules.state.map { s ->
        LimitsUi(
            label = installed.label(pkg),
            limits = s.rules.apps[pkg] ?: AppLimits(),
            blockNames = s.rules.scheduledBlocks.filter { pkg in it.apps }.map { it.name },
            pendingAt = s.pending.filterIsInstance<PendingChange.Limit>().filter { it.pkg == pkg }.maxOfOrNull { it.appliesAt },
        )
    }

    /** Saves the limits. Returns when a loosening applies, or null if everything applied now. */
    suspend fun save(pkg: String, limits: AppLimits): ZonedDateTime? {
        val state = rules.current()
        val now = time.now()
        usage.refresh(state, now)
        val blocked = engine.decide(state.rules, usage.snapshot(state, pkg, now), pkg, now) is BlockDecision.Blocked
        return rules.edit { s, n -> ChangeGate.setAppLimits(s, pkg, limits, n, appBlocked = blocked) }.appliesAt
    }
}
