package com.example.runtime

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.example.core.model.CompatibilityStatus
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import java.lang.ref.WeakReference
import java.util.Collections

@JsonClass(generateAdapter = true)
data class PendingSandboxCrashState(
    val packageName: String,
    val appName: String,
    val deviceName: String,
    val manufacturer: String,
    val model: String,
    val message: String,
    val isCameraFallbackEligible: Boolean,
    val dataDir: String,
    val mediaDir: String,
    val timestampMs: Long
)

/**
 * Coordinates `:sandbox` crash recovery, active guest/stub tracking, and seamless fallback to
 * live Camera2 Bridge when proprietary OEM camera HALs fail on a different vendor device.
 */
object SandboxCrashBridge {

    private const val PENDING_FILE_NAME = "sandbox_pending_crash.json"
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val pendingAdapter = moshi.adapter(PendingSandboxCrashState::class.java)

    private val activeActivities = Collections.synchronizedList(mutableListOf<WeakReference<Activity>>())

    fun registerActivity(activity: Activity) {
        synchronized(activeActivities) {
            activeActivities.removeAll { it.get() == null || it.get() === activity }
            activeActivities.add(WeakReference(activity))
        }
    }

    fun unregisterActivity(activity: Activity) {
        synchronized(activeActivities) {
            activeActivities.removeAll { it.get() == null || it.get() === activity }
        }
    }

    fun topResumedOrActiveActivity(): Activity? {
        synchronized(activeActivities) {
            activeActivities.removeAll { it.get() == null }
            return activeActivities.asReversed()
                .mapNotNull { it.get() }
                .firstOrNull { !it.isFinishing && !it.isDestroyed }
        }
    }

    fun finishAllActiveActivities(except: Activity? = null) {
        val snapshot = synchronized(activeActivities) {
            activeActivities.mapNotNull { it.get() }
        }
        snapshot.forEach { act ->
            if (act !== except && !act.isFinishing && !act.isDestroyed) {
                runCatching { act.finish() }
            }
        }
    }

    fun isCameraPackage(appInfo: VirtualAppInfo?): Boolean {
        if (appInfo == null) return false
        val pkg = appInfo.packageName.lowercase()
        val name = appInfo.appName.lowercase()
        return pkg == "com.sec.android.app.camera" ||
            pkg.contains("camera") ||
            name == "camera" ||
            appInfo.missingFrameworkDeps.any {
                it.contains("SemCamera", ignoreCase = true) ||
                    it.contains("samsung.android.camera", ignoreCase = true) ||
                    it.contains("semcamera", ignoreCase = true)
            }
    }

    fun isCameraFallbackEligible(appInfo: VirtualAppInfo?, errorText: String?): Boolean {
        if (isCameraPackage(appInfo)) return true
        val msg = errorText.orEmpty()
        return msg.contains("com.sec.android.app.camera", ignoreCase = true) ||
            msg.contains("SemCamera", ignoreCase = true) ||
            msg.contains("SemFloatingFeature", ignoreCase = true) ||
            msg.contains("sep_basic", ignoreCase = true)
    }

    fun savePendingCrash(
        context: Context,
        appInfo: VirtualAppInfo?,
        profile: VirtualDeviceProfile?,
        packageName: String,
        appName: String,
        errorText: String
    ) {
        val resolvedPkg = appInfo?.packageName ?: packageName
        val resolvedName = appInfo?.appName ?: appName
        val dataDir = appInfo?.dataDir.orEmpty()
        val mediaDir = resolveDeviceMediaDir(context, profile, dataDir)
        val state = PendingSandboxCrashState(
            packageName = resolvedPkg,
            appName = resolvedName,
            deviceName = profile?.name ?: "Sandbox Device",
            manufacturer = profile?.manufacturer ?: android.os.Build.MANUFACTURER,
            model = profile?.model ?: android.os.Build.MODEL,
            message = errorText,
            isCameraFallbackEligible = isCameraFallbackEligible(appInfo, errorText),
            dataDir = dataDir,
            mediaDir = mediaDir,
            timestampMs = System.currentTimeMillis()
        )
        runCatching {
            val file = File(context.applicationContext.filesDir, PENDING_FILE_NAME)
            file.writeText(pendingAdapter.toJson(state))
        }
    }

    fun consumePendingCrash(context: Context, maxAgeMs: Long = 20_000L): PendingSandboxCrashState? {
        val file = File(context.applicationContext.filesDir, PENDING_FILE_NAME)
        if (!file.exists()) return null
        val state = runCatching { pendingAdapter.fromJson(file.readText()) }.getOrNull()
        runCatching { file.delete() }
        if (state == null) return null
        return if (System.currentTimeMillis() - state.timestampMs <= maxAgeMs) state else null
    }

    fun clearPendingCrash(context: Context) {
        runCatching {
            File(context.applicationContext.filesDir, PENDING_FILE_NAME).delete()
        }
    }

    fun resolveDeviceMediaDir(
        context: Context,
        profile: VirtualDeviceProfile?,
        dataDir: String?
    ): String {
        if (profile != null && profile.storageFolderName.isNotBlank()) {
            return File(context.applicationContext.filesDir, "DroidSpace/Devices/${profile.storageFolderName}/media")
                .apply { mkdirs() }
                .absolutePath
        }
        if (!dataDir.isNullOrBlank()) {
            val f = File(dataDir).parentFile?.parentFile
            if (f != null) {
                return File(f, "media").apply { mkdirs() }.absolutePath
            }
        }
        return File(context.applicationContext.filesDir, "DroidSpace/media")
            .apply { mkdirs() }
            .absolutePath
    }

