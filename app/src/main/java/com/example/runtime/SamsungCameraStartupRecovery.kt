package com.example.runtime

/**
 * Allows one narrowly identified Samsung Camera bootstrap failure to fall through to its
 * launcher Activity. This does not emulate Samsung framework APIs; it only prevents the
 * known feature-file parser failure from aborting the entire guest container startup.
 */
object SamsungCameraStartupRecovery {
    const val SAMSUNG_CAMERA_PACKAGE = "com.sec.android.app.camera"
    private const val INVALID_FEATURE_FILE_MESSAGE = "feature file is not valid"

    fun shouldContinueWithoutApplicationOnCreate(
        packageName: String,
        failure: Throwable
    ): Boolean {
        if (packageName != SAMSUNG_CAMERA_PACKAGE) return false

        val visited = HashSet<Throwable>()
        var current: Throwable? = failure
        while (current != null && visited.add(current)) {
            if (current.message
                    ?.contains(INVALID_FEATURE_FILE_MESSAGE, ignoreCase = true) == true
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }
}


/** Raised before any guest bytecode is initialized when Samsung Camera cannot run on this host. */
class SamsungCameraUnsupportedHostException(message: String) : IllegalStateException(message)
