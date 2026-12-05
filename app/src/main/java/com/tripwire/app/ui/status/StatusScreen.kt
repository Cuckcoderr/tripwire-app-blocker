package com.tripwire.app.ui.status

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.service.WatchService
import com.tripwire.app.system.AppInfo
import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.rules.ChangeGate.MAX_MANUAL_MINUTES
import com.tripwire.app.ui.common.AppChipPicker
import com.tripwire.app.ui.common.AppIcon
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.common.SectionHeader
import com.tripwire.app.ui.common.StatusChip
import com.tripwire.app.ui.common.formatMinutes
import com.tripwire.app.ui.theme.StatusColors
import java.time.ZonedDateTime

/** What is blocked right now, and how much is left of each guarded app. */
@Composable
fun StatusScreen(onFocus: () -> Unit, vm: StatusViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf(false) }
    val context = LocalContext.current

    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Status", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = onFocus) { Text("Focus presets") }
                }
            }
            if (!ui.loading && !ui.protectionOn) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Protection is off", style = MaterialTheme.typography.titleMedium)
                            Text("Blocks aren't being enforced right now.", style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { WatchService.start(context) }) { Text("Restore protection") }
                        }
                    }
                }
            }
            if (ui.activeBlocks.isNotEmpty()) {
                item { SectionHeader("Active blocks") }
                items(ui.activeBlocks) { b ->
                    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Lock, contentDescription = null)
                            Column(Modifier.padding(start = 16.dp).weight(1f)) {
                                Text(b.title, style = MaterialTheme.typography.titleMedium)
                                Text("Ends ${BlockText.relative(b.endsAt, ui.now)} · ${BlockText.apps(b.apps.size)}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            item { SectionHeader("Guarded apps") }
            if (!ui.loading && ui.apps.isEmpty()) {
                item {
                    Text(
                        "No apps are guarded yet. Add limits in App limits, or a schedule in Blocks.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            items(ui.apps, key = { it.pkg }) { a ->
                val (chip, color, line) = when (val d = a.decision) {
                    is BlockDecision.Blocked -> Triple("Blocked", StatusColors.blocked, BlockText.blockedUntil(d.until, ui.now))
                    is BlockDecision.Allowed -> Triple("Allowed", StatusColors.allowed, d.tightest?.let(BlockText::remaining) ?: "No limit right now")
                }
                ListItem(
                    leadingContent = { AppIcon(a.pkg) },
                    supportingContent = { Text(line) },
                    trailingContent = { StatusChip(chip, color) },
                ) { Text(a.label) }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { sheet = true },
            icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
            text = { Text("Block now") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (sheet) {
        BlockNowSheet(
            groups = ui.groups,
            loadApps = vm::blockableApps,
            onDismiss = { sheet = false },
            onStart = { apps, minutes -> vm.startManualBlock(apps, minutes); sheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BlockNowSheet(
    groups: List<AppGroup>,
    loadApps: suspend () -> List<AppInfo>,
    onDismiss: () -> Unit,
    onStart: (Set<String>, Int) -> Unit,
) {
    val apps by produceState(emptyList<AppInfo>()) { value = loadApps() }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var selectedGroups by remember { mutableStateOf(emptySet<String>()) }
    var hours by remember { mutableStateOf("") }
    var mins by remember { mutableStateOf("30") }
    val total = (hours.toIntOrNull() ?: 0) * 60 + (mins.toIntOrNull() ?: 0)
    val validTime = total in 1..MAX_MANUAL_MINUTES
    // A manual block takes the groups' apps as they are now.
    val chosen = selected + groups.filter { it.id in selectedGroups }.flatMap { it.apps }

    // Fully open: half-open, a drag on the app list scrolled the list instead of opening the sheet.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Block now", style = MaterialTheme.typography.titleLarge)
            Text(if (chosen.isEmpty()) "Choose apps or groups" else "Blocking ${BlockText.apps(chosen.size)}", style = MaterialTheme.typography.labelLarge)
            AppChipPicker(
                apps = apps,
                selected = selected,
                onSelectedChange = { selected = it },
                groups = groups,
                selectedGroups = selectedGroups,
                onGroupsChange = { selectedGroups = it },
            )

            Text("For", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                DurationField("Hours", hours, Modifier.weight(1f)) { hours = it }
                DurationField("Minutes", mins, Modifier.weight(1f)) { mins = it }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60, 120, 240).forEach { m ->
                    FilterChip(
                        selected = total == m,
                        onClick = { hours = if (m >= 60) (m / 60).toString() else ""; mins = if (m % 60 != 0) (m % 60).toString() else "" },
                        label = { Text(formatMinutes(m)) },
                    )
                }
            }
            Text(
                when {
                    total == 0 -> "Enter how long to block."
                    !validTime -> "A manual block can last up to 12 hours."
                    else -> "Ends ${BlockText.relative(ZonedDateTime.now().plusMinutes(total.toLong()), ZonedDateTime.now())}. A manual block can't be ended early."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (total > 0 && !validTime) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { onStart(chosen, total) },
                enabled = chosen.isNotEmpty() && validTime,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text("Start") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DurationField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter(Char::isDigit).take(3)) },
        label = { Text(label) },
        placeholder = { Text("0") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        modifier = modifier,
    )
}
