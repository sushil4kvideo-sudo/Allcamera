package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.data.VirtualPermissionEntity
import com.example.core.model.ApkInspectionReport
import com.example.core.model.CrashDiagnosisFormatter
import com.example.core.model.CrashDiagnosisReport
import com.example.core.model.HostCapabilities
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.core.model.VirtualStorageUsage
import com.example.security.HostPermissionAuditItem
import com.example.ui.components.ApkVerdictBadge
import com.example.ui.components.DroidSpaceTopBar
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.copyTextToClipboard
import com.example.ui.components.creamCardBorder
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "APK Importer",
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
                border = creamCardBorder(),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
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
                            Text("Load Sample Guest APK")
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = pendingInspection != null,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                pendingInspection?.let { (_, report) ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = creamCardBorder(),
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
                                MetricChip("VERSION", report.versionName, Modifier.weight(1f))
                                MetricChip("SDK", "${report.minSdk}/${report.targetSdk}", Modifier.weight(0.8f))
                                MetricChip("SIZE", formatBytes(report.fileSizeBytes), Modifier.weight(0.8f))
                            }

                            if (report.launchActivity != null) {
                                Text("Launcher: ${report.launchActivity}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (report.samsungFrameworkMarkers.isNotEmpty()) {
                                Text(
                                    "OEM Bridge Hooks: ${report.samsungFrameworkMarkers.joinToString()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { selectedDevice?.let(onInstallApk) },
                                    enabled = selectedDevice != null,
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("install_apk_confirm_button")
                                ) {
                                    Text("Install")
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
}

// 6. VIRTUAL APP LAUNCHER SCREEN
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppLauncherScreen(
    devices: List<VirtualDeviceProfile>,
    selectedDevice: VirtualDeviceProfile?,
    appsForDevice: List<VirtualAppInfo>,
    crashReports: List<CrashDiagnosisReport> = emptyList(),
    hostCapabilities: HostCapabilities? = null,
    onSelectDevice: (String) -> Unit,
    onLaunchBuiltInProbe: (VirtualDeviceProfile) -> Unit,
    onLaunchApp: (VirtualDeviceProfile, VirtualAppInfo) -> Unit,
    onImportApk: () -> Unit,
    onManageInstalled: () -> Unit,
    onOpenDiagnostics: () -> Unit = {},
    onNotifyStatus: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val crashMap = crashReports.associateBy { it.id }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Virtual App Launcher",
                subtitle = selectedDevice?.let { "${it.name} (${it.model})" } ?: "Select device",
                actions = {
                    IconButton(onClick = onOpenDiagnostics) {
                        Icon(Icons.Default.BugReport, contentDescription = "Crash Diagnosis")
                    }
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
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Sandbox Probe", style = MaterialTheme.typography.titleMedium)
                            }
                            Button(
                                onClick = { onLaunchBuiltInProbe(selectedDevice) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("launch_sandbox_probe_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Run")
                            }
                        }
                    }
                }
            }

            if (appsForDevice.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = creamCardBorder(),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(38.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("No Apps Installed", style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onImportApk) { Text("Import APK") }
                                OutlinedButton(onClick = onManageInstalled) { Text("All Apps") }
                            }
                        }
                    }
                }
            } else {
                items(appsForDevice, key = { it.id }) { app ->
                    val crashReport = crashMap[app.id]
                    Card(
                        modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = creamCardBorder(),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.Android, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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

                            if (crashReport != null) {
                                OutlinedButton(
                                    onClick = {
                                        copyTextToClipboard(
                                            context,
                                            "DroidSpace Crash Diagnosis",
                                            CrashDiagnosisFormatter.formatForAi(crashReport, hostCapabilities)
                                        )
                                        onNotifyStatus("Copied crash log for ${app.appName}")
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy Crash Log for AI")
                                }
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
    crashReports: List<CrashDiagnosisReport> = emptyList(),
    hostCapabilities: HostCapabilities? = null,
    onLaunchApp: (VirtualDeviceProfile, VirtualAppInfo) -> Unit,
    onStopApp: (VirtualAppInfo) -> Unit,
    onCloneInstance: (VirtualDeviceProfile, VirtualAppInfo) -> Unit,
    onUninstallApp: (VirtualAppInfo) -> Unit,
    onImportApk: () -> Unit,
    onNotifyStatus: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val crashMap = crashReports.associateBy { it.id }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Installed Applications",
                subtitle = "${apps.size} installed",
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
                    Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("No Apps Installed", style = MaterialTheme.typography.titleLarge)
                    Button(onClick = onImportApk) { Text("Import APK") }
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
                    val crashReport = crashMap[app.id]
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = creamCardBorder(),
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
                                    Text(ownerDevice?.name ?: app.deviceId, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                ApkVerdictBadge(app.compatibilityVerdict)
                            }
                            if (crashReport != null) {
                                OutlinedButton(
                                    onClick = {
                                        copyTextToClipboard(
                                            context,
                                            "DroidSpace Crash Diagnosis",
                                            CrashDiagnosisFormatter.formatForAi(crashReport, hostCapabilities)
                                        )
                                        onNotifyStatus("Copied crash log for ${app.appName}")
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy Crash Log for AI")
                                }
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Storage Manager",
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
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Isolation Check", style = MaterialTheme.typography.titleMedium)
                            Button(
                                onClick = { onVerifyIsolation(devices[0], devices[1]) },
                                modifier = Modifier.testTag("verify_storage_isolation_button")
                            ) {
                                Text("Verify")
                            }
                        }
                    }
                }
            }

            items(devices, key = { it.id }) { profile ->
                val usage = storageUsageMap[profile.id]
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = creamCardBorder(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(profile.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            Text(formatBytes(usage?.totalBytes ?: 0L), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }

                        val quota = (usage?.quotaBytes ?: (profile.storageQuotaMb * 1024L * 1024L)).coerceAtLeast(1L)
                        LinearProgressIndicator(
                            progress = { ((usage?.totalBytes ?: 0L).toFloat() / quota.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MetricChip("APPS", formatBytes(usage?.appsBytes ?: 0L), Modifier.weight(1f))
                            MetricChip("DATA", formatBytes(usage?.dataBytes ?: 0L), Modifier.weight(1f))
                            MetricChip("CACHE", formatBytes(usage?.cacheBytes ?: 0L), Modifier.weight(1f))
                        }

                        OutlinedButton(
                            onClick = { onClearCache(profile) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Clear Cache")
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Permissions",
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                SectionHeader(
                    title = "Host Permissions",
                    icon = Icons.Default.Security
                )
            }

            items(hostAudit, key = { it.permission }) { item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = creamCardBorder(),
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
                Spacer(Modifier.height(4.dp))
                SectionHeader(
                    title = "Sandbox Permissions (${selectedDevice?.name ?: "None"})",
                    icon = Icons.Default.Android
                )
            }

            if (sandboxPermissions.isEmpty()) {
                item {
                    Text(
                        "No sandbox app permissions recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(sandboxPermissions, key = { "${it.packageName}_${it.permissionName}" }) { perm ->
                    val isPrivileged = perm.permissionName.contains("MANAGE_VIRTUAL_MACHINE") ||
                        perm.permissionName.contains("WRITE_SECURE_SETTINGS") ||
                        perm.permissionName.contains("INTERACT_ACROSS_USERS") ||
                        perm.permissionName.contains("PRIVILEGED")
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = creamCardBorder(),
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
                                Text(perm.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
