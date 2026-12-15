package com.example.runtime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.model.ApkCompatibilityVerdict
import com.example.core.model.CompatibilityStatus
import com.example.core.model.CrashDiagnosisFormatter
import com.example.core.model.CrashDiagnosisReport
import com.example.core.model.DevicePresetVendor
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.profilemanager.DeviceIdentityVirtualizer
import com.example.ui.theme.DroidSpaceTheme
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File

/**
 * Trampoline & Crash-Recovery Console in `:sandbox`.
 */
class VirtualContainerActivity : ComponentActivity() {

    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val profileAdapter = moshi.adapter(VirtualDeviceProfile::class.java)
    private val appAdapter = moshi.adapter(VirtualAppInfo::class.java)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SandboxCrashBridge.registerActivity(this)

        val crashOnlyMsg = intent.getStringExtra(EXTRA_CRASH_ONLY_MESSAGE)
        val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: "Virtual App"
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: "com.droidspace.probe"

        val profile = intent.getStringExtra(EXTRA_PROFILE_JSON)?.let {
            runCatching { profileAdapter.fromJson(it) }.getOrNull()
        } ?: buildFallbackProfileFromExtras()

        if (!crashOnlyMsg.isNullOrBlank()) {
            showDiagnosticOrCrashScreen(
                appName = appName,
                packageName = packageName,
                profile = profile,
                isProbe = false,
                errorText = crashOnlyMsg,
                traces = listOf("Sandbox crash captured cleanly.")
            )
            return
        }

        val appInfo = intent.getStringExtra(EXTRA_APP_JSON)?.let {
            runCatching { appAdapter.fromJson(it) }.getOrNull()
        }

        val apkPath = appInfo?.apkPath ?: intent.getStringExtra(EXTRA_APK_PATH).orEmpty()
        val dataDir = File(appInfo?.dataDir ?: intent.getStringExtra(EXTRA_DATA_DIR).orEmpty().ifBlank { "${filesDir.absolutePath}/sandbox_data" })
        val cacheDir = File(appInfo?.cacheDir ?: intent.getStringExtra(EXTRA_CACHE_DIR).orEmpty().ifBlank { "${cacheDir.absolutePath}/sandbox_cache" })
        dataDir.mkdirs()
        cacheDir.mkdirs()

        VirtualRuntimeRegistry.clearRecentCrash()
        SandboxCrashBridge.clearPendingCrash(this)

        installSandboxUncaughtHandler(
            fallbackAppName = appInfo?.appName ?: appName,
            fallbackPackageName = appInfo?.packageName ?: packageName,
            fallbackProfile = profile,
            fallbackDataDir = dataDir
        )

        // Built-in Droid Space Probe
        if (apkPath.isBlank() || packageName == "com.droidspace.probe") {
            val identity = DeviceIdentityVirtualizer.applyInSandboxProcess(profile)
            val probeTraces = listOf(
                "[Probe] Container PID=${android.os.Process.myPid()}",
                "[Identity] Profile: ${profile.manufacturer} ${profile.model}",
                "[Host] SDK_INT=${Build.VERSION.SDK_INT}",
                "[Reflection] Updated=${identity.reflectionSucceededCount}, Protected=${identity.reflectionBlockedCount}"
            )
            showDiagnosticOrCrashScreen(
                appName = "Sandbox Diagnostic Probe",
                packageName = "com.droidspace.probe",
                profile = profile,
                isProbe = true,
                errorText = null,
                traces = probeTraces
            )
            return
        }

        // REAL GUEST APK LAUNCH PATH
        val resolvedAppInfo = appInfo ?: VirtualAppInfo(
            id = intent.getStringExtra(EXTRA_APP_ID) ?: packageName,
            deviceId = profile.id,
            packageName = packageName,
            appName = appName,
            versionName = "1.0",
            versionCode = 1L,
            minSdk = 24,
            targetSdk = 36,
            launchActivity = intent.getStringExtra(EXTRA_LAUNCH_ACTIVITY),
            applicationClassName = intent.getStringExtra(EXTRA_APP_CLASS),
            apkPath = apkPath,
            nativeLibDir = intent.getStringExtra(EXTRA_NATIVE_LIB_DIR).orEmpty(),
            dataDir = dataDir.absolutePath,
            cacheDir = cacheDir.absolutePath,
            supportedAbis = emptyList(),
            dexCount = 1,
            requestedPermissions = emptyList(),
            missingFrameworkDeps = emptyList(),
            compatibilityVerdict = ApkCompatibilityVerdict.COMPATIBLE,
            compatibilityNotes = ""
        )

