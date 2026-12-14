package com.example.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.DroidSpaceViewModel
import com.example.ui.screens.AdvancedSettingsScreen
import com.example.ui.screens.ApkImporterScreen
import com.example.ui.screens.AppLauncherScreen
import com.example.ui.screens.BackupRestoreScreen
import com.example.ui.screens.CreateDeviceScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DeviceManagerScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.HardwareConfigScreen
import com.example.ui.screens.InstalledAppsScreen
import com.example.ui.screens.PermissionManagerScreen
import com.example.ui.screens.ProfileEditorScreen
import com.example.ui.screens.Routes
import com.example.ui.screens.StorageManagerScreen
import com.example.ui.theme.DroidSpaceTheme

@Composable
fun DroidSpaceApp(viewModel: DroidSpaceViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val selectedDeviceId by viewModel.selectedDeviceId.collectAsStateWithLifecycle()
    val hostCaps by viewModel.hostCapabilities.collectAsStateWithLifecycle()
    val storageMap by viewModel.storageUsageMap.collectAsStateWithLifecycle()
    val pendingInspection by viewModel.pendingApkInspection.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val lenses by viewModel.cameraLenses.collectAsStateWithLifecycle()
    val sensors by viewModel.sensorInventory.collectAsStateWithLifecycle()
    val liveSensors by viewModel.liveSensorReading.collectAsStateWithLifecycle()
    val locationSnapshot by viewModel.locationSnapshot.collectAsStateWithLifecycle()
    val hostPermissions by viewModel.hostPermissionAudit.collectAsStateWithLifecycle()
    val sandboxPermissions by viewModel.selectedDevicePermissions.collectAsStateWithLifecycle()
    val micLevelDb by viewModel.micLevelDb.collectAsStateWithLifecycle()
    val isMicMonitoring by viewModel.isMicMonitoring.collectAsStateWithLifecycle()
    val diagnosticLogs by viewModel.diagnosticLogs.collectAsStateWithLifecycle()
    val verificationChecks by viewModel.verificationChecks.collectAsStateWithLifecycle()

    val selectedDevice = devices.firstOrNull { it.id == selectedDeviceId } ?: devices.firstOrNull()
    val appsForSelectedDevice = apps.filter { it.deviceId == selectedDevice?.id }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: Routes.DASHBOARD

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(statusBanner) {
        statusBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    val topLevelTabs = listOf(
        Triple(Routes.DASHBOARD, "Dashboard", Icons.Filled.Dashboard to Icons.Outlined.Dashboard),
        Triple(Routes.DEVICE_MANAGER, "Devices", Icons.Filled.PhoneAndroid to Icons.Outlined.PhoneAndroid),
        Triple(Routes.APP_LAUNCHER, "Apps", Icons.Filled.Apps to Icons.Outlined.Apps),
        Triple(Routes.HARDWARE_CONFIG, "Hardware", Icons.Filled.Sensors to Icons.Outlined.Sensors)
    )
    val showTopLevelNav = currentRoute in topLevelTabs.map { it.first }

    DroidSpaceTheme(
        darkTheme = settings.darkTheme,
        dynamicColor = settings.dynamicColor
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 680.dp

            val navigateTab: (String) -> Unit = { route ->
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }

            Scaffold(
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (showTopLevelNav && !useRail) {
                        NavigationBar(
                            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                        ) {
                            topLevelTabs.forEach { (route, label, icons) ->
                                val selected = currentRoute == route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTab(route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) icons.first else icons.second,
                                            contentDescription = label
                                        )
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("nav_tab_$route")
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
                    if (showTopLevelNav && useRail) {
                        NavigationRail {
                            topLevelTabs.forEach { (route, label, icons) ->
                                val selected = currentRoute == route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTab(route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) icons.first else icons.second,
                                            contentDescription = label
                                        )
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        NavHost(
                            navController = navController,
                            startDestination = Routes.DASHBOARD
                        ) {
                            composable(Routes.DASHBOARD) {
                                DashboardScreen(
                                    devices = devices,
                                    apps = apps,
                                    hostCapabilities = hostCaps,
                                    storageUsageMap = storageMap,
                                    onToggleDevice = viewModel::toggleDeviceRunning,
                                    onSelectAndLaunchDevice = { profile ->
                                        viewModel.selectDevice(profile.id)
                                        navigateTab(Routes.APP_LAUNCHER)
                                    },
                                    onNavigateRoute = { route ->
                                        if (route in topLevelTabs.map { it.first }) navigateTab(route)
                                        else navController.navigate(route)
                                    }
                                )
                            }

                            composable(Routes.DEVICE_MANAGER) {
                                DeviceManagerScreen(
                                    devices = devices,
                                    apps = apps,
                                    storageUsageMap = storageMap,
                                    onToggleDevice = viewModel::toggleDeviceRunning,
                                    onCreateDevice = { navController.navigate(Routes.CREATE_DEVICE) },
                                    onEditDevice = { navController.navigate(Routes.profileEditor(it.id)) },
                                    onCloneDevice = viewModel::cloneDevice,
                                    onDeleteDevice = viewModel::deleteDevice,
                                    onOpenApps = { profile ->
                                        viewModel.selectDevice(profile.id)
                                        navigateTab(Routes.APP_LAUNCHER)
                                    },
                                    onOpenStorage = {
                                        viewModel.selectDevice(it.id)
                                        navController.navigate(Routes.STORAGE_MANAGER)
                                    }
                                )
                            }

                            composable(Routes.CREATE_DEVICE) {
                                CreateDeviceScreen(
                                    onBack = { navController.popBackStack() },
                                    onSave = viewModel::saveDeviceProfile
                                )
                            }

                            composable(
                                route = Routes.PROFILE_EDITOR_PATTERN,
                                arguments = listOf(navArgument("deviceId") { type = NavType.StringType })
                            ) { entry ->
                                val id = entry.arguments?.getString("deviceId")
                                val target = devices.firstOrNull { it.id == id }
                                ProfileEditorScreen(
                                    profile = target,
                                    onBack = { navController.popBackStack() },
                                    onSave = viewModel::saveDeviceProfile
                                )
                            }

                            composable(Routes.APK_IMPORTER) {
                                ApkImporterScreen(
                                    devices = devices,
                                    selectedDevice = selectedDevice,
                                    pendingInspection = pendingInspection,
                                    hasSampleGuestApk = viewModel.hasSampleGuestApk,
                                    onSelectDevice = viewModel::selectDevice,
                                    onPickApkUri = viewModel::inspectApkUri,
                                    onLoadSampleGuestApk = viewModel::inspectSampleGuestApk,
                                    onInstallApk = viewModel::installInspectedApk,
                                    onClearPending = viewModel::clearPendingApk,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(Routes.APP_LAUNCHER) {
                                AppLauncherScreen(
                                    devices = devices,
                                    selectedDevice = selectedDevice,
                                    appsForDevice = appsForSelectedDevice,
                                    onSelectDevice = viewModel::selectDevice,
                                    onLaunchBuiltInProbe = viewModel::launchBuiltInProbe,
                                    onLaunchApp = viewModel::launchApp,
                                    onImportApk = { navController.navigate(Routes.APK_IMPORTER) },
                                    onManageInstalled = { navController.navigate(Routes.INSTALLED_APPS) }
                                )
                            }

                            composable(Routes.INSTALLED_APPS) {
                                InstalledAppsScreen(
                                    devices = devices,
                                    apps = apps,
                                    onLaunchApp = viewModel::launchApp,
                                    onStopApp = viewModel::stopApp,
                                    onCloneInstance = viewModel::cloneAppInstance,
                                    onUninstallApp = viewModel::uninstallApp,
                                    onImportApk = { navController.navigate(Routes.APK_IMPORTER) },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(Routes.STORAGE_MANAGER) {
                                StorageManagerScreen(
                                    devices = devices,
                                    storageUsageMap = storageMap,
                                    onClearCache = viewModel::clearCache,
                                    onVerifyIsolation = viewModel::verifyStorageIsolation,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(Routes.PERMISSION_MANAGER) {
                                PermissionManagerScreen(
                                    hostAudit = hostPermissions,
                                    selectedDevice = selectedDevice,
                                    sandboxPermissions = sandboxPermissions,
                                    onPermissionResult = viewModel::refreshHostAndPermissions,
                                    onToggleSandboxPermission = viewModel::togglePermission,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(Routes.HARDWARE_CONFIG) {
                                HardwareConfigScreen(
                                    devices = devices,
                                    selectedDevice = selectedDevice,
                                    cameraBridge = viewModel.cameraBridge,
                                    lenses = lenses,
                                    sensors = sensors,
                                    liveSensors = liveSensors,
                                    locationSnapshot = locationSnapshot,
                                    micLevelDb = micLevelDb,
                                    isMicMonitoring = isMicMonitoring,
                                    mediaOutputDir = selectedDevice?.let { viewModel.getDeviceMediaDir(it) },
                                    onSelectDevice = viewModel::selectDevice,
                                    onUpdateHardwareConfig = viewModel::updateHardwareConfig,
                                    onStartSensorStream = viewModel::startSensorStream,
                                    onRefreshLocation = viewModel::refreshLocation,
                                    onRunMicTest = viewModel::runMicTest,
                                    onRunSpeakerTest = viewModel::runSpeakerToneTest,
                                    onLogHardwareEvent = viewModel::logDiagnostic,
                                    onRecordVerification = viewModel::recordVerification,
                                    onRefreshPermissions = viewModel::refreshHostAndPermissions,
                                    onNavigateDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) }
                                )
                            }

                            composable(Routes.DIAGNOSTICS) {
                                DiagnosticsScreen(
                                    samsungMatrix = viewModel.buildSamsungCameraMatrix(verificationChecks),
                                    platformMatrix = viewModel.buildPlatformCompatibilityMatrix(verificationChecks),
                                    logs = diagnosticLogs,
                                    onClearLogs = viewModel::clearLogs,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(Routes.BACKUP_RESTORE) {
                                BackupRestoreScreen(
                                    devices = devices,
                                    onExportDevice = viewModel::exportBackup,
                                    onRestoreBackup = viewModel::restoreBackup,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(Routes.SETTINGS) {
                                AdvancedSettingsScreen(
                                    settings = settings,
                                    avfSupported = hostCaps.avfPrivilegedPermissionGranted,
                                    onDarkThemeChange = viewModel::updateDarkTheme,
                                    onDynamicColorChange = viewModel::updateDynamicColor,
                                    onSandboxIsolationChange = viewModel::updateSandboxIsolation,
                                    onReadOnlyDexChange = viewModel::updateReadOnlyDex,
                                    onAutoCrashRecoveryChange = viewModel::updateAutoCrashRecovery,
                                    onBackendChange = viewModel::updatePreferredBackend,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
