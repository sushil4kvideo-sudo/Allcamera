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
import com.example.runtime.VirtualRuntimeRegistry
import com.example.storage.VirtualStorageManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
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
 * Primary no-root application compatibility container engine:
 * - Parses full manifest components via BinaryXmlManifestParser
 * - Enforces Android 14-16 read-only DEX/APK rules (setReadOnly)
 * - Extracts ARM64 native libraries and optional split APKs
 * - Launches real guest Application + Activity lifecycle via VirtualInstrumentation + StubActivities
 *
 * Security Honesty: Runs inside an isolated `:sandbox` process (same app UID), labeled truthfully
 * as a Compatibility Container rather than a hardware-isolated Linux UID / VM boundary.
 */
class SandboxVirtualEngine(
    private val context: Context,
    private val storageManager: VirtualStorageManager,
    private val apkParser: ApkParser
) : VirtualEngine {

    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val profileAdapter = moshi.adapter(VirtualDeviceProfile::class.java)
    private val appAdapter = moshi.adapter(VirtualAppInfo::class.java)

    override val engineName: String = "DroidSpace No-Root Compatibility Container (Instrumentation + Stubs)"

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

        val targetApk = storageManager.resolveSafeChild(installDir, "base.apk")
        if (targetApk.exists()) {
            targetApk.setWritable(true)
            targetApk.delete()
        }

        val stagedFile = inspection.stagedApkPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        try {
            if (stagedFile != null) {
                stagedFile.inputStream().use { input ->
                    FileOutputStream(targetApk).use { output ->
                        input.copyTo(output)
                    }
                }
            } else {
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    FileOutputStream(targetApk).use { output ->
                        input.copyTo(output)
                    }
                } ?: error("Failed to read APK stream during virtual installation.")
            }
        } finally {
            if (stagedFile != null && stagedFile.parentFile?.canonicalFile == context.cacheDir.canonicalFile) {
                stagedFile.delete()
            }
        }

        require(storageManager.isWithinQuota(profile, 0L)) {
            "Storage quota (${profile.storageQuotaMb} MB) exceeded for ${profile.name}."
        }

        extractNativeLibraries(targetApk, nativeLibDir)
        extractSplitApksIfBundle(targetApk, installDir)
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
            isRunning = false,
            declaredActivities = inspection.activities,
            declaredServices = inspection.services,
            declaredReceivers = inspection.receivers,
            declaredProviders = inspection.providers
        )
    }

    override fun launchApp(context: Context, profile: VirtualDeviceProfile, app: VirtualAppInfo) {
        val intent = Intent(context, VirtualContainerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(VirtualContainerActivity.EXTRA_PROFILE_JSON, profileAdapter.toJson(profile))
            putExtra(VirtualContainerActivity.EXTRA_APP_JSON, appAdapter.toJson(app))
            putExtra(VirtualContainerActivity.EXTRA_PACKAGE_NAME, app.packageName)
            putExtra(VirtualContainerActivity.EXTRA_APP_NAME, app.appName)
            putExtra(VirtualContainerActivity.EXTRA_APK_PATH, app.apkPath)
            putExtra(VirtualContainerActivity.EXTRA_DATA_DIR, app.dataDir)
            putExtra(VirtualContainerActivity.EXTRA_CACHE_DIR, app.cacheDir)
        }
        context.startActivity(intent)
    }

    override fun stopApp(app: VirtualAppInfo): VirtualAppInfo {
        VirtualRuntimeRegistry.clearRuntime()
        return app.copy(isRunning = false)
    }

    override fun uninstallApp(app: VirtualAppInfo) {
        File(app.apkPath).parentFile?.deleteRecursively()
        File(app.dataDir).deleteRecursively()
        File(app.cacheDir).deleteRecursively()
    }

    private fun extractNativeLibraries(apkFile: File, targetLibDir: File) {
        val is64Bit = runCatching { android.os.Process.is64Bit() }.getOrDefault(true)
        val candidateAbis = if (is64Bit) {
            Build.SUPPORTED_64_BIT_ABIS.toList().ifEmpty { listOf("arm64-v8a", "x86_64") }
        } else {
            Build.SUPPORTED_32_BIT_ABIS.toList().ifEmpty { listOf("armeabi-v7a", "armeabi", "x86") }
        }
        ZipFile(apkFile).use { zip ->
            val availableAbis = linkedSetOf<String>()
            val scanEntries = zip.entries()
            while (scanEntries.hasMoreElements()) {
                val name = scanEntries.nextElement().name
                if (name.startsWith("lib/") && name.endsWith(".so")) {
                    val parts = name.split("/")
                    if (parts.size >= 3) availableAbis.add(parts[1])
                }
            }
            val selectedAbi = candidateAbis.firstOrNull { it in availableAbis } ?: return

            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.name.startsWith("lib/$selectedAbi/") && entry.name.endsWith(".so")) {
                    val outFile = storageManager.resolveSafeChild(targetLibDir, entry.name.substringAfterLast('/'))
                    if (outFile.exists()) outFile.setWritable(true)
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output) }
                    }
                    outFile.setReadOnly()
                }
            }
        }
    }

    private fun extractSplitApksIfBundle(apkFile: File, installDir: File) {
        ZipFile(apkFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && entry.name.endsWith(".apk") && !entry.name.contains("..")) {
                    val splitFile = storageManager.resolveSafeChild(installDir, "split_${entry.name.substringAfterLast('/')}")
                    if (splitFile.exists()) splitFile.setWritable(true)
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(splitFile).use { output -> input.copyTo(output) }
                    }
                    splitFile.setReadOnly()
                }
            }
        }
    }
}
