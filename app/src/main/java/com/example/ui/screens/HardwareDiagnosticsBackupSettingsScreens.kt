package com.example.ui.screens

import android.Manifest
import android.graphics.SurfaceTexture
import android.view.TextureView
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.data.DroidSpaceSettings
import com.example.core.model.CompatibilityMatrixItem
import com.example.core.model.CompatibilityStatus
import com.example.core.model.DiagnosticLogEntry
import com.example.core.model.HardwareBridgeConfig
import com.example.core.model.VirtualDeviceProfile
import com.example.hardware.camera.Camera2Bridge
import com.example.hardware.camera.CameraLensInfo
import com.example.hardware.location.LocationSnapshot
import com.example.hardware.sensors.LiveSensorReading
import com.example.hardware.sensors.SensorInventoryItem
import com.example.ui.components.CompatibilityStatusBadge
import com.example.ui.components.DroidSpaceTopBar
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionHeader
import java.io.File

// 10. HARDWARE CONFIGURATION & LIVE BRIDGE LAB SCREEN
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HardwareConfigScreen(
    devices: List<VirtualDeviceProfile>,
    selectedDevice: VirtualDeviceProfile?,
    cameraBridge: Camera2Bridge,
    lenses: List<CameraLensInfo>,
    sensors: List<SensorInventoryItem>,
    liveSensors: LiveSensorReading,
    locationSnapshot: LocationSnapshot,
    micLevelDb: Float,
    isMicMonitoring: Boolean,
    mediaOutputDir: File?,
    onSelectDevice: (String) -> Unit,
    onUpdateHardwareConfig: (VirtualDeviceProfile, HardwareBridgeConfig) -> Unit,
    onStartSensorStream: () -> Unit,
    onRefreshLocation: () -> Unit,
    onRunMicTest: () -> Unit,
    onRunSpeakerTest: () -> Unit,
    onLogHardwareEvent: (String, String, String, CompatibilityStatus) -> Unit,
    onRecordVerification: (String, CompatibilityStatus, String) -> Unit = { _, _, _ -> },
    onRefreshPermissions: () -> Unit,
    onNavigateDiagnostics: () -> Unit
) {
    var selectedCameraId by remember(lenses) { mutableStateOf(lenses.firstOrNull()?.cameraId) }
    var isPreviewRunning by remember { mutableStateOf(false) }
    var isRecordingVideo by remember { mutableStateOf(false) }
    var cameraFeedback by remember { mutableStateOf("Select a lens and tap Start Preview to verify live Camera2 bridge.") }
    var textureRef by remember { mutableStateOf<TextureView?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshPermissions()
        onRefreshLocation()
    }

    LaunchedEffect(Unit) {
        onStartSensorStream()
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraBridge.stopSession()
        }
    }

    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Hardware Bridge & Lab",
                subtitle = "Real host Camera2, Audio, Sensors & GPS passthrough",
                actions = {
                    OutlinedButton(onClick = onNavigateDiagnostics) {
                        Text("Matrix")
                    }
                }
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                devices.forEach { dev ->
                    FilterChip(
                        selected = dev.id == selectedDevice?.id,
                        onClick = { onSelectDevice(dev.id) },
                        label = { Text(dev.name) }
                    )
                }
            }

            if (selectedDevice != null) {
                val cfg = selectedDevice.hardwareBridge
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Profile Hardware Policy (${selectedDevice.name})", style = MaterialTheme.typography.titleMedium)
                        BridgeSwitchRow("Camera2 Bridge", cfg.cameraEnabled) {
                            onUpdateHardwareConfig(selectedDevice, cfg.copy(cameraEnabled = it))
                        }
                        BridgeSwitchRow("Microphone Input", cfg.microphoneEnabled) {
                            onUpdateHardwareConfig(selectedDevice, cfg.copy(microphoneEnabled = it))
                        }
                        BridgeSwitchRow("Speaker Output", cfg.speakerEnabled) {
                            onUpdateHardwareConfig(selectedDevice, cfg.copy(speakerEnabled = it))
                        }
                        BridgeSwitchRow("Motion & Environment Sensors", cfg.sensorsEnabled) {
                            onUpdateHardwareConfig(selectedDevice, cfg.copy(sensorsEnabled = it))
                        }
                        BridgeSwitchRow("Location / GPS Passthrough", cfg.locationEnabled) {
                            onUpdateHardwareConfig(selectedDevice, cfg.copy(locationEnabled = it))
                        }
                    }
                }
            }

            // CAMERA2 BRIDGE
            SectionHeader("Camera2 Hardware Bridge", "${lenses.size} host lens(es) enumerated", Icons.Default.CameraAlt)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        lenses.forEach { lens ->
                            FilterChip(
                                selected = selectedCameraId == lens.cameraId,
                                onClick = { selectedCameraId = lens.cameraId },
                                label = { Text(lens.label) }
                            )
                        }
                    }

                    lenses.firstOrNull { it.cameraId == selectedCameraId }?.let { lens ->
                        Text(
                            "HAL Level: ${lens.hardwareLevel} • Max JPEG: ${lens.maxResolution.width}x${lens.maxResolution.height} • Extensions: ${lens.supportedExtensions.ifEmpty { listOf("Standard Camera2 only") }.joinToString()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(14.dp))
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                TextureView(ctx).also { tv ->
                                    textureRef = tv
                                    tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = Unit
                                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
                                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                            cameraBridge.stopSession()
                                            return true
                                        }
                                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Text(cameraFeedback, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (!cameraBridge.hasCameraPermission()) {
                                    permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                                    return@Button
                                }
                                val id = selectedCameraId ?: lenses.firstOrNull()?.cameraId
                                val st = textureRef?.surfaceTexture
                                if (id != null && st != null) {
                                    if (isPreviewRunning) {
                                        cameraBridge.stopSession()
                                        isPreviewRunning = false
                                        cameraFeedback = "Camera2 session stopped."
                                    } else {
                                        cameraBridge.startPreview(
                                            cameraId = id,
                                            surfaceTexture = st,
                                            onReady = {
                                                isPreviewRunning = true
                                                cameraFeedback = "Streaming live Camera2 preview on lens #$id"
                                                onRecordVerification("camera_preview", CompatibilityStatus.WORKING, "Live Camera2 preview stream active on lens #$id.")
                                                onLogHardwareEvent("Camera2", "Preview Active (Lens #$id)", "Live SurfaceTexture stream running.", CompatibilityStatus.WORKING)
                                            },
                                            onError = { err ->
                                                isPreviewRunning = false
                                                cameraFeedback = err
                                                onRecordVerification("camera_preview", CompatibilityStatus.UNSUPPORTED, err)
                                            }
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("camera_preview_button")
                        ) {
                            Text(if (isPreviewRunning) "Stop Preview" else "Start Preview")
                        }

                        OutlinedButton(
                            onClick = {
                                val outDir = mediaOutputDir ?: return@OutlinedButton
                                cameraBridge.capturePhoto(
                                    outputDir = outDir,
                                    onSaved = { file ->
                                        cameraFeedback = "Captured photo -> ${file.name} (${file.length()} bytes)"
                                        onRecordVerification("camera_photo", CompatibilityStatus.WORKING, "Captured ${file.name} (${file.length()} bytes) in virtual media/.")
                                        onLogHardwareEvent("Camera2", "Still Photo Captured", "Saved JPEG to ${file.absolutePath}", CompatibilityStatus.WORKING)
                                    },
                                    onError = { err ->
                                        cameraFeedback = err
                                        onRecordVerification("camera_photo", CompatibilityStatus.UNSUPPORTED, err)
                                    }
                                )
                            },
                            modifier = Modifier.weight(1f).testTag("camera_photo_button")
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Photo")
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            if (!cameraBridge.hasCameraPermission()) {
                                permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                                return@OutlinedButton
                            }
                            if (isRecordingVideo) {
                                val file = cameraBridge.stopVideoRecording()
                                isRecordingVideo = false
                                isPreviewRunning = false
                                val validFile = file != null && file.exists() && file.length() > 0L
                                cameraFeedback = if (validFile) "Saved MP4 video -> ${file!!.name} (${file.length()} bytes)" else "Video capture produced empty output."
                                onRecordVerification(
                                    "camera_video",
                                    if (validFile) CompatibilityStatus.WORKING else CompatibilityStatus.UNSUPPORTED,
                                    if (validFile) "Recorded ${file!!.name} (${file.length()} bytes)." else "MediaRecorder returned empty/missing MP4."
                                )
                                onLogHardwareEvent(
                                    "Camera2",
                                    if (validFile) "Video Recorded" else "Video Recording Failed",
                                    if (validFile) "Saved MP4 to ${file?.absolutePath}" else "Output missing or empty.",
                                    if (validFile) CompatibilityStatus.WORKING else CompatibilityStatus.UNSUPPORTED
                                )
                            } else {
                                val id = selectedCameraId ?: lenses.firstOrNull()?.cameraId
                                val st = textureRef?.surfaceTexture
                                val outDir = mediaOutputDir
                                if (id != null && st != null && outDir != null) {
                                    cameraBridge.startVideoRecording(
                                        cameraId = id,
                                        surfaceTexture = st,
                                        outputDir = outDir,
                                        includeAudio = selectedDevice?.hardwareBridge?.microphoneEnabled == true,
                                        onStarted = { f ->
                                            isRecordingVideo = true
                                            isPreviewRunning = true
                                            cameraFeedback = "Recording MP4 -> ${f.name}"
                                        },
                                        onError = { err -> cameraFeedback = err }
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("camera_video_button")
                    ) {
                        Icon(Icons.Default.Videocam, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (isRecordingVideo) "Stop Video Recording" else "Record MP4 Video to Sandbox")
                    }
                }
            }

            // AUDIO BRIDGE
            SectionHeader("Audio Bridge", "Live AudioRecord input & AudioTrack speaker output", Icons.Default.Mic)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val normalizedLevel = ((micLevelDb + 60f) / 60f).coerceIn(0f, 1f)
                    Text("Microphone Input Level: ${"%.1f".format(micLevelDb)} dBFS", style = MaterialTheme.typography.labelMedium)
                    LinearProgressIndicator(
                        progress = { normalizedLevel },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (!cameraBridge.hasCameraPermission()) {
                                    permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                }
                                onRunMicTest()
                            },
                            enabled = !isMicMonitoring,
                            modifier = Modifier.weight(1f).testTag("audio_mic_test_button")
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(if (isMicMonitoring) "Sampling..." else "Test Mic")
                        }
                        OutlinedButton(
                            onClick = onRunSpeakerTest,
                            modifier = Modifier.weight(1f).testTag("audio_speaker_test_button")
                        ) {
                            Icon(Icons.Default.VolumeUp, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Test Speaker")
                        }
                    }
                }
            }

            // SENSORS BRIDGE
            SectionHeader("Sensors Bridge", "${sensors.size} physical sensors available on host", Icons.Default.Sensors)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricChip(
                            "ACCELEROMETER",
                            liveSensors.accelerometer?.let { "${"%.2f".format(it.first)}, ${"%.2f".format(it.second)}, ${"%.2f".format(it.third)}" } ?: "Listening...",
                            Modifier.weight(1f)
                        )
                        MetricChip(
                            "GYROSCOPE",
                            liveSensors.gyroscope?.let { "${"%.2f".format(it.first)}, ${"%.2f".format(it.second)}, ${"%.2f".format(it.third)}" } ?: "Listening...",
                            Modifier.weight(1f)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricChip(
                            "MAGNETOMETER",
                            liveSensors.magnetometer?.let { "${"%.1f".format(it.first)}, ${"%.1f".format(it.second)}, ${"%.1f".format(it.third)} uT" } ?: "Listening...",
                            Modifier.weight(1f)
                        )
                        MetricChip(
                            "PROXIMITY",
                            liveSensors.proximityCm?.let { "${"%.1f".format(it)} cm" } ?: "Listening...",
                            Modifier.weight(1f)
                        )
                    }
                }
            }

            // LOCATION BRIDGE
            SectionHeader("Location / GPS Bridge", "Host LocationManager provider passthrough", Icons.Default.LocationOn)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "GPS: ${if (locationSnapshot.gpsEnabled) "Enabled" else "Off"} • Network: ${if (locationSnapshot.networkEnabled) "Enabled" else "Off"}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        if (locationSnapshot.latitude != null && locationSnapshot.longitude != null) {
                            "Lat ${"%.5f".format(locationSnapshot.latitude)}, Lon ${"%.5f".format(locationSnapshot.longitude)} (±${locationSnapshot.accuracyMeters ?: 0f}m via ${locationSnapshot.provider})"
                        } else if (locationSnapshot.hasPermission) {
                            "Permission granted. Waiting for provider fix..."
                        } else {
                            "Location permission required to bridge host GPS coordinates."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            if (!locationSnapshot.hasPermission) {
                                permLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                            } else {
                                onRefreshLocation()
                            }
                        },
                        modifier = Modifier.testTag("location_refresh_button")
                    ) {
                        Text(if (locationSnapshot.hasPermission) "Poll Host Location" else "Grant Location Permission")
                    }
                }
            }
        }
    }
}

