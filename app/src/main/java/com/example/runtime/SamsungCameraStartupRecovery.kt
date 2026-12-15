package com.example.runtime

import android.os.Build
import java.io.File

/**
 * Decides whether Samsung Camera can be loaded by the current physical host.
 *
 * A virtual Samsung device profile does not provide Samsung's proprietary framework, One UI
 * resources, vendor services, or feature configuration. This preflight runs before guest code.
 */
object SamsungCameraStartupRecovery {
    const val SAMSUNG_CAMERA_PACKAGE = "com.sec.android.app.camera"

    data class PreflightResult(
        val requiresCamera2Bridge: Boolean,
        val diagnostic: String
    )

    fun preflight(
        packageName: String,
        hostManufacturer: String = Build.MANUFACTURER,
        hostBrand: String = Build.BRAND,
        samsungFrameworkPresent: Boolean = hasSamsungCameraFramework()
    ): PreflightResult {
        if (packageName != SAMSUNG_CAMERA_PACKAGE) {
            return PreflightResult(false, "Samsung Camera preflight not applicable to $packageName.")
        }

        val samsungHost = hostManufacturer.equals("samsung", ignoreCase = true) ||
            hostBrand.equals("samsung", ignoreCase = true)
        if (samsungHost && samsungFrameworkPresent) {
            return PreflightResult(
                requiresCamera2Bridge = false,
                diagnostic = "Samsung host identity and camera framework presence checks passed."
            )
        }

        val reason = when {
            !samsungHost -> "Physical host is $hostManufacturer/$hostBrand, not Samsung."
            else -> "Samsung host identity was reported, but the required Samsung camera framework is absent."
        }
        return PreflightResult(
            requiresCamera2Bridge = true,
            diagnostic = "$reason The original Samsung Camera APK requires proprietary Samsung " +
                "camera framework APIs, One UI resources, vendor services and device feature " +
                "configuration that are not supplied by this host. The selected virtual device " +
                "profile is retained; routing to the native host Camera2 bridge instead."
        )
    }

    /** Pure decision helper used by regression tests; arguments are physical host values. */
    fun requiresCamera2Fallback(
        packageName: String,
        hostManufacturer: String,
        hostBrand: String,
        samsungFrameworkPresent: Boolean
    ): Boolean = preflight(
        packageName = packageName,
        hostManufacturer = hostManufacturer,
        hostBrand = hostBrand,
        samsungFrameworkPresent = samsungFrameworkPresent
    ).requiresCamera2Bridge

    /**
     * Removes only the old synthetic crash record created by the previous preflight-as-exception
     * implementation. Genuine guest crashes are deliberately preserved.
     */
    fun clearExpectedPreflightCrashReport(dataDir: File): Boolean {
        val crashFile = File(dataDir, "last_crash.txt")
        if (!crashFile.isFile) return false
        val content = runCatching { crashFile.readText() }.getOrNull() ?: return false
        if (!content.contains(SamsungCameraUnsupportedHostException::class.java.simpleName)) return false
        return runCatching { crashFile.delete() }.getOrDefault(false)
    }

    private fun hasSamsungCameraFramework(): Boolean {
        val frameworkJars = listOf(
            "/system/framework/semcamera.jar",
            "/system_ext/framework/semcamera.jar",
            "/system/framework/semcamera-framework.jar",
            "/system_ext/framework/semcamera-framework.jar"
        )
        if (frameworkJars.none { File(it).isFile }) return false

        // Use the boot classloader only. Droid Space's own Samsung API shims must not count as OEM
        // framework dependencies being present on the physical host.
        return runCatching {
            Class.forName("com.samsung.android.feature.SemFloatingFeature", false, null)
        }.isSuccess
    }
}

/** Raised before guest bytecode is initialized when Samsung Camera cannot run on this host. */
class SamsungCameraUnsupportedHostException(message: String) : IllegalStateException(message)
