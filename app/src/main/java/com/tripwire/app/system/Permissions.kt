package com.tripwire.app.system

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.net.toUri

/** Checks and settings screens for the permissions Tripwire uses. */
object Permissions {

    /** Usage access: which app is in front, and for how long. */
    // Both app-op checks are deprecated in recent SDKs but remain the documented way to read
    // the Usage access grant, which has no runtime-permission API.
    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    /** Display over other apps: draws the blur and block card over a blocked app. */
    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun hasNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** The two permissions blocking can't work without. */
    fun hasRequired(context: Context): Boolean = hasUsageAccess(context) && canDrawOverlays(context)

    fun usageAccessIntent(context: Context): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).withPackage(context)

    fun overlayIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())

    @SuppressLint("BatteryLife") // An app blocker must keep running; the user confirms in a system dialog.
    fun batteryExemptionIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())

    fun appDetailsIntent(context: Context): Intent = appDetailsIntent(context.packageName)

    fun appDetailsIntent(pkg: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$pkg".toUri())

    /** Opens the app's PiP switch where the device exposes it, or the system PiP list. */
    fun openPictureInPictureSettings(context: Context, pkg: String): Boolean {
        val settingsPackage = context.packageManager.resolveActivity(
            Intent(Settings.ACTION_SETTINGS), PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY,
        )?.activityInfo?.packageName ?: return false

        val appSettings = Intent(PICTURE_IN_PICTURE_SETTINGS, "package:$pkg".toUri()).setPackage(settingsPackage)
        val allApps = Intent(PICTURE_IN_PICTURE_SETTINGS).setPackage(settingsPackage)
        return openSettings(context, appSettings) || openSettings(context, allApps)
    }

    fun openSettings(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    // Some settings screens jump straight to the app when given its package.
    private fun Intent.withPackage(context: Context): Intent = apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) data = "package:${context.packageName}".toUri()
    }

    // AOSP exposes these Settings screens, but the action is optional on other Android builds.
    private const val PICTURE_IN_PICTURE_SETTINGS = "android.settings.PICTURE_IN_PICTURE_SETTINGS"
}
