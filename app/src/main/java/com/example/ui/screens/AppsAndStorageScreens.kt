package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.data.VirtualPermissionEntity
import com.example.core.model.ApkInspectionReport
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.core.model.VirtualStorageUsage
import com.example.security.HostPermissionAuditItem
import com.example.ui.components.ApkVerdictBadge
import com.example.ui.components.DroidSpaceTopBar
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes

// 5. APK IMPORTER SCREEN
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApkImporterScreen(
    devices: List<VirtualDeviceProfile>,
    selectedDevice: VirtualDeviceProfile?,
    pendingInspection: Pair<android.net.Uri, ApkInspectionReport>?,
    hasSampleGuestApk: Boolean = false,
    onSelectDevice: (String) -> Unit,
    onPickApkUri: (android.net.Uri) -> Unit,
    onLoadSampleGuestApk: () -> Unit = {},
    onInstallApk: (VirtualDeviceProfile) -> Unit,
    onClearPending: () -> Unit,
    onBack: () -> Unit
) {
    val apkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onPickApkUri(uri)
    }

    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "APK Importer",
                subtitle = "SAF archive parser & compatibility analyzer",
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Target Virtual Device", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                devices.forEach { dev ->
                    FilterChip(
                        selected = dev.id == selectedDevice?.id,
                        onClick = { onSelectDevice(dev.id) },
                        label = { Text(dev.name) }
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Select Local APK Archive", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Uses Android Storage Access Framework (OpenDocument) with zero broad storage permissions. Inspects AndroidManifest, DEX classes, ARM64 .so libraries, and Samsung/OEM framework dependencies before installation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { apkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("pick_apk_button")
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = stringResource(R.string.cd_import_apk))
                        Spacer(Modifier.width(8.dp))
                        Text("Choose .apk File")
                    }
                    if (hasSampleGuestApk) {
                        OutlinedButton(
                            onClick = onLoadSampleGuestApk,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("import_sample_guest_button")
                        ) {
                            Icon(Icons.Default.Android, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Inspect Bundled DroidSpace Sample Guest APK")
                        }
                    }
                }
            }

            if (pendingInspection != null) {
                val report = pendingInspection.second
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(report.appName, style = MaterialTheme.typography.titleLarge)
                                Text(report.packageName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            ApkVerdictBadge(report.verdict)
                        }

                        Text(report.verdictReason, style = MaterialTheme.typography.bodySmall)

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricChip("VERSION", "${report.versionName} (${report.versionCode})", Modifier.weight(1f))
                            MetricChip("SDK", "min ${report.minSdk} / tgt ${report.targetSdk}", Modifier.weight(1f))
                            MetricChip("SIZE", formatBytes(report.fileSizeBytes), Modifier.weight(0.8f))
                        }

                        Text(
                            "ABIs: ${report.supportedAbis.ifEmpty { listOf("Pure DEX / Arch-Independent") }.joinToString()} • DEX: ${report.dexCount} • Splits: ${report.splitCount}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Components: ${report.activities.size} Activities • ${report.services.size} Services • ${report.receivers.size} Receivers • ${report.providers.size} Providers",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (report.launchActivity != null) {
                            Text("MAIN/LAUNCHER: ${report.launchActivity}", style = MaterialTheme.typography.labelSmall)
                        }
                        if (report.samsungFrameworkMarkers.isNotEmpty()) {
                            Text(
                                "Samsung Dependencies: ${report.samsungFrameworkMarkers.joinToString()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Text(
                            "Permissions (${report.requestedPermissions.size}): ${report.requestedPermissions.take(6).joinToString { it.substringAfterLast('.') }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { selectedDevice?.let(onInstallApk) },
                                enabled = selectedDevice != null,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("install_apk_confirm_button")
                            ) {
                                Text("Install into ${selectedDevice?.name ?: "Device"}")
                            }
                            OutlinedButton(onClick = onClearPending) {
                                Text("Discard")
                            }
                        }
                    }
                }
            }
        }
    }
}

