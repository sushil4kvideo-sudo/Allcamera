package com.example.profilemanager

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.os.Build
import android.util.DisplayMetrics
import com.example.core.model.VirtualDeviceProfile
import java.lang.reflect.Field

enum class VirtualPropertyScope(val label: String) {
    CONTEXT_AND_DISPLAY("Virtualized via Context/Configuration"),
    COMPAT_BRIDGE("Virtualized via DroidSpace Compatibility Profile"),
    BUILD_REFLECTION("Best-effort Java Build field override"),
    HOST_GENUINE_PROTECTED("Genuine Host Value (Not Spoofed)")
}

data class VirtualizedPropertyEntry(
    val key: String,
    val virtualValue: String,
    val hostValue: String,
    val scope: VirtualPropertyScope
)

data class VirtualIdentityApplyResult(
    val entries: List<VirtualizedPropertyEntry>,
    val reflectionSucceededCount: Int,
    val reflectionBlockedCount: Int,
    val attestationBoundaryNote: String
)

/**
 * Honest, profile-scoped device compatibility layer.
 *
 * Key integrity rules:
 * - Never claims Build.VERSION.SDK_INT or kernel/system properties changed when they have not.
 * - Does not treat JVM System.setProperty() as Android native SystemProperties.
 * - Real display density/resolution virtualization operates via Context/Resources/Configuration.
 * - Never forges IMEI, Keystore attestation, verified boot, or protected hardware identifiers.
 */
object DeviceIdentityVirtualizer {

    fun buildHonestPropertyReport(profile: VirtualDeviceProfile): List<VirtualizedPropertyEntry> = listOf(
        VirtualizedPropertyEntry("Manufacturer", profile.manufacturer, Build.MANUFACTURER, VirtualPropertyScope.COMPAT_BRIDGE),
        VirtualizedPropertyEntry("Brand", profile.brand, Build.BRAND, VirtualPropertyScope.COMPAT_BRIDGE),
        VirtualizedPropertyEntry("Model", profile.model, Build.MODEL, VirtualPropertyScope.COMPAT_BRIDGE),
        VirtualizedPropertyEntry("Device Codename", profile.deviceCodename, Build.DEVICE, VirtualPropertyScope.COMPAT_BRIDGE),
        VirtualizedPropertyEntry("Product", profile.deviceCodename, Build.PRODUCT, VirtualPropertyScope.COMPAT_BRIDGE),
        VirtualizedPropertyEntry("Build Fingerprint", profile.buildFingerprint, Build.FINGERPRINT, VirtualPropertyScope.COMPAT_BRIDGE),
        VirtualizedPropertyEntry("Target Android Profile", "Android ${profile.androidVersion} (API ${profile.apiLevel})", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", VirtualPropertyScope.COMPAT_BRIDGE),
        VirtualizedPropertyEntry("Display Resolution", "${profile.screenWidthPx}x${profile.screenHeightPx}", "Host Window", VirtualPropertyScope.CONTEXT_AND_DISPLAY),
        VirtualizedPropertyEntry("Display Density", "${profile.densityDpi} dpi", "${DisplayMetrics.DENSITY_DEVICE_STABLE} dpi", VirtualPropertyScope.CONTEXT_AND_DISPLAY),
        VirtualizedPropertyEntry("Host OS SDK_INT (ART)", "API ${Build.VERSION.SDK_INT} (unchanged)", "API ${Build.VERSION.SDK_INT}", VirtualPropertyScope.HOST_GENUINE_PROTECTED),
        VirtualizedPropertyEntry("Keystore Attestation / IMEI", "Genuine Host Hardware Only", "Protected", VirtualPropertyScope.HOST_GENUINE_PROTECTED)
    )

    fun buildPropertiesMap(profile: VirtualDeviceProfile): Map<String, String> =
        buildHonestPropertyReport(profile).associate { it.key to "${it.virtualValue} [${it.scope.label}]" }

    fun createVirtualConfiguration(baseConfig: Configuration, profile: VirtualDeviceProfile): Configuration {
        return Configuration(baseConfig).apply {
            densityDpi = profile.densityDpi
            val densityScale = profile.densityDpi / 160f
            if (densityScale > 0f) {
                screenWidthDp = (profile.screenWidthPx / densityScale).toInt().coerceAtLeast(320)
                screenHeightDp = (profile.screenHeightPx / densityScale).toInt().coerceAtLeast(480)
                smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
            }
        }
    }

    fun applyVirtualDisplayMetrics(metrics: DisplayMetrics, profile: VirtualDeviceProfile) {
        metrics.densityDpi = profile.densityDpi
        metrics.density = profile.densityDpi / 160f
        metrics.widthPixels = profile.screenWidthPx
        metrics.heightPixels = profile.screenHeightPx
    }

    /**
     * Invoked only inside the guest compatibility container (`:sandbox`).
     * Attempts non-destructive Build string field assignment only if ART permits; never fakes SDK_INT
     * and never pretends JVM System.setProperty modifies Android OS ro.* properties.
     */
    @SuppressLint("DiscouragedPrivateApi")
    fun applyInSandboxProcess(profile: VirtualDeviceProfile): VirtualIdentityApplyResult {
        val report = buildHonestPropertyReport(profile).toMutableList()
        var succeeded = 0
        var blocked = 0

        val reflectionTargets = listOf(
            "MANUFACTURER" to profile.manufacturer,
            "BRAND" to profile.brand,
            "MODEL" to profile.model,
            "DEVICE" to profile.deviceCodename,
            "PRODUCT" to profile.deviceCodename,
            "FINGERPRINT" to profile.buildFingerprint
        )

        for ((fieldName, value) in reflectionTargets) {
            if (trySetStaticBuildField(fieldName, value)) {
                succeeded++
            } else {
                blocked++
            }
        }

        return VirtualIdentityApplyResult(
            entries = report,
            reflectionSucceededCount = succeeded,
            reflectionBlockedCount = blocked,
            attestationBoundaryNote = "Host OS SDK_INT (${Build.VERSION.SDK_INT}), IMEI, verified boot state, and hardware-backed Keystore attestation remain genuine host credentials. Display density (${profile.densityDpi}dpi) & screen bounds are virtualized via Context/Configuration."
        )
    }

    private fun trySetStaticBuildField(fieldName: String, value: String): Boolean {
        return try {
            val field: Field = Build::class.java.getDeclaredField(fieldName)
            field.isAccessible = true
            // Note: On modern ART (Android 14-16), final static fields in boot image are typically read-only;
            // we attempt cleanly without crashing and record truthful success/blocked counts.
            field.set(null, value)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
