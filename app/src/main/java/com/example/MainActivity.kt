package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.model.AuthUser
import com.example.data.model.ThemePreference
import com.example.ui.AuthViewModel
import com.example.ui.ShipWaterViewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.PumpControlScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.ShipWaterTheme

const val ROUTE_DASHBOARD = "dashboard"
const val ROUTE_PUMP_CONTROL = "pump_control"
const val ROUTE_HISTORY = "history"
const val ROUTE_SETTINGS = "settings"

private data class ShipNavTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val shipNavTabs = listOf(
    ShipNavTab(
        route = ROUTE_DASHBOARD,
        label = "Dasbor",
        selectedIcon = Icons.Filled.Dashboard,
        unselectedIcon = Icons.Outlined.Dashboard
    ),
    ShipNavTab(
        route = ROUTE_PUMP_CONTROL,
        label = "Pompa",
        selectedIcon = Icons.Filled.PowerSettingsNew,
        unselectedIcon = Icons.Outlined.PowerSettingsNew
    ),
    ShipNavTab(
        route = ROUTE_HISTORY,
        label = "Riwayat",
        selectedIcon = Icons.Filled.History,
        unselectedIcon = Icons.Outlined.History
    ),
    ShipNavTab(
        route = ROUTE_SETTINGS,
        label = "Pengaturan",
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as ShipWaterApp

        setContent {
            val authViewModel: AuthViewModel = viewModel(
                factory = AuthViewModel.Factory(app.authRepository)
            )
            val shipViewModel: ShipWaterViewModel = viewModel(
                factory = ShipWaterViewModel.Factory(app.shipWaterRepository)
            )

            val currentUser by authViewModel.currentUser.collectAsStateWithLifecycle()
            val authUiState by authViewModel.uiState.collectAsStateWithLifecycle()
            val firebaseAuthConfigured by authViewModel.firebaseAuthConfigured.collectAsStateWithLifecycle()
            val monitorState by shipViewModel.monitorState.collectAsStateWithLifecycle()

            var splashFinished by rememberSaveable { mutableStateOf(false) }

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { }

            LaunchedEffect(currentUser) {
                if (currentUser != null &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !shipViewModel.hasNotificationPermission()
                ) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            val darkTheme = when (monitorState.settings.themePreference) {
                ThemePreference.DARK -> true
                ThemePreference.LIGHT -> false
                ThemePreference.SYSTEM -> isSystemInDarkTheme()
            }

            ShipWaterTheme(darkTheme = darkTheme) {
                if (!splashFinished) {
                    SplashScreen(onSplashFinished = { splashFinished = true })
                } else {
                    val user = currentUser
                    if (user == null) {
                        AuthScreen(
                            uiState = authUiState,
                            firebaseAuthConfigured = firebaseAuthConfigured,
                            onLogin = authViewModel::login,
                            onRegister = authViewModel::register,
                            onClearError = authViewModel::clearError
                        )
                    } else {
                        key(user.uid) {
                            ShipWaterMainShell(
                                currentUser = user,
                                viewModel = shipViewModel,
                                onLogout = authViewModel::logout
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShipWaterMainShell(
    currentUser: AuthUser,
    viewModel: ShipWaterViewModel,
    onLogout: () -> Unit
) {
    val monitorState by viewModel.monitorState.collectAsStateWithLifecycle()
    val historyState by viewModel.historyState.collectAsStateWithLifecycle()
    val lastCommand by viewModel.lastCommand.collectAsStateWithLifecycle()
    val localTestStatus by viewModel.localTestStatus.collectAsStateWithLifecycle()
    val firebaseTestStatus by viewModel.firebaseTestStatus.collectAsStateWithLifecycle()
    val feedback by viewModel.feedback.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(feedback) {
        if (feedback != null) {
            snackbarHostState.showSnackbar(feedback!!)
            viewModel.clearFeedback()
        }
    }

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        shipNavTabs.forEach { tab ->
                            val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(tab.route) },
                                icon = {
                                    ShipTabIcon(
                                        tab = tab,
                                        selected = selected,
                                        unreadAlerts = monitorState.unreadAlertCount
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        shipNavTabs.forEach { tab ->
                            val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(tab.route) },
                                icon = {
                                    ShipTabIcon(
                                        tab = tab,
                                        selected = selected,
                                        unreadAlerts = monitorState.unreadAlertCount
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("rail_${tab.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_DASHBOARD,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_DASHBOARD) {
                        DashboardScreen(
                            uiState = monitorState,
                            onSetDataSourceMode = viewModel::setDataSourceMode,
                            onNavigateToControl = { navigateTo(ROUTE_PUMP_CONTROL) },
                            onNavigateToSettings = { navigateTo(ROUTE_SETTINGS) },
                            onDemoSetLevel = viewModel::demoSetLevel,
                            onDemoToggleSensorFault = viewModel::demoToggleSensorFault,
                            onDemoToggleStale = viewModel::demoToggleStale,
                            onDemoReset = viewModel::demoReset
                        )
                    }

                    composable(ROUTE_PUMP_CONTROL) {
                        PumpControlScreen(
                            uiState = monitorState,
                            lastCommand = lastCommand,
                            recentCommands = historyState.commandLogs,
                            onSendCommand = { cmdType -> viewModel.executeCommand(cmdType, currentUser) }
                        )
                    }

                    composable(ROUTE_HISTORY) {
                        HistoryScreen(
                            historyState = historyState,
                            thresholds = monitorState.settings.thresholds,
                            onAcknowledgeAlert = viewModel::acknowledgeAlert,
                            onAcknowledgeAllAlerts = viewModel::acknowledgeAllAlerts,
                            onClearCurrentModeHistory = viewModel::clearHistoryForCurrentMode
                        )
                    }

                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            uiState = monitorState,
                            currentUser = currentUser,
                            localTestStatus = localTestStatus,
                            firebaseTestStatus = firebaseTestStatus,
                            onSetDataSourceMode = viewModel::setDataSourceMode,
                            onSaveLocalConnection = viewModel::updateLocalConnection,
                            onTestLocalConnection = viewModel::testLocalConnection,
                            onSaveFirebase = viewModel::updateFirebaseSettings,
                            onTestFirebase = viewModel::testFirebaseConnection,
                            onSyncNow = viewModel::syncLocalAndCloudNow,
                            onSaveThresholds = viewModel::updateThresholds,
                            onSaveCalibration = viewModel::updateCalibration,
                            onSetNotifications = viewModel::setNotificationsEnabled,
                            onSetSound = viewModel::setSoundEnabled,
                            onSelectTheme = viewModel::setThemePreference,
                            onLogout = onLogout
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShipTabIcon(
    tab: ShipNavTab,
    selected: Boolean,
    unreadAlerts: Int
) {
    val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
    if (tab.route == ROUTE_HISTORY && unreadAlerts > 0) {
        BadgedBox(
            badge = {
                Badge {
                    Text(if (unreadAlerts > 99) "99+" else unreadAlerts.toString())
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = tab.label)
        }
    } else {
        Icon(imageVector = icon, contentDescription = tab.label)
    }
}