// 6. VIRTUAL APP LAUNCHER SCREEN
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppLauncherScreen(
    devices: List<VirtualDeviceProfile>,
    selectedDevice: VirtualDeviceProfile?,
    appsForDevice: List<VirtualAppInfo>,
    onSelectDevice: (String) -> Unit,
    onLaunchBuiltInProbe: (VirtualDeviceProfile) -> Unit,
    onLaunchApp: (VirtualDeviceProfile, VirtualAppInfo) -> Unit,
    onImportApk: () -> Unit,
    onManageInstalled: () -> Unit
) {
    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Virtual App Launcher",
                subtitle = selectedDevice?.let { "${it.name} (${it.model})" } ?: "Select device",
                actions = {
                    IconButton(onClick = onImportApk, modifier = Modifier.testTag("launcher_import_apk")) {
                        Icon(Icons.Default.FileDownload, contentDescription = "Import APK")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    devices.forEach { dev ->
                        FilterChip(
                            selected = dev.id == selectedDevice?.id,
                            onClick = { onSelectDevice(dev.id) },
                            label = { Text(dev.name) }
                        )
                    }
                }
            }

            if (selectedDevice != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Sandbox Verification Probe", style = MaterialTheme.typography.titleLarge)
                            }
                            Text(
                                "Launches an isolated :sandbox process using ${selectedDevice.manufacturer} ${selectedDevice.model} identity and verifies VirtualContextWrapper isolated I/O.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Button(
                                onClick = { onLaunchBuiltInProbe(selectedDevice) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("launch_sandbox_probe_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Run Sandbox Probe in ${selectedDevice.name}")
                            }
                        }
                    }
                }
            }

            if (appsForDevice.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("No External APKs Installed in This Profile", style = MaterialTheme.typography.titleMedium)
                            Text("Import any local .apk file to execute it inside this virtual device's sandbox.", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onImportApk) { Text("Import APK") }
                                OutlinedButton(onClick = onManageInstalled) { Text("All Installed") }
                            }
                        }
                    }
                }
            } else {
                items(appsForDevice, key = { it.id }) { app ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.Android, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${app.appName} (Slot ${app.instanceSlot})", style = MaterialTheme.typography.titleMedium)
                                Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                ApkVerdictBadge(app.compatibilityVerdict)
                            }
                            Button(
                                onClick = { selectedDevice?.let { onLaunchApp(it, app) } },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.Launch, contentDescription = "Launch")
                            }
                        }
                    }
                }
            }
        }
    }
}

