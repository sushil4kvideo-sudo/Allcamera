package com.example.packagemanager

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.example.core.model.ApkCompatibilityVerdict
import com.example.core.model.ApkInspectionReport
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

/**
 * Inspects local APK archives using Android PackageManager archive APIs + ZIP/AXML/DEX scanning.
 * Detects native ARM64/32-bit ABIs, DEX count, permissions, and proprietary OEM dependencies
 * (such as Samsung SemCamera / sep_basic / com.samsung.android.camera).
 */
class ApkParser(private val context: Context) {

    fun inspectUri(uri: Uri): ApkInspectionReport {
        val displayName = resolveDisplayName(uri) ?: "imported_app.apk"
        val stagingFile = File(context.cacheDir, "inspect_${System.currentTimeMillis()}.apk")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagingFile).use { output ->
                    input.copyTo(output)
                }
            } ?: error("Unable to open selected APK stream.")
            return inspectFile(stagingFile, uri.toString(), displayName)
        } finally {
            stagingFile.delete()
        }
    }

    fun inspectFile(
        apkFile: File,
        sourceUriString: String = apkFile.toURI().toString(),
        displayName: String = apkFile.name
    ): ApkInspectionReport {
        require(apkFile.exists() && apkFile.length() > 0L) { "APK file is empty or unreadable." }

        val pm = context.packageManager
        val flags = PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_PERMISSIONS or
            PackageManager.GET_META_DATA or
            PackageManager.GET_CONFIGURATIONS

        val pkgInfo: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } ?: error("Invalid APK archive: PackageManager could not parse AndroidManifest.")

        pkgInfo.applicationInfo?.apply {
            sourceDir = apkFile.absolutePath
            publicSourceDir = apkFile.absolutePath
        }

        val packageName = pkgInfo.packageName ?: error("APK has no package name.")
        val appName = pkgInfo.applicationInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
            ?: packageName
        val versionName = pkgInfo.versionName ?: "1.0"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }

        val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            pkgInfo.applicationInfo?.minSdkVersion ?: 24
        } else {
            24
        }
        val targetSdk = pkgInfo.applicationInfo?.targetSdkVersion ?: 34
        val applicationClassName = pkgInfo.applicationInfo?.className
        val launchActivity = pkgInfo.activities
            ?.firstOrNull { it.enabled && it.name != null }
            ?.name

        val requestedPermissions = pkgInfo.requestedPermissions?.toList().orEmpty()
        val usesLibraries = pkgInfo.applicationInfo?.sharedLibraryFiles?.toList().orEmpty()

        val abis = linkedSetOf<String>()
        var dexCount = 0
        val samsungMarkers = linkedSetOf<String>()
        val otherOemMarkers = linkedSetOf<String>()

        ZipFile(apkFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                if (name.startsWith("classes") && name.endsWith(".dex")) {
                    dexCount++
                    if (dexCount <= 3 && entry.size in 1..(12L * 1024 * 1024)) {
                        zip.getInputStream(entry).use { stream ->
                            val bytes = stream.readNBytesCompat(2 * 1024 * 1024)
                            scanBytesForMarkers(bytes, samsungMarkers, otherOemMarkers)
                        }
                    }
                } else if (name.startsWith("lib/") && name.endsWith(".so")) {
                    val parts = name.split("/")
                    if (parts.size >= 3) {
                        abis.add(parts[1])
                    }
                } else if (name == "AndroidManifest.xml") {
                    zip.getInputStream(entry).use { stream ->
                        val bytes = stream.readNBytesCompat(1024 * 1024)
                        scanBytesForMarkers(bytes, samsungMarkers, otherOemMarkers)
                    }
                }
            }
        }

        if (packageName.startsWith("com.sec.android.app.camera") ||
            packageName.startsWith("com.samsung.android.")
        ) {
            samsungMarkers.add("package:$packageName")
        }

        val hasArm64Libs = abis.isEmpty() || abis.contains("arm64-v8a")
        val hasArm32OnlyLibs = abis.isNotEmpty() && !abis.contains("arm64-v8a") &&
            (abis.contains("armeabi-v7a") || abis.contains("armeabi"))

        val hostIsSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        val hostIs64BitOnly = Build.SUPPORTED_ABIS.isNotEmpty() &&
            Build.SUPPORTED_ABIS.none { it.contains("armeabi") }

        val (verdict, reason) = when {
            hasArm32OnlyLibs && hostIs64BitOnly -> {
                ApkCompatibilityVerdict.ABI_MISMATCH to
                    "APK bundles only 32-bit native libraries (${abis.joinToString()}), unsupported on 64-bit-only ARM64 hosts."
            }
            samsungMarkers.isNotEmpty() && !hostIsSamsung -> {
                ApkCompatibilityVerdict.MISSING_FRAMEWORK to
                    "Detected Samsung One UI / SEP framework dependencies (${samsungMarkers.take(4).joinToString()}) unavailable on ${Build.MANUFACTURER} ${Build.MODEL}."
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
                    "Standard ARM64/DEX package compatible with Droid Space no-root sandbox runtime."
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
                samsungMarkers.any { it.contains("SemCamera", ignoreCase = true) || it.contains("samsung.android.camera", ignoreCase = true) }
        )
    }

    private fun scanBytesForMarkers(
        bytes: ByteArray,
        samsungMarkers: MutableSet<String>,
        otherOemMarkers: MutableSet<String>
    ) {
        val text = String(bytes, Charsets.ISO_8859_1)
        val samsungChecks = listOf(
            "SemCamera",
            "com.samsung.android.camera",
            "com/samsung/android/camera",
            "sep_basic",
            "com.samsung.android.feature",
            "com.sec.android.app.camera",
            "semcamera",
            "SemFloatingFeature"
        )
        samsungChecks.forEach { marker ->
            if (text.contains(marker)) samsungMarkers.add(marker)
        }

        val oemChecks = listOf(
            "miui.os.Build",
            "com.oplus.os",
            "com.huawei.android.app"
        )
        oemChecks.forEach { marker ->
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

    private fun java.io.InputStream.readNBytesCompat(maxBytes: Int): ByteArray {
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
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
