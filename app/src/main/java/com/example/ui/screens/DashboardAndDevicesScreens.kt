package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.DevicePresetVendor
import com.example.core.model.HostCapabilities
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.core.model.VirtualStorageUsage
import com.example.profilemanager.DeviceIdentityVirtualizer
import com.example.profilemanager.DeviceProfilePresets
import com.example.ui.components.DroidSpaceTopBar
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import java.util.UUID

// 1. DASHBOARD SCREEN
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    devices: List<VirtualDeviceProfile>,
    apps: List<VirtualAppInfo>,
    hostCapabilities: HostCapabilities,
    storageUsageMap: Map<String, VirtualStorageUsage>,
    onToggleDevice: (VirtualDeviceProfile) -> Unit,
    onSelectAndLaunchDevice: (VirtualDeviceProfile) -> Unit,
    onNavigateRoute: (String) -> Unit
) {
    val runningCount = devices.count { it.isRunning }

    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Droid Space",
                subtitle = "${hostCapabilities.hostManufacturer} ${hostCapabilities.hostModel} • Android ${hostCapabilities.hostRelease}",
                actions = {
                    IconButton(
                        onClick = { onNavigateRoute(Routes.SETTINGS) },
                        modifier = Modifier.testTag("dashboard_settings_button")
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = "Advanced Settings")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { onNavigateRoute(Routes.CREATE_DEVICE) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("dashboard_create_device_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Create Virtual Device")
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(176.dp)
                        .clip(RoundedCornerShape(22.dp))
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_droidspace_hero_1797263663769),
                        contentDescription = stringResource(R.string.cd_hero_banner),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Black.copy(alpha = 0.20f),
                                        Color(0xFF0B0F17).copy(alpha = 0.88f)
                                    )
                                )
                            )
                            .padding(18.dp),
                        contentAlignment = Alignment.BottomStart
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill(
                                text = "NO-ROOT COMPATIBILITY CONTAINER • $runningCount ACTIVE",
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                                contentColor = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Isolated Virtual Android Environments",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White
                            )
                            Text(
                                text = "ARM64 ${hostCapabilities.supportedAbis.firstOrNull() ?: "arm64-v8a"} • Host RAM ${hostCapabilities.availableRamMb}/${hostCapabilities.totalRamMb} MB free",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricChip(
                        label = "DEVICES",
                        value = "${devices.size} Profiles",
                        modifier = Modifier.weight(1f)
                    )
                    MetricChip(
                        label = "VIRTUAL APPS",
                        value = "${apps.size} Installed",
                        modifier = Modifier.weight(1f)
                    )
                    MetricChip(
                        label = "PROCESS RAM",
                        value = "${hostCapabilities.appProcessRamUsedMb} MB",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Host & AVF Virtualization Probe", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            text = hostCapabilities.avfSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Control Modules",
                    subtitle = "Direct access to every Droid Space subsystem",
                    icon = Icons.Default.DeveloperBoard
                )
                Spacer(Modifier.height(8.dp))
                val shortcuts = listOf(
                    Triple("APK Importer", Icons.Default.FileDownload, Routes.APK_IMPORTER),
                    Triple("App Launcher", Icons.Default.Apps, Routes.APP_LAUNCHER),
                    Triple("Installed Apps", Icons.Default.FolderSpecial, Routes.INSTALLED_APPS),
                    Triple("Storage Manager", Icons.Default.Storage, Routes.STORAGE_MANAGER),
                    Triple("Permissions", Icons.Default.Security, Routes.PERMISSION_MANAGER),
                    Triple("Hardware Lab", Icons.Default.Sensors, Routes.HARDWARE_CONFIG),
                    Triple("Diagnostics", Icons.Default.BugReport, Routes.DIAGNOSTICS),
                    Triple("Backup & Restore", Icons.Default.Backup, Routes.BACKUP_RESTORE)
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = 4
                ) {
                    shortcuts.forEach { (label, icon, route) ->
                        Surface(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .widthIn(min = 148.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onNavigateRoute(route) }
                                .testTag("shortcut_${route}"),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Virtual Devices",
                    subtitle = "Start, inspect, or launch apps inside isolated profiles",
                    icon = Icons.Default.PhoneAndroid
                )
            }

            items(devices, key = { it.id }) { profile ->
                val usage = storageUsageMap[profile.id]
                val appCount = apps.count { it.deviceId == profile.id }
                VirtualDeviceDashboardCard(
                    profile = profile,
                    appCount = appCount,
                    storageUsage = usage,
                    onToggleRunning = { onToggleDevice(profile) },
                    onOpenLauncher = { onSelectAndLaunchDevice(profile) },
                    onEditProfile = { onNavigateRoute(Routes.profileEditor(profile.id)) }
                )
            }
        }
    }
}

