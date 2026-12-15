package com.example.runtime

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.model.ApkCompatibilityVerdict
import com.example.core.model.CompatibilityStatus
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
 *
 * - For real guest APKs: loads the package into VirtualRuntimeRegistry, initializes guest Application,
 *   installs VirtualInstrumentation, and launches StubActivityP0 so the guest APK's REAL Android UI
 *   and Activity stack execute directly! Never pretends launch succeeded if an exception occurs.
 * - For the built-in Sandbox Diagnostic Probe (or crash inspection): displays the probe / crash trace.
 */
class VirtualContainerActivity : ComponentActivity() {

    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val profileAdapter = moshi.adapter(VirtualDeviceProfile::class.java)
    private val appAdapter = moshi.adapter(VirtualAppInfo::class.java)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val crashOnlyMsg = intent.getStringExtra(EXTRA_CRASH_ONLY_MESSAGE)
        val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: "Virtual App"
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: "com.droidspace.probe"

        if (!crashOnlyMsg.isNullOrBlank()) {
            showDiagnosticOrCrashScreen(
                appName = appName,
                packageName = packageName,
                profile = null,
                isProbe = false,
                errorText = crashOnlyMsg,
                traces = listOf("[Crash Recovery] Guest execution failed cleanly inside :sandbox compatibility container.")
            )
            return
        }

        val profile = intent.getStringExtra(EXTRA_PROFILE_JSON)?.let {
            runCatching { profileAdapter.fromJson(it) }.getOrNull()
        } ?: buildFallbackProfileFromExtras()

        val appInfo = intent.getStringExtra(EXTRA_APP_JSON)?.let {
            runCatching { appAdapter.fromJson(it) }.getOrNull()
        }

        val apkPath = appInfo?.apkPath ?: intent.getStringExtra(EXTRA_APK_PATH).orEmpty()
        val dataDir = File(appInfo?.dataDir ?: intent.getStringExtra(EXTRA_DATA_DIR).orEmpty().ifBlank { "${filesDir.absolutePath}/sandbox_data" })
        val cacheDir = File(appInfo?.cacheDir ?: intent.getStringExtra(EXTRA_CACHE_DIR).orEmpty().ifBlank { "${cacheDir.absolutePath}/sandbox_cache" })
        dataDir.mkdirs()
        cacheDir.mkdirs()

        VirtualRuntimeRegistry.clearRecentCrash()

        // Install uncaught exception handler in :sandbox for clean crash reporting & recovery
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val cause = generateSequence(throwable) { it.cause }.last()
            val recent = VirtualRuntimeRegistry.recentCrashIfAny()
            val isSuperNotCalled = throwable.javaClass.name.endsWith("SuperNotCalledException") ||
                cause.javaClass.name.endsWith("SuperNotCalledException") ||
                throwable.message?.contains("SuperNotCalledException") == true
            val effectiveMsg = if (isSuperNotCalled && recent != null) {
                recent.message
            } else {
                "${cause::class.java.simpleName}: ${cause.message}\n\n${throwable.stackTraceToString().take(1200)}"
            }
            val effectiveAppName = if (isSuperNotCalled && recent != null) recent.appName else appName
            val effectivePackage = if (isSuperNotCalled && recent != null) recent.packageName else packageName

