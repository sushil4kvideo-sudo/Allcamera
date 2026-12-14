package com.example.security

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

data class HostPermissionAuditItem(
    val permission: String,
    val label: String,
    val isGranted: Boolean,
    val bridgeRole: String
)

class PermissionSandboxManager(private val context: Context) {

    fun auditHostBridgePermissions(): List<HostPermissionAuditItem> {
        val items = mutableListOf(
            HostPermissionAuditItem(
                permission = Manifest.permission.CAMERA,
                label = "Camera Hardware Bridge",
                isGranted = isGranted(Manifest.permission.CAMERA),
                bridgeRole = "Camera2 preview, still photo, and video capture"
            ),
            HostPermissionAuditItem(
                permission = Manifest.permission.RECORD_AUDIO,
                label = "Microphone Audio Bridge",
                isGranted = isGranted(Manifest.permission.RECORD_AUDIO),
                bridgeRole = "AudioRecord input & video audio track"
            ),
            HostPermissionAuditItem(
                permission = Manifest.permission.ACCESS_FINE_LOCATION,
                label = "Location GPS Bridge",
                isGranted = isGranted(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    isGranted(Manifest.permission.ACCESS_COARSE_LOCATION),
                bridgeRole = "Host LocationManager provider passthrough"
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            items += HostPermissionAuditItem(
                permission = Manifest.permission.POST_NOTIFICATIONS,
                label = "Virtual App Notifications",
                isGranted = isGranted(Manifest.permission.POST_NOTIFICATIONS),
                bridgeRole = "Sandbox alert and virtual background status"
            )
        }
        return items
    }

    fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
