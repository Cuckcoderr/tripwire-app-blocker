package com.tripwire.app.enforce

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager

/**
 * Whether Android can blur the blocked app right now, and if not, why.
 *
 * The real blur is drawn by Android's compositor (cross-window blur, Android 12+), which Tripwire
 * can't force on: Android turns it off in battery saver, when the phone is very hot, when the
 * "Allow window-level blurs" developer option is off (some makers ship it off), and on phones
 * whose maker didn't enable it. In those cases Tripwire draws a frosted cover itself.
 */
enum class BlurStatus(val summary: String, val tip: String? = null) {
    ON("Blocked apps blur out. Tap Preview to see it."),
    OLD_ANDROID("Android 12 or later can blur. This phone gets a frosted cover instead."),
    BATTERY_SAVER("Android turns blur off in battery saver, so blocked apps get a frosted cover until it's off."),
    TURNED_OFF(
        "This phone has blur turned off, so blocked apps get a frosted cover. Tap Preview to see it.",
        "Want the real see-through blur? Tap Build number 7 times in Settings > About phone to show " +
            "Developer options. There, turn on \"Allow window-level blurs\". You can then turn " +
            "Developer options off again; on most phones blur stays on.",
    ),
    HOT("Android turns blur off while the phone is very hot, so blocked apps get a frosted cover until it cools down."),
    NOT_SUPPORTED("This phone doesn't let apps blur other apps, so blocked apps get a frosted cover. Tap Preview to see it."),
    ;

    val isOn: Boolean get() = this == ON
}

object BlurSupport {

    fun status(context: Context): BlurStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return BlurStatus.OLD_ANDROID
        if (context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true) return BlurStatus.ON
        val power = context.getSystemService(PowerManager::class.java)
        return when {
            power?.isPowerSaveMode == true -> BlurStatus.BATTERY_SAVER
            blurSettingOff(context) -> BlurStatus.TURNED_OFF
            power != null && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL -> BlurStatus.HOT
            else -> BlurStatus.NOT_SUPPORTED
        }
    }

    /** The system setting behind "Allow window-level blurs"; unreadable on some phones. */
    private fun blurSettingOff(context: Context): Boolean =
        runCatching { Settings.Global.getInt(context.contentResolver, DISABLE_WINDOW_BLURS, 0) == 1 }.getOrDefault(false)

    private const val DISABLE_WINDOW_BLURS = "disable_window_blurs"
}
