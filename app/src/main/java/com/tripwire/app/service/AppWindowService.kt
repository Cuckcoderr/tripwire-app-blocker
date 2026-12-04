package com.tripwire.app.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.tripwire.app.system.InteractiveDisplay
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

data class AppWindow(val id: Int, val pkg: String, val bounds: Rect, val pictureInPicture: Boolean)

/** Publishes package identities and bounds only. The system owns the user's opt-in. */
@AndroidEntryPoint
class AppWindowService : AccessibilityService() {
    @Inject lateinit var display: InteractiveDisplay

    @Suppress("DEPRECATION")
    fun readWindows() {
        if (connection.value !== this || !display.isOn()) return
        appWindows.value = windows.asReversed().mapNotNull { window ->
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@mapNotNull null
            // API 33+ lets us request the root without prefetching any other nodes.
            val root = if (Build.VERSION.SDK_INT >= 33) window.getRoot(0) else window.root
            val pkg = root?.packageName?.toString()
            if (Build.VERSION.SDK_INT < 33) root?.recycle()
            val bounds = Rect().also(window::getBoundsInScreen)
            if (pkg == null || pkg == packageName || bounds.isEmpty) return@mapNotNull null
            AppWindow(window.id, pkg, bounds, window.isInPictureInPictureMode)
        }
    }

    override fun onServiceConnected() {
        connection.value = this
        readWindows()
        if (!WatchService.running.value) WatchService.start(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = readWindows()
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (connection.value === this) {
            connection.value = null
            appWindows.value = null
        }
        super.onDestroy()
    }

    companion object {
        private val connection = MutableStateFlow<AppWindowService?>(null)
        val connected = connection.asStateFlow()
        private val appWindows = MutableStateFlow<List<AppWindow>?>(null)
        val visible = appWindows.asStateFlow()
    }
}
