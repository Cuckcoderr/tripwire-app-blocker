package com.tripwire.app.ui.status

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.core.policy.ManualBlock
import com.tripwire.app.core.policy.PolicyEngine
import com.tripwire.app.core.policy.ScheduleEvaluator
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.time.TimeSource
import com.tripwire.app.data.rules.RulesRepository
import com.tripwire.app.data.usage.UsageRepository
import com.tripwire.app.service.WatchService
import com.tripwire.app.system.AppInfo
import com.tripwire.app.system.InstalledApps
import com.tripwire.app.system.InteractiveDisplay
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject

data class AppStatus(val pkg: String, val label: String, val decision: BlockDecision)

data class ActiveBlock(val title: String, val apps: List<String>, val endsAt: ZonedDateTime)

data class StatusUi(
    val loading: Boolean = true,
    val protectionOn: Boolean = true,
    val activeBlocks: List<ActiveBlock> = emptyList(),
    val apps: List<AppStatus> = emptyList(),
    val groups: List<AppGroup> = emptyList(),
    val now: ZonedDateTime = ZonedDateTime.now(),
)

@HiltViewModel
class StatusViewModel @Inject constructor(
    private val rules: RulesRepository,
    private val usage: UsageRepository,
    private val engine: PolicyEngine,
    private val installed: InstalledApps,
    private val time: TimeSource,
    display: InteractiveDisplay,
) : ViewModel() {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ticker = display.changes.flatMapLatest { on ->
        if (on) flow { while (true) { emit(Unit); delay(TICK_MS) } } else emptyFlow()
    }

    val ui: StateFlow<StatusUi> = combine(rules.state, ticker, WatchService.running) { _, _, running -> build(running) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatusUi())

    /** Apps that can be chosen for a manual block. */
    suspend fun blockableApps(): List<AppInfo> = installed.blockable()

    fun startManualBlock(apps: Set<String>, minutes: Int) {
        if (apps.isEmpty() || minutes <= 0) return
        viewModelScope.launch {
            rules.edit { s, now -> ChangeGate.addManualBlock(s, ManualBlock(UUID.randomUUID().toString(), apps, now.plusMinutes(minutes.toLong()))) }
        }
    }

    private suspend fun build(running: Boolean): StatusUi {
        val state: TripwireState = rules.current()
        val now = time.now()
        usage.refresh(state, now)
        val apps = state.guardedApps.map { pkg ->
            AppStatus(pkg, installed.label(pkg), engine.decide(state.rules, usage.snapshot(state, pkg, now), pkg, now))
        }.sortedWith(compareBy({ it.decision is BlockDecision.Allowed }, { it.label.lowercase() }))

        val active = buildList {
            state.rules.scheduledBlocks.filter { it.enabled }.forEach { b ->
                ScheduleEvaluator.activeUntil(b, now)?.let { add(ActiveBlock("${b.name} block", state.rules.appsOf(b).toList(), it)) }
            }
            state.rules.manualBlocks.forEach { add(ActiveBlock("Manual block", it.apps.toList(), it.endsAt)) }
        }.sortedBy { it.endsAt.toInstant() }

        return StatusUi(
            loading = false,
            protectionOn = running,
            activeBlocks = active,
            apps = apps,
            groups = state.rules.groups.sortedBy { it.name.lowercase() },
            now = now,
        )
    }

    private companion object {
        const val TICK_MS = 10_000L
    }
}
