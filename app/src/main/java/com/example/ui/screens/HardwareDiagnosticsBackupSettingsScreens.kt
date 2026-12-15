package com.example.ui.screens

import android.Manifest
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.data.DroidSpaceSettings
import com.example.core.model.CompatibilityMatrixItem
import com.example.core.model.CompatibilityStatus
import com.example.core.model.CrashDiagnosisFormatter
import com.example.core.model.CrashDiagnosisReport
import com.example.core.model.DiagnosticLogEntry
import com.example.core.model.HardwareBridgeConfig
import com.example.core.model.HostCapabilities
import com.example.core.model.VirtualDeviceProfile
import com.example.hardware.camera.Camera2Bridge
import com.example.hardware.camera.CameraLensInfo
import com.example.hardware.location.LocationSnapshot
import com.example.hardware.sensors.LiveSensorReading
import com.example.hardware.sensors.SensorInventoryItem
import com.example.ui.components.CompatibilityStatusBadge
import com.example.ui.components.CrashDiagnosisCard
import com.example.ui.components.DroidSpaceTopBar
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.copyTextToClipboard
import com.example.ui.components.creamCardBorder
import java.io.File

// 10. MINIMAL CAMERA & HARDWARE SCREEN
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
    var cameraFeedback by remember { mutableStateOf<String?>(null) }
    var textureRef by remember { mutableStateOf<TextureView?>(null) }

    var showAudioSection by remember { mutableStateOf(false) }
    var showSensorsSection by remember { mutableStateOf(false) }
    var showPolicySection by remember { mutableStateOf(false) }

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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Camera",
                subtitle = selectedDevice?.name,
                actions = {
                    OutlinedButton(onClick = onNavigateDiagnostics) {
                        Text("Diagnosis")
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (devices.size > 1) {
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

            // MINIMAL CAMERA CARD
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = creamCardBorder(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF1F1814))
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

                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                        ) {
                            when {
                                isRecordingVideo -> StatusPill("REC", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.error)
                                isPreviewRunning -> StatusPill("LIVE", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }

                    if (lenses.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            lenses.forEach { lens ->
                                FilterChip(
                                    selected = selectedCameraId == lens.cameraId,
                                    onClick = { selectedCameraId = lens.cameraId },
                                    label = { Text(lens.label) }
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = cameraFeedback != null, enter = fadeIn(), exit = fadeOut()) {
                        cameraFeedback?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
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
                                        cameraFeedback = null
                                    } else {
                                        cameraBridge.startPreview(
                                            cameraId = id,
                                            surfaceTexture = st,
                                            onReady = {
                                                isPreviewRunning = true
                                                cameraFeedback = "Lens #$id active"
                                                onRecordVerification("camera_preview", CompatibilityStatus.WORKING, "Preview active on lens #$id.")
                                                onLogHardwareEvent("Camera", "Preview Active", "Lens #$id", CompatibilityStatus.WORKING)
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
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("camera_preview_button")
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isPreviewRunning) "Stop" else "Start")
                        }

                        OutlinedButton(
                            onClick = {
                                if (!cameraBridge.hasCameraPermission()) {
                                    permLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                                    return@OutlinedButton
                                }
                                val outDir = mediaOutputDir ?: return@OutlinedButton
                                cameraBridge.capturePhoto(
                                    outputDir = outDir,
                                    onSaved = { file ->
                                        cameraFeedback = "Saved ${file.name}"
                                        onRecordVerification("camera_photo", CompatibilityStatus.WORKING, "Saved ${file.name}")
                                        onLogHardwareEvent("Camera", "Photo Saved", file.name, CompatibilityStatus.WORKING)
                                    },
                                    onError = { err ->
                                        cameraFeedback = err
                                        onRecordVerification("camera_photo", CompatibilityStatus.UNSUPPORTED, err)
                                    }
                                )
                            },
                            modifier = Modifier
                                .weight(0.9f)
                                .minimumInteractiveComponentSize()
                                .testTag("camera_photo_button")
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Photo")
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
                                    cameraFeedback = if (validFile) "Saved ${file!!.name}" else "Recording empty"
                                    onRecordVerification(
                                        "camera_video",
                                        if (validFile) CompatibilityStatus.WORKING else CompatibilityStatus.UNSUPPORTED,
                                        if (validFile) "Recorded ${file!!.name}" else "Recording failed"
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
                                                cameraFeedback = "Recording ${f.name}"
                                            },
                                            onError = { err -> cameraFeedback = err }
                                        )
                                    }
                                }
                            },
                            colors = if (isRecordingVideo) {
                                ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                            } else {
                                ButtonDefaults.outlinedButtonColors()
                            },
                            modifier = Modifier
                                .weight(0.9f)
                                .minimumInteractiveComponentSize()
                                .testTag("camera_video_button")
                        ) {
                            Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isRecordingVideo) "Stop" else "Video")
                        }
                    }
                }
            }

            // COLLAPSIBLE AUDIO SECTION
            CollapsibleHardwareCard(
                title = "Audio",
                icon = Icons.Default.Mic,
                expanded = showAudioSection,
                onToggle = { showAudioSection = !showAudioSection }
            ) {
                val normalizedLevel = ((micLevelDb + 60f) / 60f).coerceIn(0f, 1f)
                Text("Mic: ${"%.1f".format(micLevelDb)} dBFS", style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(
                    progress = { normalizedLevel },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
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
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isMicMonitoring) "Sampling" else "Mic")
                    }
                    OutlinedButton(
                        onClick = onRunSpeakerTest,
                        modifier = Modifier.weight(1f).testTag("audio_speaker_test_button")
                    ) {
                        Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Speaker")
                    }
                }
            }

            // COLLAPSIBLE SENSORS & LOCATION SECTION
            CollapsibleHardwareCard(
                title = "Sensors & GPS",
                icon = Icons.Default.Sensors,
                expanded = showSensorsSection,
                onToggle = { showSensorsSection = !showSensorsSection }
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricChip(
                        "ACCEL",
                        liveSensors.accelerometer?.let { "${"%.1f".format(it.first)}, ${"%.1f".format(it.second)}" } ?: "--",
                        Modifier.weight(1f)
                    )
                    MetricChip(
                        "GYRO",
                        liveSensors.gyroscope?.let { "${"%.1f".format(it.first)}, ${"%.1f".format(it.second)}" } ?: "--",
                        Modifier.weight(1f)
                    )
                    MetricChip(
                        "PROX",
                        liveSensors.proximityCm?.let { "${"%.1f".format(it)} cm" } ?: "--",
                        Modifier.weight(0.8f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (locationSnapshot.latitude != null && locationSnapshot.longitude != null) {
                            "${"%.4f".format(locationSnapshot.latitude)}, ${"%.4f".format(locationSnapshot.longitude)}"
                        } else if (locationSnapshot.hasPermission) {
                            "GPS ready (${sensors.size} sensors)"
                        } else {
                            "Location permission needed"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = {
                            if (!locationSnapshot.hasPermission) {
                                permLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                            } else {
                                onRefreshLocation()
                            }
                        },
                        modifier = Modifier.testTag("location_refresh_button")
                    ) {
                        Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (locationSnapshot.hasPermission) "Refresh" else "Grant")
                    }
                }
            }

            // COLLAPSIBLE PROFILE HARDWARE TOGGLES
            if (selectedDevice != null) {
                val cfg = selectedDevice.hardwareBridge
                CollapsibleHardwareCard(
                    title = "Hardware Switches",
                    icon = Icons.Default.Tune,
                    expanded = showPolicySection,
                    onToggle = { showPolicySection = !showPolicySection }
                ) {
                    BridgeSwitchRow("Camera", cfg.cameraEnabled) {
                        onUpdateHardwareConfig(selectedDevice, cfg.copy(cameraEnabled = it))
                    }
                    BridgeSwitchRow("Microphone", cfg.microphoneEnabled) {
                        onUpdateHardwareConfig(selectedDevice, cfg.copy(microphoneEnabled = it))
                    }
                    BridgeSwitchRow("Speaker", cfg.speakerEnabled) {
                        onUpdateHardwareConfig(selectedDevice, cfg.copy(speakerEnabled = it))
                    }
                    BridgeSwitchRow("Sensors", cfg.sensorsEnabled) {
                        onUpdateHardwareConfig(selectedDevice, cfg.copy(sensorsEnabled = it))
                    }
                    BridgeSwitchRow("Location", cfg.locationEnabled) {
                        onUpdateHardwareConfig(selectedDevice, cfg.copy(locationEnabled = it))
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsibleHardwareCard(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = creamCardBorder(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(title, style = MaterialTheme.typography.titleMedium)
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    content()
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

// 11. CRASH DIAGNOSIS & COMPATIBILITY SCREEN
@Composable
fun DiagnosticsScreen(
    crashReports: List<CrashDiagnosisReport> = emptyList(),
    hostCapabilities: HostCapabilities,
    samsungMatrix: List<CompatibilityMatrixItem>,
    platformMatrix: List<CompatibilityMatrixItem>,
    logs: List<DiagnosticLogEntry>,
    onRefreshCrashReports: () -> Unit = {},
    onClearCrashReport: (CrashDiagnosisReport) -> Unit = {},
    onClearLogs: () -> Unit,
    onNotifyStatus: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var copiedAll by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefreshCrashReports()
    }

    val combinedReportText = remember(crashReports, logs, hostCapabilities) {
        CrashDiagnosisFormatter.formatCombinedDiagnosisForAi(crashReports, logs, hostCapabilities)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Crash Diagnosis",
                subtitle = "${crashReports.size} crash(es) • ${logs.size} log(s)",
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
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Inbuilt Crash Diagnosis", style = MaterialTheme.typography.titleLarge)
                        }
                        Text(
                            text = if (crashReports.isEmpty()) {
                                "No app crashes captured yet. You can still copy system logs for AI troubleshooting."
                            } else {
                                "${crashReports.size} crash report(s) captured. Copy below and paste directly into any AI."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Button(
                            onClick = {
                                copyTextToClipboard(context, "DroidSpace Full Diagnosis", combinedReportText)
                                copiedAll = true
                                onNotifyStatus("Diagnostic bundle copied for AI")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("copy_all_diagnosis_button")
                        ) {
                            Icon(
                                imageVector = if (copiedAll) Icons.Default.Check else Icons.Default.ContentCopy,
                                contentDescription = null
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (copiedAll) "Copied Full Diagnosis for AI" else "Copy Full Diagnosis for AI")
                        }
                    }
                }
            }

            if (crashReports.isNotEmpty()) {
                items(crashReports, key = { it.id }) { report ->
                    CrashDiagnosisCard(
                        report = report,
                        hostCapabilities = hostCapabilities,
                        onCopied = { appName -> onNotifyStatus("Copied crash log for $appName") },
                        onClear = { onClearCrashReport(report) }
                    )
                }
            }

            item {
                Spacer(Modifier.height(4.dp))
                SectionHeader(
                    title = "Runtime Logs",
                    subtitle = "${logs.size} events",
                    icon = Icons.Default.Sensors
                )
            }

            items(logs.take(20), key = { it.id }) { log ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = creamCardBorder(),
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

            item {
                Spacer(Modifier.height(4.dp))
                SectionHeader(
                    title = "Compatibility Matrix",
                    icon = Icons.Default.CameraAlt
                )
            }
            items(samsungMatrix + platformMatrix) { item ->
                MatrixItemCard(item)
            }
        }
    }
}

@Composable
private fun MatrixItemCard(item: CompatibilityMatrixItem) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = creamCardBorder(),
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
                    "Cause: ${item.limitationReason}",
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Backup & Restore",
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
                        Text("Restore Backup", style = MaterialTheme.typography.titleLarge)
                        Button(
                            onClick = { restoreLauncher.launch(arrayOf("application/zip", "*/*")) },
                            modifier = Modifier.fillMaxWidth().testTag("restore_backup_button")
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Import .zip Archive")
                        }
                    }
                }
            }

            items(devices, key = { it.id }) { profile ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = creamCardBorder(),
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
                            Text("${profile.manufacturer} ${profile.model}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DroidSpaceTopBar(
                title = "Settings",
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
            SectionHeader("Theme", icon = Icons.Default.Settings)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = creamCardBorder(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BridgeSwitchRow("Dark Espresso Theme", settings.darkTheme, onDarkThemeChange)
                    BridgeSwitchRow("Dynamic Color", settings.dynamicColor, onDynamicColorChange)
                }
            }

            SectionHeader("Sandbox", icon = Icons.Default.Settings)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = creamCardBorder(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BridgeSwitchRow(":sandbox Process Isolation", settings.sandboxProcessIsolation, onSandboxIsolationChange)
                    BridgeSwitchRow("Read-Only DEX Enforcement", settings.readOnlyDexEnforcement, onReadOnlyDexChange)
                    BridgeSwitchRow("Crash Recovery Screen", settings.autoCrashRecovery, onAutoCrashRecoveryChange)
                }
            }

            SectionHeader("Backend", icon = Icons.Default.Settings)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = creamCardBorder(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.preferredEngineBackend == "SANDBOX_USER_SPACE",
                        onClick = { onBackendChange("SANDBOX_USER_SPACE") },
                        label = { Text("User-Space Sandbox") }
                    )
                    FilterChip(
                        selected = settings.preferredEngineBackend == "AVF_CROSVM",
                        enabled = avfSupported,
                        onClick = { onBackendChange("AVF_CROSVM") },
                        label = { Text(if (avfSupported) "AVF / crosvm" else "AVF / crosvm (Privileged Only)") }
                    )
                }
            }
        }
    }
}
