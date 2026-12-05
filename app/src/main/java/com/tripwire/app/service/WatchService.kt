package com.tripwire.app.service

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.core.policy.PolicyEngine
import com.tripwire.app.core.policy.ScheduleEvaluator
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.time.TimeSource
import com.tripwire.app.data.rules.RulesRepository
import com.tripwire.app.data.usage.UsageRepository
import com.tripwire.app.enforce.BlockEnforcer
import com.tripwire.app.system.InstalledApps
import com.tripwire.app.system.InteractiveDisplay
import com.tripwire.app.system.Permissions
import com.tripwire.app.ui.common.BlockText
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.ZonedDateTime
import javax.inject.Inject

/**
 * Foreground service that runs the watch loop: every check interval (default 5 s) while the
 * screen is on, read new usage events, ask the policy engine about active apps, and start
 * the blur if one is blocked. Sleeps while the screen is off and when nothing is guarded.
 */
@AndroidEntryPoint
class WatchService : LifecycleService() {

    @Inject lateinit var rules: RulesRepository
    @Inject lateinit var usage: UsageRepository
    @Inject lateinit var engine: PolicyEngine
    @Inject lateinit var enforcer: BlockEnforcer
    @Inject lateinit var time: TimeSource
    @Inject lateinit var display: InteractiveDisplay
    @Inject lateinit var installed: InstalledApps

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastText: String? = null

    private data class BlockedApp(val pkg: String, val decision: BlockDecision.Blocked)

    override fun onCreate() {
        super.onCreate()
        WatchNotifications.ensureChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, WatchNotifications.ID_WATCHER, WatchNotifications.watcher(this, "Starting protection"), type)

        _running.value = true
        ProtectionHealth.startRefused.value = false
        WatchNotifications.clearRestore(this)

        enforcer.onCheckNow = { wake.trySend(Unit) }
        lifecycleScope.launch { rules.state.collect { wake.trySend(Unit) } }
        lifecycleScope.launch {
            display.changes.collect { on ->
                if (!on) {
                    enforcer.cancel()
                    usage.onDisplayOff(time.now())
                }
                wake.trySend(Unit)
            }
        }
        lifecycleScope.launch(Dispatchers.Default) { loop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onDestroy() {
        _running.value = false
        enforcer.onCheckNow = null
        enforcer.cancel()
        super.onDestroy()
    }

    private suspend fun loop() {
        val neverBlockable = installed.neverBlockable()
        while (lifecycleScope.isActive) {
            if (!display.isOn()) {
                wake.receive()
                continue
            }
            if (!Permissions.hasRequired(this)) {
                // A permission was revoked: stop cleanly and ask the user to restore it.
                WatchNotifications.showRestore(this)
                withContext(Dispatchers.Main) { stopSelf() }
                return
            }
            val state = rules.current()
            val guarded = state.guardedApps
            val now = time.now()
            if (guarded.isEmpty()) {
                // E.g. the last manual block ended: a covered app is uncovered the usual way.
                onMain { enforcer.releaseAll() }
                setText("No apps guarded")
                wake.receive() // wait for a rule change or screen event
                continue
            }

            usage.refresh(state, now)
            if (!display.isOn()) continue
            val activeApps = usage.activePackages
            val coveredApp = enforcer.activePackage
            var nextMs = state.watch.pollInterval.toMillis()
            var blockedApp: BlockedApp? = null
            fun checkAt(at: ZonedDateTime?) {
                if (at != null) nextMs = minOf(nextMs, Duration.between(now, at).toMillis().coerceAtLeast(MIN_WAIT_MS))
            }
            for (pkg in activeApps) {
                if (pkg !in guarded || pkg in neverBlockable) continue
                when (val d = engine.decide(state.rules, usage.snapshot(state, pkg, now), pkg, now)) {
                    is BlockDecision.Blocked -> {
                        checkAt(d.until)
                        if (blockedApp == null || pkg == coveredApp) blockedApp = BlockedApp(pkg, d)
                    }
                    is BlockDecision.Allowed -> checkAt(d.nextCheckAt)
                }
            }
            val selected = blockedApp
            val onArrival = selected != null && usage.blockedOnArrival(state, selected.pkg, now)
            onMain {
                if (!display.isOn()) return@onMain
                if (activeApps != usage.activePackages) {
                    wake.trySend(Unit)
                    return@onMain
                }
                enforcer.onActiveApps(activeApps)
                if (selected == null) enforcer.releaseAll()
                else enforcer.enforce(lifecycleScope, selected.pkg, selected.decision, state.watch.blurIn, state.pauseAudio, onArrival)
            }
            // While an app is covered, notice quickly when the user leaves it or the block ends.
            if (enforcer.isActive) nextMs = minOf(nextMs, COVERED_TICK_MS)
            setText(statusText(state, now))
            withTimeoutOrNull(nextMs) { wake.receive() }
        }
    }

    private fun statusText(state: TripwireState, now: ZonedDateTime): String {
        val active = state.rules.scheduledBlocks
            .filter { it.enabled }
            .mapNotNull { b -> ScheduleEvaluator.activeUntil(b, now)?.let { b.name to it } }
            .maxByOrNull { it.second.toInstant() }
        if (active != null) return "${active.first} block until ${BlockText.time(active.second)}"
        state.rules.manualBlocks.maxByOrNull { it.endsAt.toInstant() }?.let { return "Manual block until ${BlockText.time(it.endsAt)}" }
        val n = state.guardedApps.size
        return if (n == 1) "Guarding 1 app" else "Guarding $n apps"
    }

    private fun setText(text: String) {
        if (text == lastText) return
        lastText = text
        WatchNotifications.update(this, text)
    }

    private suspend fun onMain(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    companion object {
        private const val MIN_WAIT_MS = 250L
        private const val COVERED_TICK_MS = 400L

        private val _running = MutableStateFlow(false)

        /** Whether the watcher is running in this process. */
        val running: StateFlow<Boolean> = _running.asStateFlow()

        /** Starts the watcher if blocking can work. Returns false if Android refused. */
        fun start(context: Context): Boolean {
            if (!Permissions.hasRequired(context)) return false
            return try {
                ContextCompat.startForegroundService(context, Intent(context, WatchService::class.java))
                true
            } catch (e: IllegalStateException) {
                // Background start refused (ForegroundServiceStartNotAllowedException on 12+).
                ProtectionHealth.startRefused.value = true
                WatchNotifications.showRestore(context)
                false
            } catch (e: SecurityException) {
                ProtectionHealth.startRefused.value = true
                WatchNotifications.showRestore(context)
                false
            }
        }
    }
}
