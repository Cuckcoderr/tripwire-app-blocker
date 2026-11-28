package com.tripwire.app.data.usage

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import com.tripwire.app.core.usage.UsageEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Source of foreground/background events. Needs the Usage access permission. */
fun interface UsageEventSource {
    /** Events with timestamps in [fromMs, toMs), in time order. Empty without permission. */
    fun events(fromMs: Long, toMs: Long): List<UsageEvent>
}

class AndroidUsageEventSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : UsageEventSource {

    override fun events(fromMs: Long, toMs: Long): List<UsageEvent> {
        if (toMs <= fromMs) return emptyList()
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val result = mutableListOf<UsageEvent>()
        val raw = runCatching { usm.queryEvents(fromMs, toMs) }.getOrNull() ?: return emptyList()
        val e = UsageEvents.Event()
        while (raw.hasNextEvent()) {
            raw.getNextEvent(e)
            val type = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> UsageEvent.Type.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED -> UsageEvent.Type.PAUSED
                SCREEN_NON_INTERACTIVE, KEYGUARD_SHOWN, DEVICE_SHUTDOWN -> UsageEvent.Type.SCREEN_OFF
                else -> null
            } ?: continue
            result += UsageEvent(e.timeStamp, e.packageName, type)
        }
        return result
    }

    private companion object {
        // Framework constants added after API 26; the values are stable.
        const val SCREEN_NON_INTERACTIVE = 16
        const val KEYGUARD_SHOWN = 17
        const val DEVICE_SHUTDOWN = 26
    }
}
