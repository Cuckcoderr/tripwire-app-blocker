package com.tripwire.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.tripwire.app.ui.apps.AppLimitsScreen
import com.tripwire.app.ui.apps.AppsScreen
import com.tripwire.app.ui.apps.GroupScreen
import com.tripwire.app.ui.blocks.BlocksScreen
import com.tripwire.app.ui.blocks.EditBlockScreen
import com.tripwire.app.ui.focus.FocusScreen
import com.tripwire.app.ui.settings.SettingsScreen
import com.tripwire.app.ui.status.StatusScreen
import kotlinx.serialization.Serializable

@Serializable object StatusRoute
@Serializable object FocusRoute
@Serializable object AppsRoute
@Serializable object BlocksRoute
@Serializable object SettingsRoute
@Serializable data class AppLimitsRoute(val pkg: String)
@Serializable data class GroupRoute(val groupId: String? = null)
@Serializable data class EditBlockRoute(val blockId: String? = null, val template: String? = null)

private data class Tab(val route: Any, val label: String, val icon: ImageVector)

@Suppress("DEPRECATION") // Icons.Filled.List: the auto-mirrored variant isn't in icons-core.
private val tabs = listOf(
    Tab(StatusRoute, "Status", Icons.Filled.Home),
    Tab(AppsRoute, "App limits", Icons.Filled.List),
    Tab(BlocksRoute, "Blocks", Icons.Filled.DateRange),
    Tab(SettingsRoute, "Settings", Icons.Filled.Settings),
)

/** Four tabs (Status, App limits, Blocks, Settings) plus the detail screens. */
@Composable
fun TripwireNavHost(focusRequested: Boolean, onFocusOpened: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val onTab = tabs.any { tab -> destination?.hasRoute(tab.route::class) == true }

    LaunchedEffect(focusRequested) {
        if (focusRequested) {
            nav.navigate(FocusRoute) { launchSingleTop = true }
            onFocusOpened()
        }
    }

    Scaffold(
        bottomBar = {
            if (onTab) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = destination?.hasRoute(tab.route::class) == true,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = StatusRoute, modifier = Modifier.padding(padding)) {
            composable<StatusRoute> { StatusScreen(onFocus = { nav.navigate(FocusRoute) }) }
            composable<FocusRoute> { FocusScreen(onBack = { nav.popBackStack() }) }
            composable<AppsRoute> { AppsScreen(onOpen = { nav.navigate(AppLimitsRoute(it)) }, onGroup = { nav.navigate(GroupRoute(it)) }) }
            composable<BlocksRoute> {
                BlocksScreen(
                    onEdit = { nav.navigate(EditBlockRoute(blockId = it)) },
                    onCreate = { nav.navigate(EditBlockRoute(template = it)) },
                )
            }
            composable<SettingsRoute> { SettingsScreen() }
            composable<GroupRoute> { GroupScreen(groupId = it.toRoute<GroupRoute>().groupId, onDone = { nav.popBackStack() }) }
            composable<AppLimitsRoute> { AppLimitsScreen(pkg = it.toRoute<AppLimitsRoute>().pkg, onBack = { nav.popBackStack() }) }
            composable<EditBlockRoute> {
                val r = it.toRoute<EditBlockRoute>()
                EditBlockScreen(blockId = r.blockId, template = r.template, onDone = { nav.popBackStack() })
            }
        }
    }
}
