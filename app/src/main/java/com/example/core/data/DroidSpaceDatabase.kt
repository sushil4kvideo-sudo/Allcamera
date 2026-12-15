package com.example.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.example.core.model.ApkCompatibilityVerdict
import com.example.core.model.CompatibilityStatus
import com.example.core.model.DevicePresetVendor
import com.example.core.model.DiagnosticLogEntry
import com.example.core.model.HardwareBridgeConfig
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "virtual_devices")
data class VirtualDeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val vendor: String,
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
    val isRunning: Boolean,
    val cameraEnabled: Boolean,
    val preferredCameraLens: String,
    val microphoneEnabled: Boolean,
    val speakerEnabled: Boolean,
    val sensorsEnabled: Boolean,
    val locationEnabled: Boolean,
    val sharedMediaAccess: Boolean,
    val createdAt: Long,
    val lastStartedAt: Long?
)

@Entity(tableName = "virtual_apps")
data class VirtualAppEntity(
    @PrimaryKey val id: String,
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
    val supportedAbisJson: String,
    val dexCount: Int,
    val requestedPermissionsJson: String,
    val missingFrameworkDepsJson: String,
    val compatibilityVerdict: String,
    val compatibilityNotes: String,
    val instanceSlot: Int,
    val isRunning: Boolean,
    val installedAt: Long,
    val lastLaunchedAt: Long?,
    val lastCrashSummary: String?,
    val declaredActivitiesJson: String = "[]",
    val declaredServicesJson: String = "[]",
    val declaredReceiversJson: String = "[]",
    val declaredProvidersJson: String = "[]"
)

@Entity(tableName = "virtual_permissions", primaryKeys = ["deviceId", "packageName", "permissionName"])
data class VirtualPermissionEntity(
    val deviceId: String,
    val packageName: String,
    val permissionName: String,
    val grantedInSandbox: Boolean
)

@Entity(tableName = "diagnostic_logs")
data class DiagnosticLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: String?,
    val category: String,
    val title: String,
    val detail: String,
    val status: String,
    val timestamp: Long
)

@Entity(tableName = "verification_checks")
data class VerificationCheckEntity(
    @PrimaryKey val key: String,
    val status: String,
    val detail: String,
    val updatedAt: Long
)

class DroidSpaceConverters {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val listType = Types.newParameterizedType(List::class.java, String::class.java)
    private val listAdapter = moshi.adapter<List<String>>(listType)

    @TypeConverter
    fun fromStringList(value: List<String>): String = listAdapter.toJson(value)

    @TypeConverter
    fun toStringList(value: String): List<String> =
        runCatching { listAdapter.fromJson(value) }.getOrNull() ?: emptyList()
}

@Dao
interface VirtualDeviceDao {
    @Query("SELECT * FROM virtual_devices ORDER BY createdAt ASC")
    fun observeDevices(): Flow<List<VirtualDeviceEntity>>

    @Query("SELECT * FROM virtual_devices ORDER BY createdAt ASC")
    suspend fun getDevicesOnce(): List<VirtualDeviceEntity>

    @Query("SELECT * FROM virtual_devices WHERE id = :id")
    suspend fun getDeviceById(id: String): VirtualDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDevice(entity: VirtualDeviceEntity)

    @Query("DELETE FROM virtual_devices WHERE id = :id")
    suspend fun deleteDeviceById(id: String)

    @Query("UPDATE virtual_devices SET isRunning = :running, lastStartedAt = CASE WHEN :running THEN :timestamp ELSE lastStartedAt END WHERE id = :id")
    suspend fun setDeviceRunning(id: String, running: Boolean, timestamp: Long)
}

@Dao
interface VirtualAppDao {
    @Query("SELECT * FROM virtual_apps ORDER BY installedAt DESC")
    fun observeAllApps(): Flow<List<VirtualAppEntity>>

    @Query("SELECT * FROM virtual_apps WHERE deviceId = :deviceId ORDER BY installedAt DESC")
    fun observeAppsForDevice(deviceId: String): Flow<List<VirtualAppEntity>>

    @Query("SELECT * FROM virtual_apps WHERE deviceId = :deviceId")
    suspend fun getAppsForDeviceOnce(deviceId: String): List<VirtualAppEntity>

    @Query("SELECT * FROM virtual_apps WHERE id = :appId")
    suspend fun getAppById(appId: String): VirtualAppEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApp(entity: VirtualAppEntity)

    @Query("DELETE FROM virtual_apps WHERE id = :appId")
    suspend fun deleteAppById(appId: String)

    @Query("DELETE FROM virtual_apps WHERE deviceId = :deviceId")
    suspend fun deleteAppsForDevice(deviceId: String)

    @Query("UPDATE virtual_apps SET isRunning = :running, lastLaunchedAt = CASE WHEN :running THEN :timestamp ELSE lastLaunchedAt END, lastCrashSummary = :crashSummary WHERE id = :appId")
    suspend fun updateRunState(appId: String, running: Boolean, timestamp: Long, crashSummary: String?)

    @Query("UPDATE virtual_apps SET isRunning = 0 WHERE deviceId = :deviceId")
    suspend fun stopAllAppsInDevice(deviceId: String)
}