@Composable
private fun BridgeSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// 11. COMPATIBILITY DIAGNOSTICS SCREEN
@Composable
fun DiagnosticsScreen(
    samsungMatrix: List<CompatibilityMatrixItem>,
    platformMatrix: List<CompatibilityMatrixItem>,
    logs: List<DiagnosticLogEntry>,
    onClearLogs: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Compatibility Diagnostics",
                subtitle = "Samsung Camera analysis, engine audit & live event logs",
                showBack = true,
                onBack = onBack,
                actions = {
                    OutlinedButton(onClick = onClearLogs) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear logs")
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
                SectionHeader(
                    title = "Samsung Camera Compatibility (8 Stages)",
                    subtitle = "Honest verification on non-Samsung hosts vs Host Camera2 Bridge",
                    icon = Icons.Default.CameraAlt
                )
            }
            items(samsungMatrix) { item ->
                MatrixItemCard(item)
            }

            item {
                Spacer(Modifier.height(4.dp))
                SectionHeader(
                    title = "Virtualization Platform & AVF Matrix",
                    subtitle = "Android 16 no-root architecture vs VirtualApp / AVF",
                    icon = Icons.Default.BugReport
                )
            }
            items(platformMatrix) { item ->
                MatrixItemCard(item)
            }

            item {
                Spacer(Modifier.height(4.dp))
                SectionHeader(
                    title = "Runtime & Hardware Diagnostic Log",
                    subtitle = "${logs.size} recorded events",
                    icon = Icons.Default.Sensors
                )
            }
            items(logs, key = { it.id }) { log ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("[${log.category}] ${log.title}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            CompatibilityStatusBadge(log.status)
                        }
                        Text(log.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun MatrixItemCard(item: CompatibilityMatrixItem) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(item.stage, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                CompatibilityStatusBadge(item.status)
            }
            Text(item.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!item.limitationReason.isNullOrBlank()) {
                Text(
                    "Root Cause: ${item.limitationReason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

// 12. BACKUP AND RESTORE SCREEN
@Composable
fun BackupRestoreScreen(
    devices: List<VirtualDeviceProfile>,
    onExportDevice: (VirtualDeviceProfile, android.net.Uri) -> Unit,
    onRestoreBackup: (android.net.Uri) -> Unit,
    onBack: () -> Unit
) {
    var pendingExportProfile by remember { mutableStateOf<VirtualDeviceProfile?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val target = pendingExportProfile
        if (uri != null && target != null) {
            onExportDevice(target, uri)
        }
        pendingExportProfile = null
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onRestoreBackup(uri)
    }

    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Backup & Restore",
                subtitle = "Full ZIP archive export & sandbox restoration",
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
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Restore Virtual Device Archive", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Import a previously exported Droid Space .zip backup containing profile config, installed APKs, and isolated app data.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(
                            onClick = { restoreLauncher.launch(arrayOf("application/zip", "*/*")) },
                            modifier = Modifier.fillMaxWidth().testTag("restore_backup_button")
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Restore from .zip Archive")
                        }
                    }
                }
            }

            items(devices, key = { it.id }) { profile ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(profile.name, style = MaterialTheme.typography.titleMedium)
                            Text("${profile.manufacturer} ${profile.model} • ${profile.storageFolderName}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(
                            onClick = {
                                pendingExportProfile = profile
                                exportLauncher.launch("${profile.storageFolderName}_backup.zip")
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.Backup, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Export")
                        }
                    }
                }
            }
        }
    }
}

