package com.example.storage

import android.content.Context
import com.example.core.model.VirtualDeviceProfile
import com.example.core.model.VirtualStorageUsage
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File

/**
 * Manages isolated virtual device storage under:
 * <appFilesDir>/DroidSpace/Devices/<ProfileFolder>/{config,apps,data,cache,media}
 *
 * Enforces canonical path validation (no path traversal) and per-device storage quotas.
 */
class VirtualStorageManager(private val context: Context) {

    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val profileAdapter = moshi.adapter(VirtualDeviceProfile::class.java)

    val rootDir: File
        get() = File(context.filesDir, "DroidSpace")

    val devicesDir: File
        get() = File(rootDir, "Devices")

    fun deviceRoot(folderName: String): File = File(devicesDir, sanitizeFolderName(folderName))

    fun configDir(folderName: String): File = File(deviceRoot(folderName), "config")

    fun appsDir(folderName: String): File = File(deviceRoot(folderName), "apps")

    fun dataDir(folderName: String): File = File(deviceRoot(folderName), "data")

    fun cacheDir(folderName: String): File = File(deviceRoot(folderName), "cache")

    fun mediaDir(folderName: String): File = File(deviceRoot(folderName), "media")

    fun appInstallDir(folderName: String, packageName: String, instanceSlot: Int): File {
        val safePkg = sanitizeFolderName(packageName)
        return resolveSafeChild(appsDir(folderName), "${safePkg}_slot$instanceSlot")
    }

    fun appDataDir(folderName: String, packageName: String, instanceSlot: Int): File {
        val safePkg = sanitizeFolderName(packageName)
        return resolveSafeChild(dataDir(folderName), "${safePkg}_slot$instanceSlot")
    }

    fun appCacheDir(folderName: String, packageName: String, instanceSlot: Int): File {
        val safePkg = sanitizeFolderName(packageName)
        return resolveSafeChild(cacheDir(folderName), "${safePkg}_slot$instanceSlot")
    }

    fun resolveSafeChild(parentDir: File, relativeChild: String): File {
        parentDir.mkdirs()
        val canonicalParent = parentDir.canonicalFile
        val candidate = File(canonicalParent, relativeChild).canonicalFile
        require(candidate.path == canonicalParent.path || candidate.path.startsWith(canonicalParent.path + File.separator)) {
            "Blocked unsafe path outside sandbox: $relativeChild"
        }
        return candidate
    }

    fun isWithinQuota(profile: VirtualDeviceProfile, additionalBytes: Long = 0L): Boolean {
        val usage = getUsage(profile)
        return usage.totalBytes + additionalBytes <= usage.quotaBytes
    }

    fun ensureDeviceLayout(profile: VirtualDeviceProfile): File {
        val root = deviceRoot(profile.storageFolderName)
        listOf(
            root,
            configDir(profile.storageFolderName),
            appsDir(profile.storageFolderName),
            dataDir(profile.storageFolderName),
            cacheDir(profile.storageFolderName),
            mediaDir(profile.storageFolderName)
        ).forEach { dir ->
            if (!dir.exists()) dir.mkdirs()
        }
        writeProfileConfig(profile)
        return root
    }

    fun writeProfileConfig(profile: VirtualDeviceProfile) {
        val cfgDir = configDir(profile.storageFolderName)
        if (!cfgDir.exists()) cfgDir.mkdirs()
        val profileFile = resolveSafeChild(cfgDir, "device_profile.json")
        profileFile.writeText(profileAdapter.toJson(profile))

        val propsFile = resolveSafeChild(cfgDir, "virtual_profile.properties")
        propsFile.writeText(
            buildString {
                appendLine("# Droid Space Virtual Compatibility Profile")
                appendLine("virtual.manufacturer=${profile.manufacturer}")
                appendLine("virtual.brand=${profile.brand}")
                appendLine("virtual.model=${profile.model}")
                appendLine("virtual.device=${profile.deviceCodename}")
                appendLine("virtual.fingerprint=${profile.buildFingerprint}")
                appendLine("virtual.android.release=${profile.androidVersion}")
                appendLine("virtual.android.api_profile=${profile.apiLevel}")
                appendLine("virtual.display.width_px=${profile.screenWidthPx}")
                appendLine("virtual.display.height_px=${profile.screenHeightPx}")
                appendLine("virtual.display.density_dpi=${profile.densityDpi}")
                appendLine("virtual.ram_quota_mb=${profile.ramAllocationMb}")
                appendLine("virtual.storage_quota_mb=${profile.storageQuotaMb}")
            }
        )
    }

    fun getUsage(profile: VirtualDeviceProfile): VirtualStorageUsage {
        val folder = profile.storageFolderName
        return VirtualStorageUsage(
            deviceId = profile.id,
            folderName = folder,
            configBytes = directorySizeBytes(configDir(folder)),
            appsBytes = directorySizeBytes(appsDir(folder)),
            dataBytes = directorySizeBytes(dataDir(folder)),
            cacheBytes = directorySizeBytes(cacheDir(folder)),
            mediaBytes = directorySizeBytes(mediaDir(folder)),
            quotaBytes = profile.storageQuotaMb.toLong() * 1024L * 1024L
        )
    }

    fun clearDeviceCache(folderName: String): Long {
        val dir = cacheDir(folderName)
        val freed = directorySizeBytes(dir)
        if (dir.exists()) {
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
        dir.mkdirs()
        return freed
    }

    fun deleteDeviceStorage(folderName: String) {
        val root = deviceRoot(folderName)
        if (root.exists()) {
            root.deleteRecursively()
        }
    }

    fun cloneDeviceStorage(sourceFolder: String, targetProfile: VirtualDeviceProfile) {
        ensureDeviceLayout(targetProfile)
        val srcRoot = deviceRoot(sourceFolder)
        val dstRoot = deviceRoot(targetProfile.storageFolderName)
        if (srcRoot.exists()) {
            listOf("apps", "data", "media").forEach { sub ->
                val s = File(srcRoot, sub)
                val d = File(dstRoot, sub)
                if (s.exists()) {
                    s.copyRecursively(d, overwrite = true)
                }
            }
        }
        writeProfileConfig(targetProfile)
    }

    fun verifyCrossDeviceIsolation(folderA: String, folderB: String): Boolean {
        val a = deviceRoot(folderA).canonicalFile
        val b = deviceRoot(folderB).canonicalFile
        return a != b && !a.path.startsWith(b.path + File.separator) && !b.path.startsWith(a.path + File.separator)
    }

    fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.walkTopDown().forEach { file ->
            if (file.isFile) total += file.length()
        }
        return total
    }

    companion object {
        fun sanitizeFolderName(raw: String): String =
            raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "Device_Profile" }
    }
}
