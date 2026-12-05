package com.tripwire.app.ui.apps

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tripwire.app.core.policy.AppLimits
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.LimitField
import com.tripwire.app.system.Permissions
import com.tripwire.app.ui.common.AppIcon
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.common.SectionHeader
import com.tripwire.app.ui.common.ValueSlider
import com.tripwire.app.ui.common.formatMinutes
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** App limits: groups at the top, then every app with its limits. */
@Composable
fun AppsScreen(onOpen: (String) -> Unit, onGroup: (String?) -> Unit, vm: AppsViewModel = hiltViewModel()) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    // Start with an empty search each time the screen opens (e.g. back from an app's limits, or another tab).
    DisposableEffect(Unit) { onDispose { vm.query.value = "" } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { Text("App limits", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp)) }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 8.dp)) {
                Box(Modifier.weight(1f)) { SectionHeader("Groups") }
                TextButton(onClick = { onGroup(null) }, enabled = groups.size < ChangeGate.MAX_GROUPS) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("New group", modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
        if (groups.isEmpty()) {
            item {
                Text(
                    "Put apps in a group to give them limits together, or to pick them all at once for a block.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        items(groups, key = { "g:" + it.group.id }) { row ->
            val g = row.group
            ListItem(
                onClick = { onGroup(g.id) },
                supportingContent = {
                    Column {
                        Text(
                            buildList {
                                add(BlockText.apps(g.apps.size))
                                if (!g.limits.isEmpty) add("${limitsSummary(g.limits)} each")
                                if (!g.sharedBudget.isEmpty) add("Shared ${sharedBudgetSummary(g.sharedBudget.hourlyMin, g.sharedBudget.dailyMin)}")
                                if (g.limits.isEmpty && g.sharedBudget.isEmpty) add("No limits")
                            }.joinToString(" · "),
                        )
                        row.pendingAt?.let { Text("Changes apply ${BlockText.relative(it, ZonedDateTime.now())}", style = MaterialTheme.typography.bodySmall) }
                    }
                },
                trailingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { g.apps.take(3).forEach { AppIcon(it, size = 20.dp) } }
                },
            ) { Text(g.name) }
        }

        item { SectionHeader("Apps") }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { vm.query.value = it },
                placeholder = { Text("Search apps") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Filled.Clear, contentDescription = "Clear search") }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        val list = rows
        if (list == null) {
            item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        } else {
            items(list, key = { it.app.pkg }) { row ->
                ListItem(
                    onClick = { onOpen(row.app.pkg) },
                    leadingContent = { AppIcon(row.app.pkg) },
                    supportingContent = {
                        Column {
                            Text(summary(row))
                            // Own limits and group limits both set: say which one counts.
                            if (row.own != null && row.fromGroups != null) {
                                Text(
                                    "Own limits used; also in ${row.groupNames.joinToString()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                    },
                ) { Text(row.app.label) }
            }
        }
    }
}

private fun summary(row: AppRow): String {
    val parts = buildList {
        when {
            row.own != null -> add(limitsSummary(row.own))
            row.fromGroups != null -> add("${limitsSummary(row.fromGroups)} (group)")
        }
        if (row.blockCount > 0) add(if (row.blockCount == 1) "in 1 block" else "in ${row.blockCount} blocks")
        if (row.sharedGroupNames.isNotEmpty()) add("Shared budget: ${row.sharedGroupNames.joinToString()}")
    }
    return parts.joinToString(" · ").ifEmpty { "No limits" }
}

/** "15 min/hour · 1 h/day · 5 opens/hour", or "No limits". */
internal fun limitsSummary(l: AppLimits): String = buildList {
    l.hourlyMin?.let { add("$it min/hour") }
    l.dailyMin?.let { add("${formatMinutes(it)}/day") }
    l.hourlyOpens?.let { add("$it opens/hour") }
}.joinToString(" · ").ifEmpty { "No limits" }

private fun sharedBudgetSummary(hourlyMin: Int?, dailyMin: Int?): String =
    limitsSummary(AppLimits(hourlyMin = hourlyMin, dailyMin = dailyMin))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLimitsScreen(pkg: String, onBack: () -> Unit, vm: AppLimitsViewModel = hiltViewModel()) {
    val flow = remember(pkg) { vm.ui(pkg) }
    val ui by flow.collectAsStateWithLifecycle(LimitsUi())
    var draft by remember { mutableStateOf<AppLimits?>(null) }
    // Start from what was last asked for: a waiting looser limit, else the current one.
    LaunchedEffect(ui) { if (draft == null && ui.label.isNotEmpty()) draft = ui.pending ?: ui.own }
    val limits = draft ?: ui.own
    var waiting by remember { mutableStateOf<ZonedDateTime?>(null) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(ui.label) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(pkg, size = 48.dp)
                Text("Limits reset on their own: hourly at :00, daily at your day start. A new limit only counts use from when you set it; changing a limit counts the whole hour or day.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp))
            }
            LimitRows(limits) { draft = it }

            val h = limits.hourlyMin
            val d = limits.dailyMin
            if (h != null && d != null && h > d) {
                Text("The hourly limit is larger than the daily limit, so the daily limit wins.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            ui.groupLimits?.let { g ->
                val groups = ui.groupNames.joinToString()
                Text(
                    if (limits.isEmpty) "Group $groups limits this app: ${limitsSummary(g)}. Limits set here replace the group's for this app."
                    else "Also in group $groups (${limitsSummary(g)}). This app's own limits are used instead.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (ui.blockNames.isNotEmpty()) {
                Text("Also in blocks: ${ui.blockNames.joinToString()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for (group in ui.sharedGroups) {
                Text(
                    "${group.name} shared budget: ${sharedBudgetSummary(group.sharedBudget.hourlyMin, group.sharedBudget.dailyMin)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            val pending = ui.pending
            val pendingAt = ui.pendingAt
            if (pending != null && pendingAt != null) {
                Text(
                    "Waiting: ${limitsSummary(pending)}, from ${BlockText.relative(pendingAt, ZonedDateTime.now())}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(
                "While this app is blocked, raising or removing a limit applies at the start of the next day.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { draft = AppLimits() }, modifier = Modifier.height(48.dp)) { Text("Remove all") }
                Button(
                    onClick = {
                        scope.launch {
                            val at = vm.save(pkg, limits)
                            if (at == null) onBack() else waiting = at
                        }
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text("Save") }
            }
            PictureInPictureSettings(pkg)
        }
    }

    waiting?.let { at ->
        WaitingDialog(
            text = "This app is blocked right now, so ${limitsSummary(limits).replaceFirstChar { it.lowercase() }} starts " +
                "${BlockText.relative(at, ZonedDateTime.now())}. Tighter limits already apply.",
            onDone = { waiting = null; onBack() },
        )
    }
}

@Composable
private fun PictureInPictureSettings(pkg: String) {
    val context = LocalContext.current
    if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
    var showInstructions by remember(pkg) { mutableStateOf(false) }

    TextButton(onClick = { showInstructions = !Permissions.openPictureInPictureSettings(context, pkg) }) {
        Text("Manage picture-in-picture")
    }
    Text(
        "Android applies this setting all day. Only apps that support picture-in-picture have a switch.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (showInstructions) {
        AlertDialog(
            onDismissRequest = { showInstructions = false },
            title = { Text("Picture-in-picture settings") },
            text = { Text("Search for Picture-in-picture in Android Settings, or look under Apps → Special app access. Select this app and turn off Allow picture-in-picture.") },
            confirmButton = { TextButton(onClick = { showInstructions = false }) { Text("Done") } },
            dismissButton = {
                TextButton(onClick = {
                    if (Permissions.openSettings(context, Permissions.appDetailsIntent(pkg))) showInstructions = false
                }) { Text("App info") }
            },
        )
    }
}

/** Shown after saving a looser setting that has to wait; closing it goes back to the list. */
@Composable
internal fun WaitingDialog(text: String, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Looser limit waits") },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDone) { Text("OK") } },
    )
}

/** The three limit editors. */
@Composable
internal fun LimitRows(limits: AppLimits, onChange: (AppLimits) -> Unit) {
    LimitRow("Hourly time", "min per hour", limits.hourlyMin, LimitField.HOURLY_MIN, default = 15, step = 1) { onChange(limits.copy(hourlyMin = it)) }
    LimitRow("Daily time", "per day", limits.dailyMin, LimitField.DAILY_MIN, default = 60, step = 5, asDuration = true) { onChange(limits.copy(dailyMin = it)) }
    LimitRow("Opens", "opens per hour", limits.hourlyOpens, LimitField.HOURLY_OPENS, default = 5, step = 1) { onChange(limits.copy(hourlyOpens = it)) }
}

@Composable
internal fun LimitRow(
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
