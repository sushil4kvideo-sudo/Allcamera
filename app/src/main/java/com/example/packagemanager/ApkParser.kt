package com.example.packagemanager

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.example.core.model.ApkCompatibilityVerdict
import com.example.core.model.ApkInspectionReport
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Inspects local APK archives (and split APK bundles) using Android PackageManager archive APIs
 * plus BinaryXmlManifestParser + DEX/ABI scanning.
 */
class ApkParser(private val context: Context) {

    fun inspectUri(uri: Uri): ApkInspectionReport {
        val displayName = resolveDisplayName(uri) ?: "imported_app.apk"
        // Clean up stale staging files older than 10 minutes
        val cutoff = System.currentTimeMillis() - 10 * 60 * 1000L
        context.cacheDir.listFiles { f ->
            f.isFile && f.name.startsWith("inspect_") && f.name.endsWith(".apk") && f.lastModified() < cutoff
        }?.forEach { it.delete() }

        val stagingFile = File(context.cacheDir, "inspect_${System.currentTimeMillis()}.apk")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagingFile).use { output ->
                    input.copyTo(output)
                }
            } ?: error("Unable to open selected APK stream.")
            inspectFile(stagingFile, uri.toString(), displayName)
                .copy(stagedApkPath = stagingFile.absolutePath)
        } catch (t: Throwable) {
            stagingFile.delete()
            throw t
        }
    }

    fun inspectFile(
        apkFile: File,
        sourceUriString: String = apkFile.toURI().toString(),
        displayName: String = apkFile.name
    ): ApkInspectionReport {
        require(apkFile.exists() && apkFile.length() > 0L) { "APK file is empty or unreadable." }

        val abis = linkedSetOf<String>()
        var dexCount = 0
        val samsungMarkers = linkedSetOf<String>()
        val otherOemMarkers = linkedSetOf<String>()
        var manifestSummary: ParsedManifestSummary? = null
        var splitApkCount = 0

        ZipFile(apkFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                when {
                    name.startsWith("classes") && name.endsWith(".dex") -> {
                        dexCount++
                        if (dexCount <= 4 && entry.size in 1..(16L * 1024 * 1024)) {
                            zip.getInputStream(entry).use { stream ->
                                val bytes = stream.readNBytesCompat(2 * 1024 * 1024)
                                scanBytesForMarkers(bytes, samsungMarkers, otherOemMarkers)
                            }
                        }
                    }
                    name.startsWith("lib/") && name.endsWith(".so") -> {
                        val parts = name.split("/")
                        if (parts.size >= 3) abis.add(parts[1])
                    }
                    name == "AndroidManifest.xml" -> {
                        zip.getInputStream(entry).use { stream ->
                            val bytes = stream.readNBytesCompat(8 * 1024 * 1024)
                            manifestSummary = BinaryXmlManifestParser.parse(bytes)
                            scanBytesForMarkers(bytes, samsungMarkers, otherOemMarkers)
                        }
                    }
                    name.endsWith(".apk") -> {
                        splitApkCount++
                    }
                }
            }
        }

        val pm = context.packageManager
        val flags = PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            PackageManager.GET_PERMISSIONS or
            PackageManager.GET_META_DATA or
            PackageManager.GET_CONFIGURATIONS

        val pkgInfo: PackageInfo? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        }.getOrNull()

        pkgInfo?.applicationInfo?.apply {
            sourceDir = apkFile.absolutePath
            publicSourceDir = apkFile.absolutePath
        }

        val packageName = pkgInfo?.packageName ?: manifestSummary?.packageName
            ?: error("Invalid APK archive: missing AndroidManifest package name.")

        val appName = runCatching {
            pkgInfo?.applicationInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: packageName
        val versionName = pkgInfo?.versionName ?: "1.0"
        val versionCode = if (pkgInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
            else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
        } else 1L

        val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            pkgInfo?.applicationInfo?.minSdkVersion ?: 24
        } else 24
        val targetSdk = pkgInfo?.applicationInfo?.targetSdkVersion ?: 34

        val applicationClassName = manifestSummary?.applicationClassName
            ?: pkgInfo?.applicationInfo?.className

        // Prefer genuine MAIN/LAUNCHER activity resolved from BinaryXmlManifestParser
        val launchActivity = manifestSummary?.mainLauncherActivity
            ?: pkgInfo?.activities?.firstOrNull { it.enabled && it.name != null }?.name

        val requestedPermissions = (manifestSummary?.permissions.orEmpty() +
            pkgInfo?.requestedPermissions?.toList().orEmpty()).distinct()
        val usesLibraries = (manifestSummary?.usesLibraries.orEmpty() +
            pkgInfo?.applicationInfo?.sharedLibraryFiles?.toList().orEmpty()).distinct()

        if (packageName.startsWith("com.sec.android.app.camera") ||
            packageName.startsWith("com.samsung.android.")
        ) {
            samsungMarkers.add("package:$packageName")
        }

        val processIs64Bit = runCatching { android.os.Process.is64Bit() }.getOrDefault(true)
        val compatibleProcessAbis = if (processIs64Bit) {
            Build.SUPPORTED_64_BIT_ABIS.toList().ifEmpty { Build.SUPPORTED_ABIS.toList() }
        } else {
            Build.SUPPORTED_32_BIT_ABIS.toList().ifEmpty { Build.SUPPORTED_ABIS.toList() }
        }
        val hasCompatibleNativeAbi = abis.isEmpty() || abis.any { it in compatibleProcessAbis }
        val hasArm64Libs = abis.isEmpty() || abis.contains("arm64-v8a")
        val hasArm32OnlyLibs = abis.isNotEmpty() && !abis.contains("arm64-v8a") &&
            (abis.contains("armeabi-v7a") || abis.contains("armeabi"))

        val hostIsSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

        val (verdict, reason) = when {
            !hasCompatibleNativeAbi -> {
                ApkCompatibilityVerdict.ABI_MISMATCH to
                    "APK bundles native libraries (${abis.joinToString()}) incompatible with this ${if (processIs64Bit) "64-bit" else "32-bit"} container (${compatibleProcessAbis.joinToString()})."
            }
            samsungMarkers.isNotEmpty() && !hostIsSamsung -> {
                ApkCompatibilityVerdict.PARTIAL to
                    "Detected Samsung OEM hooks (${samsungMarkers.take(4).joinToString()}). Droid Space applies Java compatibility shims and Host Camera2 Bridge fallback on ${Build.MANUFACTURER} ${Build.MODEL}."
            }
            otherOemMarkers.isNotEmpty() -> {
                ApkCompatibilityVerdict.PARTIAL to
                    "Detected proprietary OEM hooks (${otherOemMarkers.take(3).joinToString()}); core UI may run with degraded OEM features."
            }
            requestedPermissions.any {
                it.contains("WRITE_SECURE_SETTINGS") ||
                    it.contains("MANAGE_VIRTUAL_MACHINE") ||
                    it.contains("INTERACT_ACROSS_USERS")
            } -> {
                ApkCompatibilityVerdict.PARTIAL to
                    "Requests privileged system permissions unavailable to unprivileged no-root containers."
            }
            else -> {
                ApkCompatibilityVerdict.COMPATIBLE to
                    "Static APK checks passed (${dexCount} DEX, ${manifestSummary?.activities?.size ?: 0} activities, ${manifestSummary?.services?.size ?: 0} services). Runtime launch is not verified; guest Activity execution still depends on Android framework hooks, app dependencies, and permissions."
            }
        }

        return ApkInspectionReport(
            sourceUriString = sourceUriString,
            fileName = displayName,
            fileSizeBytes = apkFile.length(),
            packageName = packageName,
            appName = appName,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            launchActivity = launchActivity,
            applicationClassName = applicationClassName,
            supportedAbis = abis.toList(),
            hasArm64Libs = hasArm64Libs,
            hasArm32OnlyLibs = hasArm32OnlyLibs,
            dexCount = dexCount,
            requestedPermissions = requestedPermissions,
            usesLibraries = usesLibraries,
            samsungFrameworkMarkers = samsungMarkers.toList(),
            otherOemMarkers = otherOemMarkers.toList(),
            verdict = verdict,
            verdictReason = reason,
            isSamsungCameraPackage = packageName == "com.sec.android.app.camera" ||
                samsungMarkers.any { it.contains("SemCamera", true) || it.contains("samsung.android.camera", true) },
            services = manifestSummary?.services?.map { it.name }.orEmpty(),
            receivers = manifestSummary?.receivers?.map { it.name }.orEmpty(),
            providers = manifestSummary?.providers?.mapNotNull {
                if (it.authorities != null) "${it.name}|${it.authorities}" else it.name
            }.orEmpty(),
            activities = manifestSummary?.activities?.map { it.name }.orEmpty(),
            splitCount = splitApkCount
        )
    }

    private fun scanBytesForMarkers(
        bytes: ByteArray,
        samsungMarkers: MutableSet<String>,
        otherOemMarkers: MutableSet<String>
    ) {
        val text = String(bytes, Charsets.ISO_8859_1)
        listOf(
            "SemCamera",
            "com.samsung.android.camera",
            "com/samsung/android/camera",
            "sep_basic",
            "com.samsung.android.feature",
            "com.sec.android.app.camera",
            "semcamera",
            "SemFloatingFeature"
        ).forEach { marker ->
            if (text.contains(marker)) samsungMarkers.add(marker)
        }

        listOf(
            "miui.os.Build",
            "com.oplus.os",
            "com.huawei.android.app"
        ).forEach { marker ->
            if (text.contains(marker)) otherOemMarkers.add(marker)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        }.getOrNull()
    }

    private fun InputStream.readNBytesCompat(maxBytes: Int): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        while (total < maxBytes) {
            val read = read(buffer, 0, minOf(buffer.size, maxBytes - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }
}
