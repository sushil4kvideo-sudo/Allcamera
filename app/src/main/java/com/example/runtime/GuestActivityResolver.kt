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
            it.contains(".") && it.none(Char::isWhitespace)
        }
    }

    fun declaredGuestActivities(
        packageName: String,
        persistedDeclarations: List<String>,
        packageManagerActivities: Array<ActivityInfo>?
    ): List<String> {
        // PackageManager parses the installed APK itself. Prefer this source over older DB
        // declarations so stale/corrupt persisted metadata cannot authorize host runtime classes.
        val packageManagerNames = linkedSetOf<String>()
        packageManagerActivities.orEmpty().forEach { info ->
            // activity-alias names may not be loadable bytecode; resolve to the target class too.
            normalizeGuestClassName(packageName, info.targetActivity)?.let(packageManagerNames::add)
            normalizeGuestClassName(packageName, info.name)?.let(packageManagerNames::add)
        }
        if (packageManagerNames.isNotEmpty()) return packageManagerNames.toList()

        // Old persisted declarations are used only if PackageManager could not parse activities;
        // in this fallback path accept only classes inside the guest application package.
        val persistedNames = linkedSetOf<String>()
        persistedDeclarations.forEach { raw ->
            normalizeGuestClassName(packageName, raw)
                ?.takeIf { it.startsWith(packageName + ".") }
                ?.let(persistedNames::add)
        }
        return persistedNames.toList()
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
