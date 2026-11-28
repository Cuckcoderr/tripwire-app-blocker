package com.tripwire.app.ui.common

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tripwire.app.core.policy.AppGroup
import com.tripwire.app.system.AppInfo
import kotlinx.coroutines.delay

/**
 * Whether [app] matches a search. Short searches match the start of any word in the name, so
 * "i" finds "Instagram" but not every name with an i in it; from 3 letters it matches anywhere.
 */
fun matchesSearch(app: AppInfo, query: String): Boolean {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return true
    val label = app.label.lowercase()
    return label.split(' ', '-', '_', '.', ':').any { it.startsWith(q) } || label.startsWith(q) || (q.length >= 3 && q in label)
}

/** [apps] narrowed by [query]; names that start with it come first. */
fun searchApps(apps: List<AppInfo>, query: String): List<AppInfo> {
    if (query.isBlank()) return apps
    val q = query.trim().lowercase()
    return apps.filter { matchesSearch(it, q) }.sortedBy { !it.label.lowercase().startsWith(q) }
}

/**
 * Pick apps as chips, with a search box above them. Picked apps move to the top of the list,
 * highlighted, and stay there whatever the search, so several can be picked in a row. With
 * [groups], group chips come first and pick every app in the group.
 *
 * When the search box is focused and the keyboard is up, the box and the results below it are
 * scrolled into view. The screen holding the picker must leave room for the keyboard (imePadding).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun AppChipPicker(
    apps: List<AppInfo>,
    selected: Set<String>,
    onSelectedChange: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    groups: List<AppGroup> = emptyList(),
    selectedGroups: Set<String> = emptySet(),
    onGroupsChange: (Set<String>) -> Unit = {},
    maxHeight: Dp = 280.dp,
) {
    var query by remember { mutableStateOf("") }
    val picked = remember(apps, selected) { apps.filter { it.pkg in selected } }
    val others = remember(apps, selected, query) { searchApps(apps.filter { it.pkg !in selected }, query) }
    val shown = picked + others

    // Keep the search box and its results above the keyboard.
    val searchArea = remember { BringIntoViewRequester() }
    var searchFocused by remember { mutableStateOf(false) }
    var fieldSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val imeBottom = WindowInsets.ime.getBottom(density)
    LaunchedEffect(searchFocused, imeBottom) {
        if (!searchFocused || imeBottom == 0) return@LaunchedEffect
        delay(KEYBOARD_SETTLE_MS) // restarts on every step of the keyboard sliding in
        val below = with(density) { RESULTS_IN_VIEW.toPx() }
        searchArea.bringIntoView(Rect(0f, 0f, fieldSize.width.toFloat(), fieldSize.height + below))
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (groups.isNotEmpty()) {
            Text("Groups", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { g ->
                    FilterChip(
                        selected = g.id in selectedGroups,
                        onClick = { onGroupsChange(if (g.id in selectedGroups) selectedGroups - g.id else selectedGroups + g.id) },
                        label = { Text("${g.name} · ${g.apps.size}") },
                    )
                }
            }
            Text("Apps", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search apps") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, contentDescription = "Clear search") }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(searchArea)
                .onSizeChanged { fieldSize = it }
                .onFocusChanged { searchFocused = it.isFocused },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState()),
        ) {
            shown.forEach { app ->
                FilterChip(
                    selected = app.pkg in selected,
                    onClick = { onSelectedChange(if (app.pkg in selected) selected - app.pkg else selected + app.pkg) },
                    label = { Text(app.label) },
                    leadingIcon = { AppIcon(app.pkg, size = 18.dp) },
                )
            }
            if (others.isEmpty() && query.isNotBlank()) {
                Text(
                    if (picked.isEmpty()) "No apps match \"$query\"." else "No other apps match \"$query\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private const val KEYBOARD_SETTLE_MS = 150L
private val RESULTS_IN_VIEW = 200.dp
