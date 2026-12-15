package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import com.example.ui.components.creamCardBorder
import com.example.ui.components.formatBytes
import java.util.UUID

// 1. DASHBOARD SCREEN (Minimal Cream White & Brown)
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    devices: List<VirtualDeviceProfile>,
    apps: List<VirtualAppInfo>,
    hostCapabilities: HostCapabilities,
    storageUsageMap: Map<String, VirtualStorageUsage>,
    crashCount: Int = 0,
    onToggleDevice: (VirtualDeviceProfile) -> Unit,
    onSelectAndLaunchDevice: (VirtualDeviceProfile) -> Unit,
    onNavigateRoute: (String) -> Unit
) {
    val runningCount = devices.count { it.isRunning }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Droid Space",
                subtitle = "${hostCapabilities.hostManufacturer} ${hostCapabilities.hostModel} • Android ${hostCapabilities.hostRelease}",
                actions = {
                    IconButton(
                        onClick = { onNavigateRoute(Routes.DIAGNOSTICS) },
                        modifier = Modifier.testTag("dashboard_diagnosis_button")
                    ) {
                        Icon(Icons.Default.BugReport, contentDescription = "Crash Diagnosis")
                    }
                    IconButton(
                        onClick = { onNavigateRoute(Routes.SETTINGS) },
                        modifier = Modifier.testTag("dashboard_settings_button")
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricChip("DEVICES", "${devices.size}", Modifier.weight(1f))
                    MetricChip("APPS", "${apps.size}", Modifier.weight(1f))
                    MetricChip("ACTIVE", "$runningCount", Modifier.weight(1f))
                }
            }

            if (crashCount > 0) {
                item {
                    AnimatedVisibility(
                        visible = crashCount > 0,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onNavigateRoute(Routes.DIAGNOSTICS) },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Default.BugReport,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = "$crashCount crash log(s) ready to copy for AI",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                                Text(
                                    text = "Open",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            item {
                val shortcuts = listOf(
                    Triple("Import APK", Icons.Default.FileDownload, Routes.APK_IMPORTER),
                    Triple("Launcher", Icons.Default.Apps, Routes.APP_LAUNCHER),
                    Triple("Camera", Icons.Default.CameraAlt, Routes.HARDWARE_CONFIG),
                    Triple("Diagnosis", Icons.Default.BugReport, Routes.DIAGNOSTICS),
                    Triple("Installed", Icons.Default.FolderSpecial, Routes.INSTALLED_APPS),
                    Triple("Storage", Icons.Default.Storage, Routes.STORAGE_MANAGER),
                    Triple("Permissions", Icons.Default.Security, Routes.PERMISSION_MANAGER),
                    Triple("Backup", Icons.Default.Backup, Routes.BACKUP_RESTORE)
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
                            color = MaterialTheme.colorScheme.surface,
                            border = creamCardBorder(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Virtual Devices",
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
            .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
            .testTag("device_card_${profile.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = creamCardBorder(),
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
                        text = "${profile.manufacturer} ${profile.model} • Android ${profile.androidVersion}",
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
                MetricChip("DISPLAY", "${profile.screenWidthPx}x${profile.screenHeightPx}", Modifier.weight(1f))
                MetricChip("RAM", "${profile.ramAllocationMb} MB", Modifier.weight(0.75f))
                MetricChip("USED", formatBytes(storageUsage?.totalBytes ?: 0L), Modifier.weight(0.85f))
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Virtual Device Manager",
                subtitle = "${devices.size} profiles"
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
                    Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("No Virtual Devices", style = MaterialTheme.typography.titleLarge)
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
                        border = creamCardBorder(),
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
                                        "${profile.brand}/${profile.model} • API ${profile.apiLevel} • ${formatBytes(usage?.totalBytes ?: 0L)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = if (profile.isRunning) "ACTIVE" else "IDLE",
                                    containerColor = if (profile.isRunning) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = if (profile.isRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Create Virtual Device",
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
            Text("Presets", style = MaterialTheme.typography.titleMedium)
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
                        name = "Custom Device"
                    },
                    label = { Text("Custom") }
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
                Text("Create Device")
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
        containerColor = MaterialTheme.colorScheme.background,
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
                border = creamCardBorder(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Identity Properties", style = MaterialTheme.typography.titleMedium)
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
                Text("Save Changes")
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
        OutlinedTextField(value = codename, onValueChange = onCodenameChange, label = { Text("Codename") }, modifier = Modifier.weight(1f))
    }
    OutlinedTextField(value = fingerprint, onValueChange = onFingerprintChange, label = { Text("Build Fingerprint") }, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = androidVersion, onValueChange = onAndroidVersionChange, label = { Text("Android") }, modifier = Modifier.weight(1f))
        OutlinedTextField(value = apiLevel, onValueChange = onApiLevelChange, label = { Text("API Level") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = widthPx, onValueChange = onWidthChange, label = { Text("Width px") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        OutlinedTextField(value = heightPx, onValueChange = onHeightChange, label = { Text("Height px") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        OutlinedTextField(value = densityDpi, onValueChange = onDensityChange, label = { Text("DPI") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = ramMb, onValueChange = onRamChange, label = { Text("RAM (MB)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        OutlinedTextField(value = storageMb, onValueChange = onStorageChange, label = { Text("Storage (MB)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
    }
}
