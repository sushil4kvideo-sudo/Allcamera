package com.example.ui.screens

object Routes {
    const val DASHBOARD = "dashboard"
    const val DEVICE_MANAGER = "device_manager"
    const val CREATE_DEVICE = "create_device"
    const val PROFILE_EDITOR_PATTERN = "profile_editor/{deviceId}"
    const val APK_IMPORTER = "apk_importer"
    const val APP_LAUNCHER = "app_launcher"
    const val INSTALLED_APPS = "installed_apps"
    const val STORAGE_MANAGER = "storage_manager"
    const val PERMISSION_MANAGER = "permission_manager"
    const val HARDWARE_CONFIG = "hardware_config"
    const val DIAGNOSTICS = "diagnostics"
    const val BACKUP_RESTORE = "backup_restore"
    const val SETTINGS = "settings"

    fun profileEditor(deviceId: String): String = "profile_editor/$deviceId"
}