        // Samsung Camera must run as the OEM-installed host app so it can access genuine
        // One UI resources, Samsung framework APIs, vendor services and the host camera HAL.
        // Do not run the imported APK in the guest ClassLoader and never substitute Camera2 UI.
        if (SamsungCameraStartupRecovery.isSamsungCameraPackage(resolvedAppInfo.packageName)) {
            val hostCamera = SamsungCameraStartupRecovery.resolveOfficialHostCameraLaunch(this)
            val launchIntent = hostCamera.launchIntent
            if (launchIntent != null) {
                try {
                    startActivity(launchIntent)
                    VirtualRuntimeRegistry.recordVerification(
                        applicationContext,
                        "samsung_camera_guest_execution",
                        CompatibilityStatus.WORKING,
                        hostCamera.diagnostic
                    )
                    finish()
                } catch (t: Throwable) {
                    val detail = "Unable to open the official Samsung Camera host app: ${t.javaClass.simpleName}: ${t.message}"
                    VirtualRuntimeRegistry.recordVerification(
                        applicationContext,
                        "samsung_camera_guest_execution",
                        CompatibilityStatus.UNSUPPORTED,
                        detail
                    )
                    showDiagnosticOrCrashScreen(
                        appName = resolvedAppInfo.appName,
                        packageName = resolvedAppInfo.packageName,
                        profile = profile,
                        isProbe = false,
                        errorText = detail,
                        traces = listOf("Camera2 fallback is disabled for the original Samsung Camera package.")
                    )
                }
            } else {
                VirtualRuntimeRegistry.recordVerification(
                    applicationContext,
                    "samsung_camera_guest_execution",
                    CompatibilityStatus.UNSUPPORTED,
                    hostCamera.diagnostic
                )
                showDiagnosticOrCrashScreen(
                    appName = resolvedAppInfo.appName,
                    packageName = resolvedAppInfo.packageName,
                    profile = profile,
                    isProbe = false,
                    errorText = hostCamera.diagnostic,
                    traces = listOf(
                        "The imported Samsung Camera guest APK was not initialized.",
                        "Camera2 fallback is disabled; Droid Space will not replace Samsung Camera with another UI."
                    )
                )
            }
            return
        }

        if (resolvedAppInfo.launchActivity.isNullOrBlank()) {
            if (SandboxCrashBridge.isCameraPackage(resolvedAppInfo)) {
                SandboxCrashBridge.launchRecoveryOrCameraBridge(
                    caller = this,
                    appInfo = resolvedAppInfo,
                    profile = profile,
                    fallbackAppName = resolvedAppInfo.appName,
                    fallbackPackageName = resolvedAppInfo.packageName,
                    errorText = "No MAIN/LAUNCHER Activity found in AndroidManifest.xml; bridged to Camera2."
                )
                finish()
                return
            }
            showDiagnosticOrCrashScreen(
                appName = resolvedAppInfo.appName,
                packageName = resolvedAppInfo.packageName,
                profile = profile,
                isProbe = false,
                errorText = "No MAIN/LAUNCHER Activity found in AndroidManifest.xml.",
                traces = listOf("Activities declared: ${resolvedAppInfo.declaredActivities.size}")
            )
            return
        }

        showLaunchingScreen(resolvedAppInfo.appName, resolvedAppInfo.packageName, profile.name)

