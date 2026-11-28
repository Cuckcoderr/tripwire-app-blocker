package com.tripwire.app.core.time

import java.time.ZonedDateTime
import javax.inject.Inject

/** Current time in the device's current zone. Read on every call so zone changes apply at once. */
fun interface TimeSource {
    fun now(): ZonedDateTime
}

class SystemTimeSource @Inject constructor() : TimeSource {
    override fun now(): ZonedDateTime = ZonedDateTime.now()
}
