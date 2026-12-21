package com.fibernet.monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fibernet.monitor.data.network.RouterApiClient
import com.fibernet.monitor.data.preferences.AppPreferences
import com.fibernet.monitor.data.repository.RouterRepository
import com.fibernet.monitor.ui.navigation.NavDestination
import com.fibernet.monitor.ui.screens.dashboard.DashboardScreen
import com.fibernet.monitor.ui.screens.dashboard.DashboardViewModel
import com.fibernet.monitor.ui.screens.security.SecurityScreen
import com.fibernet.monitor.ui.screens.security.SecurityViewModel
import com.fibernet.monitor.ui.screens.settings.SettingsScreen
import com.fibernet.monitor.ui.screens.settings.SettingsViewModel
import com.fibernet.monitor.ui.screens.tools.ToolsScreen
import com.fibernet.monitor.ui.screens.tools.ToolsViewModel
import com.fibernet.monitor.ui.screens.wifi.WifiControlScreen
import com.fibernet.monitor.ui.screens.wifi.WifiControlViewModel
import com.fibernet.monitor.ui.theme.CrimsonPrimary

@Composable
fun AppRoot(
    preferences: AppPreferences,
    modifier: Modifier = Modifier
) {
    val repository = remember {
        val apiClient = RouterApiClient()
        RouterRepository(apiClient, preferences)
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val dbHelper = remember { com.fibernet.monitor.data.db.FiberNetDatabaseHelper.getInstance(context) }

    val dashboardViewModel = remember { DashboardViewModel(repository) }
    val securityViewModel = remember { SecurityViewModel(repository) }
    val wifiControlViewModel = remember { WifiControlViewModel(repository) }
    val toolsViewModel = remember { ToolsViewModel(repository, dbHelper) }
    val settingsViewModel = remember { SettingsViewModel(repository) }

    var currentDestination by remember { mutableStateOf(NavDestination.DASHBOARD) }

    // BackHandler bertingkat: kembali ke Dashboard jika sedang di sub-halaman
    BackHandler(enabled = currentDestination != NavDestination.DASHBOARD) {
        currentDestination = NavDestination.DASHBOARD
    }

    // Auto-sync data layar saat berpindah tab (memanfaatkan cache 6s agar tidak membebani router)
    LaunchedEffect(currentDestination) {
        when (currentDestination) {
            NavDestination.DASHBOARD -> dashboardViewModel.loadData(isInitial = false)
            NavDestination.SECURITY -> securityViewModel.loadFilterList()
            NavDestination.WIFI -> wifiControlViewModel.loadConfig()
            NavDestination.TOOLS -> toolsViewModel.loadStatus()
            NavDestination.SETTINGS -> {}
        }
    }

    // Cek update aplikasi secara otomatis di background saat dibuka
    LaunchedEffect(Unit) {
        settingsViewModel.checkForUpdates(context)
    }

    val settingsState by settingsViewModel.uiState.collectAsState()
    val hasUpdate = settingsState.updateState is com.fibernet.monitor.data.model.UpdateDownloadState.Available ||
                    settingsState.updateState is com.fibernet.monitor.data.model.UpdateDownloadState.ReadyToInstall

    var showUpdateDialog by remember { mutableStateOf(false) }

    // Otomatis munculkan dialog update begitu pembaruan terdeteksi tanpa perlu klik manual
    LaunchedEffect(settingsState.updateState) {
        if (settingsState.updateState is com.fibernet.monitor.data.model.UpdateDownloadState.Available ||
            settingsState.updateState is com.fibernet.monitor.data.model.UpdateDownloadState.ReadyToInstall
        ) {
            showUpdateDialog = true
        }
    }

    if (showUpdateDialog && (hasUpdate || settingsState.updateState is com.fibernet.monitor.data.model.UpdateDownloadState.Downloading || settingsState.updateState is com.fibernet.monitor.data.model.UpdateDownloadState.Error)) {
        com.fibernet.monitor.ui.components.AppUpdateDialog(
            updateState = settingsState.updateState,
            onDismiss = { showUpdateDialog = false },
            onDownloadAndInstall = { info ->
                settingsViewModel.downloadAndInstall(context, info)
            },
            onInstallDownloaded = { path ->
                settingsViewModel.installDownloadedApk(context, path)
            }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        // Each screen has its own Scaffold + TopAppBar that already applies
        // the status-bar inset. Zeroing it here stops the inset being counted
        // twice, which pushed every TopAppBar far below the status bar.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            // Floating pill navbar: the active tab expands to icon + label,
            // the rest stay icon-only.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(999.dp)
                        )
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NavDestination.values().forEach { destination ->
                        val isSelected = currentDestination == destination
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isSelected) CrimsonPrimary else Color.Transparent
                                )
                                .clickable { currentDestination = destination }
                                .animateContentSize()
                                .padding(
                                    horizontal = if (isSelected) 16.dp else 13.dp,
                                    vertical = 10.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BadgedBox(
                                badge = {
                                    if (destination == NavDestination.SETTINGS && hasUpdate) {
                                        Badge(containerColor = CrimsonPrimary)
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = destination.icon,
                                    contentDescription = destination.title,
                                    tint = if (isSelected) {
                                        Color.White
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            if (isSelected) {
                                Text(
                                    text = destination.title,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = currentDestination,
            transitionSpec = {
                val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                (slideInHorizontally { width -> direction * (width / 3) } + fadeIn()) togetherWith
                (slideOutHorizontally { width -> -direction * (width / 3) } + fadeOut())
            },
            label = "ScreenTransition",
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) { destination ->
            when (destination) {
                NavDestination.DASHBOARD -> DashboardScreen(
                    viewModel = dashboardViewModel,
                    updateState = settingsState.updateState,
                    onTriggerUpdate = { showUpdateDialog = true }
                )
                NavDestination.SECURITY -> SecurityScreen(viewModel = securityViewModel)
                NavDestination.WIFI -> WifiControlScreen(viewModel = wifiControlViewModel)
                NavDestination.TOOLS -> ToolsScreen(viewModel = toolsViewModel)
                NavDestination.SETTINGS -> SettingsScreen(viewModel = settingsViewModel)
            }
        }
    }
}
