package com.tripwire.app.data.usage

import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.core.policy.PolicyEngine
import com.tripwire.app.core.policy.TimeWindows
import com.tripwire.app.core.policy.UsageSnapshot
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.usage.UsageEvent
import com.tripwire.app.core.usage.UsageLedger
import com.tripwire.app.data.db.KvEntity
import com.tripwire.app.data.db.OpenEventEntity
import com.tripwire.app.data.db.UsageDao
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
    private var lastDisplayOff = Long.MIN_VALUE

    /** Apps whose activities appear resumed after the last successful [refresh]. */
    @Volatile var activePackages: List<String> = emptyList()
        private set

    suspend fun onDisplayOff(now: ZonedDateTime) = mutex.withLock {
        lastDisplayOff = now.toInstant().toEpochMilli()
        activePackages = emptyList()
    }

    /** Reads events up to [now] and updates usage. Cheap to call often. */
    suspend fun refresh(state: TripwireState, now: ZonedDateTime) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!display.isOn()) return@withContext
            val nowMs = now.toInstant().toEpochMilli()
            val l = ledger ?: init(state, now).also { ledger = it }
            if (nowMs < lastQueryEnd) {
                activePackages = emptyList()
                return@withContext
            }
            val guarded = state.guardedApps
            val newOpens = mutableListOf<OpenEventEntity>()

            // Null: the query was skipped or unavailable, so keep the cursor and retry later.
            val observed = source.events(lastQueryEnd, nowMs)
            if (!display.isOn()) return@withContext
            val events = observed?.let { withDisplayBoundary(it, nowMs) }
            for (event in events.orEmpty()) {
                l.process(
                    event,
                    isGuarded = { it in guarded },
                    canCount = event.ts >= countedThrough,
                    isBlockedAt = { pkg, ts -> isBlocked(l, state, pkg, ts, now) },
                )?.let { newOpens += OpenEventEntity(pkg = event.pkg!!, ts = it) }
            }
            if (events != null) {
                lastQueryEnd = nowMs
                countedThrough = maxOf(countedThrough, nowMs)
            }
            activePackages = if (events != null) l.activePackages else emptyList()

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

    /**
     * Whether [pkg] was already blocked when it last became active, as of the
     * last [refresh]. False means it was allowed then: the limit ran out or a block started while
     * it was in use.
     */
    suspend fun blockedOnArrival(state: TripwireState, pkg: String, now: ZonedDateTime): Boolean = mutex.withLock {
        val l = ledger ?: return@withLock true
        val since = l.activeSince(pkg) ?: return@withLock true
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

    /** Replay a display-off boundary if the usage history missed it. */
    private fun withDisplayBoundary(events: List<UsageEvent>, nowMs: Long): List<UsageEvent> {
        val off = lastDisplayOff
        if (off !in lastQueryEnd until nowMs) return events
        val observedWindow = (off - DISPLAY_EVENT_SLOP_MS)..(off + DISPLAY_EVENT_SLOP_MS)
        if (events.any { it.type == UsageEvent.Type.SCREEN_OFF && it.ts in observedWindow }) return events
        return (events + UsageEvent(off, null, UsageEvent.Type.SCREEN_OFF)).sortedBy(UsageEvent::ts)
    }

    /** Usage that counts: a limit set during the hour or day ignores use from before it was set. */
    private fun snapshotOf(l: UsageLedger, state: TripwireState, pkg: String, now: ZonedDateTime): UsageSnapshot {
        val hourStart = TimeWindows.hourStart(now).toInstant().toEpochMilli()
        val dayStart = TimeWindows.dayStart(now, state.rules.dayStart, state.rules.dayStartChangedAt).toInstant().toEpochMilli()
        val starts = state.limitStarts[pkg].orEmpty()
        fun from(windowStart: Long, field: LimitField) = maxOf(windowStart, starts[field] ?: windowStart)
        val nowMs = now.toInstant().toEpochMilli()
        val snapshot = l.snapshot(
            pkg,
            nowMs = nowMs,
            hourFromMs = from(hourStart, LimitField.HOURLY_MIN),
            dayFromMs = from(dayStart, LimitField.DAILY_MIN),
            opensFromMs = from(hourStart, LimitField.HOURLY_OPENS),
        )
        val sharedGroups = state.rules.sharedGroupsFor(pkg)
        if (sharedGroups.isEmpty()) return snapshot
        return snapshot.copy(sharedUsage = sharedGroups.associate { group ->
            val groupStarts = state.sharedLimitStarts[group.id].orEmpty()
            group.id to l.groupUsage(
                group.apps, nowMs,
                hourFromMs = maxOf(hourStart, groupStarts[LimitField.HOURLY_MIN] ?: hourStart),
                dayFromMs = maxOf(dayStart, groupStarts[LimitField.DAILY_MIN] ?: dayStart),
            )
        })
    }

    private companion object {
        const val KEY_COUNTED_THROUGH = "opens_counted_through"
        const val KEEP_MS = 2 * 24 * 60 * 60 * 1000L
        const val SAVE_COUNTER_EVERY_MS = 60_000L
        const val PRUNE_EVERY_MS = 60 * 60 * 1000L
        const val DISPLAY_EVENT_SLOP_MS = 1_000L
    }
}
