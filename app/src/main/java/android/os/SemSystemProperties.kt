package android.os

/**
 * Compatibility shim for Samsung `android.os.SemSystemProperties`.
 * Delegates safely to virtualized Build properties / standard `android.os.SystemProperties`.
 */
object SemSystemProperties {

    @JvmStatic
    fun get(key: String?): String = get(key, "")

    @JvmStatic
    fun get(key: String?, def: String?): String {
        val k = key.orEmpty()
        when (k) {
            "ro.product.manufacturer", "ro.product.vendor.manufacturer" -> return Build.MANUFACTURER
            "ro.product.brand", "ro.product.vendor.brand" -> return Build.BRAND
            "ro.product.model", "ro.product.vendor.model" -> return Build.MODEL
            "ro.product.device", "ro.product.vendor.device" -> return Build.DEVICE
            "ro.build.version.oneui" -> return "70000"
            "ro.build.characteristics" -> return "phone"
        }
        val sysVal = runCatching {
            val sp = Class.forName("android.os.SystemProperties")
            sp.getDeclaredMethod("get", String::class.java, String::class.java)
                .invoke(null, k, def.orEmpty()) as? String
        }.getOrNull()
        return sysVal?.takeIf { it.isNotEmpty() } ?: def.orEmpty()
    }

    @JvmStatic
    fun getInt(key: String?, def: Int): Int {
        val raw = get(key, "")
        return raw.toIntOrNull() ?: def
    }

    @JvmStatic
    fun getLong(key: String?, def: Long): Long {
        val raw = get(key, "")
        return raw.toLongOrNull() ?: def
    }

    @JvmStatic
    fun getBoolean(key: String?, def: Boolean): Boolean {
        return when (get(key, "").lowercase()) {
            "1", "y", "yes", "true", "on" -> true
            "0", "n", "no", "false", "off" -> false
            else -> def
        }
    }
}
