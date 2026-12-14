package com.example.profilemanager

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.os.Build
import com.example.core.model.VirtualDeviceProfile
import java.lang.reflect.Field
import java.lang.reflect.Modifier

data class VirtualIdentityApplyResult(
    val appliedFields: List<String>,
    val blockedFields: List<String>,
    val virtualProperties: Map<String, String>,
    val attestationBoundaryNote: String
)

/**
 * Applies profile-scoped device identity inside the sandbox process (`:sandbox`).
 *
 * Security & Integrity Rule:
 * - Never forges IMEI, MEID, hardware-backed Keystore attestation, or Widevine DRM IDs.
 * - Reports honestly which Build fields succeeded vs which are restricted by Android ART/SDK final modifiers.
 */
object DeviceIdentityVirtualizer {

    fun buildPropertiesMap(profile: VirtualDeviceProfile): Map<String, String> = linkedMapOf(
        "Build.MANUFACTURER" to profile.manufacturer,
        "Build.BRAND" to profile.brand,
        "Build.MODEL" to profile.model,
        "Build.DEVICE" to profile.deviceCodename,
        "Build.PRODUCT" to profile.deviceCodename,
        "Build.FINGERPRINT" to profile.buildFingerprint,
        "Build.VERSION.RELEASE" to profile.androidVersion,
        "Build.VERSION.SDK_INT_PROFILE" to profile.apiLevel.toString(),
        "Display.RESOLUTION" to "${profile.screenWidthPx}x${profile.screenHeightPx}",
        "Display.DENSITY_DPI" to "${profile.densityDpi} dpi",
        "Security.HARDWARE_ATTESTATION" to "Genuine Host Keystore (Not Spoofed)",
        "Security.IMEI_TELEPHONY" to "Protected / Unavailable to Unprivileged Sandbox"
    )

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

    /**
     * Should ONLY be invoked inside the isolated `:sandbox` process when launching a guest container,
     * so the host Droid Space UI process retains genuine host Build properties.
     */
    @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi")
    fun applyInSandboxProcess(profile: VirtualDeviceProfile): VirtualIdentityApplyResult {
        val applied = mutableListOf<String>()
        val blocked = mutableListOf<String>()

        val targets = listOf(
            "MANUFACTURER" to profile.manufacturer,
            "BRAND" to profile.brand,
            "MODEL" to profile.model,
            "DEVICE" to profile.deviceCodename,
            "PRODUCT" to profile.deviceCodename,
            "FINGERPRINT" to profile.buildFingerprint
        )

        for ((fieldName, value) in targets) {
            if (trySetStaticStringField(Build::class.java, fieldName, value)) {
                applied.add("Build.$fieldName=$value")
            } else {
                blocked.add("Build.$fieldName (ART final/hidden-API protected)")
            }
        }

        // SystemProperties shim via Java System properties for guest libraries inspecting sysprops
        runCatching {
            System.setProperty("ro.product.manufacturer", profile.manufacturer)
            System.setProperty("ro.product.brand", profile.brand)
            System.setProperty("ro.product.model", profile.model)
            System.setProperty("ro.product.device", profile.deviceCodename)
            System.setProperty("ro.build.fingerprint", profile.buildFingerprint)
            System.setProperty("ro.build.version.release", profile.androidVersion)
            System.setProperty("ro.sf.lcd_density", profile.densityDpi.toString())
            applied.add("System.Properties(ro.product.*, ro.sf.lcd_density)")
        }.onFailure {
            blocked.add("System.Properties (${it.message})")
        }

        return VirtualIdentityApplyResult(
            appliedFields = applied,
            blockedFields = blocked,
            virtualProperties = buildPropertiesMap(profile),
            attestationBoundaryNote = "Hardware-backed Keystore attestation, IMEI, and verified boot state remain genuine host credentials."
        )
    }

    private fun trySetStaticStringField(clazz: Class<*>, fieldName: String, value: String): Boolean {
        return try {
            val field: Field = clazz.getDeclaredField(fieldName)
            field.isAccessible = true
            runCatching {
                val modifiersField = Field::class.java.getDeclaredField("accessFlags")
                modifiersField.isAccessible = true
                modifiersField.setInt(field, field.modifiers and Modifier.FINAL.inv())
            }
            field.set(null, value)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
