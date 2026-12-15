package com.example.runtime

/**
 * Selective parent ClassLoader for sandboxed guest APKs.
 *
 * All standard AndroidX, Kotlin, and app libraries continue to delegate strictly to
 * [ClassLoader.getSystemClassLoader] (preventing any host/guest dependency version clash).
 * Only explicit OEM framework shim packages are resolved from Droid Space's bundled compatibility shims.
 */
class GuestFrameworkClassLoader(
    private val shimClassLoader: ClassLoader,
    systemParent: ClassLoader = ClassLoader.getSystemClassLoader()
) : ClassLoader(systemParent) {

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (isShimmedOemClass(name)) {
            runCatching {
                val clazz = shimClassLoader.loadClass(name)
                if (resolve) resolveClass(clazz)
                return clazz
            }
        }
        return super.loadClass(name, resolve)
    }

    companion object {
        private val shimmedClassNames = setOf(
            "com.samsung.android.feature.SemFloatingFeature",
            "com.samsung.android.feature.SemCscFeature",
            "com.samsung.android.feature.SemGateConfig",
            "com.samsung.android.view.SemWindowManager",
            "com.samsung.android.os.SemPerfManager",
            "com.samsung.android.os.SemDvfsManager",
            "android.os.SemSystemProperties"
        )

        fun isShimmedOemClass(name: String): Boolean {
            if (name in shimmedClassNames) return true
            return name.startsWith("com.samsung.android.feature.Sem") ||
                name.startsWith("com.samsung.android.view.SemWindowManager") ||
                name.startsWith("com.samsung.android.os.SemPerfManager") ||
                name.startsWith("com.samsung.android.os.SemDvfsManager")
        }
    }
}
