package com.tripwire.app.ui.onboarding

import android.content.Context
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tripwire.app.system.Permissions
import kotlinx.coroutines.delay

/** A permission that Android may hold back as a "restricted setting" for apps installed from an APK. */
enum class GuidedPermission(val title: String) {
    OVERLAY("Display over other apps"),
    USAGE("Usage access"),
}

/**
 * Opens the settings screen for [permission]. On Android 13 and later, Android blocks these for
 * apps installed from an APK until the user allows restricted settings, so a guide is shown first.
 */
class PermissionGuideState {
    var showing by mutableStateOf<GuidedPermission?>(null)
        private set

    fun grant(context: Context, permission: GuidedPermission) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) showing = permission
        else openSetting(context, permission)
    }

    fun dismiss() {
        showing = null
    }
}

@Composable
fun rememberPermissionGuide(): PermissionGuideState = remember { PermissionGuideState() }

/** Shows the guide while [state] has a permission to explain. */
@Composable
fun PermissionGuideHost(state: PermissionGuideState, context: Context) {
    val p = state.showing ?: return
    RestrictedSettingsGuide(
        permission = p,
        onOpenAppInfo = { state.dismiss(); context.startActivity(Permissions.appDetailsIntent(context)) },
        onOpenSetting = { state.dismiss(); openSetting(context, p) },
        onDismiss = state::dismiss,
    )
}

private fun openSetting(context: Context, permission: GuidedPermission) {
    context.startActivity(
        when (permission) {
            GuidedPermission.OVERLAY -> Permissions.overlayIntent(context)
            GuidedPermission.USAGE -> Permissions.usageAccessIntent(context)
        },
    )
}

private const val STEP_MS = 3_200L

private data class Step(val title: String, val body: String)

private fun steps(permission: GuidedPermission) = listOf(
    Step(
        "Try to turn it on",
        "In Tripwire's App info, open Advanced (if you see it) and tap ${permission.title}. Android blocks it with \"Restricted setting\". Tap OK.",
    ),
    Step("Tap ⋮ at the top right", "The menu appears on App info once Android has blocked the setting."),
    Step("Allow restricted settings", "Tap it and confirm with your PIN, pattern or fingerprint."),
    Step("Grant both permissions", "Come back here and tap Grant on Display over other apps and Usage access. They turn on now."),
)

/**
 * The steps to lift Android's restricted-settings block, with a small animated phone that plays
 * each step. The steps advance on their own; tapping one shows it.
 */
@Composable
private fun RestrictedSettingsGuide(
    permission: GuidedPermission,
    onOpenAppInfo: () -> Unit,
    onOpenSetting: () -> Unit,
    onDismiss: () -> Unit,
) {
    val steps = remember(permission) { steps(permission) }
    var step by remember { mutableIntStateOf(0) }
    // Restart the timer whenever the step changes, so a tapped step gets its full time.
    LaunchedEffect(step) {
        delay(STEP_MS)
        step = (step + 1) % steps.size
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(20.dp)) {
                // The buttons stay in view while the steps scroll on small screens.
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Android may block this", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Apps installed from an APK need one extra step before Android lets you turn on ${permission.title}. It takes a few seconds:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PhoneDemo(step, permission, Modifier.align(Alignment.CenterHorizontally))
                    steps.forEachIndexed { i, s -> StepRow(i, s, selected = i == step, onClick = { step = i }) }
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = onOpenAppInfo, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Open App info") }
                TextButton(onClick = onOpenSetting, modifier = Modifier.fillMaxWidth()) {
                    Text("Already allowed? Open ${permission.title}")
                }
            }
        }
    }
}

