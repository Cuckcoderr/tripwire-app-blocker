package com.tripwire.app.enforce

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.tripwire.app.service.AppWindow
import com.tripwire.app.service.AppWindowService
import com.tripwire.app.service.ProtectionHealth

/** Covers only the blocked pane. The system's PiP controls remain available through the cover. */
class WindowCovers(private val service: AppWindowService) {
    private val manager = service.getSystemService(WindowManager::class.java)
    private val covers = mutableMapOf<Pair<Int, Int>, Cover>()

    private data class Cover(val window: AppWindow, val view: TextView)

    fun show(windows: List<AppWindow>, blocked: Map<AppWindow, String>) {
        val wanted = buildMap {
            windows.forEachIndexed { index, window ->
                val label = blocked[window] ?: return@forEachIndexed
                val region = Region(window.bounds)
                // Preserve any app window above this one, such as a PiP player over a blocked app.
                for (above in windows.subList(index + 1, windows.size)) {
                    region.op(above.bounds, Region.Op.DIFFERENCE)
                }
                val pieces = buildList {
                    val iterator = RegionIterator(region)
                    val piece = Rect()
                    while (iterator.next(piece)) add(Rect(piece))
                }
                val largest = pieces.maxByOrNull { it.width() * it.height() }
                pieces.forEachIndexed { part, piece ->
                    put(window.id to part, window.copy(bounds = piece) to if (piece == largest) label else "")
                }
            }
        }
        (covers.keys - wanted.keys).forEach(::remove)
        var refused = false
        for ((key, target) in wanted) {
            val (window, label) = target
            val cover = covers[key]
            if (cover != null && cover.window.pkg == window.pkg) {
                if (cover.view.text != label) cover.view.text = label
                if (cover.window != window) {
                    if (runCatching { manager.updateViewLayout(cover.view, params(window)) }.isSuccess) {
                        covers[key] = cover.copy(window = window)
                    } else {
                        remove(key)
                        refused = true
                    }
                }
                continue
            }
            remove(key)
            val view = TextView(service).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 14f
                setTextColor(Color.WHITE)
                setBackgroundColor(0xff171719.toInt())
                isClickable = !window.pictureInPicture
            }
            if (runCatching { manager.addView(view, params(window)) }.isSuccess) {
                covers[key] = Cover(window, view)
            } else {
                refused = true
            }
        }
        if (blocked.isNotEmpty()) ProtectionHealth.overlayRefused.value = refused
    }

    fun clear() = covers.keys.toList().forEach(::remove)

    private fun remove(key: Pair<Int, Int>) {
        val cover = covers.remove(key) ?: return
        runCatching { manager.removeViewImmediate(cover.view) }
    }

    private fun params(window: AppWindow) = WindowManager.LayoutParams(
        window.bounds.width(),
        window.bounds.height(),
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (window.pictureInPicture) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
        PixelFormat.OPAQUE,
    ).apply {
        @Suppress("RtlHardcoded") // Bounds are absolute screen coordinates.
        gravity = Gravity.TOP or Gravity.LEFT
        x = window.bounds.left
        y = window.bounds.top
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
    }
}
