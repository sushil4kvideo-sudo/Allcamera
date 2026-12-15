package com.example.runtime

import android.content.pm.ActivityInfo

/** Manifest-backed allow-list for classes that may be loaded from a guest APK. */
object GuestActivityResolver {
    fun normalizeGuestClassName(packageName: String, rawName: String?): String? {
        val raw = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = when {
            raw.startsWith(".") -> packageName + raw
            !raw.contains(".") -> "$packageName.$raw"
            else -> raw
        }
        return normalized.takeIf {
            it.startsWith(packageName + ".") && it.length > packageName.length + 1
        }
    }

    fun declaredGuestActivities(
        packageName: String,
        persistedDeclarations: List<String>,
        packageManagerActivities: Array<ActivityInfo>?
    ): List<String> {
        val result = linkedSetOf<String>()
        persistedDeclarations.forEach { raw ->
            normalizeGuestClassName(packageName, raw)?.let(result::add)
        }
        packageManagerActivities.orEmpty().forEach { info ->
            // activity-alias names may not be loadable bytecode; resolve to the target class too.
            normalizeGuestClassName(packageName, info.targetActivity)?.let(result::add)
            normalizeGuestClassName(packageName, info.name)?.let(result::add)
        }
        return result.toList()
    }

    fun resolveRequestedActivity(
        packageName: String,
        requestedClass: String?,
        persistedDeclarations: List<String>,
        packageManagerActivities: Array<ActivityInfo>?
    ): String? {
        val normalized = normalizeGuestClassName(packageName, requestedClass) ?: return null
        val allowed = declaredGuestActivities(packageName, persistedDeclarations, packageManagerActivities)
        return normalized.takeIf { it in allowed }
    }

    fun resolveLaunchActivity(
        packageName: String,
        preferredClass: String?,
        persistedDeclarations: List<String>,
        packageManagerActivities: Array<ActivityInfo>?
    ): String? {
        return resolveRequestedActivity(packageName, preferredClass, persistedDeclarations, packageManagerActivities)
            ?: declaredGuestActivities(packageName, persistedDeclarations, packageManagerActivities).firstOrNull()
    }
}
