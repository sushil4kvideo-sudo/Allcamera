package com.example.security

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.core.data.VirtualPermissionDao
import com.example.core.data.VirtualPermissionEntity

data class HostPermissionAuditItem(
    val permission: String,
    val label: String,
    val isGranted: Boolean,
    val bridgeRole: String
)

enum class PermissionTier {
    NORMAL_INSTALL_TIME,
    RUNTIME_DANGEROUS,
    PRIVILEGED_UNAVAILABLE
}

/**
 * Mediates guest & host permissions truthfully:
 * - All dangerous runtime permissions default to DENIED in sandbox until explicitly approved by the user.
 * - Hardware-backed permissions (CAMERA, RECORD_AUDIO, LOCATION, NOTIFICATIONS) require BOTH
 *   sandbox policy approval AND actual host Android OS permission grant.
 * - Privileged system permissions (MANAGE_VIRTUAL_MACHINE, WRITE_SECURE_SETTINGS, etc.) are always denied.
 */
class PermissionSandboxManager(private val context: Context) {

    fun auditHostBridgePermissions(): List<HostPermissionAuditItem> {
        val items = mutableListOf(
            HostPermissionAuditItem(
                permission = Manifest.permission.CAMERA,
                label = "Camera Hardware Bridge",
                isGranted = isHostGranted(Manifest.permission.CAMERA),
                bridgeRole = "Camera2 preview, still photo, and video capture"
            ),
            HostPermissionAuditItem(
                permission = Manifest.permission.RECORD_AUDIO,
                label = "Microphone Audio Bridge",
                isGranted = isHostGranted(Manifest.permission.RECORD_AUDIO),
                bridgeRole = "AudioRecord input & video audio track"
            ),
            HostPermissionAuditItem(
                permission = Manifest.permission.ACCESS_FINE_LOCATION,
                label = "Location GPS Bridge",
                isGranted = isHostGranted(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    isHostGranted(Manifest.permission.ACCESS_COARSE_LOCATION),
                bridgeRole = "Host LocationManager provider passthrough"
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            items += HostPermissionAuditItem(
                permission = Manifest.permission.POST_NOTIFICATIONS,
                label = "Virtual App Notifications",
                isGranted = isHostGranted(Manifest.permission.POST_NOTIFICATIONS),
                bridgeRole = "Sandbox alert and virtual background status"
            )
        }
        return items
    }

    fun isHostGranted(permission: String): Boolean {
        if (permission == Manifest.permission.ACCESS_FINE_LOCATION ||
            permission == Manifest.permission.ACCESS_COARSE_LOCATION
        ) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun classifyPermission(permission: String): PermissionTier {
        if (permission in PRIVILEGED_PERMISSIONS) return PermissionTier.PRIVILEGED_UNAVAILABLE
        if (permission in NORMAL_INSTALL_PERMISSIONS) return PermissionTier.NORMAL_INSTALL_TIME
        return PermissionTier.RUNTIME_DANGEROUS
    }

    fun defaultGrantStateForInstall(permission: String): Boolean =
        classifyPermission(permission) == PermissionTier.NORMAL_INSTALL_TIME

    suspend fun isEffectivelyGranted(
        dao: VirtualPermissionDao,
        deviceId: String,
        packageName: String,
        permission: String
    ): Boolean {
        return when (classifyPermission(permission)) {
            PermissionTier.PRIVILEGED_UNAVAILABLE -> false
            PermissionTier.NORMAL_INSTALL_TIME -> {
                val record = dao.getPermission(deviceId, packageName, permission)
                record?.grantedInSandbox ?: true
            }
            PermissionTier.RUNTIME_DANGEROUS -> {
                val record = dao.getPermission(deviceId, packageName, permission) ?: return false
                if (!record.grantedInSandbox) return false
                if (permission in HOST_BACKED_PERMISSIONS) isHostGranted(permission) else true
            }
        }
    }

    suspend fun grantInSandbox(
        dao: VirtualPermissionDao,
        deviceId: String,
        packageName: String,
        permission: String
    ): Boolean {
        if (classifyPermission(permission) == PermissionTier.PRIVILEGED_UNAVAILABLE) return false
        dao.upsertPermission(VirtualPermissionEntity(deviceId, packageName, permission, true))
        return true
    }

    suspend fun revokeInSandbox(
        dao: VirtualPermissionDao,
        deviceId: String,
        packageName: String,
        permission: String
    ) {
        dao.upsertPermission(VirtualPermissionEntity(deviceId, packageName, permission, false))
    }

    companion object {
        private val NORMAL_INSTALL_PERMISSIONS = setOf(
            Manifest.permission.INTERNET,
            Manifest.permission.ACCESS_NETWORK_STATE,
            Manifest.permission.ACCESS_WIFI_STATE,
            Manifest.permission.VIBRATE,
            Manifest.permission.WAKE_LOCK,
            Manifest.permission.FOREGROUND_SERVICE
        )

        private val HOST_BACKED_PERMISSIONS = setOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )

        private val PRIVILEGED_PERMISSIONS = setOf(
            "android.permission.MANAGE_VIRTUAL_MACHINE",
            "android.permission.WRITE_SECURE_SETTINGS",
            "android.permission.INTERACT_ACROSS_USERS",
            "android.permission.READ_PRIVILEGED_PHONE_STATE"
        )
    }
}
