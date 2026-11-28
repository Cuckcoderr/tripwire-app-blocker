package com.tripwire.app.ui.blocks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tripwire.app.core.policy.ScheduledBlock
import com.tripwire.app.ui.common.AppIcon
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.common.StatusChip
import com.tripwire.app.ui.theme.StatusColors
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun BlocksScreen(onEdit: (String) -> Unit, onCreate: (String) -> Unit, vm: BlocksViewModel = hiltViewModel()) {
    val cards by vm.cards.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val full = (cards?.size ?: 0) >= BlocksViewModel.MAX_BLOCKS

    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
            item { Text("Blocks", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp)) }
            if (cards?.isEmpty() == true) {
                item {
                    Text(
                        "No scheduled blocks. Add one to block a set of apps between two times on chosen days.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            items(cards.orEmpty(), key = { it.block.id }) { card ->
                BlockCardView(card, onClick = { onEdit(card.block.id) }, onToggle = { vm.setEnabled(card.block.id, it) })
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            ExtendedFloatingActionButton(
                onClick = { if (!full) menu = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(if (full) "Limit of 20 reached" else "Add block") },
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                BlockTemplate.entries.forEach { t ->
                    val label = when (t) {
                        BlockTemplate.CUSTOM -> "Custom"
                        else -> "${t.label} (${days(t.days)} ${t.start}–${t.end})"
                    }
                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onCreate(t.name) })
                }
            }
        }
    }
}

@Composable
private fun BlockCardView(card: BlockCard, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val b = card.block
    Card(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(b.name, style = MaterialTheme.typography.titleMedium)
                        if (card.activeUntil != null) StatusChip("Active now", StatusColors.blocked)
                    }
                    val overnight = if (!b.end.isAfter(b.start)) " (overnight)" else ""
                    Text("${days(b.days)} · ${b.start}–${b.end}$overnight", style = MaterialTheme.typography.bodyMedium)
                }
                Switch(
                    checked = b.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.semantics { contentDescription = "${b.name} block on" },
                )
            }
            if (card.groupNames.isNotEmpty()) {
                Text("Groups: ${card.groupNames.joinToString()}", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                card.apps.take(6).forEach { AppIcon(it, size = 24.dp) }
                if (card.apps.size > 6) Text("+${card.apps.size - 6}", style = MaterialTheme.typography.bodySmall)
            }
            card.pendingAt?.let {
                Text("Changes apply ${BlockText.relative(it, ZonedDateTime.now())}, when this run ends.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** "Mon–Fri", "Every day", "Mon, Wed, Sat". */
fun days(days: Set<DayOfWeek>): String {
    val weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    return when (days) {
        DayOfWeek.entries.toSet() -> "Every day"
        weekdays -> "Mon–Fri"
        setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> "Weekends"
        else -> days.sorted().joinToString { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
    }
}
