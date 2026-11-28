package com.tripwire.app.ui.apps

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import com.tripwire.app.ui.common.ValueSlider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.ui.common.AppIcon
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.common.formatMinutes
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import kotlin.math.roundToInt

@Composable
fun AppsScreen(onOpen: (String) -> Unit, vm: AppsViewModel = hiltViewModel()) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text("Apps", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { vm.query.value = it },
            placeholder = { Text("Search apps") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        val list = rows
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn {
                items(list, key = { it.app.pkg }) { row ->
                    ListItem(
                        onClick = { onOpen(row.app.pkg) },
                        leadingContent = { AppIcon(row.app.pkg) },
                        supportingContent = { Text(summary(row)) },
                    ) { Text(row.app.label) }
                }
            }
        }
    }
}

private fun summary(row: AppRow): String {
    val parts = buildList {
        row.limits?.hourlyMin?.let { add("$it min/hour") }
        row.limits?.dailyMin?.let { add("${formatMinutes(it)}/day") }
        row.limits?.hourlyOpens?.let { add("$it opens/hour") }
        if (row.blockCount > 0) add(if (row.blockCount == 1) "in 1 block" else "in ${row.blockCount} blocks")
    }
    return parts.joinToString(" · ").ifEmpty { "No limits" }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLimitsScreen(pkg: String, onBack: () -> Unit, vm: AppLimitsViewModel = hiltViewModel()) {
    val flow = remember(pkg) { vm.ui(pkg) }
    val ui by flow.collectAsStateWithLifecycle(LimitsUi())
    var draft by remember { mutableStateOf<AppLimits?>(null) }
    LaunchedEffect(ui.limits) { if (draft == null && ui.label.isNotEmpty()) draft = ui.limits }
    val limits = draft ?: ui.limits
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(ui.label) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(pkg, size = 48.dp)
                Text("Limits reset on their own: hourly at :00, daily at your day start.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp))
            }
            LimitRow("Hourly time", "min per hour", limits.hourlyMin, LimitField.HOURLY_MIN, default = 15, step = 1) { draft = limits.copy(hourlyMin = it) }
            LimitRow("Daily time", "per day", limits.dailyMin, LimitField.DAILY_MIN, default = 60, step = 5, asDuration = true) { draft = limits.copy(dailyMin = it) }
            LimitRow("Opens", "opens per hour", limits.hourlyOpens, LimitField.HOURLY_OPENS, default = 5, step = 1) { draft = limits.copy(hourlyOpens = it) }

            val h = limits.hourlyMin
            val d = limits.dailyMin
            if (h != null && d != null && h > d) {
                Text("The hourly limit is larger than the daily limit, so the daily limit wins.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (ui.blockNames.isNotEmpty()) {
                Text("Also in: ${ui.blockNames.joinToString()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ui.pendingAt?.let {
                Text("A looser limit is waiting and applies ${BlockText.relative(it, ZonedDateTime.now())}.", style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                "While this app is blocked, raising or removing a limit applies when that limit resets.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { draft = AppLimits() }, modifier = Modifier.height(48.dp)) { Text("Remove all") }
                Button(
                    onClick = {
                        scope.launch {
                            val at = vm.save(pkg, limits)
                            if (at == null) onBack() else snackbar.showSnackbar("Saved. Looser limits apply ${BlockText.relative(at, ZonedDateTime.now())}.")
                        }
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text("Save") }
            }
        }
    }
}

@Composable
private fun LimitRow(
    title: String,
    unit: String,
    value: Int?,
    field: LimitField,
    default: Int,
    step: Int,
    asDuration: Boolean = false,
    onChange: (Int?) -> Unit,
) {
    val range = ChangeGate.rangeOf(field)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                val shown = when {
                    value == null -> "No limit"
                    asDuration -> "${formatMinutes(value)} $unit"
                    else -> "$value $unit"
                }
                Text(shown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(
                checked = value != null,
                onCheckedChange = { onChange(if (it) default else null) },
                modifier = Modifier.semantics { contentDescription = "$title limit" },
            )
        }
        if (value != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onChange((value - step).coerceIn(range)) }, modifier = Modifier.width(56.dp).height(48.dp)) { Text("−") }
                ValueSlider(
                    value = value.toFloat(),
                    onValueChange = { onChange(((it / step).roundToInt() * step).coerceIn(range)) },
                    valueRange = range.first.toFloat()..range.last.toFloat(),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                OutlinedButton(onClick = { onChange((value + step).coerceIn(range)) }, modifier = Modifier.width(56.dp).height(48.dp)) { Text("+") }
            }
        }
    }
}
