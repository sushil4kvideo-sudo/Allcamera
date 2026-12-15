package com.example.runtime

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.model.CompatibilityStatus
import com.example.core.model.CrashDiagnosisFormatter
import com.example.core.model.CrashDiagnosisReport
import com.example.hardware.camera.Camera2Bridge
import com.example.hardware.camera.CameraLensInfo
import com.example.ui.theme.DroidSpaceTheme
import java.io.File

/**
 * Live in-sandbox Camera2 viewfinder & capture Activity used automatically when a proprietary
 * OEM camera APK (such as Samsung Camera on non-Samsung hardware) encounters missing vendor HAL/SEP
 * resources after Java framework shims, ensuring a working camera experience with zero white screen.
 */
class SandboxCameraBridgeActivity : ComponentActivity() {

    private lateinit var cameraBridge: Camera2Bridge

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SandboxCrashBridge.registerActivity(this)

        cameraBridge = Camera2Bridge(applicationContext)
        val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: "Camera"
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: "com.sec.android.app.camera"
        val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME) ?: "Virtual Device"
        val deviceModel = intent.getStringExtra(EXTRA_DEVICE_MODEL) ?: android.os.Build.MODEL
        val mediaDirPath = intent.getStringExtra(EXTRA_MEDIA_DIR)
            ?: File(filesDir, "DroidSpace/media").apply { mkdirs() }.absolutePath
        val diagnosticLog = intent.getStringExtra(EXTRA_DIAGNOSTIC_LOG).orEmpty()

        setContent {
            DroidSpaceTheme(darkTheme = false) {
                SandboxCameraBridgeContent(
                    appName = appName,
                    packageName = packageName,
                    deviceName = deviceName,
                    deviceModel = deviceModel,
                    mediaOutputDir = File(mediaDirPath).apply { mkdirs() },
                    diagnosticLog = diagnosticLog,
                    cameraBridge = cameraBridge,
                    onClose = { finish() }
                )
            }
        }
    }

    override fun onDestroy() {
        SandboxCrashBridge.unregisterActivity(this)
        if (::cameraBridge.isInitialized) {
            cameraBridge.stopSession()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_APP_NAME = "extra_cam_app_name"
        const val EXTRA_PACKAGE_NAME = "extra_cam_package_name"
        const val EXTRA_DEVICE_NAME = "extra_cam_device_name"
        const val EXTRA_DEVICE_MODEL = "extra_cam_device_model"
        const val EXTRA_MEDIA_DIR = "extra_cam_media_dir"
        const val EXTRA_DIAGNOSTIC_LOG = "extra_cam_diagnostic_log"
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SandboxCameraBridgeContent(
    appName: String,
    packageName: String,
    deviceName: String,
    deviceModel: String,
    mediaOutputDir: File,
    diagnosticLog: String,
    cameraBridge: Camera2Bridge,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var lenses by remember { mutableStateOf(cameraBridge.enumerateLenses()) }
    var selectedCameraId by remember(lenses) { mutableStateOf(lenses.firstOrNull()?.cameraId) }
    var hasPermission by remember { mutableStateOf(cameraBridge.hasCameraPermission()) }
    var isPreviewRunning by remember { mutableStateOf(false) }
    var isRecordingVideo by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var showLogPanel by remember { mutableStateOf(false) }
    var copiedLog by remember { mutableStateOf(false) }
    var textureReady by remember { mutableStateOf(false) }
    var textureRef by remember { mutableStateOf<TextureView?>(null) }

    val startSelectedPreview: (String) -> Unit = { camId ->
        val st = textureRef?.surfaceTexture
        if (st != null && cameraBridge.hasCameraPermission()) {
            cameraBridge.startPreview(
                cameraId = camId,
                surfaceTexture = st,
                onReady = {
                    isPreviewRunning = true
                    statusText = "Lens #$camId"
                    VirtualRuntimeRegistry.recordVerification(
                        context.applicationContext,
                        "camera_preview",
                        CompatibilityStatus.WORKING,
                        "Sandbox Camera2 preview active on lens #$camId."
                    )
                    VirtualRuntimeRegistry.recordVerification(
                        context.applicationContext,
                        "guest_ui_rendering",
                        CompatibilityStatus.WORKING,
                        "Native Camera2 Bridge viewfinder is rendering live preview on lens #$camId."
                    )
                },
                onError = { err ->
                    isPreviewRunning = false
                    statusText = err
                    VirtualRuntimeRegistry.recordVerification(
                        context.applicationContext,
                        "camera_preview",
                        CompatibilityStatus.UNSUPPORTED,
                        "Camera2 preview failed on lens #$camId: $err"
                    )
                    VirtualRuntimeRegistry.recordVerification(
                        context.applicationContext,
                        "guest_ui_rendering",
                        CompatibilityStatus.PARTIALLY_WORKING,
                        "Camera2 Bridge screen is available, but live preview failed: $err"
                    )
                }
            )
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermission = cameraBridge.hasCameraPermission()
        lenses = cameraBridge.enumerateLenses()
        val id = selectedCameraId ?: lenses.firstOrNull()?.cameraId
        selectedCameraId = id
        if (hasPermission && textureReady && id != null) {
            startSelectedPreview(id)
        }
    }

    LaunchedEffect(hasPermission, textureReady, selectedCameraId) {
        val id = selectedCameraId ?: lenses.firstOrNull()?.cameraId
        if (hasPermission && textureReady && id != null && !isRecordingVideo) {
            startSelectedPreview(id)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraBridge.stopSession()
        }
    }

    val copyText = remember(appName, packageName, deviceName, deviceModel, diagnosticLog) {
        CrashDiagnosisFormatter.formatForAi(
            CrashDiagnosisReport(
                id = packageName,
                appName = appName,
                packageName = packageName,
                deviceProfileName = deviceName,
                virtualDeviceModel = deviceModel,
                errorHeadline = if (diagnosticLog.isBlank()) {
                    "Vendor camera HAL bridged to Host Camera2"
                } else {
                    CrashDiagnosisFormatter.extractHeadline(diagnosticLog)
                },
                stackTrace = diagnosticLog.ifBlank { "Switched to live Camera2 Bridge in :sandbox." }
            )
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text(
                            text = appName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "$deviceName • Camera2 Bridge",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    if (diagnosticLog.isNotBlank()) {
                        IconButton(
                            onClick = { showLogPanel = !showLogPanel },
                            modifier = Modifier.testTag("bridge_toggle_log_button")
                        ) {
                            Icon(Icons.Default.BugReport, contentDescription = "Bridge log")
                        }
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("bridge_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close camera")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (packageName == SamsungCameraStartupRecovery.SAMSUNG_CAMERA_PACKAGE) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = "Original Samsung Camera UI and proprietary One UI features are unsupported on this host. " +
                            "Droid Space is using the native Camera2 fallback instead. It uses the host phone's " +
                            "physical cameras; available controls depend on its Camera2 hardware and permissions.",
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            AnimatedVisibility(visible = showLogPanel, enter = fadeIn(), exit = fadeOut()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = CrashDiagnosisFormatter.extractHeadline(diagnosticLog),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("DroidSpace Camera Log", copyText))
                                copiedLog = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = if (copiedLog) Icons.Default.Check else Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (copiedLog) "Copied Log for AI" else "Copy Log for AI")
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF1F1814))
            ) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).also { tv ->
                            textureRef = tv
                            tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                                    textureReady = true
                                }

                                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit

                                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                    textureReady = false
                                    cameraBridge.stopSession()
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (!hasPermission) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.CameraAlt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(32.dp)
                            )
                            Text("Camera Permission Needed", style = MaterialTheme.typography.titleMedium)
                            Button(
                                onClick = {
                                    permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Allow Camera")
                            }
                        }
                    }
                }

                statusText?.let { msg ->
                    Surface(
                        color = Color(0xCC231914),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFAF6F0),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (lenses.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    lenses.forEach { lens: CameraLensInfo ->
                        FilterChip(
                            selected = selectedCameraId == lens.cameraId,
                            onClick = { selectedCameraId = lens.cameraId },
                            label = { Text(lens.label) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        if (!cameraBridge.hasCameraPermission()) {
                            permLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                            return@Button
                        }
                        if (!isPreviewRunning) {
                            val id = selectedCameraId ?: lenses.firstOrNull()?.cameraId ?: return@Button
                            startSelectedPreview(id)
                            return@Button
                        }
                        cameraBridge.capturePhoto(
                            outputDir = mediaOutputDir,
                            onSaved = { file ->
                                statusText = "Saved ${file.name}"
                                VirtualRuntimeRegistry.recordVerification(
                                    context.applicationContext,
                                    "camera_photo",
                                    CompatibilityStatus.WORKING,
                                    "Saved ${file.name} via Sandbox Camera2 Bridge."
                                )
                            },
                            onError = { err -> statusText = err }
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("sandbox_camera_photo_button")
                ) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isPreviewRunning) "Photo" else "Start")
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
                            val savedName = if (file != null && file.exists() && file.length() > 0L) file.name else null
                            statusText = if (savedName != null) "Saved $savedName" else "Recording ended"
                            selectedCameraId?.let { id ->
                                if (textureReady) startSelectedPreview(id)
                            }
                        } else {
                            val id = selectedCameraId ?: lenses.firstOrNull()?.cameraId ?: return@OutlinedButton
                            val st = textureRef?.surfaceTexture ?: return@OutlinedButton
                            cameraBridge.startVideoRecording(
                                cameraId = id,
                                surfaceTexture = st,
                                outputDir = mediaOutputDir,
                                includeAudio = true,
                                onStarted = { f ->
                                    isRecordingVideo = true
                                    isPreviewRunning = true
                                    statusText = "REC ${f.name}"
                                },
                                onError = { err -> statusText = err }
                            )
                        }
                    },
                    colors = if (isRecordingVideo) {
                        ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.outlinedButtonColors()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("sandbox_camera_video_button")
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isRecordingVideo) "Stop" else "Video")
                }
            }
        }
    }
}
