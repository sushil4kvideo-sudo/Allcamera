package com.samsung.android.feature

import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin compatibility shim for Samsung One UI `SemFloatingFeature`.
 * Injected into `:sandbox` guest DEX ClassLoader chains so Samsung apps/camera packages
 * querying floating feature flags on non-Samsung hosts receive consistent profile values
 * instead of crashing with `ClassNotFoundException` / `NoClassDefFoundError`.
 */
class SemFloatingFeature private constructor() {

    private val stringDefaults = ConcurrentHashMap<String, String>().apply {
        put("SEC_FLOATING_FEATURE_CAMERA_CONFIG_VENDOR_LIB_INFO", "droidspace.camera2.bridge")
        put("SEC_FLOATING_FEATURE_CAMERA_CONFIG_CAMCORDER_RESOLUTION_MODE", "UHD_60FPS")
        put("SEC_FLOATING_FEATURE_CAMERA_CONFIG_COLOR_TEMPERATURE_RANGE", "2300-10000")
        put("SEC_FLOATING_FEATURE_FRAMEWORK_CONFIG_NAVIGATION_BAR_THEME", "SupportLightNavigationBar")
        put("SEC_FLOATING_FEATURE_COMMON_CONFIG_EDGE_LIGHTING_CORNER_RADIUS", "24")
        put("SEC_FLOATING_FEATURE_LCD_CONFIG_HFR_MODE", "2")
        put("SEC_FLOATING_FEATURE_LCD_CONFIG_HFR_SUPPORTED_REFRESH_RATE", "60,120")
        put("SEC_FLOATING_FEATURE_SIP_CONFIG_LEGACY_KEYBOARD_SUPPORT", "TRUE")
        put("SEC_FLOATING_FEATURE_SYSTEM_CONFIG_SIOP_POLICY_FILENAME", "siop_default")
        put("SEC_FLOATING_FEATURE_AUDIO_CONFIG_SOUNDALIVE_VERSION", "eq_custom")
    }

    private val booleanDefaults = ConcurrentHashMap<String, Boolean>().apply {
        put("SEC_FLOATING_FEATURE_CAMERA_SUPPORT_LIVE_FOCUS", false)
        put("SEC_FLOATING_FEATURE_CAMERA_SUPPORT_SUPER_SLOW_MOTION", false)
        put("SEC_FLOATING_FEATURE_CAMERA_SUPPORT_AR_EMOJI", false)
        put("SEC_FLOATING_FEATURE_CAMERA_SUPPORT_SINGLE_TAKE", false)
        put("SEC_FLOATING_FEATURE_FRAMEWORK_SUPPORT_FOLDABLE_TYPE_FOLD", false)
        put("SEC_FLOATING_FEATURE_FRAMEWORK_SUPPORT_FOLDABLE_TYPE_FLIP", false)
        put("SEC_FLOATING_FEATURE_FRAMEWORK_SUPPORT_TSP_STATE_MANAGER", false)
        put("SEC_FLOATING_FEATURE_COMMON_SUPPORT_UNPACK", false)
        put("SEC_FLOATING_FEATURE_GRAPHICS_SUPPORT_3D_SURFACE_TRANSITION_FLAG", false)
    }

    private val intDefaults = ConcurrentHashMap<String, Int>().apply {
        put("SEC_FLOATING_FEATURE_FRAMEWORK_CONFIG_SPEN_VERSION", 0)
        put("SEC_FLOATING_FEATURE_LCD_CONFIG_HFR_DEFAULT_REFRESH_RATE", 120)
        put("SEC_FLOATING_FEATURE_CAMERA_CONFIG_CORE_VERSION", 2)
    }

    fun getBoolean(tag: String?): Boolean = getBoolean(tag, false)

    fun getBoolean(tag: String?, defaultValue: Boolean): Boolean {
        if (tag.isNullOrBlank()) return defaultValue
        return booleanDefaults[tag] ?: defaultValue
    }

    fun getString(tag: String?): String = getString(tag, "")

    fun getString(tag: String?, defaultValue: String?): String {
        if (tag.isNullOrBlank()) return defaultValue.orEmpty()
        return stringDefaults[tag] ?: defaultValue.orEmpty()
    }

    fun getInt(tag: String?): Int = getInt(tag, 0)

    fun getInt(tag: String?, defaultValue: Int): Int {
        if (tag.isNullOrBlank()) return defaultValue
        return intDefaults[tag] ?: defaultValue
    }

    companion object {
        @JvmStatic
        private val instance = SemFloatingFeature()

        @JvmStatic
        fun getInstance(): SemFloatingFeature = instance
    }
}

/**
 * Compatibility shim for Samsung `SemCscFeature`.
 */
class SemCscFeature private constructor() {

    fun getBoolean(tag: String?): Boolean = getBoolean(tag, false)

    fun getBoolean(tag: String?, defaultValue: Boolean): Boolean = defaultValue

    fun getString(tag: String?): String = getString(tag, "")

    fun getString(tag: String?, defaultValue: String?): String = defaultValue.orEmpty()

    fun getInteger(tag: String?): Int = getInteger(tag, 0)

    fun getInteger(tag: String?, defaultValue: Int): Int = defaultValue

    fun getInt(tag: String?): Int = getInt(tag, 0)

    fun getInt(tag: String?, defaultValue: Int): Int = defaultValue

    companion object {
        @JvmStatic
        private val instance = SemCscFeature()

        @JvmStatic
        fun getInstance(): SemCscFeature = instance
    }
}

/**
 * Compatibility shim for Samsung `SemGateConfig`.
 */
object SemGateConfig {
    @JvmStatic
    fun isGateEnabled(): Boolean = false

    @JvmStatic
    fun isGateLcdConfigEnabled(): Boolean = false
}
