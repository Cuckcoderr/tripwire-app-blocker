package com.tripwire.app.data.usage

import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.core.policy.PolicyEngine
import com.tripwire.app.core.policy.TimeWindows
import com.tripwire.app.core.policy.UsageSnapshot
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.usage.UsageLedger
import com.tripwire.app.data.db.KvEntity
import com.tripwire.app.data.db.OpenEventEntity
import com.tripwire.app.data.db.UsageDao
import com.tripwire.app.service.AppWindowService
import com.tripwire.app.system.InteractiveDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps per-app usage up to date by reading usage events incrementally. Shared by the
 * watcher and the UI; all access is serialised.
 */
@Singleton
class UsageRepository @Inject constructor(
    private val source: UsageEventSource,
    private val dao: UsageDao,
    private val engine: PolicyEngine,
    private val display: InteractiveDisplay,
) {
    private val mutex = Mutex()
    private var ledger: UsageLedger? = null
    private var lastQueryEnd = 0L
    private var countedThrough = 0L
    private var lastSavedCounter = 0L
    private var lastPrune = 0L
    private var usingWindows = false

    /** The app in front after the last [refresh], or null. */
    @Volatile var foreground: String? = null
        private set

    /** Reads events up to [now] and updates usage. Cheap to call often. */
    suspend fun refresh(state: TripwireState, now: ZonedDateTime) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!display.isOn()) return@withContext
            val nowMs = now.toInstant().toEpochMilli()
            val l = ledger ?: init(state, now).also { ledger = it }
            if (nowMs < lastQueryEnd) return@withContext
            val guarded = state.guardedApps
            val visible = AppWindowService.visible.value?.mapTo(mutableSetOf()) { it.pkg }
            val newOpens = mutableListOf<OpenEventEntity>()

            // Null: the query was skipped or unavailable, so keep the cursor and retry later.
            val events = source.events(lastQueryEnd, nowMs)
            if (!display.isOn()) return@withContext
            for (event in events.orEmpty()) {
                l.process(
                    event,
                    isGuarded = { it in guarded },
                    canCount = event.ts >= countedThrough,
                    isBlockedAt = { pkg, ts -> isBlocked(l, state, pkg, ts, now) },
                    trackForeground = !usingWindows,
                )?.let { newOpens += OpenEventEntity(pkg = event.pkg!!, ts = it) }
            }
            if (visible != null || usingWindows) {
                l.updateVisible(visible ?: setOfNotNull(l.current), nowMs, { it in guarded }) { pkg, ts ->
                    isBlocked(l, state, pkg, ts, now)
                }.forEach { pkg -> newOpens += OpenEventEntity(pkg = pkg, ts = nowMs) }
            }
            usingWindows = visible != null
            if (events != null) {
                lastQueryEnd = nowMs
                countedThrough = maxOf(countedThrough, nowMs)
            }
            foreground = l.current.takeIf { events != null }

            if (newOpens.isNotEmpty()) dao.insertOpens(newOpens)
            if (newOpens.isNotEmpty() || nowMs - lastSavedCounter > SAVE_COUNTER_EVERY_MS) {
                dao.putLong(KvEntity(KEY_COUNTED_THROUGH, countedThrough))
                lastSavedCounter = nowMs
            }
            if (nowMs - lastPrune > PRUNE_EVERY_MS) {
                l.prune(nowMs - KEEP_MS)
                dao.deleteOpensBefore(nowMs - KEEP_MS)
                lastPrune = nowMs
            }
        }
    }

    suspend fun onDisplayOff(now: ZonedDateTime): Unit = mutex.withLock {
        if (usingWindows) ledger?.updateVisible(emptySet(), now.toInstant().toEpochMilli(), { false }) { _, _ -> false }
    }

    /**
     * Whether [pkg], the app in front, was already blocked when it came to the front, as of the
     * last [refresh]. False means it was allowed then: the limit ran out or a block started while
     * it was in use.
     */
    suspend fun blockedOnArrival(state: TripwireState, pkg: String, now: ZonedDateTime): Boolean = mutex.withLock {
        val l = ledger ?: return@withLock true
        val since = l.visibleSince(pkg) ?: return@withLock true
        isBlocked(l, state, pkg, since, now)
    }

    /** Usage of [pkg] at [now], as of the last [refresh]. */
    suspend fun snapshot(state: TripwireState, pkg: String, now: ZonedDateTime): UsageSnapshot = mutex.withLock {
        snapshotOf(ledger ?: return@withLock UsageSnapshot(pkg, 0, 0, 0), state, pkg, now)
    }

    private suspend fun init(state: TripwireState, now: ZonedDateTime): UsageLedger {
        val l = UsageLedger()
        val nowMs = now.toInstant().toEpochMilli()
        dao.opensSince(nowMs - KEEP_MS).groupBy { it.pkg }.forEach { (pkg, list) -> l.restoreOpens(pkg, list.map { it.ts }) }
        // Opens before this point were counted by an earlier run; first run ever counts from now.
        countedThrough = dao.getLong(KEY_COUNTED_THROUGH) ?: nowMs
        // Replay from an hour before today's day start to rebuild sessions and who is in front.
        lastQueryEnd = TimeWindows.dayStart(now, state.rules.dayStart, state.rules.dayStartChangedAt)
            .minusHours(1).toInstant().toEpochMilli()
        return l
    }

    private fun isBlocked(l: UsageLedger, state: TripwireState, pkg: String, ts: Long, now: ZonedDateTime): Boolean {
        val at = Instant.ofEpochMilli(ts).atZone(now.zone)
        return engine.decide(state.rules, snapshotOf(l, state, pkg, at), pkg, at) is BlockDecision.Blocked
    }

    /** Usage that counts: a limit set during the hour or day ignores use from before it was set. */
    private fun snapshotOf(l: UsageLedger, state: TripwireState, pkg: String, now: ZonedDateTime): UsageSnapshot {
        val hourStart = TimeWindows.hourStart(now).toInstant().toEpochMilli()
        val dayStart = TimeWindows.dayStart(now, state.rules.dayStart, state.rules.dayStartChangedAt).toInstant().toEpochMilli()
        val starts = state.limitStarts[pkg].orEmpty()
        fun from(windowStart: Long, field: LimitField) = maxOf(windowStart, starts[field] ?: windowStart)
        return l.snapshot(
            pkg,
            nowMs = now.toInstant().toEpochMilli(),
            hourFromMs = from(hourStart, LimitField.HOURLY_MIN),
            dayFromMs = from(dayStart, LimitField.DAILY_MIN),
            opensFromMs = from(hourStart, LimitField.HOURLY_OPENS),
        )
    }

    private companion object {
        const val KEY_COUNTED_THROUGH = "opens_counted_through"
        const val KEEP_MS = 2 * 24 * 60 * 60 * 1000L
        const val SAVE_COUNTER_EVERY_MS = 60_000L
        const val PRUNE_EVERY_MS = 60 * 60 * 1000L
    }
}
