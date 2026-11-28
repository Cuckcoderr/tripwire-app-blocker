package com.tripwire.app.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.core.net.toUri
import android.provider.Settings
import android.provider.Telephony
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class AppInfo(val pkg: String, val label: String)

/**
 * Launchable apps, found through the launcher `<queries>` filter rather than
 * QUERY_ALL_PACKAGES.
 */
@Singleton
class InstalledApps @Inject constructor(@ApplicationContext private val context: Context) {

    private val pm: PackageManager get() = context.packageManager

    /** Apps the user may limit or block, sorted by name. */
    suspend fun blockable(): List<AppInfo> = withContext(Dispatchers.IO) {
        val never = neverBlockable()
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filterNot { it in never }
            .map { AppInfo(it, label(it)) }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * Apps that can never be blocked, so the user can't lock themselves out: Tripwire,
     * home launchers, Settings, the dialer, emergency apps and the default SMS app.
     */
    fun neverBlockable(): Set<String> = buildSet {
        add(context.packageName)
        add("com.android.settings")
        add("com.android.emergency")
        add("com.android.phone")
        addAll(resolveAll(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)))
        addAll(resolveAll(Intent(Settings.ACTION_SETTINGS)))
        addAll(resolveAll(Intent(Intent.ACTION_DIAL)))
        addAll(resolveAll(Intent("android.telephony.action.EMERGENCY_ASSISTANCE")))
        runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()?.let(::add)
        addAll(resolveAll(Intent(Intent.ACTION_SENDTO, "smsto:".toUri())))
    }

    fun label(pkg: String): String = runCatching {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    fun icon(pkg: String): Drawable? = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()

    fun launchIntent(pkg: String): Intent? = pm.getLaunchIntentForPackage(pkg)

    private fun resolveAll(intent: Intent): List<String> =
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }
}
