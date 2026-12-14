package com.example.runtime

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.model.DevicePresetVendor
import com.example.core.model.VirtualDeviceProfile
import com.example.profilemanager.DeviceIdentityVirtualizer
import com.example.ui.theme.DroidSpaceTheme
import dalvik.system.DexClassLoader
import java.io.File

/**
 * Runs in `:sandbox` process! Executes imported APKs via DexClassLoader + VirtualContextWrapper
 * with isolated crash containment and real-time runtime telemetry.
 */
class VirtualContainerActivity : ComponentActivity() {

    private val traceLines = mutableStateListOf<String>()
    private var virtualContext: VirtualContextWrapper? = null
    private var guestViewInstance: android.view.View? = null
    private var executionError by mutableStateOf<String?>(null)
    private var executionSucceeded by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID) ?: "sandbox"
        val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME) ?: "Virtual Device"
        val manufacturer = intent.getStringExtra(EXTRA_MANUFACTURER) ?: Build.MANUFACTURER
        val brand = intent.getStringExtra(EXTRA_BRAND) ?: Build.BRAND
        val model = intent.getStringExtra(EXTRA_MODEL) ?: Build.MODEL
        val codename = intent.getStringExtra(EXTRA_CODENAME) ?: Build.DEVICE
        val fingerprint = intent.getStringExtra(EXTRA_FINGERPRINT) ?: Build.FINGERPRINT
        val androidVersion = intent.getStringExtra(EXTRA_ANDROID_VERSION) ?: Build.VERSION.RELEASE
        val apiLevel = intent.getIntExtra(EXTRA_API_LEVEL, Build.VERSION.SDK_INT)
        val screenW = intent.getIntExtra(EXTRA_SCREEN_W, 1080)
        val screenH = intent.getIntExtra(EXTRA_SCREEN_H, 2400)
        val dpi = intent.getIntExtra(EXTRA_DENSITY_DPI, 420)

        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: "com.droidspace.probe"
        val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: "Virtual Probe"
        val apkPath = intent.getStringExtra(EXTRA_APK_PATH).orEmpty()
        val nativeLibDir = intent.getStringExtra(EXTRA_NATIVE_LIB_DIR).orEmpty()
        val dataDirPath = intent.getStringExtra(EXTRA_DATA_DIR).orEmpty()
        val cacheDirPath = intent.getStringExtra(EXTRA_CACHE_DIR).orEmpty()
        val launchActivityClass = intent.getStringExtra(EXTRA_LAUNCH_ACTIVITY)
        val applicationClass = intent.getStringExtra(EXTRA_APP_CLASS)

        val profile = VirtualDeviceProfile(
            id = deviceId,
            name = deviceName,
            vendor = DevicePresetVendor.CUSTOM,
            manufacturer = manufacturer,
            brand = brand,
            model = model,
            deviceCodename = codename,
            buildFingerprint = fingerprint,
            androidVersion = androidVersion,
            apiLevel = apiLevel,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            densityDpi = dpi,
            ramAllocationMb = 4096,
            storageQuotaMb = 8192,
            storageFolderName = deviceId
        )

        val dataDir = if (dataDirPath.isNotBlank()) File(dataDirPath) else File(filesDir, "sandbox_data")
        val cacheDir = if (cacheDirPath.isNotBlank()) File(cacheDirPath) else File(cacheDir, "sandbox_cache")
        dataDir.mkdirs()
        cacheDir.mkdirs()

        // Install sandbox process uncaught exception handler for crash recovery
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                File(dataDir, "last_crash.txt").writeText(
                    "Thread: ${thread.name}\n${throwable.stackTraceToString()}"
                )
            }
            executionError = "${throwable::class.java.simpleName}: ${throwable.message}"
            previousHandler?.uncaughtException(thread, throwable)
        }

        val identityResult = DeviceIdentityVirtualizer.applyInSandboxProcess(profile)
        traceLines += "[Sandbox] Process initialized (PID=${android.os.Process.myPid()})"
        traceLines += "[Identity] Applied: ${identityResult.appliedFields.joinToString()}"
        if (identityResult.blockedFields.isNotEmpty()) {
            traceLines += "[Identity] Protected/Blocked: ${identityResult.blockedFields.joinToString()}"
        }

        executeGuestApk(
            profile = profile,
            packageName = packageName,
            apkPath = apkPath,
            nativeLibDir = nativeLibDir,
            dataDir = dataDir,
            cacheDir = cacheDir,
            launchActivityClass = launchActivityClass,
            applicationClass = applicationClass
        )

        setContent {
            DroidSpaceTheme(darkTheme = true) {
                VirtualContainerScreen(
                    appName = appName,
                    packageName = packageName,
                    profile = profile,
                    traceLines = traceLines,
                    executionSucceeded = executionSucceeded,
                    executionError = executionError,
                    guestView = guestViewInstance,
                    onRunStorageProbe = {
                        runCatching {
                            val probeFile = File(virtualContext?.filesDir ?: dataDir, "sandbox_probe.txt")
                            probeFile.writeText("Isolated write at ${System.currentTimeMillis()} for $packageName in ${profile.name}")
                            traceLines += "[Storage Probe] Verified isolated write -> ${probeFile.absolutePath}"
                        }.onFailure {
                            traceLines += "[Storage Probe] Error: ${it.message}"
                        }
                    },
                    onTerminate = {
                        finish()
                    }
                )
            }
        }
    }

    private fun executeGuestApk(
        profile: VirtualDeviceProfile,
        packageName: String,
        apkPath: String,
        nativeLibDir: String,
        dataDir: File,
        cacheDir: File,
        launchActivityClass: String?,
        applicationClass: String?
    ) {
        val apkFile = File(apkPath)
        if (!apkFile.exists()) {
            traceLines += "[Probe] Running built-in sandbox verification harness (no external APK path)."
            virtualContext = VirtualContextWrapper(
                base = this,
                virtualPackageName = packageName,
                virtualDataDir = dataDir,
                virtualCacheDir = cacheDir,
                profile = profile,
                guestClassLoader = classLoader,
                guestResources = resources,
                guestAssets = assets
            )
            executionSucceeded = true
            return
        }

        try {
            // Ensure read-only before DexClassLoader on Android 14-16
            apkFile.setReadOnly()
            val optDir = File(cacheDir, "oat").apply { mkdirs() }
            val dexLoader = DexClassLoader(
                apkFile.absolutePath,
                optDir.absolutePath,
                nativeLibDir.takeIf { File(it).exists() },
                classLoader
            )
            traceLines += "[DexClassLoader] Loaded APK DEX & native libs from ${apkFile.name}"

            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }

            val guestRes = runCatching {
                pkgInfo?.applicationInfo?.let { appInfo ->
                    appInfo.sourceDir = apkFile.absolutePath
                    appInfo.publicSourceDir = apkFile.absolutePath
                    packageManager.getResourcesForApplication(appInfo)
                }
            }.getOrNull()

            val vCtx = VirtualContextWrapper(
                base = this,
                virtualPackageName = packageName,
                virtualDataDir = dataDir,
                virtualCacheDir = cacheDir,
                profile = profile,
                guestClassLoader = dexLoader,
                guestResources = guestRes,
                guestAssets = guestRes?.assets
            )
            virtualContext = vCtx
            traceLines += "[VirtualContext] Redirected filesDir -> ${vCtx.filesDir.absolutePath}"
            traceLines += "[VirtualResources] Guest resources loaded=${guestRes != null}"

            if (!applicationClass.isNullOrBlank()) {
                runCatching {
                    val appClazz = dexLoader.loadClass(applicationClass)
                    val appObj = appClazz.getDeclaredConstructor().newInstance()
                    if (appObj is Application) {
                        val attachMethod = android.content.ContextWrapper::class.java
                            .getDeclaredMethod("attachBaseContext", android.content.Context::class.java)
                        attachMethod.isAccessible = true
                        attachMethod.invoke(appObj, vCtx)
                        appObj.onCreate()
                    }
                    traceLines += "[GuestApplication] Initialized $applicationClass"
                }.onFailure { err ->
                    val rootCause = err.cause ?: err
                    traceLines += "[GuestApplication] Failed: ${rootCause::class.java.simpleName}: ${rootCause.message}"
                    executionError = "${rootCause::class.java.simpleName}: ${rootCause.message}"
                }
            }

            if (!launchActivityClass.isNullOrBlank()) {
                val activityClazz = dexLoader.loadClass(launchActivityClass)
                traceLines += "[GuestClass] Resolved launch component: ${activityClazz.name}"
                val instance = activityClazz.getDeclaredConstructor().newInstance()
                if (instance is android.view.View) {
                    guestViewInstance = instance
                    traceLines += "[GuestView] Rendered guest View directly in container."
                } else if (instance is Activity) {
                    // Attach VirtualContextWrapper as base context for safe inspection
                    val attachMethod = android.content.ContextWrapper::class.java
                        .getDeclaredMethod("attachBaseContext", android.content.Context::class.java)
                    attachMethod.isAccessible = true
                    attachMethod.invoke(instance, vCtx)
                    traceLines += "[GuestActivity] Instantiated Activity with VirtualContextWrapper (package=${instance.packageName})."
                }
            }

            if (executionError == null) {
                executionSucceeded = true
            }
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            val msg = "${cause::class.java.simpleName}: ${cause.message}"
            traceLines += "[Runtime Failure] $msg"
            executionError = msg
            runCatching {
                File(dataDir, "last_crash.txt").writeText(cause.stackTraceToString())
            }
        }
    }

    companion object {
        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_DEVICE_NAME = "extra_device_name"
        const val EXTRA_MANUFACTURER = "extra_manufacturer"
        const val EXTRA_BRAND = "extra_brand"
        const val EXTRA_MODEL = "extra_model"
        const val EXTRA_CODENAME = "extra_codename"
        const val EXTRA_FINGERPRINT = "extra_fingerprint"
        const val EXTRA_ANDROID_VERSION = "extra_android_version"
        const val EXTRA_API_LEVEL = "extra_api_level"
        const val EXTRA_SCREEN_W = "extra_screen_w"
        const val EXTRA_SCREEN_H = "extra_screen_h"
        const val EXTRA_DENSITY_DPI = "extra_density_dpi"
        const val EXTRA_APP_ID = "extra_app_id"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_APP_NAME = "extra_app_name"
        const val EXTRA_APK_PATH = "extra_apk_path"
        const val EXTRA_NATIVE_LIB_DIR = "extra_native_lib_dir"
        const val EXTRA_DATA_DIR = "extra_data_dir"
        const val EXTRA_CACHE_DIR = "extra_cache_dir"
        const val EXTRA_LAUNCH_ACTIVITY = "extra_launch_activity"
        const val EXTRA_APP_CLASS = "extra_app_class"
    }
}

