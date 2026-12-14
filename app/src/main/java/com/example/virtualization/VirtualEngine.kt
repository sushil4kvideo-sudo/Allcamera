package com.example.virtualization

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.core.model.ApkInspectionReport
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.packagemanager.ApkParser
import com.example.runtime.VirtualContainerActivity
import com.example.storage.VirtualStorageManager
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipFile

interface VirtualEngine {
    val engineName: String
    suspend fun installApk(
        profile: VirtualDeviceProfile,
        sourceUri: Uri,
        inspection: ApkInspectionReport,
        existingSlotCount: Int
    ): VirtualAppInfo

    fun launchApp(context: Context, profile: VirtualDeviceProfile, app: VirtualAppInfo)
    fun stopApp(app: VirtualAppInfo): VirtualAppInfo
    fun uninstallApp(app: VirtualAppInfo)
}

/**
 * Primary no-root application virtualization engine inspired by BlackBox/NewBlackbox (Apache 2.0)
 * and VirtualApp architectural isolation, hardened for Android 14-16:
 * - Marks imported base.apk read-only (Android 14+ DCL policy compliance)
 * - Extracts ARM64 native .so libraries into per-app sandbox lib/arm64 directory
 * - Isolates execution inside `:sandbox` process via VirtualContainerActivity + VirtualContextWrapper
 */
class SandboxVirtualEngine(
    private val context: Context,
    private val storageManager: VirtualStorageManager,
    private val apkParser: ApkParser
) : VirtualEngine {

    override val engineName: String = "DroidSpace No-Root Sandbox (Android 16 DEX/Context Engine)"

    override suspend fun installApk(
        profile: VirtualDeviceProfile,
        sourceUri: Uri,
        inspection: ApkInspectionReport,
        existingSlotCount: Int
    ): VirtualAppInfo {
        storageManager.ensureDeviceLayout(profile)
        val slot = existingSlotCount + 1
        val installDir = storageManager.appInstallDir(profile.storageFolderName, inspection.packageName, slot)
        val dataDir = storageManager.appDataDir(profile.storageFolderName, inspection.packageName, slot)
        val cacheDir = storageManager.appCacheDir(profile.storageFolderName, inspection.packageName, slot)
        val nativeLibDir = File(installDir, "lib/arm64")

        listOf(installDir, dataDir, cacheDir, nativeLibDir).forEach { dir ->
            if (!dir.exists()) dir.mkdirs()
        }

        val targetApk = File(installDir, "base.apk")
        if (targetApk.exists()) {
            targetApk.setWritable(true)
            targetApk.delete()
        }

        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            FileOutputStream(targetApk).use { output ->
                input.copyTo(output)
            }
        } ?: error("Failed to read APK stream during virtual installation.")

        // Extract ARM64 native libraries into isolated sandbox nativeLibDir
        extractNativeLibraries(targetApk, nativeLibDir)

        // Android 14/15/16 DCL security requirement: dynamically loaded DEX/APK files MUST be read-only
        targetApk.setReadOnly()

        return VirtualAppInfo(
            id = UUID.randomUUID().toString(),
            deviceId = profile.id,
            packageName = inspection.packageName,
            appName = inspection.appName,
            versionName = inspection.versionName,
            versionCode = inspection.versionCode,
            minSdk = inspection.minSdk,
            targetSdk = inspection.targetSdk,
            launchActivity = inspection.launchActivity,
            applicationClassName = inspection.applicationClassName,
            apkPath = targetApk.absolutePath,
            nativeLibDir = nativeLibDir.absolutePath,
            dataDir = dataDir.absolutePath,
            cacheDir = cacheDir.absolutePath,
            supportedAbis = inspection.supportedAbis,
            dexCount = inspection.dexCount,
            requestedPermissions = inspection.requestedPermissions,
            missingFrameworkDeps = inspection.samsungFrameworkMarkers + inspection.otherOemMarkers,
            compatibilityVerdict = inspection.verdict,
            compatibilityNotes = inspection.verdictReason,
            instanceSlot = slot,
            isRunning = false
        )
    }

    override fun launchApp(context: Context, profile: VirtualDeviceProfile, app: VirtualAppInfo) {
        val intent = Intent(context, VirtualContainerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(VirtualContainerActivity.EXTRA_DEVICE_ID, profile.id)
            putExtra(VirtualContainerActivity.EXTRA_DEVICE_NAME, profile.name)
            putExtra(VirtualContainerActivity.EXTRA_MANUFACTURER, profile.manufacturer)
            putExtra(VirtualContainerActivity.EXTRA_BRAND, profile.brand)
            putExtra(VirtualContainerActivity.EXTRA_MODEL, profile.model)
            putExtra(VirtualContainerActivity.EXTRA_CODENAME, profile.deviceCodename)
            putExtra(VirtualContainerActivity.EXTRA_FINGERPRINT, profile.buildFingerprint)
            putExtra(VirtualContainerActivity.EXTRA_ANDROID_VERSION, profile.androidVersion)
            putExtra(VirtualContainerActivity.EXTRA_API_LEVEL, profile.apiLevel)
            putExtra(VirtualContainerActivity.EXTRA_SCREEN_W, profile.screenWidthPx)
            putExtra(VirtualContainerActivity.EXTRA_SCREEN_H, profile.screenHeightPx)
            putExtra(VirtualContainerActivity.EXTRA_DENSITY_DPI, profile.densityDpi)
            putExtra(VirtualContainerActivity.EXTRA_APP_ID, app.id)
            putExtra(VirtualContainerActivity.EXTRA_PACKAGE_NAME, app.packageName)
            putExtra(VirtualContainerActivity.EXTRA_APP_NAME, app.appName)
            putExtra(VirtualContainerActivity.EXTRA_APK_PATH, app.apkPath)
            putExtra(VirtualContainerActivity.EXTRA_NATIVE_LIB_DIR, app.nativeLibDir)
            putExtra(VirtualContainerActivity.EXTRA_DATA_DIR, app.dataDir)
            putExtra(VirtualContainerActivity.EXTRA_CACHE_DIR, app.cacheDir)
            putExtra(VirtualContainerActivity.EXTRA_LAUNCH_ACTIVITY, app.launchActivity)
            putExtra(VirtualContainerActivity.EXTRA_APP_CLASS, app.applicationClassName)
        }
        context.startActivity(intent)
    }

    override fun stopApp(app: VirtualAppInfo): VirtualAppInfo = app.copy(isRunning = false)

    override fun uninstallApp(app: VirtualAppInfo) {
        File(app.apkPath).parentFile?.deleteRecursively()
        File(app.dataDir).deleteRecursively()
        File(app.cacheDir).deleteRecursively()
    }

    private fun extractNativeLibraries(apkFile: File, targetLibDir: File) {
        val preferredAbi = if (Build.SUPPORTED_ABIS.contains("arm64-v8a")) "arm64-v8a" else Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        ZipFile(apkFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.name.startsWith("lib/$preferredAbi/") && entry.name.endsWith(".so")) {
                    val outFile = File(targetLibDir, entry.name.substringAfterLast('/'))
                    if (outFile.exists()) {
                        outFile.setWritable(true)
                    }
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(outFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    outFile.setReadOnly()
                }
            }
        }
    }
}
