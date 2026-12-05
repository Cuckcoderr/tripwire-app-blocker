package com.tripwire.app.ui.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.system.AppInfo
import com.tripwire.app.ui.common.AppChipPicker
import com.tripwire.app.ui.common.BlockText
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/** Create or edit a group: its name, apps and limits. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupScreen(groupId: String?, onDone: () -> Unit, vm: GroupViewModel = hiltViewModel()) {
    var group by remember { mutableStateOf<AppGroup?>(null) }
    LaunchedEffect(groupId) { if (group == null) group = vm.load(groupId) }
    val apps by produceState(emptyList<AppInfo>()) { value = vm.apps() }
    val pendingFlow = remember(groupId) { groupId?.let { vm.pendingAt(it) } ?: flowOf(null) }
    val pendingAt by pendingFlow.collectAsStateWithLifecycle(null)
    var showErrors by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val g = group ?: return
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (groupId == null) "New group" else "Edit group") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    if (groupId != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, contentDescription = "Delete group") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = g.name,
                onValueChange = { group = g.copy(name = it.take(30)) },
                label = { Text("Name") },
                placeholder = { Text("e.g. Social") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(if (g.apps.isEmpty()) "Apps" else "Apps (${g.apps.size})", style = MaterialTheme.typography.labelLarge)
            AppChipPicker(apps = apps, selected = g.apps, onSelectedChange = { group = g.copy(apps = it) })
            if (showErrors && g.apps.isEmpty()) Text("Choose at least one app.", color = MaterialTheme.colorScheme.error)

            Text("Shared time budget", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Text(
                "All apps in this group draw from one allowance. It applies alongside individual limits.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LimitRow("Shared hourly time", "min per hour", g.sharedBudget.hourlyMin, LimitField.HOURLY_MIN, default = 15, step = 1) {
                group = g.copy(sharedBudget = g.sharedBudget.copy(hourlyMin = it))
            }
            LimitRow("Shared daily time", "per day", g.sharedBudget.dailyMin, LimitField.DAILY_MIN, default = 60, step = 5, asDuration = true) {
                group = g.copy(sharedBudget = g.sharedBudget.copy(dailyMin = it))
            }
            Text("Limits for each app in the group", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Text(
                "Each app gets its own allowance. A limit set directly on an app overrides its individual group allowance. If several groups set an individual limit, the most generous one applies.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LimitRows(g.limits) { group = g.copy(limits = it) }
            pendingAt?.let {
                Text("Some changes are waiting and apply ${BlockText.relative(it, ZonedDateTime.now())}.", style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                "While an app in this group is blocked, removing apps or raising a limit applies at the start of the next day.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    showErrors = true
                    if (g.apps.isEmpty()) return@Button
                    scope.launch {
                        val at = vm.save(g)
                        if (at == null) onDone()
                        else waiting = "Apps in this group are blocked right now, so removed apps and looser limits apply " +
                            "${BlockText.relative(at, ZonedDateTime.now())}. Added apps and tighter limits already apply."
                    }
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text("Save") }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete group?") },
            text = { Text("Its limits stop applying and it's removed from any blocks.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        val at = groupId?.let { vm.delete(it) }
                        if (at == null) onDone()
                        else waiting = "Apps in this group are blocked right now, so it's deleted ${BlockText.relative(at, ZonedDateTime.now())}."
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }

    waiting?.let { WaitingDialog(it, onDone = { waiting = null; onDone() }) }
}