            if (!(isSuperNotCalled && recent != null)) {
                runCatching {
                    File(dataDir, "last_crash.txt").writeText(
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
            val recoveryLaunched = runCatching {
                val crashIntent = Intent(applicationContext, VirtualContainerActivity::class.java).apply {
                    putExtra(EXTRA_CRASH_ONLY_MESSAGE, effectiveMsg)
                    putExtra(EXTRA_APP_NAME, effectiveAppName)
                    putExtra(EXTRA_PACKAGE_NAME, effectivePackage)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                applicationContext.startActivity(crashIntent)
                true
            }.getOrDefault(false)

            if (thread === android.os.Looper.getMainLooper().thread) {
                if (recoveryLaunched) {
                    runCatching { Thread.sleep(150) }
                    android.os.Process.killProcess(android.os.Process.myPid())
                } else {
                    previousHandler?.uncaughtException(thread, throwable)
                }
            }
        }

        // Built-in Droid Space Probe (explicitly labeled as Probe, not an external APK)
        if (apkPath.isBlank() || packageName == "com.droidspace.probe") {
            val identity = DeviceIdentityVirtualizer.applyInSandboxProcess(profile)
            val probeTraces = listOf(
                "[Probe] Compatibility Container PID=${android.os.Process.myPid()} (same UID as host; process-isolated only)",
                "[Identity] Virtualized profile: ${profile.manufacturer} ${profile.model} (Android ${profile.androidVersion} profile)",
                "[Identity] Host OS SDK_INT remains ${Build.VERSION.SDK_INT} (truthful)",
                "[Reflection] Build fields updated=${identity.reflectionSucceededCount}, ART-protected=${identity.reflectionBlockedCount}"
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

        if (resolvedAppInfo.launchActivity.isNullOrBlank()) {
            showDiagnosticOrCrashScreen(
                appName = resolvedAppInfo.appName,
                packageName = resolvedAppInfo.packageName,
                profile = profile,
                isProbe = false,
                errorText = "No launchable MAIN/LAUNCHER Activity found in AndroidManifest.xml.",
                traces = listOf("[Package] APK contains ${resolvedAppInfo.declaredActivities.size} activities but none matched MAIN/LAUNCHER.")
            )
            return
        }

        showLaunchingScreen(resolvedAppInfo.appName, resolvedAppInfo.packageName, profile.name)

        window.decorView.post {
            try {
                VirtualRuntimeRegistry.loadPackage(this, profile, resolvedAppInfo)
                val hookOk = VirtualInstrumentation.installIfNeeded(this)
                if (!hookOk) {
                    val hookFailure = VirtualInstrumentation.installFailureReason()
                    val detail = "Guest Activity launch was stopped before creation because Android blocked or changed " +
                        "the required ActivityThread instrumentation hook: $hookFailure"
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
                        errorText = detail + "\n\nThe APK passed static inspection only. Runtime compatibility has not been verified.",
                        traces = listOf(
                            "[Runtime] Guest Activity was not created.",
                            "[Hook] $hookFailure",
                            "[Safety] Manual Activity field-copy fallback was not used because it cannot provide a valid Android Activity lifecycle."
                        )
                    )
                    return@post
                }

                val stubClass = VirtualRuntimeRegistry.nextStubClass()
                val launchIntent = Intent(this, stubClass).apply {
                    putExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY, resolvedAppInfo.launchActivity)
                }
                startActivity(launchIntent)
                finish()
            } catch (t: Throwable) {
                val cause = generateSequence(t) { it.cause }.last()
                val crashMsg = "${cause::class.java.simpleName}: ${cause.message}"
                runCatching {
                    File(dataDir, "last_crash.txt").writeText(t.stackTraceToString())
                }
                VirtualRuntimeRegistry.recordVerification(
                    applicationContext,
                    "guest_activity_execution",
                    CompatibilityStatus.UNSUPPORTED,
                    "Launch failed for ${resolvedAppInfo.packageName}: $crashMsg"
                )
                showDiagnosticOrCrashScreen(
                    appName = resolvedAppInfo.appName,
                    packageName = resolvedAppInfo.packageName,
                    profile = profile,
                    isProbe = false,
                    errorText = "$crashMsg\n\n${t.stackTraceToString().take(1200)}",
                    traces = listOf(
                        "[Failed] Package=${resolvedAppInfo.packageName}",
                        "[Missing/Blocked] $crashMsg"
                    )
                )
            }
        }
    }

    private fun showLaunchingScreen(appName: String, packageName: String, profileName: String) {
        setContent {
            DroidSpaceTheme(darkTheme = true) {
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
                        androidx.compose.material3.CircularProgressIndicator()
                        Spacer(Modifier.padding(vertical = 10.dp))
                        Text("Starting $appName", style = MaterialTheme.typography.titleLarge)
                        Text(packageName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text("Container: $profileName (:sandbox)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            val dynamicTrace = androidx.compose.runtime.remember {
                mutableStateListOf<String>().apply { addAll(traces) }
            }
            DroidSpaceTheme(darkTheme = true) {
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
                            dynamicTrace += "[VirtualSharedPreferences] Committed probe_runs=$runs in ${probeDir.absolutePath}/shared_prefs"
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
                        text = if (isProbe) "COMPATIBILITY PROBE" else "GUEST CRASH RECOVERY",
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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = if (errorText != null) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (errorText != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = errorText ?: "Sandbox Probe verified in :sandbox process (compatibility container; not a separate Linux UID VM).",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (isProbe) {
                OutlinedButton(
                    onClick = onVerifyProbeIo,
                    modifier = Modifier.fillMaxWidth().testTag("run_storage_probe_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Test Isolated VirtualSharedPreferences Write")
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
                                "${entry.key}: ${entry.virtualValue} (${entry.scope.label})",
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
