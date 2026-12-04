package com.tripwire.app.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import com.tripwire.app.ui.common.ValueSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.tripwire.app.BuildConfig
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.PendingChange
import com.tripwire.app.core.rules.ThemeMode
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.rules.WatchField
import com.tripwire.app.core.settings.WatchSettings
import com.tripwire.app.data.rules.RulesRepository
import com.tripwire.app.enforce.BlockOverlay
import com.tripwire.app.enforce.BlurSupport
import com.tripwire.app.service.WatchService
import com.tripwire.app.service.ProtectionHealth
import com.tripwire.app.system.Permissions
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.onboarding.GuidedPermission
import com.tripwire.app.ui.onboarding.PermissionGuideHost
import com.tripwire.app.ui.onboarding.rememberPermissionGuide
import com.tripwire.app.ui.common.SectionHeader
import com.tripwire.app.ui.common.StatusChip
import com.tripwire.app.ui.theme.StatusColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class SettingsViewModel @Inject constructor(private val rules: RulesRepository) : ViewModel() {

    val state: StateFlow<TripwireState?> = rules.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setWatch(settings: WatchSettings) = viewModelScope.launch { rules.edit { s, now -> ChangeGate.setWatch(s, settings, now) } }
    fun setDayStart(t: LocalTime) = viewModelScope.launch { rules.edit { s, now -> ChangeGate.setDayStart(s, t, now) } }
    fun setTheme(t: ThemeMode) = viewModelScope.launch { rules.edit { s, _ -> ChangeGate.setTheme(s, t) } }
    fun setPauseAudio(on: Boolean) = viewModelScope.launch { rules.edit { s, _ -> ChangeGate.setPauseAudio(s, on) } }
}

@Composable
fun SettingsScreen(vm: SettingsViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state ?: return
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp))
        BlockingSection(s, vm::setWatch, vm::setPauseAudio)
        WindowBlockingSection()
        DayStartSection(s, vm::setDayStart)
        ThemeSection(s.theme, vm::setTheme)
        HealthSection()
        PrivacySection()
        SectionHeader("About")
        ListItem(supportingContent = { Text("Limits and blocks you set yourself. All data stays on this phone.") }) {
            Text("Tripwire ${BuildConfig.VERSION_NAME}")
        }
    }
}