// 13. ADVANCED SETTINGS SCREEN
@Composable
fun AdvancedSettingsScreen(
    settings: DroidSpaceSettings,
    avfSupported: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onSandboxIsolationChange: (Boolean) -> Unit,
    onReadOnlyDexChange: (Boolean) -> Unit,
    onAutoCrashRecoveryChange: (Boolean) -> Unit,
    onBackendChange: (String) -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            DroidSpaceTopBar(
                title = "Advanced Settings",
                subtitle = "Runtime security, theme & virtualization backend",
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
            SectionHeader("Appearance", "Material 3 theme controls", Icons.Default.Settings)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BridgeSwitchRow("Obsidian Dark Theme", settings.darkTheme, onDarkThemeChange)
                    BridgeSwitchRow("Android Dynamic Color (Material You)", settings.dynamicColor, onDynamicColorChange)
                }
            }

            SectionHeader("Android 16 Sandbox Security", "Process and dynamic code isolation", Icons.Default.Settings)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BridgeSwitchRow("Dedicated :sandbox Process Isolation", settings.sandboxProcessIsolation, onSandboxIsolationChange)
                    BridgeSwitchRow("Enforce Read-Only DEX (Android 14-16 DCL)", settings.readOnlyDexEnforcement, onReadOnlyDexChange)
                    BridgeSwitchRow("Automatic Guest Crash Containment", settings.autoCrashRecovery, onAutoCrashRecoveryChange)
                }
            }

            SectionHeader("Virtualization Engine Backend", "Primary no-root sandbox vs future AVF/crosvm", Icons.Default.Settings)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.preferredEngineBackend == "SANDBOX_USER_SPACE",
                        onClick = { onBackendChange("SANDBOX_USER_SPACE") },
                        label = { Text("No-Root User-Space Sandbox (Active)") }
                    )
                    FilterChip(
                        selected = settings.preferredEngineBackend == "AVF_CROSVM",
                        enabled = avfSupported,
                        onClick = { onBackendChange("AVF_CROSVM") },
                        label = { Text(if (avfSupported) "AVF / pKVM crosvm Backend" else "AVF / crosvm (Requires System Privilege)") }
                    )
                    Text(
                        "Droid Space uses the No-Root User-Space Sandbox as primary engine on ordinary devices. AVF / crosvm activates only when MANAGE_VIRTUAL_MACHINE is granted by the OS.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
