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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import com.tripwire.app.ui.common.ValueSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tripwire.app.core.policy.BlockDecision
import com.tripwire.app.service.WatchService
import com.tripwire.app.system.AppInfo
import com.tripwire.app.ui.common.AppIcon
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.common.SectionHeader
import com.tripwire.app.ui.common.StatusChip
import com.tripwire.app.ui.common.formatMinutes
import com.tripwire.app.ui.theme.StatusColors
import kotlin.math.roundToInt

/** What is blocked right now, and how much is left of each guarded app. */
@Composable
fun StatusScreen(vm: StatusViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf(false) }
    val context = LocalContext.current

    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
            item { Text("Status", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp)) }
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
                        "No apps are guarded yet. Add limits in Apps, or a schedule in Blocks.",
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
            guarded = ui.apps.map { it.pkg }.toSet(),
            blocks = ui.blockNames,
            loadApps = vm::blockableApps,
            onDismiss = { sheet = false },
            onStart = { apps, minutes -> vm.startManualBlock(apps, minutes); sheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BlockNowSheet(
    guarded: Set<String>,
    blocks: Map<String, Set<String>>,
    loadApps: suspend () -> List<AppInfo>,
    onDismiss: () -> Unit,
    onStart: (Set<String>, Int) -> Unit,
) {
    val apps by produceState(emptyList<AppInfo>()) { value = loadApps() }
    var selected by remember { mutableStateOf(guarded) }
    var minutes by remember { mutableStateOf(30) }
    var custom by remember { mutableStateOf(false) }
    var customValue by remember { mutableFloatStateOf(90f) }
    // Guarded apps first, then everything else.
    val ordered = remember(apps, guarded) { apps.sortedBy { it.pkg !in guarded } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Block now", style = MaterialTheme.typography.titleLarge)
            if (blocks.isNotEmpty()) {
                Text("Use apps from", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    blocks.forEach { (name, set) -> FilterChip(selected = selected == set, onClick = { selected = set }, label = { Text(name) }) }
                }
            }
            Text("Apps (${selected.size})", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
            ) {
                ordered.forEach { app ->
                    FilterChip(
                        selected = app.pkg in selected,
                        onClick = { selected = if (app.pkg in selected) selected - app.pkg else selected + app.pkg },
                        label = { Text(app.label) },
                        leadingIcon = { AppIcon(app.pkg, size = 18.dp) },
                    )
                }
            }
            Text("For", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60, 120).forEach { m ->
                    FilterChip(selected = !custom && minutes == m, onClick = { custom = false; minutes = m }, label = { Text(formatMinutes(m)) })
                }
                FilterChip(selected = custom, onClick = { custom = true }, label = { Text("Custom") })
            }
            if (custom) {
                // 15 minutes to 12 hours, in 15-minute steps.
                Text(formatMinutes(customValue.roundToInt()), style = MaterialTheme.typography.titleMedium)
                ValueSlider(value = customValue, onValueChange = { customValue = (it / 15f).roundToInt() * 15f }, valueRange = 15f..720f)
            }
            Text("A manual block can't be ended early.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(
                onClick = { onStart(selected, if (custom) customValue.roundToInt() else minutes) },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text("Start") }
            Spacer(Modifier.height(24.dp))
        }
    }
}