// 7. INSTALLED APPLICATIONS SCREEN
@Composable
fun InstalledAppsScreen(
    devices: List<VirtualDeviceProfile>,
    apps: List<VirtualAppInfo>,
    onLaunchApp: (VirtualDeviceProfile, VirtualAppInfo) -> Unit,
    onStopApp: (VirtualAppInfo) -> Unit,
    onCloneInstance: (VirtualDeviceProfile, VirtualAppInfo) -> Unit,
    onUninstallApp: (VirtualAppInfo) -> Unit,
    onImportApk: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Installed Applications",
                subtitle = "${apps.size} sandboxed package instances",
                showBack = true,
                onBack = onBack,
                actions = {
                    IconButton(onClick = onImportApk) {
                        Icon(Icons.Default.FileDownload, contentDescription = "Import APK")
                    }
                }
            )
        }
    ) { padding ->
        if (apps.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("No Virtual Packages Installed", style = MaterialTheme.typography.titleLarge)
                    Text("Import an APK to inspect, isolate, and launch it inside Droid Space.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onImportApk) { Text("Open APK Importer") }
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
                items(apps, key = { it.id }) { app ->
                    val ownerDevice = devices.firstOrNull { it.id == app.deviceId }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${app.appName} • Slot ${app.instanceSlot}", style = MaterialTheme.typography.titleMedium)
                                    Text("${app.packageName} v${app.versionName}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    Text("Profile: ${ownerDevice?.name ?: app.deviceId}", style = MaterialTheme.typography.labelSmall)
                                }
                                ApkVerdictBadge(app.compatibilityVerdict)
                            }
                            Text(app.compatibilityNotes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Data: ${app.dataDir}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!app.lastCrashSummary.isNullOrBlank()) {
                                Text("Last Crash: ${app.lastCrashSummary}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { ownerDevice?.let { onLaunchApp(it, app) } },
                                    enabled = ownerDevice != null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Launch")
                                }
                                if (app.isRunning) {
                                    OutlinedButton(onClick = { onStopApp(app) }) {
                                        Icon(Icons.Default.Stop, contentDescription = "Stop")
                                    }
                                }
                                IconButton(onClick = { ownerDevice?.let { onCloneInstance(it, app) } }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Clone instance")
                                }
                                IconButton(onClick = { onUninstallApp(app) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Uninstall", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 8. STORAGE MANAGER SCREEN
@Composable
fun StorageManagerScreen(
    devices: List<VirtualDeviceProfile>,
    storageUsageMap: Map<String, VirtualStorageUsage>,
    onClearCache: (VirtualDeviceProfile) -> Unit,
    onVerifyIsolation: (VirtualDeviceProfile, VirtualDeviceProfile) -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Storage Manager",
                subtitle = "Isolated virtual device directories & quotas",
                showBack = true,
                onBack = onBack
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (devices.size >= 2) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Cross-Device Sandbox Isolation Audit", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Verifies canonical directory separation between ${devices[0].name} and ${devices[1].name}.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Button(
                                onClick = { onVerifyIsolation(devices[0], devices[1]) },
                                modifier = Modifier.testTag("verify_storage_isolation_button")
                            ) {
                                Text("Run Isolation Verification")
                            }
                        }
                    }
                }
            }

            items(devices, key = { it.id }) { profile ->
                val usage = storageUsageMap[profile.id]
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(profile.name, style = MaterialTheme.typography.titleLarge)
                                Text("DroidSpace/Devices/${profile.storageFolderName}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(formatBytes(usage?.totalBytes ?: 0L), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }

                        val quota = (usage?.quotaBytes ?: (profile.storageQuotaMb * 1024L * 1024L)).coerceAtLeast(1L)
                        LinearProgressIndicator(
                            progress = { ((usage?.totalBytes ?: 0L).toFloat() / quota.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MetricChip("CONFIG", formatBytes(usage?.configBytes ?: 0L), Modifier.weight(1f))
                            MetricChip("APPS", formatBytes(usage?.appsBytes ?: 0L), Modifier.weight(1f))
                            MetricChip("DATA", formatBytes(usage?.dataBytes ?: 0L), Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MetricChip("CACHE", formatBytes(usage?.cacheBytes ?: 0L), Modifier.weight(1f))
                            MetricChip("MEDIA", formatBytes(usage?.mediaBytes ?: 0L), Modifier.weight(1f))
                            MetricChip("QUOTA", "${profile.storageQuotaMb} MB", Modifier.weight(1f))
                        }

                        OutlinedButton(
                            onClick = { onClearCache(profile) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Clear Virtual Cache")
                        }
                    }
                }
            }
        }
    }
}

// 9. PERMISSION MANAGER SCREEN
@Composable
fun PermissionManagerScreen(
    hostAudit: List<HostPermissionAuditItem>,
    selectedDevice: VirtualDeviceProfile?,
    sandboxPermissions: List<VirtualPermissionEntity>,
    onPermissionResult: () -> Unit,
    onToggleSandboxPermission: (String, String, String, Boolean) -> Unit,
    onBack: () -> Unit
) {
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onPermissionResult()
    }

    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Permission Manager",
                subtitle = "Host hardware bridge & virtual sandbox permissions",
                showBack = true,
                onBack = onBack
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SectionHeader(
                    title = "Host Bridge Runtime Permissions",
                    subtitle = "Required for physical Camera2, Microphone, Location, and Notifications",
                    icon = Icons.Default.Security
                )
            }

            items(hostAudit, key = { it.permission }) { item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.label, style = MaterialTheme.typography.titleMedium)
                            Text(item.bridgeRole, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (item.isGranted) {
                            StatusPill("GRANTED", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.secondary)
                        } else {
                            Button(
                                onClick = {
                                    if (item.permission != Manifest.permission.POST_NOTIFICATIONS || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        permissionLauncher.launch(item.permission)
                                    }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Grant")
                            }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader(
                    title = "Sandbox App Permissions (${selectedDevice?.name ?: "None"})",
                    subtitle = "Per-virtual-device policy controls",
                    icon = Icons.Default.Android
                )
            }

            if (sandboxPermissions.isEmpty()) {
                item {
                    Text(
                        "No virtual app permission policies recorded for this device yet. Import an APK to populate its requested permissions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(sandboxPermissions, key = { "${it.packageName}_${it.permissionName}" }) { perm ->
                    val tier = when {
                        perm.permissionName.contains("MANAGE_VIRTUAL_MACHINE") ||
                            perm.permissionName.contains("WRITE_SECURE_SETTINGS") ||
                            perm.permissionName.contains("INTERACT_ACROSS_USERS") ||
                            perm.permissionName.contains("PRIVILEGED") -> "PRIVILEGED (Unavailable without system UID)"
                        perm.permissionName.endsWith(".INTERNET") ||
                            perm.permissionName.endsWith(".ACCESS_NETWORK_STATE") ||
                            perm.permissionName.endsWith(".VIBRATE") ||
                            perm.permissionName.endsWith(".WAKE_LOCK") -> "NORMAL (Install-time)"
                        else -> "DANGEROUS RUNTIME (Requires sandbox + host OS grant)"
                    }
                    val isPrivileged = tier.startsWith("PRIVILEGED")
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(perm.permissionName.substringAfterLast('.'), style = MaterialTheme.typography.titleMedium)
                                Text("${perm.packageName} • $tier", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = perm.grantedInSandbox && !isPrivileged,
                                enabled = !isPrivileged,
                                onCheckedChange = { checked ->
                                    onToggleSandboxPermission(perm.deviceId, perm.packageName, perm.permissionName, checked)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
