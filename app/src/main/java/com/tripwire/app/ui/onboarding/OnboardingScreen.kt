package com.tripwire.app.ui.onboarding

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.tripwire.app.system.Permissions
import com.tripwire.app.ui.common.StatusChip
import com.tripwire.app.ui.theme.StatusColors

/** Welcome, the privacy promise, and the permissions blocking needs. */
@Composable
fun OnboardingScreen(onContinue: () -> Unit) {
    val context = LocalContext.current
    // Re-check permissions every time the user returns from a settings screen.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    val usage = remember(refresh) { Permissions.hasUsageAccess(context) }
    val overlay = remember(refresh) { Permissions.canDrawOverlays(context) }
    val notif = remember(refresh) { Permissions.hasNotifications(context) }
    val battery = remember(refresh) { Permissions.isIgnoringBatteryOptimizations(context) }
    val guide = rememberPermissionGuide()
    PermissionGuideHost(guide, context)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(16.dp))
            Text("Tripwire", style = MaterialTheme.typography.displaySmall)
            Text("Blocks apps without seeing what you do in them.", style = MaterialTheme.typography.titleMedium)
            Promise("App usage stays private", "Standard blocking uses which app is open and for how long.")
            Promise("Can't read notifications", "No notification access, ever.")
            Promise("Nothing leaves the phone", "No internet permission and no backups.")

            Spacer(Modifier.height(8.dp))
            Text("Permissions", style = MaterialTheme.typography.titleLarge)
            PermissionCard(
                title = "Usage access",
                sees = "Which app is open, and for how long.",
                cantSee = "Anything inside apps.",
                granted = usage,
                required = true,
                onGrant = { guide.grant(context, GuidedPermission.USAGE) },
            )
            PermissionCard(
                title = "Display over other apps",
                sees = "Nothing. It only draws the blur and block card on top.",
                cantSee = "Your screen.",
                granted = overlay,
                required = true,
                onGrant = { guide.grant(context, GuidedPermission.OVERLAY) },
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                PermissionCard(
                    title = "Notifications",
                    sees = "Nothing. Shows the small \"Guarding apps\" notification.",
                    cantSee = "Other apps' notifications.",
                    granted = notif,
                    required = false,
                    onGrant = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                )
            }
            PermissionCard(
                title = "Android battery exemption",
                sees = "Nothing. Helps the watcher keep running.",
                cantSee = "Anything.",
                granted = battery,
                required = false,
                onGrant = { context.startActivity(Permissions.batteryExemptionIntent(context)) },
            )
            MakerSteps(context)

            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onContinue,
                enabled = usage && overlay,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(if (usage && overlay) "Continue" else "Grant the first two to continue") }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Promise(title: String, body: String) {
    Column {
        Text("✓  $title", style = MaterialTheme.typography.titleSmall)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 24.dp))
    }
}

@Composable
private fun PermissionCard(title: String, sees: String, cantSee: String, granted: Boolean, required: Boolean, onGrant: () -> Unit) {
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (granted) StatusChip("Granted", StatusColors.allowed)
                else StatusChip(if (required) "Required" else "Recommended", if (required) StatusColors.blocked else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Can see: $sees", style = MaterialTheme.typography.bodyMedium)
            Text("Can't see: $cantSee", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!granted) FilledTonalButton(onClick = onGrant, modifier = Modifier.height(48.dp)) { Text("Grant") }
        }
    }
}

/** Phone makers whose battery managers are known to kill background apps. */
@Composable
private fun MakerSteps(context: Context) {
    val maker = Build.MANUFACTURER.lowercase()
    val known = listOf("nothing", "xiaomi", "redmi", "poco", "oppo", "vivo", "realme", "oneplus", "samsung")
    if (known.none { maker.contains(it) }) return
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("One more step on ${Build.MANUFACTURER} phones", style = MaterialTheme.typography.titleMedium)
            Text(
                "Your phone may stop Tripwire in the background. In App battery usage, choose Always active, " +
                    "Unrestricted, or No restrictions if available. Allow Autostart if your phone has that option.",
                style = MaterialTheme.typography.bodyMedium,
            )
            FilledTonalButton(onClick = { context.startActivity(Permissions.appDetailsIntent(context)) }, modifier = Modifier.height(48.dp)) {
                Text("Open app info")
            }
        }
    }
}