@Composable
private fun WindowBlockingSection() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(Permissions.windowBlockingEnabled(context)) }
    var showDisclosure by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        enabled = Permissions.windowBlockingEnabled(context)
        onPauseOrDispose { }
    }
    ListItem(
        supportingContent = {
            Text(
                if (enabled) "Enabled in Android."
                else "Optional. Apply your rules to apps visible alongside other apps.",
            )
        },
        trailingContent = {
            TextButton(onClick = {
                if (enabled) context.startActivity(Permissions.accessibilitySettingsIntent())
                else showDisclosure = true
            }) { Text(if (enabled) "Manage" else "Enable") }
        },
    ) { Text("Block in split screen and picture-in-picture") }
    if (showDisclosure) {
        AlertDialog(
            onDismissRequest = { showDisclosure = false },
            title = { Text("Allow window blocking?") },
            text = {
                Text(
                    "Android Accessibility can retrieve window content. Tripwire uses it only to identify apps and locate " +
                        "their windows. It does not read screen text, typed input, screenshots, or notifications. Data stays on " +
                        "this device. You can turn this off in Android Accessibility settings.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDisclosure = false
                    context.startActivity(Permissions.accessibilitySettingsIntent())
                }) { Text("Open Accessibility settings") }
            },
            dismissButton = {
                TextButton(onClick = { showDisclosure = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun BlockingSection(s: TripwireState, onChange: (WatchSettings) -> Unit, onPauseAudio: (Boolean) -> Unit) {
    // Values shown follow the pending (target) values, so the slider doesn't jump back.
    val pendingPoll = s.pending.filterIsInstance<PendingChange.Watch>().firstOrNull { it.field == WatchField.POLL_INTERVAL }
    val pendingBlur = s.pending.filterIsInstance<PendingChange.Watch>().firstOrNull { it.field == WatchField.BLUR_IN }
    val savedPoll = pendingPoll?.value ?: s.watch.pollIntervalSec
    val savedBlur = pendingBlur?.value ?: s.watch.blurInSec
    var poll by remember(savedPoll) { mutableFloatStateOf(savedPoll.toFloat()) }
    var blur by remember(savedBlur) { mutableFloatStateOf(savedBlur.toFloat()) }
    val target = WatchSettings(poll.roundToInt(), blur.roundToInt())
    // A tap can finish before recomposition, so save the latest slider values.
    val saveTimings = { onChange(WatchSettings(poll.roundToInt(), blur.roundToInt())) }

    SectionHeader("Blocking")
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text("Check interval: ${target.pollIntervalSec} s", style = MaterialTheme.typography.titleMedium)
        Text("How often Tripwire checks which app is open.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ValueSlider(
            value = poll,
            onValueChange = { poll = it.roundToInt().toFloat() },
            onValueChangeFinished = saveTimings,
            valueRange = WatchSettings.POLL_RANGE_SEC.first.toFloat()..WatchSettings.POLL_RANGE_SEC.last.toFloat(),
        )
        if (target.pollIntervalSec < 3) {
            Text("Short intervals use more battery.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Text(
            if (target.blurInSec == 0) "Blur-in: off (blocks at once)" else "Blur-in: ${target.blurInSec} s",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text("How long the blur takes when a limit runs out while you're using an app. Opening an app that's already blocked blurs in within a second.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ValueSlider(
            value = blur,
            onValueChange = { blur = it.roundToInt().toFloat() },
            onValueChangeFinished = saveTimings,
            valueRange = WatchSettings.BLUR_RANGE_SEC.first.toFloat()..WatchSettings.BLUR_RANGE_SEC.last.toFloat(),
        )
        Text("A blocked app is fully covered within ${target.worstCaseDelay.seconds} s.", style = MaterialTheme.typography.bodyMedium)
        listOfNotNull(pendingPoll, pendingBlur).maxByOrNull { it.appliesAt.toInstant() }?.let {
            Text(
                "Longer timings apply ${BlockText.relative(it.appliesAt, ZonedDateTime.now())}. Shorter ones apply right away.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    BlurRow(blurInSec = target.blurInSec)
    ListItem(
        onClick = { onPauseAudio(!s.pauseAudio) },
        supportingContent = {
            Text("Once the blur is complete, the blocked app is asked to pause, like for a phone call. Other apps aren't affected. Most apps pause; some games keep playing.")
        },
        trailingContent = { Switch(checked = s.pauseAudio, onCheckedChange = onPauseAudio) },
        modifier = Modifier.padding(top = 8.dp),
    ) { Text("Pause sound") }
}

/** Whether the phone can draw the blur right now (and why not), with a preview over this screen. */
@Composable
private fun BlurRow(blurInSec: Int) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val status = remember(refresh) { BlurSupport.status(context) }
    val canPreview = remember(refresh) { Permissions.canDrawOverlays(context) }
    val scope = rememberCoroutineScope()
    var previewing by remember { mutableStateOf(false) }

    ListItem(
        supportingContent = {
            Column {
                Text(status.summary)
                status.tip?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        trailingContent = {
            TextButton(
                enabled = canPreview && !previewing,
                onClick = {
                    previewing = true
                    scope.launch {
                        val o = BlockOverlay(context.applicationContext)
                        try {
                            if (o.show(runCatching { context.packageManager.getApplicationIcon(context.packageName) }.getOrNull())) {
                                o.play(blurInSec.coerceIn(1, 5) * 1_000L)
                                delay(PREVIEW_HOLD_MS)
                                o.reverse(PREVIEW_OUT_MS)
                            }
                        } finally {
                            o.dismiss()
                            previewing = false
                            refresh++
                        }
                    }
                },
            ) { Text("Preview") }
        },
        modifier = Modifier.padding(top = 8.dp),
    ) { Text(if (status.isOn) "Blur: real blur" else "Blur: frosted cover") }
}

private const val PREVIEW_HOLD_MS = 1_500L
private const val PREVIEW_OUT_MS = 1_200L

@Composable
private fun DayStartSection(s: TripwireState, onChange: (LocalTime) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val pending = s.pending.filterIsInstance<PendingChange.DayStart>().firstOrNull()
    SectionHeader("Day")
    Box {
        ListItem(
            onClick = { open = true },
            supportingContent = {
                Text(pending?.let { "Changes to ${it.value} ${BlockText.relative(it.appliesAt, ZonedDateTime.now())}" } ?: "Daily limits reset at this time.")
            },
        ) { Text("Day starts at ${s.rules.dayStart}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // 00:00 to 06:00 in half-hour steps.
            (0..12).map { LocalTime.of(it / 2, (it % 2) * 30) }.forEach { t ->
                DropdownMenuItem(text = { Text(t.toString()) }, onClick = { open = false; onChange(t) })
            }
        }
    }
}

@Composable
private fun ThemeSection(theme: ThemeMode, onChange: (ThemeMode) -> Unit) {
    SectionHeader("Theme")
    val options = listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        options.forEachIndexed { i, (mode, label) ->
            SegmentedButton(
                selected = theme == mode,
                onClick = { onChange(mode) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label) }
        }
    }
}

@Composable
private fun HealthSection() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val running by WatchService.running.collectAsStateWithLifecycle()
    val startRefused by ProtectionHealth.startRefused.collectAsStateWithLifecycle()
    val usageUnavailable by ProtectionHealth.usageUnavailable.collectAsStateWithLifecycle()
    val overlayRefused by ProtectionHealth.overlayRefused.collectAsStateWithLifecycle()
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val guide = rememberPermissionGuide()
    PermissionGuideHost(guide, context)

    SectionHeader("Protection health")
    HealthRow(
        "Watcher", running,
        if (startRefused) "Android refused a background restart. Tap to try again." else "Stopped. Tap to restart.",
    ) { WatchService.start(context) }
    if (usageUnavailable) {
        ListItem(supportingContent = { Text("Android did not return app usage events on the last query.") }) {
            Text("Usage query unavailable")
        }
    }
    if (overlayRefused) {
        ListItem(supportingContent = { Text("Android refused to draw the last block cover.") }) {
            Text("Block cover unavailable")
        }
    }
    HealthRow("Usage access", remember(refresh) { Permissions.hasUsageAccess(context) }, "Required") {
        guide.grant(context, GuidedPermission.USAGE)
    }
    HealthRow("Display over other apps", remember(refresh) { Permissions.canDrawOverlays(context) }, "Required") {
        guide.grant(context, GuidedPermission.OVERLAY)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        HealthRow("Notifications", remember(refresh) { Permissions.hasNotifications(context) }, "Recommended") {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    HealthRow("Android battery exemption", remember(refresh) { Permissions.isIgnoringBatteryOptimizations(context) }, "Recommended") {
        context.startActivity(Permissions.batteryExemptionIntent(context))
    }
    ListItem(
        onClick = { context.startActivity(Permissions.appDetailsIntent(context)) },
        supportingContent = {
            Text("In App battery usage, choose Always active or Unrestricted if available. This setting is managed by your phone.")
        },
    ) { Text("Open battery settings") }
}

@Composable
private fun HealthRow(title: String, ok: Boolean, whenMissing: String, onFix: () -> Unit) {
    if (ok) {
        // A plain row: nothing to fix, and it shouldn't look disabled.
        ListItem(trailingContent = { StatusChip("OK", StatusColors.allowed) }) { Text(title) }
    } else {
        ListItem(
            onClick = onFix,
            supportingContent = { Text(whenMissing) },
            trailingContent = { StatusChip("Fix", StatusColors.blocked) },
        ) { Text(title) }
    }
}

@Composable
private fun PrivacySection() {
    SectionHeader("Privacy")
    Column(Modifier.padding(horizontal = 16.dp)) {
        listOf(
            "Usage access" to "which app is open and for how long",
            "Display over other apps" to "draws the blur and block card",
            "Optional Accessibility" to "identifies visible apps and locates their windows for blocking",
            "Foreground service" to "keeps the watcher running",
            "Notifications" to "the \"Guarding apps\" notification only",
            "Start at boot" to "restarts the watcher after a reboot",
            "Battery exemption" to "helps the watcher keep running",
        ).forEach { (p, what) -> Text("• $p: $what", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
        Text(
            "Android grants the optional service access to window content. Tripwire does not read or store screen text, " +
                "typed input, screenshots, or notifications. Rules and usage data stay on this device. Tripwire has no internet permission.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
    }
}
