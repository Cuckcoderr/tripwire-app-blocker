package com.tripwire.app.ui.blocks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.core.policy.ScheduledBlockValidator
import com.tripwire.app.system.AppInfo
import com.tripwire.app.ui.common.AppIcon
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.common.TimePickerDialog
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.TextStyle
import androidx.compose.ui.platform.LocalConfiguration

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditBlockScreen(blockId: String?, template: String?, onDone: () -> Unit, vm: EditBlockViewModel = hiltViewModel()) {
    var block by remember { mutableStateOf<ScheduledBlock?>(null) }
    LaunchedEffect(blockId, template) { if (block == null) block = vm.load(blockId, template) }
    val apps by produceState(emptyList<AppInfo>()) { value = vm.apps() }
    var picking by remember { mutableStateOf<String?>(null) } // "start" or "end"
    var choosingApps by remember { mutableStateOf(false) }
    var confirmLong by remember { mutableStateOf<Duration?>(null) }
    var showErrors by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val b = block ?: return
    val result = vm.validate(b)

    fun persist() = scope.launch {
        val at = vm.save(b)
        if (at == null) onDone() else snackbar.showSnackbar("Saved. Shortening a running block applies ${BlockText.relative(at, ZonedDateTime.now())}.")
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (blockId == null) "New block" else "Edit block") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    if (blockId != null) {
                        IconButton(onClick = {
                            scope.launch {
                                val at = vm.delete(b.id)
                                if (at == null) onDone() else snackbar.showSnackbar("This block is running; it will be deleted ${BlockText.relative(at, ZonedDateTime.now())}.")
                            }
                        }) { Icon(Icons.Filled.Delete, contentDescription = "Delete block") }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(value = b.name, onValueChange = { block = b.copy(name = it.take(40)) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            OutlinedButton(onClick = { choosingApps = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text(if (b.apps.isEmpty()) "Choose apps" else "Apps (${b.apps.size})")
            }
            if (b.apps.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    b.apps.forEach { AppIcon(it, size = 28.dp) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("Start", b.start.toString(), Modifier.weight(1f)) { picking = "start" }
                TimeField("End", b.end.toString(), Modifier.weight(1f)) { picking = "end" }
            }
            result.duration?.let { d ->
                val overnight = if (!b.end.isAfter(b.start)) "Runs overnight. " else ""
                Text("${overnight}Lasts ${hours(d)} on each chosen day.", style = MaterialTheme.typography.bodyMedium)
            }

            Text("Repeats on", style = MaterialTheme.typography.labelLarge)
            val locale = LocalConfiguration.current.locales[0]
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DayOfWeek.entries.forEach { day ->
                    FilterChip(
                        selected = day in b.days,
                        onClick = { block = b.copy(days = if (day in b.days) b.days - day else b.days + day) },
                        label = { Text(day.getDisplayName(TextStyle.SHORT, locale)) },
                    )
                }
            }

            if (ScheduledBlockValidator.Error.TwentyFourHours in result.errors) {
                Text("A block can't last 24 hours. Choose different start and end times.", color = MaterialTheme.colorScheme.error)
            }
            if (showErrors) {
                if (ScheduledBlockValidator.Error.NoApps in result.errors) Text("Choose at least one app.", color = MaterialTheme.colorScheme.error)
                if (ScheduledBlockValidator.Error.NoDays in result.errors) Text("Choose at least one day.", color = MaterialTheme.colorScheme.error)
            }

            Button(
                onClick = {
                    showErrors = true
                    when {
                        !result.isValid -> Unit
                        // Blocks over 16 hours need a second confirmation.
                        result.needsSecondConfirmation -> confirmLong = result.duration
                        else -> persist()
                    }
                },
                enabled = ScheduledBlockValidator.Error.TwentyFourHours !in result.errors,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text("Save") }
        }
    }

    picking?.let { which ->
        TimePickerDialog(
            initial = if (which == "start") b.start else b.end,
            title = if (which == "start") "Start time" else "End time",
            onDismiss = { picking = null },
            onConfirm = { t -> block = if (which == "start") b.copy(start = t) else b.copy(end = t); picking = null },
        )
    }

    confirmLong?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmLong = null },
            title = { Text("Long block") },
            text = { Text("This block lasts ${hours(d)} on each chosen day. The apps will be blocked for most of the day. Save anyway?") },
            confirmButton = { TextButton(onClick = { confirmLong = null; persist() }) { Text("Save anyway") } },
            dismissButton = { TextButton(onClick = { confirmLong = null }) { Text("Go back") } },
        )
    }

    if (choosingApps) {
        AppPickerDialog(apps, b.apps, onDismiss = { choosingApps = false }, onDone = { block = b.copy(apps = it); choosingApps = false })
    }
}

@Composable
private fun TimeField(label: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun AppPickerDialog(apps: List<AppInfo>, initial: Set<String>, onDismiss: () -> Unit, onDone: (Set<String>) -> Unit) {
    var selected by remember { mutableStateOf(initial) }
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose apps") },
        text = {
            Column {
                OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(apps.filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }, key = { it.pkg }) { app ->
                        val checked = app.pkg in selected
                        ListItem(
                            checked = checked,
                            onCheckedChange = { selected = if (it) selected + app.pkg else selected - app.pkg },
                            leadingContent = { AppIcon(app.pkg, size = 32.dp) },
                            trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                        ) { Text(app.label) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(selected) }) { Text("Done (${selected.size})") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun hours(d: Duration): String {
    val h = d.toHours()
    val m = d.toMinutes() % 60 // toMinutesPart() needs API 31
    return if (m == 0L) "$h hours" else "$h h $m min"
}
