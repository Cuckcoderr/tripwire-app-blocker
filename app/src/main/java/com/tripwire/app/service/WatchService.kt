package com.tripwire.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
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
import com.tripwire.app.system.Permissions
import com.tripwire.app.ui.common.BlockText
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.ZonedDateTime
import javax.inject.Inject

/**
 * Foreground service that runs the watch loop: every check interval (default 5 s) while the
 * screen is on, read new usage events, ask the policy engine about the app in front, and start
 * the blur if it's blocked. Sleeps while the screen is off and when nothing is guarded.
 */
@AndroidEntryPoint
class WatchService : LifecycleService() {

    @Inject lateinit var rules: RulesRepository
    @Inject lateinit var usage: UsageRepository
    @Inject lateinit var engine: PolicyEngine
    @Inject lateinit var enforcer: BlockEnforcer
    @Inject lateinit var time: TimeSource

    private val screenOn = MutableStateFlow(true)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastText: String? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn.value = intent.action == Intent.ACTION_SCREEN_ON
            wake.trySend(Unit)
        }
    }

    override fun onCreate() {
        super.onCreate()
        WatchNotifications.ensureChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, WatchNotifications.ID_WATCHER, WatchNotifications.watcher(this, "Starting protection"), type)

        screenOn.value = getSystemService(PowerManager::class.java)?.isInteractive != false
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        _running.value = true
        WatchNotifications.clearRestore(this)

        enforcer.onCheckNow = { wake.trySend(Unit) }
        lifecycleScope.launch { rules.state.collect { wake.trySend(Unit) } }
        lifecycleScope.launch(Dispatchers.Default) { loop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onDestroy() {
        _running.value = false
        runCatching { unregisterReceiver(screenReceiver) }
        enforcer.onCheckNow = null
        enforcer.cancel()
        super.onDestroy()
    }

    private suspend fun loop() {
        while (lifecycleScope.isActive) {
            if (!Permissions.hasRequired(this)) {
                // A permission was revoked: stop cleanly and ask the user to restore it.
                WatchNotifications.showRestore(this)
                withContext(Dispatchers.Main) { stopSelf() }
                return
            }
            if (!screenOn.value) {
                onMain { enforcer.cancel() }
                screenOn.first { it }
                continue
            }

            val state = rules.current()
            val now = time.now()
            if (state.hasNothingToGuard) {
                // E.g. the last manual block ended: a covered app is uncovered the usual way.
                onMain { enforcer.releaseAll() }
                setText("No apps guarded")
                wake.receive() // wait for a rule change or screen event
                continue
            }

            usage.refresh(state, now)
            val fg = usage.foreground
            onMain { enforcer.onForeground(fg) }

            var nextMs = state.watch.pollInterval.toMillis()
            if (fg != null && fg in state.guardedApps) {
                when (val d = engine.decide(state.rules, usage.snapshot(state, fg, now), fg, now)) {
                    is BlockDecision.Blocked -> {
                        val onArrival = usage.blockedOnArrival(state, fg, now)
                        onMain { enforcer.enforce(lifecycleScope, fg, d, state.watch.blurIn, state.pauseAudio, onArrival) }
                    }
                    is BlockDecision.Allowed -> {
                        onMain { enforcer.onAllowed(fg) }
                        d.nextCheckAt?.let {
                            // Check again exactly when a limit runs out or a block starts.
                            nextMs = minOf(nextMs, Duration.between(now, it).toMillis().coerceAtLeast(MIN_WAIT_MS))
                        }
                    }
                }
            } else if (fg != null) {
                // No rules left for the app in front (its manual block ended and was removed): allowed.
                onMain { enforcer.onAllowed(fg) }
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
                WatchNotifications.showRestore(context)
                false
            } catch (e: SecurityException) {
                WatchNotifications.showRestore(context)
                false
            }
        }
    }
}