@Composable
private fun StepRow(index: Int, step: Step, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        tween(300),
        label = "stepBg",
    )
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bg).clickable(onClick = onClick).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val numberBg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
        val numberFg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.size(28.dp).clip(CircleShape).background(numberBg), contentAlignment = Alignment.Center) {
            Text("${index + 1}", color = numberFg, style = MaterialTheme.typography.labelLarge)
        }
        Column(Modifier.weight(1f)) {
            Text(step.title, style = MaterialTheme.typography.titleSmall)
            Text(step.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// --- The animated phone ----------------------------------------------------------------------

/** A sketch of the Settings screens, one per step, with a pulsing tap where the user taps. */
@Composable
private fun PhoneDemo(step: Int, permission: GuidedPermission, modifier: Modifier = Modifier) {
    Box(
        modifier
            .width(210.dp)
            .height(300.dp)
            .clip(RoundedCornerShape(26.dp))
            .border(4.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(26.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(4.dp)
            .clearAndSetSemantics { }, // the step text below says the same
    ) {
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                (slideInHorizontally(tween(350)) { it / 3 } + fadeIn(tween(350))) togetherWith
                    (slideOutHorizontally(tween(350)) { -it / 3 } + fadeOut(tween(250)))
            },
            label = "phoneStep",
        ) { s ->
            Box(Modifier.fillMaxSize()) {
                when (s) {
                    0 -> BlockedScene(permission)
                    1 -> MenuScene(open = false)
                    2 -> MenuScene(open = true)
                    else -> GrantedScene(permission)
                }
            }
        }
    }
}

/** A delayed flag, so each scene first shows the tap and then what the tap does. */
@Composable
private fun afterTap(ms: Long = 1_300L): Boolean {
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(ms); done = true }
    return done
}

@Composable
private fun AppInfoHeader(highlightMenu: Boolean) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("App info", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Default.MoreVert, contentDescription = null, modifier = Modifier.size(20.dp))
            if (highlightMenu) TapPulse()
        }
    }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(8.dp))
        Text("Tripwire", fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun FakeRow(text: String, highlighted: Boolean = false, tap: Boolean = false) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (highlighted) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .heightIn(min = 30.dp)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, fontSize = 11.sp)
        if (tap) Box(Modifier.align(Alignment.CenterEnd)) { TapPulse() }
    }
}

@Composable
private fun BoxScope.BlockedScene(permission: GuidedPermission) {
    val blocked = afterTap()
    Column {
        AppInfoHeader(highlightMenu = false)
        FakeRow("Notifications")
        FakeRow("Permissions")
        FakeRow("Battery")
        FakeRow("Advanced", highlighted = false)
        FakeRow(permission.title, highlighted = true, tap = !blocked)
    }
    AnimatedVisibility(
        visible = blocked,
        enter = fadeIn(tween(250)) + scaleIn(tween(300), initialScale = 0.9f),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier.align(Alignment.Center),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.padding(14.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Restricted setting", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("For your security, this setting is currently unavailable.", fontSize = 10.sp, lineHeight = 13.sp)
                    Box(Modifier.align(Alignment.End)) {
                        Text("OK", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(8.dp))
                        TapPulse(Modifier.align(Alignment.Center))
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.MenuScene(open: Boolean) {
    val confirm = open && afterTap(1_600L)
    Column {
        AppInfoHeader(highlightMenu = !open)
        FakeRow("Notifications")
        FakeRow("Permissions")
        FakeRow("Battery")
        FakeRow("Advanced")
    }
    if (open) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 32.dp, end = 8.dp),
        ) {
            Column(Modifier.padding(vertical = 4.dp)) {
                Text("Uninstall for all users", fontSize = 10.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                Box(Modifier.background(MaterialTheme.colorScheme.secondaryContainer)) {
                    Text("Allow restricted settings", fontSize = 10.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    if (!confirm) TapPulse(Modifier.align(Alignment.Center))
                }
            }
        }
        AnimatedVisibility(
            visible = confirm,
            enter = fadeIn(tween(250)) + scaleIn(tween(300), initialScale = 0.9f),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
        ) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Confirm with PIN or fingerprint", fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun GrantedScene(permission: GuidedPermission) {
    val on = afterTap(1_100L)
    Column(Modifier.padding(top = 10.dp)) {
        Text(permission.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Spacer(Modifier.width(8.dp))
            Text("Tripwire", fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (permission == GuidedPermission.OVERLAY) "Allow display over other apps" else "Permit usage access",
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
            )
            Box(contentAlignment = Alignment.Center) {
                Switch(checked = on, onCheckedChange = null, modifier = Modifier.scale(0.75f))
                if (!on) TapPulse()
            }
        }
        AnimatedVisibility(visible = on, enter = fadeIn(tween(400))) {
            Text(
                "✓ Now it turns on",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/** A finger-tap marker: a dot with a ring that keeps growing and fading. */
@Composable
private fun TapPulse(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "tap")
    val ring by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1_100, easing = FastOutSlowInEasing), RepeatMode.Restart), label = "ring")
    val color = MaterialTheme.colorScheme.primary
    Box(modifier.size(34.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(34.dp)
                .graphicsLayer { scaleX = 0.4f + 0.6f * ring; scaleY = 0.4f + 0.6f * ring; alpha = 1f - ring }
                .border(2.dp, color, CircleShape),
        )
        Box(Modifier.size(12.dp).clip(CircleShape).background(color.copy(alpha = 0.75f)))
    }
}