@Dao
interface VirtualPermissionDao {
    @Query("SELECT * FROM virtual_permissions WHERE deviceId = :deviceId")
    fun observePermissionsForDevice(deviceId: String): Flow<List<VirtualPermissionEntity>>

    @Query("SELECT * FROM virtual_permissions WHERE deviceId = :deviceId AND packageName = :packageName")
    suspend fun getPermissionsForApp(deviceId: String, packageName: String): List<VirtualPermissionEntity>

    @Query("SELECT * FROM virtual_permissions WHERE deviceId = :deviceId AND packageName = :packageName AND permissionName = :permissionName LIMIT 1")
    suspend fun getPermission(deviceId: String, packageName: String, permissionName: String): VirtualPermissionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPermission(entity: VirtualPermissionEntity)

    @Query("DELETE FROM virtual_permissions WHERE deviceId = :deviceId AND packageName = :packageName")
    suspend fun deletePermissionsForApp(deviceId: String, packageName: String)

    @Query("DELETE FROM virtual_permissions WHERE deviceId = :deviceId")
    suspend fun deletePermissionsForDevice(deviceId: String)
}

@Dao
interface DiagnosticLogDao {
    @Query("SELECT * FROM diagnostic_logs ORDER BY timestamp DESC LIMIT 200")
    fun observeLogs(): Flow<List<DiagnosticLogEntity>>

    @Insert
    suspend fun insertLog(entity: DiagnosticLogEntity)

    @Query("DELETE FROM diagnostic_logs")
    suspend fun clearLogs()
}

@Dao
interface VerificationCheckDao {
    @Query("SELECT * FROM verification_checks")
    fun observeChecks(): Flow<List<VerificationCheckEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCheck(entity: VerificationCheckEntity)

    @Query("DELETE FROM verification_checks")
    suspend fun clearChecks()
}

@Database(
    entities = [
        VirtualDeviceEntity::class,
        VirtualAppEntity::class,
        VirtualPermissionEntity::class,
        DiagnosticLogEntity::class,
        VerificationCheckEntity::class
    ],
    version = 2,
    exportSchema = false
)
@TypeConverters(DroidSpaceConverters::class)
abstract class DroidSpaceDatabase : RoomDatabase() {
    abstract fun virtualDeviceDao(): VirtualDeviceDao
    abstract fun virtualAppDao(): VirtualAppDao
    abstract fun virtualPermissionDao(): VirtualPermissionDao
    abstract fun diagnosticLogDao(): DiagnosticLogDao
    abstract fun verificationCheckDao(): VerificationCheckDao

    companion object {
        @Volatile
        private var INSTANCE: DroidSpaceDatabase? = null

        fun getInstance(context: Context): DroidSpaceDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DroidSpaceDatabase::class.java,
                    "droid_space.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .addCallback(object : RoomDatabase.Callback() {
                        override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            super.onOpen(db)
                            runCatching { db.query("PRAGMA busy_timeout = 3000").close() }
                        }
                    })
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

private val sharedConverters = DroidSpaceConverters()

fun VirtualDeviceEntity.toDomain(): VirtualDeviceProfile = VirtualDeviceProfile(
    id = id,
    name = name,
    vendor = runCatching { DevicePresetVendor.valueOf(vendor) }.getOrDefault(DevicePresetVendor.CUSTOM),
    manufacturer = manufacturer,
    brand = brand,
    model = model,
    deviceCodename = deviceCodename,
    buildFingerprint = buildFingerprint,
    androidVersion = androidVersion,
    apiLevel = apiLevel,
    screenWidthPx = screenWidthPx,
    screenHeightPx = screenHeightPx,
    densityDpi = densityDpi,
    ramAllocationMb = ramAllocationMb,
    storageQuotaMb = storageQuotaMb,
    storageFolderName = storageFolderName,
    isRunning = isRunning,
    hardwareBridge = HardwareBridgeConfig(
        cameraEnabled = cameraEnabled,
        preferredCameraLens = preferredCameraLens,
        microphoneEnabled = microphoneEnabled,
        speakerEnabled = speakerEnabled,
        sensorsEnabled = sensorsEnabled,
        locationEnabled = locationEnabled,
        sharedMediaAccess = sharedMediaAccess
    ),
    createdAt = createdAt,
    lastStartedAt = lastStartedAt
)

fun VirtualDeviceProfile.toEntity(): VirtualDeviceEntity = VirtualDeviceEntity(
    id = id,
    name = name,
    vendor = vendor.name,
    manufacturer = manufacturer,
    brand = brand,
    model = model,
    deviceCodename = deviceCodename,
    buildFingerprint = buildFingerprint,
    androidVersion = androidVersion,
    apiLevel = apiLevel,
    screenWidthPx = screenWidthPx,
    screenHeightPx = screenHeightPx,
    densityDpi = densityDpi,
    ramAllocationMb = ramAllocationMb,
    storageQuotaMb = storageQuotaMb,
    storageFolderName = storageFolderName,
    isRunning = isRunning,
    cameraEnabled = hardwareBridge.cameraEnabled,
    preferredCameraLens = hardwareBridge.preferredCameraLens,
    microphoneEnabled = hardwareBridge.microphoneEnabled,
    speakerEnabled = hardwareBridge.speakerEnabled,
    sensorsEnabled = hardwareBridge.sensorsEnabled,
    locationEnabled = hardwareBridge.locationEnabled,
    sharedMediaAccess = hardwareBridge.sharedMediaAccess,
    createdAt = createdAt,
    lastStartedAt = lastStartedAt
)