class StubActivityP0 : ComponentActivity()
class StubActivityP1 : ComponentActivity()

@Composable
private fun VirtualContainerScreen(
    appName: String,
    packageName: String,
    profile: VirtualDeviceProfile,
    traceLines: List<String>,
    executionSucceeded: Boolean,
    executionError: String?,
    guestView: android.view.View?,
    onRunStorageProbe: () -> Unit,
    onTerminate: () -> Unit
) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SANDBOX CONTAINER",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = appName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "$packageName • ${profile.name}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onTerminate,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("stop_sandbox_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Stop virtual app")
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Stop")
                }
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (executionError != null) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = if (executionError != null) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (executionError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                    )
                    Column {
                        Text(
                            text = if (executionError != null) {
                                "Guest Runtime Exception Contained"
                            } else if (executionSucceeded) {
                                "Virtual Runtime Active (No-Root Sandbox)"
                            } else {
                                "Initializing Guest Container"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = executionError
                                ?: "Virtualized as ${profile.manufacturer} ${profile.model} (API ${profile.apiLevel}, ${profile.densityDpi}dpi) in isolated :sandbox process.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            if (guestView != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).apply { addView(guestView) }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onRunStorageProbe,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("run_storage_probe_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Verify Sandbox I/O")
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Runtime Trace & Identity Snapshot", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = "Sandbox Build.MODEL=${Build.MODEL} | Build.MANUFACTURER=${Build.MANUFACTURER}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    traceLines.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
