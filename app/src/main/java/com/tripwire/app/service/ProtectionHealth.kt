package com.tripwire.app.service

import kotlinx.coroutines.flow.MutableStateFlow

/** In-process diagnostics. No package names or screen information are recorded. */
object ProtectionHealth {
    val startRefused = MutableStateFlow(false)
    val usageUnavailable = MutableStateFlow(false)
    val overlayRefused = MutableStateFlow(false)
}
