package com.example.runtime

import android.content.ComponentName
import android.content.Intent
import android.os.Build

/**
 * Restores the guest's actual launch/internal Intent after a stub Activity is selected.
 * Apps must not see the Droid Space StubActivity component as their own launch component.
 */
object GuestActivityIntentMapper {
    fun toGuestIntent(sourceIntent: Intent?, guestPackageName: String, targetActivity: String): Intent {
        @Suppress("DEPRECATION")
        val nestedLaunchIntent = if (sourceIntent == null) null
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            sourceIntent.getParcelableExtra(VirtualRuntimeRegistry.EXTRA_GUEST_LAUNCH_INTENT, Intent::class.java)
        } else {
            sourceIntent.getParcelableExtra(VirtualRuntimeRegistry.EXTRA_GUEST_LAUNCH_INTENT) as? Intent
        }

        val source = nestedLaunchIntent ?: sourceIntent
        val mapped = if (source != null) Intent(source) else Intent(Intent.ACTION_MAIN)
        mapped.component = ComponentName(guestPackageName, targetActivity)
        mapped.setPackage(guestPackageName)
        mapped.removeExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY)
        mapped.removeExtra(VirtualRuntimeRegistry.EXTRA_GUEST_LAUNCH_INTENT)
        return mapped
    }
}