@Composable
fun VirtualDeviceDashboardCard(
    profile: VirtualDeviceProfile,
    appCount: Int,
    storageUsage: VirtualStorageUsage?,
    onToggleRunning: () -> Unit,
    onOpenLauncher: () -> Unit,
    onEditProfile: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_card_${profile.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(profile.name, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "${profile.manufacturer} ${profile.model} • Android ${profile.androidVersion} (API ${profile.apiLevel})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(
                    text = if (profile.isRunning) "RUNNING" else "STOPPED",
                    containerColor = if (profile.isRunning) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (profile.isRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricChip("DISPLAY", "${profile.screenWidthPx}x${profile.screenHeightPx} @ ${profile.densityDpi}dpi", Modifier.weight(1f))
                MetricChip("RAM QUOTA", "${profile.ramAllocationMb} MB", Modifier.weight(0.75f))
                MetricChip("STORAGE", formatBytes(storageUsage?.totalBytes ?: 0L), Modifier.weight(0.85f))
            }

            val quotaBytes = (storageUsage?.quotaBytes ?: (profile.storageQuotaMb * 1024L * 1024L)).coerceAtLeast(1L)
            val progress = ((storageUsage?.totalBytes ?: 0L).toFloat() / quotaBytes.toFloat()).coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onToggleRunning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (profile.isRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_device_${profile.id}")
                ) {
                    Icon(
                        imageVector = if (profile.isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = if (profile.isRunning) stringResource(R.string.cd_stop_device) else stringResource(R.string.cd_start_device)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (profile.isRunning) "Stop" else "Start")
                }

                OutlinedButton(
                    onClick = onOpenLauncher,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("open_launcher_${profile.id}")
                ) {
                    Icon(Icons.Default.Apps, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Apps ($appCount)")
                }

                IconButton(
                    onClick = onEditProfile,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("edit_device_${profile.id}")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit profile")
                }
            }
        }
    }
}

// 2. VIRTUAL DEVICE MANAGER SCREEN
@Composable
fun DeviceManagerScreen(
    devices: List<VirtualDeviceProfile>,
    apps: List<VirtualAppInfo>,
    storageUsageMap: Map<String, VirtualStorageUsage>,
    onToggleDevice: (VirtualDeviceProfile) -> Unit,
    onCreateDevice: () -> Unit,
    onEditDevice: (VirtualDeviceProfile) -> Unit,
    onCloneDevice: (VirtualDeviceProfile) -> Unit,
    onDeleteDevice: (VirtualDeviceProfile) -> Unit,
    onOpenApps: (VirtualDeviceProfile) -> Unit,
    onOpenStorage: (VirtualDeviceProfile) -> Unit
) {
    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Virtual Device Manager",
                subtitle = "${devices.size} isolated profiles configured"
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onCreateDevice,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("manager_create_device_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Create Virtual Device")
            }
        }
    ) { padding ->
        if (devices.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("No Virtual Devices Yet", style = MaterialTheme.typography.titleLarge)
                    Text("Create a Samsung, Pixel, OPPO, OnePlus, Xiaomi, or custom Android profile.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onCreateDevice) { Text("Create Device") }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(devices, key = { it.id }) { profile ->
                    val usage = storageUsageMap[profile.id]
                    val appCount = apps.count { it.deviceId == profile.id }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(profile.name, style = MaterialTheme.typography.titleLarge)
                                    Text(
                                        "${profile.vendor.displayName} • ${profile.brand}/${profile.model} (${profile.deviceCodename})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        "Folder: DroidSpace/Devices/${profile.storageFolderName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                StatusPill(
                                    text = if (profile.isRunning) "ACTIVE" else "IDLE",
                                    containerColor = if (profile.isRunning) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = if (profile.isRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Text(
                                "API ${profile.apiLevel} (Android ${profile.androidVersion}) • ${profile.screenWidthPx}x${profile.screenHeightPx} (${profile.densityDpi} dpi) • ${formatBytes(usage?.totalBytes ?: 0L)} used",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onToggleDevice(profile) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (profile.isRunning) "Stop" else "Start")
                                }
                                OutlinedButton(
                                    onClick = { onOpenApps(profile) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Apps ($appCount)")
                                }
                                IconButton(onClick = { onEditDevice(profile) }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit profile")
                                }
                                IconButton(onClick = { onCloneDevice(profile) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Clone device")
                                }
                                IconButton(onClick = { onOpenStorage(profile) }) {
                                    Icon(Icons.Default.Storage, contentDescription = "Storage manager")
                                }
                                IconButton(onClick = { onDeleteDevice(profile) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete device", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 3. CREATE DEVICE SCREEN
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateDeviceScreen(
    onBack: () -> Unit,
    onSave: (VirtualDeviceProfile) -> Unit
) {
    var selectedTemplate by remember { mutableStateOf(DeviceProfilePresets.templates.first()) }
    var vendor by remember { mutableStateOf(selectedTemplate.vendor) }
    var name by remember { mutableStateOf(selectedTemplate.title) }
    var manufacturer by remember { mutableStateOf(selectedTemplate.manufacturer) }
    var brand by remember { mutableStateOf(selectedTemplate.brand) }
    var model by remember { mutableStateOf(selectedTemplate.model) }
    var codename by remember { mutableStateOf(selectedTemplate.deviceCodename) }
    var fingerprint by remember { mutableStateOf(selectedTemplate.buildFingerprint) }
    var androidVersion by remember { mutableStateOf(selectedTemplate.androidVersion) }
    var apiLevel by remember { mutableStateOf(selectedTemplate.apiLevel.toString()) }
    var widthPx by remember { mutableStateOf(selectedTemplate.screenWidthPx.toString()) }
    var heightPx by remember { mutableStateOf(selectedTemplate.screenHeightPx.toString()) }
    var densityDpi by remember { mutableStateOf(selectedTemplate.densityDpi.toString()) }
    var ramMb by remember { mutableStateOf(selectedTemplate.ramAllocationMb.toString()) }
    var storageMb by remember { mutableStateOf(selectedTemplate.storageQuotaMb.toString()) }

    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Create Virtual Device",
                subtitle = "Manufacturer presets & custom builder",
                showBack = true,
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Device Preset Templates", style = MaterialTheme.typography.titleMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DeviceProfilePresets.templates.forEach { tpl ->
                    FilterChip(
                        selected = selectedTemplate == tpl && vendor != DevicePresetVendor.CUSTOM,
                        onClick = {
                            selectedTemplate = tpl
                            vendor = tpl.vendor
                            name = tpl.title
                            manufacturer = tpl.manufacturer
                            brand = tpl.brand
                            model = tpl.model
                            codename = tpl.deviceCodename
                            fingerprint = tpl.buildFingerprint
                            androidVersion = tpl.androidVersion
                            apiLevel = tpl.apiLevel.toString()
                            widthPx = tpl.screenWidthPx.toString()
                            heightPx = tpl.screenHeightPx.toString()
                            densityDpi = tpl.densityDpi.toString()
                            ramMb = tpl.ramAllocationMb.toString()
                            storageMb = tpl.storageQuotaMb.toString()
                        },
                        label = { Text(tpl.title) }
                    )
                }
                FilterChip(
                    selected = vendor == DevicePresetVendor.CUSTOM,
                    onClick = {
                        vendor = DevicePresetVendor.CUSTOM
                        name = "Custom Android 16 Device"
                    },
                    label = { Text("Custom Builder") }
                )
            }

            ProfileFormFields(
                name = name, onNameChange = { name = it },
                manufacturer = manufacturer, onManufacturerChange = { manufacturer = it },
                brand = brand, onBrandChange = { brand = it },
                model = model, onModelChange = { model = it },
                codename = codename, onCodenameChange = { codename = it },
                fingerprint = fingerprint, onFingerprintChange = { fingerprint = it },
                androidVersion = androidVersion, onAndroidVersionChange = { androidVersion = it },
                apiLevel = apiLevel, onApiLevelChange = { apiLevel = it },
                widthPx = widthPx, onWidthChange = { widthPx = it },
                heightPx = heightPx, onHeightChange = { heightPx = it },
                densityDpi = densityDpi, onDensityChange = { densityDpi = it },
                ramMb = ramMb, onRamChange = { ramMb = it },
                storageMb = storageMb, onStorageChange = { storageMb = it }
            )

            Button(
                onClick = {
                    val created = DeviceProfilePresets.createFromTemplate(selectedTemplate, name.ifBlank { "Virtual Device" }).copy(
                        id = UUID.randomUUID().toString(),
                        vendor = vendor,
                        manufacturer = manufacturer.ifBlank { "Google" },
                        brand = brand.ifBlank { "google" },
                        model = model.ifBlank { "Generic" },
                        deviceCodename = codename.ifBlank { "generic_arm64" },
                        buildFingerprint = fingerprint,
                        androidVersion = androidVersion.ifBlank { "16" },
                        apiLevel = apiLevel.toIntOrNull()?.coerceIn(24, 36) ?: 36,
                        screenWidthPx = widthPx.toIntOrNull()?.coerceIn(480, 2560) ?: 1080,
                        screenHeightPx = heightPx.toIntOrNull()?.coerceIn(800, 4096) ?: 2400,
                        densityDpi = densityDpi.toIntOrNull()?.coerceIn(160, 720) ?: 420,
                        ramAllocationMb = ramMb.toIntOrNull()?.coerceIn(512, 16384) ?: 4096,
                        storageQuotaMb = storageMb.toIntOrNull()?.coerceIn(512, 65536) ?: 8192
                    )
                    onSave(created)
                    onBack()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("save_new_device_button")
            ) {
                Text("Create Virtual Device Profile")
            }
        }
    }
}

// 4. DEVICE PROFILE EDITOR SCREEN
@Composable
fun ProfileEditorScreen(
    profile: VirtualDeviceProfile?,
    onBack: () -> Unit,
    onSave: (VirtualDeviceProfile) -> Unit
) {
    if (profile == null) {
        Scaffold(topBar = { DroidSpaceTopBar("Profile Editor", showBack = true, onBack = onBack) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("Device profile not found.")
            }
        }
        return
    }

    var name by remember(profile.id) { mutableStateOf(profile.name) }
    var manufacturer by remember(profile.id) { mutableStateOf(profile.manufacturer) }
    var brand by remember(profile.id) { mutableStateOf(profile.brand) }
    var model by remember(profile.id) { mutableStateOf(profile.model) }
    var codename by remember(profile.id) { mutableStateOf(profile.deviceCodename) }
    var fingerprint by remember(profile.id) { mutableStateOf(profile.buildFingerprint) }
    var androidVersion by remember(profile.id) { mutableStateOf(profile.androidVersion) }
    var apiLevel by remember(profile.id) { mutableStateOf(profile.apiLevel.toString()) }
    var widthPx by remember(profile.id) { mutableStateOf(profile.screenWidthPx.toString()) }
    var heightPx by remember(profile.id) { mutableStateOf(profile.screenHeightPx.toString()) }
    var densityDpi by remember(profile.id) { mutableStateOf(profile.densityDpi.toString()) }
    var ramMb by remember(profile.id) { mutableStateOf(profile.ramAllocationMb.toString()) }
    var storageMb by remember(profile.id) { mutableStateOf(profile.storageQuotaMb.toString()) }

    val previewMap = remember(manufacturer, brand, model, codename, fingerprint, androidVersion, apiLevel, widthPx, heightPx, densityDpi) {
        DeviceIdentityVirtualizer.buildPropertiesMap(
            profile.copy(
                manufacturer = manufacturer,
                brand = brand,
                model = model,
                deviceCodename = codename,
                buildFingerprint = fingerprint,
                androidVersion = androidVersion,
                apiLevel = apiLevel.toIntOrNull() ?: profile.apiLevel,
                screenWidthPx = widthPx.toIntOrNull() ?: profile.screenWidthPx,
                screenHeightPx = heightPx.toIntOrNull() ?: profile.screenHeightPx,
                densityDpi = densityDpi.toIntOrNull() ?: profile.densityDpi
            )
        )
    }

    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Profile Editor",
                subtitle = profile.name,
                showBack = true,
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ProfileFormFields(
                name = name, onNameChange = { name = it },
                manufacturer = manufacturer, onManufacturerChange = { manufacturer = it },
                brand = brand, onBrandChange = { brand = it },
                model = model, onModelChange = { model = it },
                codename = codename, onCodenameChange = { codename = it },
                fingerprint = fingerprint, onFingerprintChange = { fingerprint = it },
                androidVersion = androidVersion, onAndroidVersionChange = { androidVersion = it },
                apiLevel = apiLevel, onApiLevelChange = { apiLevel = it },
                widthPx = widthPx, onWidthChange = { widthPx = it },
                heightPx = heightPx, onHeightChange = { heightPx = it },
                densityDpi = densityDpi, onDensityChange = { densityDpi = it },
                ramMb = ramMb, onRamChange = { ramMb = it },
                storageMb = storageMb, onStorageChange = { storageMb = it }
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Virtualized Identity & Security Boundary", style = MaterialTheme.typography.titleMedium)
                    }
                    previewMap.forEach { (k, v) ->
                        Text("$k = $v", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Button(
                onClick = {
                    onSave(
                        profile.copy(
                            name = name.ifBlank { profile.name },
                            manufacturer = manufacturer.ifBlank { profile.manufacturer },
                            brand = brand.ifBlank { profile.brand },
                            model = model.ifBlank { profile.model },
                            deviceCodename = codename.ifBlank { profile.deviceCodename },
                            buildFingerprint = fingerprint,
                            androidVersion = androidVersion.ifBlank { profile.androidVersion },
                            apiLevel = apiLevel.toIntOrNull()?.coerceIn(24, 36) ?: profile.apiLevel,
                            screenWidthPx = widthPx.toIntOrNull()?.coerceIn(480, 2560) ?: profile.screenWidthPx,
                            screenHeightPx = heightPx.toIntOrNull()?.coerceIn(800, 4096) ?: profile.screenHeightPx,
                            densityDpi = densityDpi.toIntOrNull()?.coerceIn(160, 720) ?: profile.densityDpi,
                            ramAllocationMb = ramMb.toIntOrNull()?.coerceIn(512, 16384) ?: profile.ramAllocationMb,
                            storageQuotaMb = storageMb.toIntOrNull()?.coerceIn(512, 65536) ?: profile.storageQuotaMb
                        )
                    )
                    onBack()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("save_edited_profile_button")
            ) {
                Text("Save Profile Changes")
            }
        }
    }
}

@Composable
private fun ProfileFormFields(
    name: String, onNameChange: (String) -> Unit,
    manufacturer: String, onManufacturerChange: (String) -> Unit,
    brand: String, onBrandChange: (String) -> Unit,
    model: String, onModelChange: (String) -> Unit,
    codename: String, onCodenameChange: (String) -> Unit,
    fingerprint: String, onFingerprintChange: (String) -> Unit,
    androidVersion: String, onAndroidVersionChange: (String) -> Unit,
    apiLevel: String, onApiLevelChange: (String) -> Unit,
    widthPx: String, onWidthChange: (String) -> Unit,
    heightPx: String, onHeightChange: (String) -> Unit,
    densityDpi: String, onDensityChange: (String) -> Unit,
    ramMb: String, onRamChange: (String) -> Unit,
    storageMb: String, onStorageChange: (String) -> Unit
) {
    OutlinedTextField(value = name, onValueChange = onNameChange, label = { Text("Profile Name") }, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = manufacturer, onValueChange = onManufacturerChange, label = { Text("Manufacturer") }, modifier = Modifier.weight(1f))
        OutlinedTextField(value = brand, onValueChange = onBrandChange, label = { Text("Brand") }, modifier = Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = model, onValueChange = onModelChange, label = { Text("Model") }, modifier = Modifier.weight(1f))
        OutlinedTextField(value = codename, onValueChange = onCodenameChange, label = { Text("Device Codename") }, modifier = Modifier.weight(1f))
    }
    OutlinedTextField(value = fingerprint, onValueChange = onFingerprintChange, label = { Text("Build Fingerprint") }, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = androidVersion, onValueChange = onAndroidVersionChange, label = { Text("Android Release") }, modifier = Modifier.weight(1f))
        OutlinedTextField(value = apiLevel, onValueChange = onApiLevelChange, label = { Text("API Level") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = widthPx, onValueChange = onWidthChange, label = { Text("Width px") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        OutlinedTextField(value = heightPx, onValueChange = onHeightChange, label = { Text("Height px") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        OutlinedTextField(value = densityDpi, onValueChange = onDensityChange, label = { Text("DPI") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = ramMb, onValueChange = onRamChange, label = { Text("RAM Quota (MB)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        OutlinedTextField(value = storageMb, onValueChange = onStorageChange, label = { Text("Storage Quota (MB)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
    }
}
