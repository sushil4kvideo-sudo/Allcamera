package com.example.runtime

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import java.io.File

/**
 * Samsung Camera is an OEM system app, not a portable guest APK.
 *
 * On a real Samsung host, launch the OEM-installed app in the host Android environment so it can
 * use the actual One UI resources, Samsung framework, vendor services and camera HAL. Never
 * substitute Droid Space's generic Camera2 UI for this package.
 */
object SamsungCameraStartupRecovery {
    const val SAMSUNG_CAMERA_PACKAGE = "com.sec.android.app.camera"

    data class HostCameraLaunchResult(
        val launchIntent: Intent?,
        val diagnostic: String
    ) {
        val isAvailable: Boolean get() = launchIntent != null
    }

    fun isSamsungCameraPackage(packageName: String): Boolean =
        packageName.equals(SAMSUNG_CAMERA_PACKAGE, ignoreCase = false)

    fun shouldLaunchOfficialHostCamera(
        packageName: String,
        hostManufacturer: String,
        hostBrand: String,
        cameraPackageInstalled: Boolean,
        cameraPackageIsSystemApp: Boolean
    ): Boolean {
        val samsungHost = hostManufacturer.equals("samsung", ignoreCase = true) ||
            hostBrand.equals("samsung", ignoreCase = true)
        return isSamsungCameraPackage(packageName) &&
            samsungHost &&
            cameraPackageInstalled &&
            cameraPackageIsSystemApp
    }

    /**
     * Resolves the actual OEM-installed Samsung Camera launcher Activity on the physical host.
     * Package visibility is declared in AndroidManifest.xml via a <queries> package entry.
     */
    fun resolveOfficialHostCameraLaunch(
        context: Context,
        hostManufacturer: String = Build.MANUFACTURER,
        hostBrand: String = Build.BRAND
    ): HostCameraLaunchResult {
        val samsungHost = hostManufacturer.equals("samsung", ignoreCase = true) ||
            hostBrand.equals("samsung", ignoreCase = true)
        if (!samsungHost) {
            return HostCameraLaunchResult(
                null,
                "Original Samsung Camera requires a physical Samsung host. " +
                    "The selected virtual Samsung profile does not install Samsung One UI or camera services."
            )
        }

        val pm = context.packageManager
        val hostCameraInfo = runCatching {
            pm.getApplicationInfo(SAMSUNG_CAMERA_PACKAGE, 0)
        }.getOrNull() ?: return HostCameraLaunchResult(
            null,
            "The official $SAMSUNG_CAMERA_PACKAGE package is not installed on this host. " +
                "Install/restore the Samsung system Camera app on a supported Samsung device."
        )

        val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        val isSystemApp = (hostCameraInfo.flags and systemFlags) != 0
        if (!shouldLaunchOfficialHostCamera(
                SAMSUNG_CAMERA_PACKAGE,
                hostManufacturer,
                hostBrand,
                cameraPackageInstalled = true,
                cameraPackageIsSystemApp = isSystemApp
            )
        ) {
            return HostCameraLaunchResult(
                null,
                "A Samsung Camera package was found, but it is not a preinstalled Samsung system app. " +
                    "Droid Space will not load an untrusted/sideloaded package as the OEM camera."
            )
        }

        if (!hostCameraInfo.enabled) {
            return HostCameraLaunchResult(
                null,
                "The official Samsung Camera system package is disabled on this host."
            )
        }

        val launchIntent = runCatching {
            pm.getLaunchIntentForPackage(SAMSUNG_CAMERA_PACKAGE)
        }.getOrNull() ?: return HostCameraLaunchResult(
            null,
            "The official Samsung Camera package is installed, but Android did not expose its launcher Activity."
        )

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return HostCameraLaunchResult(
            launchIntent,
            "Launching the OEM-installed Samsung Camera directly in the host Android environment. " +
                "No Camera2 fallback and no virtual guest replacement are used."
        )
    }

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
}

/** Raised if code attempts to load the proprietary Samsung Camera APK as a virtual guest. */
class SamsungCameraUnsupportedHostException(message: String) : IllegalStateException(message)