        window.decorView.post {
            try {
                val loadedRuntime = VirtualRuntimeRegistry.loadPackage(this, profile, resolvedAppInfo)
                val guestLaunchActivity = loadedRuntime.resolveGuestLaunchActivity()
                    ?: error("No loadable Activity declared by guest package " + resolvedAppInfo.packageName)
                val hookOk = VirtualInstrumentation.installIfNeeded(this)
                if (!hookOk) {
                    val hookFailure = VirtualInstrumentation.installFailureReason()
                    val detail = "ActivityThread hook blocked: $hookFailure"
                    runCatching {
                        File(dataDir, "last_crash.txt").writeText(detail)
                    }
                    if (SandboxCrashBridge.isCameraFallbackEligible(resolvedAppInfo, detail)) {
                        SandboxCrashBridge.launchRecoveryOrCameraBridge(
                            caller = this,
                            appInfo = resolvedAppInfo,
                            profile = profile,
                            fallbackAppName = resolvedAppInfo.appName,
                            fallbackPackageName = resolvedAppInfo.packageName,
                            errorText = detail
                        )
                        finish()
                        return@post
                    }
                    VirtualRuntimeRegistry.recordVerification(
                        applicationContext,
                        "guest_activity_execution",
                        CompatibilityStatus.UNSUPPORTED,
                        "Launch blocked for ${resolvedAppInfo.packageName}: $detail"
                    )
                    showDiagnosticOrCrashScreen(
                        appName = resolvedAppInfo.appName,
                        packageName = resolvedAppInfo.packageName,
                        profile = profile,
                        isProbe = false,
                        errorText = detail,
                        traces = listOf("[Hook] $hookFailure")
                    )
                    return@post
                }

                val stubClass = VirtualRuntimeRegistry.nextStubClass()
                val guestLaunchIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    setClassName(resolvedAppInfo.packageName, guestLaunchActivity)
                }
                val launchIntent = Intent(this, stubClass).apply {
                    putExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY, guestLaunchActivity)
                    putExtra(VirtualRuntimeRegistry.EXTRA_GUEST_LAUNCH_INTENT, guestLaunchIntent)
                }
                startActivity(launchIntent)
                finish()
            } catch (t: Throwable) {
                val cause = generateSequence(t) { it.cause }.last()
                val crashMsg = "${cause::class.java.simpleName}: ${cause.message}\n\n${t.stackTraceToString().take(2400)}"
                if (t is SamsungCameraUnsupportedHostException) {
                    // This is a compatibility decision, not a guest crash. Never save it as last_crash.txt.
                    SamsungCameraStartupRecovery.clearExpectedPreflightCrashReport(dataDir)
                    VirtualRuntimeRegistry.recordVerification(
                        applicationContext,
                        "samsung_camera_guest_execution",
                        CompatibilityStatus.UNSUPPORTED,
                        t.message.orEmpty()
                    )
                } else {
                    runCatching {
                        File(dataDir, "last_crash.txt").writeText(t.stackTraceToString())
                    }
                }
                if (SandboxCrashBridge.isCameraFallbackEligible(resolvedAppInfo, crashMsg)) {
                    SandboxCrashBridge.launchRecoveryOrCameraBridge(
                        caller = this,
                        appInfo = resolvedAppInfo,
                        profile = profile,
                        fallbackAppName = resolvedAppInfo.appName,
                        fallbackPackageName = resolvedAppInfo.packageName,
                        errorText = crashMsg
                    )
                    finish()
                    return@post
                }
                VirtualRuntimeRegistry.recordVerification(
                    applicationContext,
                    "guest_activity_execution",
                    CompatibilityStatus.UNSUPPORTED,
                    "Launch failed for ${resolvedAppInfo.packageName}: ${cause::class.java.simpleName}"
                )
                showDiagnosticOrCrashScreen(
                    appName = resolvedAppInfo.appName,
                    packageName = resolvedAppInfo.packageName,
                    profile = profile,
                    isProbe = false,
                    errorText = crashMsg,
                    traces = listOf(
                        "Package: ${resolvedAppInfo.packageName}",
                        "Error: ${cause::class.java.simpleName}: ${cause.message}"
                    )
                )
            }
        }
    }

    override fun onDestroy() {
        SandboxCrashBridge.unregisterActivity(this)
        super.onDestroy()
    }

    private fun installSandboxUncaughtHandler(
        fallbackAppName: String,
        fallbackPackageName: String,
        fallbackProfile: VirtualDeviceProfile,
        fallbackDataDir: File
    ) {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val liveRuntime = VirtualRuntimeRegistry.activeRuntime
            val effectiveAppInfo = liveRuntime?.appInfo
            val effectiveProfile = liveRuntime?.profile ?: fallbackProfile
            val effectiveAppName = effectiveAppInfo?.appName ?: fallbackAppName
            val effectivePackage = effectiveAppInfo?.packageName ?: fallbackPackageName
            val targetDataDir = liveRuntime?.dataDir ?: fallbackDataDir

            val cause = generateSequence(throwable) { it.cause }.last()
            val recent = VirtualRuntimeRegistry.recentCrashIfAny()
            val isSuperNotCalled = throwable.javaClass.name.endsWith("SuperNotCalledException") ||
                cause.javaClass.name.endsWith("SuperNotCalledException") ||
                throwable.message?.contains("SuperNotCalledException") == true

            val effectiveMsg = if (isSuperNotCalled && recent != null) {
                recent.message
            } else {
                "${cause::class.java.simpleName}: ${cause.message}\n\n${throwable.stackTraceToString().take(2400)}"
            }

            if (!(isSuperNotCalled && recent != null)) {
                runCatching {
                    File(targetDataDir, "last_crash.txt").writeText(
                        "Thread: ${thread.name}\n${throwable.stackTraceToString()}"
                    )
                }
                VirtualRuntimeRegistry.recordVerification(
                    applicationContext,
                    "guest_activity_execution",
                    CompatibilityStatus.UNSUPPORTED,
                    "Uncaught crash: ${cause::class.java.simpleName}: ${cause.message}"
                )
            }

            // Persist state synchronously so even if Android ATM restarts :sandbox, StubActivity never shows white screen
            SandboxCrashBridge.savePendingCrash(
                context = applicationContext,
                appInfo = effectiveAppInfo,
                profile = effectiveProfile,
                packageName = effectivePackage,
                appName = effectiveAppName,
                errorText = effectiveMsg
            )

            // Launch from visible foreground Activity when available to avoid Android 14-16 BAL blocks
            val caller: Context = SandboxCrashBridge.topResumedOrActiveActivity() ?: applicationContext
            val recoveryLaunched = SandboxCrashBridge.launchRecoveryOrCameraBridge(
                caller = caller,
                appInfo = effectiveAppInfo,
                profile = effectiveProfile,
                fallbackAppName = effectiveAppName,
                fallbackPackageName = effectivePackage,
                errorText = effectiveMsg
            )
            SandboxCrashBridge.finishAllActiveActivities()

            if (thread === android.os.Looper.getMainLooper().thread) {
                if (recoveryLaunched) {
                    runCatching { Thread.sleep(100) }
                    android.os.Process.killProcess(android.os.Process.myPid())
                } else {
                    previousHandler?.uncaughtException(thread, throwable)
                }
            }
        }
    }

    private fun showLaunchingScreen(appName: String, packageName: String, profileName: String) {
        setContent {
            DroidSpaceTheme(darkTheme = false) {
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
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.padding(vertical = 10.dp))
                        Text("Starting $appName", style = MaterialTheme.typography.titleLarge)
                        Text(packageName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(profileName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    private fun buildFallbackProfileFromExtras(): VirtualDeviceProfile = VirtualDeviceProfile(
        id = intent.getStringExtra(EXTRA_DEVICE_ID) ?: "sandbox",
        name = intent.getStringExtra(EXTRA_DEVICE_NAME) ?: "Virtual Device",
        vendor = DevicePresetVendor.CUSTOM,
        manufacturer = intent.getStringExtra(EXTRA_MANUFACTURER) ?: Build.MANUFACTURER,
        brand = intent.getStringExtra(EXTRA_BRAND) ?: Build.BRAND,
        model = intent.getStringExtra(EXTRA_MODEL) ?: Build.MODEL,
        deviceCodename = intent.getStringExtra(EXTRA_CODENAME) ?: Build.DEVICE,
        buildFingerprint = intent.getStringExtra(EXTRA_FINGERPRINT) ?: Build.FINGERPRINT,
        androidVersion = intent.getStringExtra(EXTRA_ANDROID_VERSION) ?: Build.VERSION.RELEASE,
        apiLevel = intent.getIntExtra(EXTRA_API_LEVEL, Build.VERSION.SDK_INT),
        screenWidthPx = intent.getIntExtra(EXTRA_SCREEN_W, 1080),
        screenHeightPx = intent.getIntExtra(EXTRA_SCREEN_H, 2400),
        densityDpi = intent.getIntExtra(EXTRA_DENSITY_DPI, 420),
        ramAllocationMb = 4096,
        storageQuotaMb = 8192,
        storageFolderName = "sandbox"
    )

    private fun showDiagnosticOrCrashScreen(
        appName: String,
        packageName: String,
        profile: VirtualDeviceProfile?,
        isProbe: Boolean,
        errorText: String?,
        traces: List<String>
    ) {
        setContent {
            val dynamicTrace = remember {
                mutableStateListOf<String>().apply { addAll(traces) }
            }
            DroidSpaceTheme(darkTheme = false) {
                SandboxDiagnosticScreen(
                    appName = appName,
                    packageName = packageName,
                    profile = profile,
                    isProbe = isProbe,
                    errorText = errorText,
                    traceLines = dynamicTrace,
                    onVerifyProbeIo = {
                        if (profile != null) {
                            val probeDir = File(filesDir, "DroidSpace/Devices/${profile.storageFolderName}/data/probe")
                            probeDir.mkdirs()
                            val prefs = VirtualSharedPreferences.get(File(probeDir, "shared_prefs"), "probe_prefs")
                            val runs = prefs.getInt("probe_runs", 0) + 1
                            prefs.edit().putInt("probe_runs", runs).putString("profile_model", profile.model).commit()
                            dynamicTrace += "[SharedPreferences] probe_runs=$runs"
                        }
                    },
                    onTerminate = { finish() }
                )
            }
        }
    }

    companion object {
        const val EXTRA_PROFILE_JSON = "extra_profile_json"
        const val EXTRA_APP_JSON = "extra_app_json"
        const val EXTRA_CRASH_ONLY_MESSAGE = "extra_crash_only_message"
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

@Composable
private fun SandboxDiagnosticScreen(
    appName: String,
    packageName: String,
    profile: VirtualDeviceProfile?,
    isProbe: Boolean,
    errorText: String?,
    traceLines: List<String>,
    onVerifyProbeIo: () -> Unit,
    onTerminate: () -> Unit
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    val copyReportText = remember(appName, packageName, profile, errorText, traceLines.toList()) {
        val report = CrashDiagnosisReport(
            id = packageName,
            appName = appName,
            packageName = packageName,
            deviceProfileName = profile?.name ?: "Sandbox",
            virtualDeviceModel = profile?.let { "${it.manufacturer} ${it.model}" } ?: "",
            errorHeadline = errorText?.let { CrashDiagnosisFormatter.extractHeadline(it) } ?: "Sandbox probe",
            stackTrace = errorText ?: traceLines.joinToString("\n")
        )
        CrashDiagnosisFormatter.formatForAi(report)
    }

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
                        text = if (isProbe) "SANDBOX PROBE" else "CRASH DIAGNOSIS",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (errorText != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                    Text(appName, style = MaterialTheme.typography.headlineSmall)
                    Text(packageName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(
                    onClick = onTerminate,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("stop_sandbox_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Close")
                }
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (errorText != null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = if (errorText != null) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (errorText != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = errorText ?: "Sandbox Probe verified in :sandbox process.",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Button(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("DroidSpace Crash Diagnosis", copyReportText))
                            copied = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("copy_sandbox_crash_button")
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = "Copy error log for AI"
                        )
                        Spacer(Modifier.padding(horizontal = 4.dp))
                        Text(if (copied) "Copied Log for AI" else "Copy Error Log for AI")
                    }
                }
            }

            if (isProbe) {
                OutlinedButton(
                    onClick = onVerifyProbeIo,
                    modifier = Modifier.fillMaxWidth().testTag("run_storage_probe_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Test VirtualSharedPreferences Write")
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Diagnostic Trace", style = MaterialTheme.typography.titleMedium)
                    }
                    if (profile != null) {
                        DeviceIdentityVirtualizer.buildHonestPropertyReport(profile).forEach { entry ->
                            Text(
                                "${entry.key}: ${entry.virtualValue}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    traceLines.forEach { line ->
                        Text(line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
