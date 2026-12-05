package com.tripwire.app.ui.focus

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon as AndroidIcon
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tripwire.app.R
import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.core.rules.ChangeGate.MAX_MANUAL_MINUTES
import com.tripwire.app.core.rules.FocusPreset
import com.tripwire.app.service.FocusTileService
import com.tripwire.app.system.AppInfo
import com.tripwire.app.ui.common.AppChipPicker
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.common.formatMinutes
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusScreen(onBack: () -> Unit, vm: FocusViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val apps by produceState(emptyList<AppInfo>()) { value = vm.blockableApps() }
    val available = remember(apps) { apps.mapTo(mutableSetOf()) { it.pkg } }
    val groups = state?.rules?.groups.orEmpty()
    val presets = state?.focusPresets.orEmpty()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var startingId by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }

    fun write(error: String, action: suspend () -> Unit) {
        if (saving) return
        saving = true
        actionError = null
        scope.launch {
            try {
                action()
            } catch (_: IOException) {
                actionError = error
            } finally {
                saving = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Focus presets") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Button(onClick = {
                    actionError = null
                    creating = true
                }, enabled = state != null) { Text("New preset") }
            }
            items(presets, key = { it.id }) { preset ->
                val count = preset.appsIn(groups).count { it in available }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(preset.name, style = MaterialTheme.typography.titleMedium)
                        Text("${formatMinutes(preset.minutes)} · ${BlockText.apps(count)}", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                actionError = null
                                startingId = preset.id
                            }, enabled = count > 0) { Text("Start") }
                            TextButton(onClick = {
                                actionError = null
                                editingId = preset.id
                            }) { Text("Edit") }
                        }
                    }
                }
            }
            item { AddFocusTile() }
        }
    }

    val edited = presets.firstOrNull { it.id == editingId }
    if (creating || edited != null) {
        fun closeEditor() {
            creating = false
            editingId = null
        }
        FocusPresetEditor(
            preset = edited,
            apps = apps,
            groups = groups,
            saving = saving,
            error = actionError,
            onDismiss = { if (!saving) closeEditor() },
            onSave = { preset ->
                write("Couldn't save the preset") {
                    vm.save(preset)
                    closeEditor()
                }
            },
            onDelete = { id ->
                write("Couldn't delete the preset") {
                    vm.delete(id)
                    closeEditor()
                }
            },
        )
    }

    val starting = presets.firstOrNull { it.id == startingId }
    if (starting != null) {
        val count = starting.appsIn(groups).count { it in available }
        AlertDialog(
            onDismissRequest = { if (!saving) startingId = null },
            title = { Text("Start ${starting.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Blocks ${BlockText.apps(count)} for ${formatMinutes(starting.minutes)}. This block stays active for the full duration.")
                    actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    write("Couldn't start the focus block") {
                        val started = vm.start(starting.id)
                        startingId = null
                        val message = if (started) "${starting.name} started" else "Choose installed apps for this preset"
                        scope.launch { snackbar.showSnackbar(message) }
                    }
                }, enabled = !saving && count > 0) { Text("Start focus") }
            },
            dismissButton = { TextButton(onClick = { startingId = null }, enabled = !saving) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FocusPresetEditor(
    preset: FocusPreset?,
    apps: List<AppInfo>,
    groups: List<AppGroup>,
    saving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (FocusPreset) -> Unit,
    onDelete: (String) -> Unit,
) {
    var name by rememberSaveable(preset?.id) { mutableStateOf(preset?.name.orEmpty()) }
    var minutes by rememberSaveable(preset?.id) { mutableStateOf(preset?.minutes?.toString() ?: "30") }
    var selected by rememberSaveable(preset?.id) { mutableStateOf(ArrayList(preset?.apps.orEmpty())) }
    var selectedGroups by rememberSaveable(preset?.id) { mutableStateOf(ArrayList(preset?.groupIds.orEmpty())) }
    val available = remember(apps) { apps.mapTo(mutableSetOf()) { it.pkg } }
    val duration = minutes.toIntOrNull() ?: 0
    val validDuration = duration in 1..MAX_MANUAL_MINUTES
    val direct = selected.intersect(available)
    val selectedGroupIds = groups.mapNotNullTo(mutableSetOf()) { it.id.takeIf(selectedGroups::contains) }
    val anyTarget = direct.isNotEmpty() || groups.any { it.id in selectedGroupIds && it.apps.any(available::contains) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (preset == null) "New focus preset" else "Edit focus preset", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_PRESET_NAME) },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = minutes,
                onValueChange = { value -> minutes = value.filter { it in '0'..'9' }.take(3) },
                label = { Text("Duration in minutes") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = minutes.isNotEmpty() && !validDuration,
                supportingText = { Text("1 to $MAX_MANUAL_MINUTES minutes") },
                modifier = Modifier.fillMaxWidth(),
            )
            AppChipPicker(
                apps = apps,
                selected = selected.toSet(),
                onSelectedChange = { selected = ArrayList(it) },
                groups = groups,
                selectedGroups = selectedGroups.toSet(),
                onGroupsChange = { selectedGroups = ArrayList(it) },
                maxHeight = 200.dp,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = { onSave(FocusPreset(preset?.id ?: UUID.randomUUID().toString(), name.trim(), duration, direct, selectedGroupIds)) },
                enabled = !saving && anyTarget && name.isNotBlank() && validDuration,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save preset") }
            if (preset != null) {
                TextButton(onClick = { onDelete(preset.id) }, enabled = !saving) { Text("Delete preset") }
            }
        }
    }
}

@Composable
private fun AddFocusTile() {
    val context = LocalContext.current
    var showInstructions by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(onClick = {
            if (Build.VERSION.SDK_INT >= 33) {
                val manager = context.getSystemService(StatusBarManager::class.java)
                if (manager != null) {
                    manager.requestAddTileService(
                        ComponentName(context, FocusTileService::class.java),
                        context.getString(R.string.focus_tile_label),
                        AndroidIcon.createWithResource(context, R.drawable.ic_stat_tripwire),
                        context.mainExecutor,
                    ) { result ->
                        showInstructions = when (result) {
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED,
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> false
                            else -> true
                        }
                    }
                    return@TextButton
                }
            }
            showInstructions = true
        }) { Text("Add Quick Settings tile") }
        if (showInstructions) {
            Text("Open Quick Settings, tap Edit, and add Tripwire Focus.", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private const val MAX_PRESET_NAME = 60
