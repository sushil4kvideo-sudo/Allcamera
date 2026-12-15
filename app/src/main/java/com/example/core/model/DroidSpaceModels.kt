package com.example.core.model

import com.squareup.moshi.JsonClass

enum class DevicePresetVendor(val displayName: String) {
    SAMSUNG("Samsung Galaxy"),
    GOOGLE("Google Pixel"),
    OPPO("OPPO"),
    ONEPLUS("OnePlus"),
    XIAOMI("Xiaomi"),
    MOTOROLA("Motorola"),
    CUSTOM("Custom Device")
}

enum class CompatibilityStatus(val label: String) {
    WORKING("Working"),
    PARTIALLY_WORKING("Partially Working"),
    UNSUPPORTED("Unsupported"),
    NOT_TESTED("Not Tested")
}

enum class ApkCompatibilityVerdict(val label: String) {
    COMPATIBLE("Static checks passed"),
    PARTIAL("Partial Compatibility"),
    MISSING_FRAMEWORK("Missing System Framework"),
    ABI_MISMATCH("32-bit / ABI Incompatible")
}

@JsonClass(generateAdapter = true)
data class HardwareBridgeConfig(
    val cameraEnabled: Boolean = true,
    val preferredCameraLens: String = "REAR_MAIN",
    val microphoneEnabled: Boolean = true,
    val speakerEnabled: Boolean = true,
    val sensorsEnabled: Boolean = true,
    val locationEnabled: Boolean = false,
    val sharedMediaAccess: Boolean = false
)

@JsonClass(generateAdapter = true)
data class VirtualDeviceProfile(
    val id: String,
    val name: String,
    val vendor: DevicePresetVendor,
    val manufacturer: String,
    val brand: String,
    val model: String,
    val deviceCodename: String,
    val buildFingerprint: String,
    val androidVersion: String,
    val apiLevel: Int,
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val densityDpi: Int,
    val ramAllocationMb: Int,
    val storageQuotaMb: Int,
    val storageFolderName: String,
    val isRunning: Boolean = false,
    val hardwareBridge: HardwareBridgeConfig = HardwareBridgeConfig(),
    val createdAt: Long = System.currentTimeMillis(),
    val lastStartedAt: Long? = null
)

@JsonClass(generateAdapter = true)
data class VirtualAppInfo(
    val id: String,
    val deviceId: String,
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val launchActivity: String?,
    val applicationClassName: String?,
    val apkPath: String,
    val nativeLibDir: String,
    val dataDir: String,
    val cacheDir: String,
    val supportedAbis: List<String>,
    val dexCount: Int,
    val requestedPermissions: List<String>,
    val missingFrameworkDeps: List<String>,
    val compatibilityVerdict: ApkCompatibilityVerdict,
    val compatibilityNotes: String,
    val instanceSlot: Int = 1,
    val isRunning: Boolean = false,
    val installedAt: Long = System.currentTimeMillis(),
    val lastLaunchedAt: Long? = null,
    val lastCrashSummary: String? = null,
    val declaredActivities: List<String> = emptyList(),
    val declaredServices: List<String> = emptyList(),
    val declaredReceivers: List<String> = emptyList(),
    val declaredProviders: List<String> = emptyList()
)

data class ApkInspectionReport(
    val sourceUriString: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val launchActivity: String?,
    val applicationClassName: String?,
    val supportedAbis: List<String>,
    val hasArm64Libs: Boolean,
    val hasArm32OnlyLibs: Boolean,
    val dexCount: Int,
    val requestedPermissions: List<String>,
    val usesLibraries: List<String>,
    val samsungFrameworkMarkers: List<String>,
    val otherOemMarkers: List<String>,
    val verdict: ApkCompatibilityVerdict,
    val verdictReason: String,
    val isSamsungCameraPackage: Boolean,
    val services: List<String> = emptyList(),
    val receivers: List<String> = emptyList(),
    val providers: List<String> = emptyList(),
    val activities: List<String> = emptyList(),
    val splitCount: Int = 0,
    val stagedApkPath: String? = null
)

data class VirtualStorageUsage(
    val deviceId: String,
    val folderName: String,
    val configBytes: Long,
    val appsBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val mediaBytes: Long,
    val quotaBytes: Long
) {
    val totalBytes: Long get() = configBytes + appsBytes + dataBytes + cacheBytes + mediaBytes
}

data class VirtualPermissionState(
    val deviceId: String,
    val packageName: String,
    val permissionName: String,
    val grantedInSandbox: Boolean,
    val grantedOnHost: Boolean
)

data class DiagnosticLogEntry(
    val id: Long = 0,
    val deviceId: String?,
    val category: String,
    val title: String,
    val detail: String,
    val status: CompatibilityStatus,
    val timestamp: Long = System.currentTimeMillis()
)

data class HostCapabilities(
    val hostManufacturer: String,
    val hostBrand: String,
    val hostModel: String,
    val hostDevice: String,
    val hostRelease: String,
    val hostApiLevel: Int,
    val supportedAbis: List<String>,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val appProcessRamUsedMb: Long,
    val hasKvmDevice: Boolean,
    val avfSystemApiPresent: Boolean,
    val avfPrivilegedPermissionGranted: Boolean,
    val avfSummary: String,
    val samsungFrameworkPresent: Boolean
)

data class CompatibilityMatrixItem(
    val module: String,
    val stage: String,
    val status: CompatibilityStatus,
    val details: String,
    val limitationReason: String? = null
)

data class BackupManifest(
    val formatVersion: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
    val hostModel: String,
    val hostAndroidRelease: String,
    val profile: VirtualDeviceProfile,
    val appCount: Int
)

data class VerificationTelemetry(
    val guestAppLaunched: Boolean = false,
    val guestExecutionMode: String? = null,
    val guestActivityLifecycleVerified: Boolean = false,
    val cameraPreviewVerified: Boolean = false,
    val cameraPhotoVerified: Boolean = false,
    val cameraVideoVerified: Boolean = false,
    val micCaptureVerified: Boolean = false,
    val speakerOutputVerified: Boolean = false,
    val storageIsolationVerified: Boolean = false,
    val lastVerifiedDetail: String? = null
)