    fun launchRecoveryOrCameraBridge(
        caller: Context,
        appInfo: VirtualAppInfo?,
        profile: VirtualDeviceProfile?,
        fallbackAppName: String,
        fallbackPackageName: String,
        errorText: String
    ): Boolean {
        val resolvedPkg = appInfo?.packageName ?: fallbackPackageName
        val resolvedName = appInfo?.appName ?: fallbackAppName
        val mediaDir = resolveDeviceMediaDir(caller, profile, appInfo?.dataDir)
        // The original Samsung Camera package is never eligible for Droid Space's generic
        // Camera2 bridge. A bridge would replace the OEM Samsung UI with a different app.
        // Try the genuine host-installed Samsung Camera once more from the recovery path;
        // if unavailable, keep the diagnostic screen instead of silently substituting UI.
        if (SamsungCameraStartupRecovery.isSamsungCameraPackage(resolvedPkg)) {
            val official = SamsungCameraStartupRecovery.resolveOfficialHostCameraLaunch(
                caller.applicationContext
            )
            val officialIntent = official.launchIntent
            if (officialIntent != null) {
                val launched = runCatching {
                    caller.startActivity(officialIntent)
                    clearPendingCrash(caller)
                    true
                }.getOrDefault(false)
                if (launched) return true
            }
            VirtualRuntimeRegistry.recordVerification(
                caller.applicationContext,
                "samsung_camera_guest_execution",
                CompatibilityStatus.UNSUPPORTED,
                official.diagnostic + " Camera2 fallback is intentionally disabled for the original Samsung Camera package."
            )
            val diagnosticIntent = Intent(caller, VirtualContainerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                putExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE,
                    official.diagnostic + " Original Samsung Camera was not replaced by Camera2 fallback.")
                putExtra(VirtualContainerActivity.EXTRA_APP_NAME, resolvedName)
                putExtra(VirtualContainerActivity.EXTRA_PACKAGE_NAME, resolvedPkg)
                putExtra(VirtualContainerActivity.EXTRA_DEVICE_NAME, profile?.name ?: "Sandbox Device")
                putExtra(VirtualContainerActivity.EXTRA_MANUFACTURER, profile?.manufacturer ?: android.os.Build.MANUFACTURER)
                putExtra(VirtualContainerActivity.EXTRA_MODEL, profile?.model ?: android.os.Build.MODEL)
            }
            return runCatching {
                caller.startActivity(diagnosticIntent)
                clearPendingCrash(caller)
                true
            }.getOrDefault(false)
        }

        val useCameraBridge = isCameraFallbackEligible(appInfo, errorText)

        if (useCameraBridge) {
            VirtualRuntimeRegistry.recordVerification(
                caller.applicationContext,
                "guest_activity_execution",
                CompatibilityStatus.PARTIALLY_WORKING,
                "Switched $resolvedName ($resolvedPkg) to live Host Camera2 Bridge in :sandbox."
            )
            VirtualRuntimeRegistry.recordVerification(
                caller.applicationContext,
                "guest_ui_rendering",
                CompatibilityStatus.PARTIALLY_WORKING,
                "Camera2 Bridge Activity opened for $resolvedName; live viewfinder is pending camera permission and successful Camera2 preview startup."
            )
            val bridgeIntent = Intent(caller, SandboxCameraBridgeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                putExtra(SandboxCameraBridgeActivity.EXTRA_APP_NAME, resolvedName)
                putExtra(SandboxCameraBridgeActivity.EXTRA_PACKAGE_NAME, resolvedPkg)
                putExtra(SandboxCameraBridgeActivity.EXTRA_DEVICE_NAME, profile?.name ?: "Sandbox Device")
                putExtra(SandboxCameraBridgeActivity.EXTRA_DEVICE_MODEL, profile?.let { "${it.manufacturer} ${it.model}" } ?: android.os.Build.MODEL)
                putExtra(SandboxCameraBridgeActivity.EXTRA_MEDIA_DIR, mediaDir)
                putExtra(SandboxCameraBridgeActivity.EXTRA_DIAGNOSTIC_LOG, errorText)
            }
            return runCatching {
                caller.startActivity(bridgeIntent)
                clearPendingCrash(caller)
                true
            }.getOrDefault(false)
        }

        val crashIntent = Intent(caller, VirtualContainerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE, errorText)
            putExtra(VirtualContainerActivity.EXTRA_APP_NAME, resolvedName)
            putExtra(VirtualContainerActivity.EXTRA_PACKAGE_NAME, resolvedPkg)
            putExtra(VirtualContainerActivity.EXTRA_DEVICE_NAME, profile?.name ?: "Sandbox Device")
            putExtra(VirtualContainerActivity.EXTRA_MANUFACTURER, profile?.manufacturer ?: android.os.Build.MANUFACTURER)
            putExtra(VirtualContainerActivity.EXTRA_MODEL, profile?.model ?: android.os.Build.MODEL)
        }
        return runCatching {
            caller.startActivity(crashIntent)
            clearPendingCrash(caller)
            true
        }.getOrDefault(false)
    }
}