fun VirtualAppEntity.toDomain(): VirtualAppInfo {
    val parsedDeps = sharedConverters.toStringList(missingFrameworkDepsJson)
    val rawVerdict = runCatching { ApkCompatibilityVerdict.valueOf(compatibilityVerdict) }
        .getOrDefault(ApkCompatibilityVerdict.PARTIAL)
    val upgradedVerdict = if (
        rawVerdict == ApkCompatibilityVerdict.MISSING_FRAMEWORK &&
        (packageName.startsWith("com.sec.android.") ||
            packageName.startsWith("com.samsung.android.") ||
            packageName.contains("camera", ignoreCase = true) ||
            parsedDeps.any { it.contains("Sem", ignoreCase = true) || it.contains("samsung", ignoreCase = true) })
    ) {
        ApkCompatibilityVerdict.PARTIAL
    } else {
        rawVerdict
    }
    return VirtualAppInfo(
        id = id,
        deviceId = deviceId,
        packageName = packageName,
        appName = appName,
        versionName = versionName,
        versionCode = versionCode,
        minSdk = minSdk,
        targetSdk = targetSdk,
        launchActivity = launchActivity,
        applicationClassName = applicationClassName,
        apkPath = apkPath,
        nativeLibDir = nativeLibDir,
        dataDir = dataDir,
        cacheDir = cacheDir,
        supportedAbis = sharedConverters.toStringList(supportedAbisJson),
        dexCount = dexCount,
        requestedPermissions = sharedConverters.toStringList(requestedPermissionsJson),
        missingFrameworkDeps = parsedDeps,
        compatibilityVerdict = upgradedVerdict,
        compatibilityNotes = compatibilityNotes,
        instanceSlot = instanceSlot,
        isRunning = isRunning,
        installedAt = installedAt,
        lastLaunchedAt = lastLaunchedAt,
        lastCrashSummary = lastCrashSummary,
        declaredActivities = sharedConverters.toStringList(declaredActivitiesJson),
        declaredServices = sharedConverters.toStringList(declaredServicesJson),
        declaredReceivers = sharedConverters.toStringList(declaredReceiversJson),
        declaredProviders = sharedConverters.toStringList(declaredProvidersJson)
    )
}

fun VirtualAppInfo.toEntity(): VirtualAppEntity = VirtualAppEntity(
    id = id,
    deviceId = deviceId,
    packageName = packageName,
    appName = appName,
    versionName = versionName,
    versionCode = versionCode,
    minSdk = minSdk,
    targetSdk = targetSdk,
    launchActivity = launchActivity,
    applicationClassName = applicationClassName,
    apkPath = apkPath,
    nativeLibDir = nativeLibDir,
    dataDir = dataDir,
    cacheDir = cacheDir,
    supportedAbisJson = sharedConverters.fromStringList(supportedAbis),
    dexCount = dexCount,
    requestedPermissionsJson = sharedConverters.fromStringList(requestedPermissions),
    missingFrameworkDepsJson = sharedConverters.fromStringList(missingFrameworkDeps),
    compatibilityVerdict = compatibilityVerdict.name,
    compatibilityNotes = compatibilityNotes,
    instanceSlot = instanceSlot,
    isRunning = isRunning,
    installedAt = installedAt,
    lastLaunchedAt = lastLaunchedAt,
    lastCrashSummary = lastCrashSummary,
    declaredActivitiesJson = sharedConverters.fromStringList(declaredActivities),
    declaredServicesJson = sharedConverters.fromStringList(declaredServices),
    declaredReceiversJson = sharedConverters.fromStringList(declaredReceivers),
    declaredProvidersJson = sharedConverters.fromStringList(declaredProviders)
)

fun DiagnosticLogEntity.toDomain(): DiagnosticLogEntry = DiagnosticLogEntry(
    id = id,
    deviceId = deviceId,
    category = category,
    title = title,
    detail = detail,
    status = runCatching { CompatibilityStatus.valueOf(status) }.getOrDefault(CompatibilityStatus.NOT_TESTED),
    timestamp = timestamp
)

fun Flow<List<VirtualDeviceEntity>>.mapDevices(): Flow<List<VirtualDeviceProfile>> =
    map { list -> list.map { it.toDomain() } }

fun Flow<List<VirtualAppEntity>>.mapApps(): Flow<List<VirtualAppInfo>> =
    map { list -> list.map { it.toDomain() } }

fun Flow<List<DiagnosticLogEntity>>.mapLogs(): Flow<List<DiagnosticLogEntry>> =
    map { list -> list.map { it.toDomain() } }
