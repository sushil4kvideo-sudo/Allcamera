package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.DroidSpaceApplication
import com.example.core.data.DroidSpaceSettings
import com.example.core.data.VerificationCheckEntity
import com.example.core.data.VirtualPermissionEntity
import com.example.core.model.ApkInspectionReport
import com.example.core.model.CompatibilityMatrixItem
import com.example.core.model.CompatibilityStatus
import com.example.core.model.CrashDiagnosisReport
import com.example.core.model.DiagnosticLogEntry
import com.example.core.model.HardwareBridgeConfig
import com.example.core.model.HostCapabilities
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.core.model.VirtualStorageUsage
import com.example.hardware.audio.AudioBridge
import com.example.hardware.camera.Camera2Bridge
import com.example.hardware.camera.CameraLensInfo
import com.example.hardware.location.LocationBridge
import com.example.hardware.location.LocationSnapshot
import com.example.hardware.sensors.LiveSensorReading
import com.example.hardware.sensors.SensorBridge
import com.example.hardware.sensors.SensorInventoryItem
import com.example.security.HostPermissionAuditItem
import com.example.security.PermissionSandboxManager
import com.example.virtualization.AvfBackendProbe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class DroidSpaceViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = (application as DroidSpaceApplication).repository
    val cameraBridge = Camera2Bridge(application)
    val audioBridge = AudioBridge(application)
    val sensorBridge = SensorBridge(application)
    val locationBridge = LocationBridge(application)
    val permissionManager = PermissionSandboxManager(application)

    val devices: StateFlow<List<VirtualDeviceProfile>> = repo.devicesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val apps: StateFlow<List<VirtualAppInfo>> = repo.appsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val diagnosticLogs: StateFlow<List<DiagnosticLogEntry>> = repo.diagnosticLogsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<DroidSpaceSettings> = repo.preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DroidSpaceSettings())

    val verificationChecks: StateFlow<Map<String, VerificationCheckEntity>> = repo.verificationChecksFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val hasSampleGuestApk: Boolean by lazy { repo.hasBundledSampleGuestApk() }

    private val _selectedDeviceId = MutableStateFlow<String?>(null)
    val selectedDeviceId: StateFlow<String?> = _selectedDeviceId.asStateFlow()

    val selectedDevicePermissions: StateFlow<List<VirtualPermissionEntity>> = _selectedDeviceId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repo.observePermissions(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _hostCapabilities = MutableStateFlow(AvfBackendProbe.probeHostCapabilities(application))
    val hostCapabilities: StateFlow<HostCapabilities> = _hostCapabilities.asStateFlow()

    private val _storageUsageMap = MutableStateFlow<Map<String, VirtualStorageUsage>>(emptyMap())
    val storageUsageMap: StateFlow<Map<String, VirtualStorageUsage>> = _storageUsageMap.asStateFlow()

    private val _pendingApkInspection = MutableStateFlow<Pair<Uri, ApkInspectionReport>?>(null)
    val pendingApkInspection: StateFlow<Pair<Uri, ApkInspectionReport>?> = _pendingApkInspection.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _cameraLenses = MutableStateFlow<List<CameraLensInfo>>(emptyList())
    val cameraLenses: StateFlow<List<CameraLensInfo>> = _cameraLenses.asStateFlow()

    private val _sensorInventory = MutableStateFlow<List<SensorInventoryItem>>(emptyList())
    val sensorInventory: StateFlow<List<SensorInventoryItem>> = _sensorInventory.asStateFlow()

    private val _liveSensorReading = MutableStateFlow(LiveSensorReading())
    val liveSensorReading: StateFlow<LiveSensorReading> = _liveSensorReading.asStateFlow()

    private val _locationSnapshot = MutableStateFlow(locationBridge.currentSnapshot())
    val locationSnapshot: StateFlow<LocationSnapshot> = _locationSnapshot.asStateFlow()

    private val _hostPermissionAudit = MutableStateFlow(permissionManager.auditHostBridgePermissions())
    val hostPermissionAudit: StateFlow<List<HostPermissionAuditItem>> = _hostPermissionAudit.asStateFlow()

    private val _micLevelDb = MutableStateFlow(-90f)
    val micLevelDb: StateFlow<Float> = _micLevelDb.asStateFlow()

    private val _isMicMonitoring = MutableStateFlow(false)
    val isMicMonitoring: StateFlow<Boolean> = _isMicMonitoring.asStateFlow()

    private val _crashReports = MutableStateFlow<List<CrashDiagnosisReport>>(emptyList())
    val crashReports: StateFlow<List<CrashDiagnosisReport>> = _crashReports.asStateFlow()

    init {
        viewModelScope.launch {
            repo.ensureSeedDevices()
            devices.collect { list ->
                if (_selectedDeviceId.value == null && list.isNotEmpty()) {
                    _selectedDeviceId.value = list.first().id
                }
                _storageUsageMap.value = repo.computeStorageUsage(list)
                _hostCapabilities.value = AvfBackendProbe.probeHostCapabilities(getApplication())
                refreshCrashReports()
            }
        }
        viewModelScope.launch {
            apps.collect {
                refreshCrashReports()
            }
        }
        refreshHardwareInventory()
    }

    fun refreshCrashReports() {
        viewModelScope.launch {
            _crashReports.value = repo.loadCrashReports(apps.value, devices.value)
        }
    }

    fun clearCrashReport(report: CrashDiagnosisReport) {
        viewModelScope.launch {
            val running = apps.value.firstOrNull { it.id == report.id }?.isRunning ?: false
            repo.clearCrashReport(report.dataDir, report.id, running)
            refreshCrashReports()
            _statusBanner.value = "Cleared crash log for ${report.appName}"
        }
    }

    fun notifyStatus(message: String) {
        _statusBanner.value = message
    }

    fun selectDevice(deviceId: String) {
        _selectedDeviceId.value = deviceId
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun refreshHostAndPermissions() {
        _hostCapabilities.value = AvfBackendProbe.probeHostCapabilities(getApplication())
        _hostPermissionAudit.value = permissionManager.auditHostBridgePermissions()
        _locationSnapshot.value = locationBridge.currentSnapshot()
        refreshHardwareInventory()
    }

    fun refreshHardwareInventory() {
        _cameraLenses.value = cameraBridge.enumerateLenses()
        _sensorInventory.value = sensorBridge.listHostSensors()
    }

    fun startSensorStream() {
        viewModelScope.launch {
            sensorBridge.observePrimarySensors().collect { reading ->
                _liveSensorReading.value = reading
            }
        }
    }

    fun refreshLocation() {
        _locationSnapshot.value = locationBridge.currentSnapshot()
        viewModelScope.launch {
            locationBridge.observeLocation().collect { snap ->
                _locationSnapshot.value = snap
                if (snap.latitude != null && snap.longitude != null) {
                    repo.recordVerification(
                        "location_bridge",
                        CompatibilityStatus.WORKING,
                        "Fix via ${snap.provider ?: "host"} (±${snap.accuracyMeters ?: 0f}m)"
                    )
                }
            }
        }
    }

    fun runMicTest() {
        if (_isMicMonitoring.value) return
        viewModelScope.launch {
            _isMicMonitoring.value = true
            val res = audioBridge.monitorMicrophone(durationMs = 3500L) { db ->
                _micLevelDb.value = db
            }
            _isMicMonitoring.value = false
            res.onSuccess { frames ->
                _statusBanner.value = "Microphone bridge verified ($frames PCM frames sampled)."
                repo.recordVerification("audio_mic_capture", CompatibilityStatus.WORKING, "$frames samples read via AudioRecord.")
                logDiagnostic("Audio Bridge", "Microphone Capture Verified", "$frames samples read via AudioRecord.", CompatibilityStatus.WORKING)
            }.onFailure { err ->
                repo.recordVerification("audio_mic_capture", CompatibilityStatus.UNSUPPORTED, err.message ?: "Mic failed")
                _statusBanner.value = err.message ?: "Microphone test failed."
            }
        }
    }

    fun runSpeakerToneTest() {
        viewModelScope.launch {
            audioBridge.playSpeakerTestTone()
            _statusBanner.value = "Speaker output test tone played (528 Hz)."
            repo.recordVerification("audio_speaker_output", CompatibilityStatus.WORKING, "528 Hz PCM static tone played via AudioTrack.")
            logDiagnostic("Audio Bridge", "Speaker Output Verified", "528 Hz PCM static tone played via AudioTrack.", CompatibilityStatus.WORKING)
        }
    }

    fun toggleDeviceRunning(profile: VirtualDeviceProfile) {
        viewModelScope.launch {
            repo.setDeviceRunning(profile.id, !profile.isRunning)
            _hostCapabilities.value = AvfBackendProbe.probeHostCapabilities(getApplication())
        }
    }

    fun saveDeviceProfile(profile: VirtualDeviceProfile) {
        viewModelScope.launch {
            repo.saveDevice(profile)
            _selectedDeviceId.value = profile.id
            _statusBanner.value = "Saved virtual device profile: ${profile.name}"
        }
    }

    fun updateHardwareConfig(profile: VirtualDeviceProfile, config: HardwareBridgeConfig) {
        viewModelScope.launch {
            repo.saveDevice(profile.copy(hardwareBridge = config))
            _statusBanner.value = "Updated hardware bridge settings for ${profile.name}"
        }
    }

    fun cloneDevice(profile: VirtualDeviceProfile) {
        viewModelScope.launch {
            val cloned = repo.cloneDevice(profile)
            _selectedDeviceId.value = cloned.id
            _statusBanner.value = "Cloned ${profile.name} -> ${cloned.name}"
        }
    }

    fun deleteDevice(profile: VirtualDeviceProfile) {
        viewModelScope.launch {
            repo.deleteDevice(profile)
            if (_selectedDeviceId.value == profile.id) {
                _selectedDeviceId.value = devices.value.firstOrNull { it.id != profile.id }?.id
            }
            _statusBanner.value = "Deleted virtual device ${profile.name}"
        }
    }

    fun inspectApkUri(uri: Uri) {
        viewModelScope.launch {
            _statusBanner.value = "Inspecting APK package..."
            repo.inspectApk(uri)
                .onSuccess { report ->
                    _pendingApkInspection.value = uri to report
                    _statusBanner.value = "Parsed ${report.appName} (${report.verdict.label})"
                }
                .onFailure { err ->
                    _statusBanner.value = "APK inspection failed: ${err.message}"
                }
        }
    }

    fun inspectSampleGuestApk() {
        viewModelScope.launch {
            _statusBanner.value = "Staging bundled DroidSpace Sample Guest APK..."
            repo.inspectBundledSampleGuestApk()
                .onSuccess { (uri, report) ->
                    _pendingApkInspection.value = uri to report
                    _statusBanner.value = "Parsed ${report.appName} (${report.launchActivity ?: "no launcher"})"
                }
                .onFailure { err ->
                    _statusBanner.value = "Sample guest APK unavailable: ${err.message}"
                }
        }
    }

    fun installInspectedApk(profile: VirtualDeviceProfile) {
        val pending = _pendingApkInspection.value ?: return
        viewModelScope.launch {
            repo.installApkToDevice(profile, pending.first, pending.second)
                .onSuccess { installed ->
                    _pendingApkInspection.value = null
                    _storageUsageMap.value = repo.computeStorageUsage(devices.value)
                    _statusBanner.value = "Installed ${installed.appName} (Slot ${installed.instanceSlot}) into ${profile.name}"
                }
                .onFailure { err ->
                    _statusBanner.value = "Install failed: ${err.message}"
                }
        }
    }

    fun clearPendingApk() {
        val stagedPath = _pendingApkInspection.value?.second?.stagedApkPath
        if (!stagedPath.isNullOrBlank()) {
            val appCache = getApplication<Application>().cacheDir.absolutePath
            if (stagedPath.startsWith(appCache)) {
                runCatching { java.io.File(stagedPath).delete() }
            }
        }
        _pendingApkInspection.value = null
    }

    fun launchApp(profile: VirtualDeviceProfile, app: VirtualAppInfo) {
        viewModelScope.launch {
            repo.launchVirtualApp(profile, app)
        }
    }

    fun launchBuiltInProbe(profile: VirtualDeviceProfile) {
        repo.launchBuiltInProbe(profile)
    }

    fun stopApp(app: VirtualAppInfo) {
        viewModelScope.launch {
            repo.stopVirtualApp(app)
            _statusBanner.value = "Stopped ${app.appName}"
        }
    }

    fun uninstallApp(app: VirtualAppInfo) {
        viewModelScope.launch {
            repo.uninstallVirtualApp(app)
            _storageUsageMap.value = repo.computeStorageUsage(devices.value)
            _statusBanner.value = "Uninstalled ${app.appName}"
        }
    }

    fun cloneAppInstance(profile: VirtualDeviceProfile, app: VirtualAppInfo) {
        viewModelScope.launch {
            val file = java.io.File(app.apkPath)
            if (!file.exists()) {
                _statusBanner.value = "Base APK file missing in sandbox storage."
                return@launch
            }
            val uri = Uri.fromFile(file)
            repo.inspectApk(uri)
                .onSuccess { report ->
                    repo.installApkToDevice(profile, uri, report)
                        .onSuccess { cloned ->
                            _storageUsageMap.value = repo.computeStorageUsage(devices.value)
                            _statusBanner.value = "Created instance Slot ${cloned.instanceSlot} for ${cloned.appName}"
                        }
                        .onFailure { err ->
                            _statusBanner.value = "Clone install failed: ${err.message}"
                        }
                }
                .onFailure { err ->
                    _statusBanner.value = "Clone inspection failed: ${err.message}"
                }
        }
    }

    fun togglePermission(deviceId: String, packageName: String, permissionName: String, granted: Boolean) {
        viewModelScope.launch {
            repo.toggleSandboxPermission(deviceId, packageName, permissionName, granted)
        }
    }

    fun clearCache(profile: VirtualDeviceProfile) {
        viewModelScope.launch {
            val freed = repo.clearDeviceCache(profile)
            _storageUsageMap.value = repo.computeStorageUsage(devices.value)
            _statusBanner.value = "Cleared ${freed / 1024} KB cache from ${profile.name}"
        }
    }

    fun verifyStorageIsolation(profileA: VirtualDeviceProfile, profileB: VirtualDeviceProfile) {
        val isolated = repo.storageManager.verifyCrossDeviceIsolation(
            profileA.storageFolderName,
            profileB.storageFolderName
        )
        viewModelScope.launch {
            repo.recordVerification(
                "storage_isolation",
                if (isolated) CompatibilityStatus.WORKING else CompatibilityStatus.UNSUPPORTED,
                if (isolated) "Verified ${profileA.name} vs ${profileB.name} canonical isolation." else "Path collision detected!"
            )
            logDiagnostic(
                "Storage Isolation",
                "Verified ${profileA.name} vs ${profileB.name}",
                if (isolated) "Canonical paths strictly separated; zero cross-profile exposure." else "Path collision detected!",
                if (isolated) CompatibilityStatus.WORKING else CompatibilityStatus.UNSUPPORTED
            )
            _statusBanner.value = if (isolated) {
                "Verified strict storage isolation between ${profileA.name} and ${profileB.name}."
            } else {
                "Isolation check warning!"
            }
        }
    }

    fun exportBackup(profile: VirtualDeviceProfile, destinationUri: Uri) {
        viewModelScope.launch {
            repo.exportBackup(profile, destinationUri)
                .onSuccess { bytes ->
                    _statusBanner.value = "Exported ${bytes / 1024} KB backup for ${profile.name}"
                }
                .onFailure { err ->
                    _statusBanner.value = "Backup export failed: ${err.message}"
                }
        }
    }

    fun restoreBackup(sourceUri: Uri) {
        viewModelScope.launch {
            repo.restoreBackup(sourceUri)
                .onSuccess { restored ->
                    _selectedDeviceId.value = restored.id
                    _statusBanner.value = "Restored virtual device: ${restored.name}"
                }
                .onFailure { err ->
                    _statusBanner.value = "Backup restore failed: ${err.message}"
                }
        }
    }

    fun recordVerification(key: String, status: CompatibilityStatus, detail: String) {
        viewModelScope.launch {
            repo.recordVerification(key, status, detail)
        }
    }

    fun logDiagnostic(category: String, title: String, detail: String, status: CompatibilityStatus) {
        viewModelScope.launch {
            repo.addDiagnosticLog(_selectedDeviceId.value, category, title, detail, status)
        }
    }

    fun clearLogs() {
        viewModelScope.launch { repo.clearDiagnosticLogs() }
    }

    fun updateDarkTheme(enabled: Boolean) {
        viewModelScope.launch { repo.preferences.setDarkTheme(enabled) }
    }

    fun updateDynamicColor(enabled: Boolean) {
        viewModelScope.launch { repo.preferences.setDynamicColor(enabled) }
    }

    fun updateSandboxIsolation(enabled: Boolean) {
        viewModelScope.launch { repo.preferences.setSandboxProcessIsolation(enabled) }
    }

    fun updateReadOnlyDex(enabled: Boolean) {
        viewModelScope.launch { repo.preferences.setReadOnlyDexEnforcement(enabled) }
    }

    fun updateAutoCrashRecovery(enabled: Boolean) {
        viewModelScope.launch { repo.preferences.setAutoCrashRecovery(enabled) }
    }

    fun updatePreferredBackend(backend: String) {
        viewModelScope.launch { repo.preferences.setPreferredBackend(backend) }
    }

    fun getDeviceMediaDir(profile: VirtualDeviceProfile): java.io.File =
        repo.storageManager.mediaDir(profile.storageFolderName).apply { mkdirs() }

    private fun verifiedStatusOrDefault(
        checks: Map<String, VerificationCheckEntity>,
        key: String,
        fallback: CompatibilityStatus
    ): CompatibilityStatus {
        val raw = checks[key]?.status ?: return fallback
        return runCatching { CompatibilityStatus.valueOf(raw) }.getOrDefault(fallback)
    }

    fun buildSamsungCameraMatrix(checks: Map<String, VerificationCheckEntity> = verificationChecks.value): List<CompatibilityMatrixItem> {
        val host = _hostCapabilities.value
        val samsungInstalled = apps.value.firstOrNull {
            it.packageName == "com.sec.android.app.camera" ||
                it.missingFrameworkDeps.any { dep -> dep.contains("SemCamera", true) || dep.contains("samsung", true) }
        }
        val hasImportedSamsung = samsungInstalled != null
        val previewVerified = checks["camera_preview"]
        val photoVerified = checks["camera_photo"]
        val videoVerified = checks["camera_video"]
        val hasLenses = _cameraLenses.value.isNotEmpty()
        val hasCamPerm = cameraBridge.hasCameraPermission()

        return listOf(
            CompatibilityMatrixItem(
                module = "Samsung Camera",
                stage = "1. APK Import (SAF)",
                status = if (hasImportedSamsung) CompatibilityStatus.WORKING else CompatibilityStatus.NOT_TESTED,
                details = if (hasImportedSamsung) {
                    "Imported ${samsungInstalled?.packageName} (${samsungInstalled?.versionName}) into sandbox."
                } else {
                    "Not yet tested: import com.sec.android.app.camera APK via APK Importer (SAF)."
                }
            ),
            CompatibilityMatrixItem(
                module = "Samsung Camera",
                stage = "2. Binary AXML & Dependency Scan",
                status = if (hasImportedSamsung) CompatibilityStatus.WORKING else CompatibilityStatus.NOT_TESTED,
                details = if (hasImportedSamsung) {
                    "Detected markers: ${samsungInstalled?.missingFrameworkDeps?.joinToString().orEmpty()}"
                } else {
                    "Not yet tested for Samsung APK; binary AXML + DEX marker scan runs during import."
                }
            ),
            CompatibilityMatrixItem(
                module = "Samsung Camera",
                stage = "3. Application Launch (:sandbox)",
                status = if (host.samsungFrameworkPresent) {
                    verifiedStatusOrDefault(checks, "guest_activity_execution", CompatibilityStatus.NOT_TESTED)
                } else {
                    CompatibilityStatus.UNSUPPORTED
                },
                details = if (host.samsungFrameworkPresent) {
                    "Host provides Samsung framework classes."
                } else {
                    "Blocked on non-Samsung hosts (${host.hostManufacturer} ${host.hostModel})."
                },
                limitationReason = if (host.samsungFrameworkPresent) null else "Missing /system/framework/semcamera.jar & com.samsung.android.camera.core.SemCamera (NoClassDefFoundError)."
            ),
            CompatibilityMatrixItem(
                module = "Samsung Camera",
                stage = "4. UI Rendering (One UI SEP)",
                status = if (host.samsungFrameworkPresent) CompatibilityStatus.NOT_TESTED else CompatibilityStatus.UNSUPPORTED,
                details = "Requires Samsung Experience Platform (sep_basic) framework resources.",
                limitationReason = if (host.samsungFrameworkPresent) null else "Missing One UI sep_basic resource table and Samsung shared libraries."
            ),
            CompatibilityMatrixItem(
                module = "Host Camera2 Bridge",
                stage = "5. Camera Preview Streaming",
                status = when {
                    !hasLenses -> CompatibilityStatus.UNSUPPORTED
                    previewVerified != null -> verifiedStatusOrDefault(checks, "camera_preview", CompatibilityStatus.NOT_TESTED)
                    !hasCamPerm -> CompatibilityStatus.PARTIALLY_WORKING
                    else -> CompatibilityStatus.NOT_TESTED
                },
                details = previewVerified?.detail
                    ?: "Run Start Preview in Hardware Lab to verify Camera2 stream (${_cameraLenses.value.size} lens(es) enumerated).",
                limitationReason = if (!hasCamPerm) "Grant CAMERA permission in Permission Manager or Hardware Lab first." else null
            ),
            CompatibilityMatrixItem(
                module = "Host Camera2 Bridge",
                stage = "6. Still Photo Capture (JPEG)",
                status = when {
                    !hasLenses -> CompatibilityStatus.UNSUPPORTED
                    photoVerified != null -> verifiedStatusOrDefault(checks, "camera_photo", CompatibilityStatus.NOT_TESTED)
                    !hasCamPerm -> CompatibilityStatus.PARTIALLY_WORKING
                    else -> CompatibilityStatus.NOT_TESTED
                },
                details = photoVerified?.detail
                    ?: "Run Photo capture in Hardware Lab to verify JPEG write into virtual media/ directory."
            ),
            CompatibilityMatrixItem(
                module = "Host Camera2 Bridge",
                stage = "7. Video Recording (MP4/H.264)",
                status = when {
                    !hasLenses -> CompatibilityStatus.UNSUPPORTED
                    videoVerified != null -> verifiedStatusOrDefault(checks, "camera_video", CompatibilityStatus.NOT_TESTED)
                    !hasCamPerm -> CompatibilityStatus.PARTIALLY_WORKING
                    else -> CompatibilityStatus.NOT_TESTED
                },
                details = videoVerified?.detail
                    ?: "Run Record MP4 Video in Hardware Lab to verify Camera2 + MediaRecorder pipeline."
            ),
            CompatibilityMatrixItem(
                module = "Samsung Camera",
                stage = "8. Proprietary Samsung Extensions (Single Take / Scene Optimizer)",
                status = CompatibilityStatus.UNSUPPORTED,
                details = "Standard Camera2 Extensions detected: ${_cameraLenses.value.flatMap { it.supportedExtensions }.distinct().ifEmpty { listOf("None") }.joinToString()}",
                limitationReason = "Samsung proprietary NPU post-processing, SemCamera HAL, and Gallery IPC services do not exist on non-Samsung devices."
            )
        )
    }

    fun buildPlatformCompatibilityMatrix(checks: Map<String, VerificationCheckEntity> = verificationChecks.value): List<CompatibilityMatrixItem> {
        val host = _hostCapabilities.value
        val guestExec = checks["guest_activity_execution"]
        val guestApp = checks["guest_application_lifecycle"]
        val isolationCheck = checks["storage_isolation"]
        val micCheck = checks["audio_mic_capture"]
        val spkCheck = checks["audio_speaker_output"]

        val audioSensorStatus = when {
            micCheck?.status == "WORKING" && spkCheck?.status == "WORKING" -> CompatibilityStatus.WORKING
            micCheck != null || spkCheck != null -> CompatibilityStatus.PARTIALLY_WORKING
            else -> CompatibilityStatus.NOT_TESTED
        }

        return listOf(
            CompatibilityMatrixItem(
                module = "Virtualization Engine",
                stage = "No-Root Compatibility Container (Instrumentation + Stubs)",
                status = when {
                    guestExec != null -> verifiedStatusOrDefault(checks, "guest_activity_execution", CompatibilityStatus.NOT_TESTED)
                    guestApp != null -> CompatibilityStatus.PARTIALLY_WORKING
                    else -> CompatibilityStatus.NOT_TESTED
                },
                details = guestExec?.detail
                    ?: guestApp?.detail
                    ?: "Not yet verified in live run. Launch an imported APK (e.g. Sample Guest APK) to test Instrumentation + Stub Activity execution.",
                limitationReason = "Runs in :sandbox compatibility container (same Linux UID as host); does not enforce kernel/SELinux UID sandboxing."
            ),
            CompatibilityMatrixItem(
                module = "Storage & Identity",
                stage = "Isolated Data, VirtualSharedPreferences & Configuration Scaling",
                status = verifiedStatusOrDefault(checks, "storage_isolation", CompatibilityStatus.NOT_TESTED),
                details = isolationCheck?.detail
                    ?: "Run Cross-Device Isolation Audit in Storage Manager or execute a guest app to record verification.",
                limitationReason = "Build.VERSION.SDK_INT and hardware Keystore attestation remain physical host values and cannot be spoofed without root/AVF."
            ),
            CompatibilityMatrixItem(
                module = "Legacy Engines",
                stage = "VirtualApp / VirtualXposed (YAHFA/SandHook)",
                status = CompatibilityStatus.UNSUPPORTED,
                details = "Researched & audited: legacy native/Java hooks crash on Android 14-16 ART & hidden-API restrictions.",
                limitationReason = "Replaced with Binder-less Instrumentation + Stub fallback compatibility container in `:sandbox`."
            ),
            CompatibilityMatrixItem(
                module = "Full VM Backend",
                stage = "Android Virtualization Framework (AVF / crosvm)",
                status = if (host.avfPrivilegedPermissionGranted) CompatibilityStatus.WORKING else CompatibilityStatus.UNSUPPORTED,
                details = host.avfSummary,
                limitationReason = if (host.avfPrivilegedPermissionGranted) null else "MANAGE_VIRTUAL_MACHINE is restricted to privileged system apps on ordinary Android devices."
            ),
            CompatibilityMatrixItem(
                module = "CPU / ABI",
                stage = "ARM64 Execution (arm64-v8a)",
                status = if (host.supportedAbis.any { it.contains("arm64") }) CompatibilityStatus.WORKING else CompatibilityStatus.PARTIALLY_WORKING,
                details = "Host ABIs: ${host.supportedAbis.joinToString()}"
            ),
            CompatibilityMatrixItem(
                module = "Hardware Bridges",
                stage = "Binder IPC Bridge (Audio, Sensors & Location)",
                status = audioSensorStatus,
                details = micCheck?.detail ?: spkCheck?.detail
                    ?: "${_sensorInventory.value.size} host sensors enumerated. Run Mic/Speaker tests in Hardware Lab to verify live IPC bridge."
            )
        )
    }
}
