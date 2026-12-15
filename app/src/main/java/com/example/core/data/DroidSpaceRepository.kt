package com.example.core.data

import android.content.Context
import android.net.Uri
import com.example.backup.BackupRestoreManager
import com.example.core.model.ApkInspectionReport
import com.example.core.model.CompatibilityStatus
import com.example.core.model.CrashDiagnosisFormatter
import com.example.core.model.CrashDiagnosisReport
import com.example.core.model.DiagnosticLogEntry
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.core.model.VirtualStorageUsage
import com.example.packagemanager.ApkParser
import com.example.profilemanager.DeviceProfilePresets
import com.example.security.PermissionSandboxManager
import com.example.storage.VirtualStorageManager
import com.example.virtualization.SandboxVirtualEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class DroidSpaceRepository(private val context: Context) {

    private val db = DroidSpaceDatabase.getInstance(context)
    private val deviceDao = db.virtualDeviceDao()
    private val appDao = db.virtualAppDao()
    private val permissionDao = db.virtualPermissionDao()
    private val logDao = db.diagnosticLogDao()
    private val verificationDao = db.verificationCheckDao()
    private val permissionSandbox = PermissionSandboxManager(context)

    val storageManager = VirtualStorageManager(context)
    val apkParser = ApkParser(context)
    val virtualEngine = SandboxVirtualEngine(context, storageManager, apkParser)
    val backupManager = BackupRestoreManager(context, storageManager)
    val preferences = AppPreferencesRepository(context)

    val devicesFlow: Flow<List<VirtualDeviceProfile>> = deviceDao.observeDevices().mapDevices()
    val appsFlow: Flow<List<VirtualAppInfo>> = appDao.observeAllApps().mapApps()
    val diagnosticLogsFlow: Flow<List<DiagnosticLogEntry>> = logDao.observeLogs().mapLogs()
    val verificationChecksFlow: Flow<Map<String, VerificationCheckEntity>> =
        verificationDao.observeChecks().map { list -> list.associateBy { it.key } }

    fun observePermissions(deviceId: String): Flow<List<VirtualPermissionEntity>> =
        permissionDao.observePermissionsForDevice(deviceId)

    suspend fun recordVerification(key: String, status: CompatibilityStatus, detail: String) =
        withContext(Dispatchers.IO) {
            verificationDao.upsertCheck(
                VerificationCheckEntity(
                    key = key,
                    status = status.name,
                    detail = detail,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

    suspend fun ensureSeedDevices() = withContext(Dispatchers.IO) {
        if (deviceDao.getDevicesOnce().isEmpty()) {
            DeviceProfilePresets.defaultSeedProfiles().forEach { profile ->
                storageManager.ensureDeviceLayout(profile)
                deviceDao.upsertDevice(profile.toEntity())
            }
            addDiagnosticLog(
                deviceId = null,
                category = "Engine",
                title = "Initialized Droid Space Storage & Profiles",
                detail = "Seeded isolated sandbox directories under ${storageManager.devicesDir.absolutePath}",
                status = CompatibilityStatus.WORKING
            )
        }
    }

    suspend fun saveDevice(profile: VirtualDeviceProfile) = withContext(Dispatchers.IO) {
        storageManager.ensureDeviceLayout(profile)
        deviceDao.upsertDevice(profile.toEntity())
    }

    suspend fun setDeviceRunning(deviceId: String, running: Boolean) = withContext(Dispatchers.IO) {
        deviceDao.setDeviceRunning(deviceId, running, System.currentTimeMillis())
        if (!running) {
            appDao.stopAllAppsInDevice(deviceId)
        }
        val dev = deviceDao.getDeviceById(deviceId)
        addDiagnosticLog(
            deviceId = deviceId,
            category = "Lifecycle",
            title = if (running) "Started ${dev?.name ?: deviceId}" else "Stopped ${dev?.name ?: deviceId}",
            detail = if (running) "Virtual container active (${dev?.manufacturer} ${dev?.model})" else "All sandboxed apps halted.",
            status = CompatibilityStatus.WORKING
        )
    }

    suspend fun cloneDevice(source: VirtualDeviceProfile): VirtualDeviceProfile = withContext(Dispatchers.IO) {
        val suffix = UUID.randomUUID().toString().take(4)
        val cloned = source.copy(
            id = UUID.randomUUID().toString(),
            name = "${source.name} (Clone)",
            storageFolderName = VirtualStorageManager.sanitizeFolderName("${source.storageFolderName}_clone_$suffix"),
            isRunning = false,
            createdAt = System.currentTimeMillis(),
            lastStartedAt = null
        )
        storageManager.cloneDeviceStorage(source.storageFolderName, cloned)
        deviceDao.upsertDevice(cloned.toEntity())

        val sourceApps = appDao.getAppsForDeviceOnce(source.id)
        sourceApps.forEach { appEntity ->
            val app = appEntity.toDomain()
            val newInstall = storageManager.appInstallDir(cloned.storageFolderName, app.packageName, app.instanceSlot)
            val newData = storageManager.appDataDir(cloned.storageFolderName, app.packageName, app.instanceSlot)
            val newCache = storageManager.appCacheDir(cloned.storageFolderName, app.packageName, app.instanceSlot)
            appDao.upsertApp(
                app.copy(
                    id = UUID.randomUUID().toString(),
                    deviceId = cloned.id,
                    apkPath = File(newInstall, "base.apk").absolutePath,
                    nativeLibDir = File(newInstall, "lib/arm64").absolutePath,
                    dataDir = newData.absolutePath,
                    cacheDir = newCache.absolutePath,
                    isRunning = false
                ).toEntity()
            )
            permissionDao.getPermissionsForApp(source.id, app.packageName).forEach { perm ->
                permissionDao.upsertPermission(perm.copy(deviceId = cloned.id))
            }
        }
        addDiagnosticLog(
            deviceId = cloned.id,
            category = "Storage",
            title = "Cloned Virtual Device",
            detail = "Cloned ${source.name} -> ${cloned.name} with isolated storage.",
            status = CompatibilityStatus.WORKING
        )
        cloned
    }

    suspend fun deleteDevice(profile: VirtualDeviceProfile) = withContext(Dispatchers.IO) {
        appDao.deleteAppsForDevice(profile.id)
        permissionDao.deletePermissionsForDevice(profile.id)
        deviceDao.deleteDeviceById(profile.id)
        storageManager.deleteDeviceStorage(profile.storageFolderName)
    }

    suspend fun inspectApk(uri: Uri): Result<ApkInspectionReport> = withContext(Dispatchers.IO) {
        runCatching { apkParser.inspectUri(uri) }
    }

    fun hasBundledSampleGuestApk(): Boolean = runCatching {
        context.assets.open("sample_guest.apk").use { true }
    }.getOrDefault(false)

    suspend fun inspectBundledSampleGuestApk(): Result<Pair<Uri, ApkInspectionReport>> = withContext(Dispatchers.IO) {
        runCatching {
            val staged = File(context.cacheDir, "sample_guest_staged.apk")
            context.assets.open("sample_guest.apk").use { input ->
                FileOutputStream(staged).use { output -> input.copyTo(output) }
            }
            val uri = Uri.fromFile(staged)
            uri to apkParser.inspectUri(uri)
        }
    }

    suspend fun installApkToDevice(
        profile: VirtualDeviceProfile,
        sourceUri: Uri,
        inspection: ApkInspectionReport
    ): Result<VirtualAppInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val existingCount = appDao.getAppsForDeviceOnce(profile.id)
                .count { it.packageName == inspection.packageName }
            val installed = virtualEngine.installApk(profile, sourceUri, inspection, existingCount)
            appDao.upsertApp(installed.toEntity())
            installed.requestedPermissions.forEach { perm ->
                val defaultGrant = permissionSandbox.defaultGrantStateForInstall(perm)
                permissionDao.upsertPermission(
                    VirtualPermissionEntity(
                        deviceId = profile.id,
                        packageName = installed.packageName,
                        permissionName = perm,
                        grantedInSandbox = defaultGrant
                    )
                )
            }
            recordVerification(
                key = if (inspection.isSamsungCameraPackage) "samsung_camera_import" else "apk_import_parse",
                status = CompatibilityStatus.WORKING,
                detail = "Parsed ${installed.packageName} (${installed.declaredActivities.size} activities, launcher=${installed.launchActivity})"
            )
            addDiagnosticLog(
                deviceId = profile.id,
                category = if (inspection.isSamsungCameraPackage) "Samsung Camera" else "PackageManager",
                title = "Installed ${installed.appName} (Slot ${installed.instanceSlot})",
                detail = "${installed.packageName} • Verdict: ${installed.compatibilityVerdict.label}. ${installed.compatibilityNotes}",
                status = when (installed.compatibilityVerdict) {
                    com.example.core.model.ApkCompatibilityVerdict.COMPATIBLE -> CompatibilityStatus.WORKING
                    com.example.core.model.ApkCompatibilityVerdict.PARTIAL -> CompatibilityStatus.PARTIALLY_WORKING
                    else -> CompatibilityStatus.UNSUPPORTED
                }
            )
            installed
        }
    }

    suspend fun launchVirtualApp(profile: VirtualDeviceProfile, app: VirtualAppInfo) = withContext(Dispatchers.IO) {
        if (!profile.isRunning) {
            deviceDao.setDeviceRunning(profile.id, true, System.currentTimeMillis())
        }
        appDao.updateRunState(app.id, true, System.currentTimeMillis(), null)
        virtualEngine.launchApp(context, profile, app)

        val samsungPreflight = com.example.runtime.SamsungCameraStartupRecovery.preflight(app.packageName)
        if (samsungPreflight.requiresCamera2Bridge) {
            // The container trampoline was opened, but the Samsung guest itself must remain stopped.
            appDao.updateRunState(app.id, false, System.currentTimeMillis(), null)
            val detail = "Original Samsung Camera guest was NOT launched. Routed to the native Camera2 " +
                "compatibility bridge for virtual profile ${profile.name} (${profile.manufacturer} ${profile.model}). " +
                samsungPreflight.diagnostic
            recordVerification(
                "samsung_camera_guest_execution",
                CompatibilityStatus.UNSUPPORTED,
                detail
            )
            addDiagnosticLog(
                deviceId = profile.id,
                category = "Samsung Camera",
                title = "Routed to native Camera2 Bridge",
                detail = detail,
                status = CompatibilityStatus.PARTIALLY_WORKING
            )
        } else {
            addDiagnosticLog(
                deviceId = profile.id,
                category = "Runtime",
                title = "Launched ${app.appName} in :sandbox",
                detail = "Profile=${profile.manufacturer} ${profile.model} (Target API ${profile.apiLevel}, Launcher=${app.launchActivity})",
                status = CompatibilityStatus.WORKING
            )
        }
    }

    fun launchBuiltInProbe(profile: VirtualDeviceProfile) {
        val dataDir = storageManager.appDataDir(profile.storageFolderName, "com.droidspace.probe", 1)
        val cacheDir = storageManager.appCacheDir(profile.storageFolderName, "com.droidspace.probe", 1)
        val probeApp = VirtualAppInfo(
            id = "probe_${profile.id}",
            deviceId = profile.id,
            packageName = "com.droidspace.probe",
            appName = "Sandbox Verification Probe",
            versionName = "1.0",
            versionCode = 1,
            minSdk = 24,
            targetSdk = 36,
            launchActivity = null,
            applicationClassName = null,
            apkPath = "",
            nativeLibDir = "",
            dataDir = dataDir.absolutePath,
            cacheDir = cacheDir.absolutePath,
            supportedAbis = listOf("arm64-v8a"),
            dexCount = 1,
            requestedPermissions = emptyList(),
            missingFrameworkDeps = emptyList(),
            compatibilityVerdict = com.example.core.model.ApkCompatibilityVerdict.COMPATIBLE,
            compatibilityNotes = "Built-in sandbox isolation & identity verification probe."
        )
        virtualEngine.launchApp(context, profile, probeApp)
    }

    suspend fun stopVirtualApp(app: VirtualAppInfo) = withContext(Dispatchers.IO) {
        virtualEngine.stopApp(app)
        appDao.updateRunState(app.id, false, System.currentTimeMillis(), readCrashLogIfPresent(app))
    }

    suspend fun uninstallVirtualApp(app: VirtualAppInfo) = withContext(Dispatchers.IO) {
        virtualEngine.uninstallApp(app)
        permissionDao.deletePermissionsForApp(app.deviceId, app.packageName)
        appDao.deleteAppById(app.id)
    }

    suspend fun toggleSandboxPermission(deviceId: String, packageName: String, permissionName: String, granted: Boolean) =
        withContext(Dispatchers.IO) {
            if (granted) {
                permissionSandbox.grantInSandbox(permissionDao, deviceId, packageName, permissionName)
            } else {
                permissionSandbox.revokeInSandbox(permissionDao, deviceId, packageName, permissionName)
            }
        }

    suspend fun computeStorageUsage(profiles: List<VirtualDeviceProfile>): Map<String, VirtualStorageUsage> =
        withContext(Dispatchers.IO) {
            profiles.associate { it.id to storageManager.getUsage(it) }
        }

    suspend fun clearDeviceCache(profile: VirtualDeviceProfile): Long = withContext(Dispatchers.IO) {
        storageManager.clearDeviceCache(profile.storageFolderName)
    }

    suspend fun exportBackup(profile: VirtualDeviceProfile, destinationUri: Uri): Result<Long> =
        withContext(Dispatchers.IO) {
            val count = appDao.getAppsForDeviceOnce(profile.id).size
            backupManager.exportDeviceBackup(profile, count, destinationUri)
        }

    suspend fun restoreBackup(sourceUri: Uri): Result<VirtualDeviceProfile> = withContext(Dispatchers.IO) {
        val result = backupManager.restoreDeviceBackup(sourceUri)
        result.onSuccess { restored ->
            deviceDao.upsertDevice(restored.toEntity())
            addDiagnosticLog(
                deviceId = restored.id,
                category = "Backup",
                title = "Restored ${restored.name}",
                detail = "Profile & isolated storage restored from archive.",
                status = CompatibilityStatus.WORKING
            )
        }
        result
    }

    suspend fun addDiagnosticLog(
        deviceId: String?,
        category: String,
        title: String,
        detail: String,
        status: CompatibilityStatus
    ) = withContext(Dispatchers.IO) {
        logDao.insertLog(
            DiagnosticLogEntity(
                deviceId = deviceId,
                category = category,
                title = title,
                detail = detail,
                status = status.name,
                timestamp = System.currentTimeMillis()
            )
        )
    }

    suspend fun clearDiagnosticLogs() = withContext(Dispatchers.IO) {
        logDao.clearLogs()
    }

    suspend fun loadCrashReports(
        apps: List<VirtualAppInfo>,
        devices: List<VirtualDeviceProfile>
    ): List<CrashDiagnosisReport> = withContext(Dispatchers.IO) {
        val deviceMap = devices.associateBy { it.id }
        apps.mapNotNull { app ->
            CrashDiagnosisFormatter.buildReportFromApp(app, deviceMap[app.deviceId])
        }.sortedByDescending { it.timestampMs }
    }

    suspend fun clearCrashReport(dataDir: String, appId: String, isRunning: Boolean) = withContext(Dispatchers.IO) {
        if (dataDir.isNotBlank()) {
            runCatching { File(dataDir, "last_crash.txt").delete() }
        }
        appDao.updateRunState(appId, isRunning, System.currentTimeMillis(), null)
    }

    private fun readCrashLogIfPresent(app: VirtualAppInfo): String? {
        val file = File(app.dataDir, "last_crash.txt")
        return if (file.exists()) file.readText().lines().take(3).joinToString(" | ") else app.lastCrashSummary
    }
}
