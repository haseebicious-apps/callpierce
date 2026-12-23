package io.github.haseebicious.callpierce.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.haseebicious.callpierce.ui.screens.ContactsScreen
import io.github.haseebicious.callpierce.ui.screens.DebuggerScreen
import io.github.haseebicious.callpierce.ui.screens.HomeScreen
import io.github.haseebicious.callpierce.ui.screens.QrExportScreen
import io.github.haseebicious.callpierce.ui.screens.QrImportScreen
import io.github.haseebicious.callpierce.ui.screens.ScheduleScreen
import io.github.haseebicious.callpierce.ui.screens.SettingsScreen
import io.github.haseebicious.callpierce.ui.viewmodel.MainViewModel

private enum class TopLevelTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    HOME("home", "Home", Icons.Default.Shield),
    CONTACTS("contacts", "Allowlist", Icons.Default.Contacts),
    DEBUGGER("debugger", "Debugger", Icons.Default.BugReport),
    SCHEDULE("schedule", "Schedule", Icons.Default.Alarm),
    SETTINGS("settings", "Settings", Icons.Default.Settings),
}

private const val ROUTE_QR_EXPORT = "qr_export"
private const val ROUTE_QR_IMPORT = "qr_import"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallPierceRoot(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showChrome = currentRoute != ROUTE_QR_EXPORT && currentRoute != ROUTE_QR_IMPORT

    val snackbarHostState = remember { SnackbarHostState() }
    val banner by viewModel.statusBanner.collectAsStateWithLifecycle()

    LaunchedEffect(banner) {
        val msg = banner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (showChrome) {
                val title = when (currentRoute) {
                    TopLevelTab.CONTACTS.route -> "Emergency Allowlist"
                    TopLevelTab.DEBUGGER.route -> "Live Call Debugger"
                    TopLevelTab.SCHEDULE.route -> "Morning Un-Mute"
                    TopLevelTab.SETTINGS.route -> "Settings"
                    else -> "CallPierce"
                }
                TopAppBar(title = { Text(title) })
            }
        },
        bottomBar = {
            if (showChrome) {
                NavigationBar {
                    TopLevelTab.entries.forEach { tab ->
                        val selected = currentRoute == tab.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TopLevelTab.HOME.route,
            modifier = if (showChrome) Modifier.padding(innerPadding) else Modifier,
        ) {
            composable(TopLevelTab.HOME.route) {
                HomeScreen(
                    viewModel = viewModel,
                    onNavigateToContacts = {
                        navController.navigate(TopLevelTab.CONTACTS.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                )
            }
            composable(TopLevelTab.CONTACTS.route) {
                ContactsScreen(
                    viewModel = viewModel,
                    onOpenQrExport = { navController.navigate(ROUTE_QR_EXPORT) },
                    onOpenQrImport = { navController.navigate(ROUTE_QR_IMPORT) },
                )
            }
            composable(TopLevelTab.DEBUGGER.route) {
                DebuggerScreen(viewModel = viewModel)
            }
            composable(TopLevelTab.SCHEDULE.route) {
                ScheduleScreen(viewModel = viewModel)
            }
            composable(TopLevelTab.SETTINGS.route) {
                SettingsScreen(viewModel = viewModel)
            }
            composable(ROUTE_QR_EXPORT) {
                QrExportScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(ROUTE_QR_IMPORT) {
                QrImportScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
