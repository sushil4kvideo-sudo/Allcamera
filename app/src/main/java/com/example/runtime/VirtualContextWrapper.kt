package com.example.runtime

import android.Manifest
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.util.DisplayMetrics
import com.example.core.data.DroidSpaceDatabase
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.hardware.bridge.VirtualHardwareBridgeService
import com.example.hardware.bridge.VirtualHardwareClient
import com.example.profilemanager.DeviceIdentityVirtualizer
import com.example.security.PermissionSandboxManager
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Complete isolated ContextWrapper for guest Android components.
 *
 * Isolates:
 * - SharedPreferences -> <virtualDataDir>/shared_prefs/ (via VirtualSharedPreferences, zero host leakage)
 * - SQLite databases -> <virtualDataDir>/databases/
 * - Internal files, cache, codeCache, getDir, externalFiles -> <virtualDataDir> & <virtualCacheDir>
 * - Permissions -> Mediated by PermissionSandboxManager (default-deny runtime permissions + host checks)
 * - System services -> Mediated Camera/Sensor/Location/Audio gates + Hardware IPC Client
 * - Component routing -> Guest Activities, Services, BroadcastReceivers, ContentProviders
 */
class VirtualContextWrapper(
    base: Context,
    val profile: VirtualDeviceProfile,
    val appInfoModel: VirtualAppInfo,
    private val virtualDataDir: File,
    private val virtualCacheDir: File,
    private val guestClassLoader: ClassLoader,
    private val guestResources: Resources?,
    private val guestAssets: AssetManager?,
    private val guestApplicationInfo: ApplicationInfo? = null,
    private val guestPackageInfo: PackageInfo? = null,
    val guestComponentFactory: android.app.AppComponentFactory? = null
) : ContextWrapper(base) {

    @Volatile
    var guestApplication: Application? = null

    private val virtualFilesDir = safeSubdir(virtualDataDir, "files")
    private val virtualPrefsDir = safeSubdir(virtualDataDir, "shared_prefs")
    private val virtualDbDir = safeSubdir(virtualDataDir, "databases")
    private val virtualExtFilesDir = safeSubdir(virtualDataDir, "external_files")
    private val virtualExtCacheDir = safeSubdir(virtualCacheDir, "external_cache")
    private val virtualNoBackupDir = safeSubdir(virtualDataDir, "no_backup")
    private val virtualObbDir = safeSubdir(virtualDataDir, "obb")
    private val virtualCodeCacheDir = safeSubdir(virtualCacheDir, "code_cache")

    private val permissionManager = PermissionSandboxManager(base.applicationContext)
    private val hardwareClient = VirtualHardwareClient(base.applicationContext)

    private val virtualPackageManager: PackageManager by lazy {
        VirtualPackageManager(
            base = base.packageManager,
            guestPackageName = appInfoModel.packageName,
            guestPackageInfo = guestPackageInfo,
            guestAppInfo = applicationInfo,
            guestResources = guestResources,
            launchActivity = appInfoModel.launchActivity,
            appName = appInfoModel.appName
        )
    }

    private var guestTheme: Resources.Theme? = null
    private var guestLayoutInflater: android.view.LayoutInflater? = null

    private val virtualConfig: Configuration =
        DeviceIdentityVirtualizer.createVirtualConfiguration(base.resources.configuration, profile)

    init {
        guestResources?.let { res ->
            @Suppress("DEPRECATION")
            val metrics = DisplayMetrics().apply {
                setTo(res.displayMetrics)
                DeviceIdentityVirtualizer.applyVirtualDisplayMetrics(this, profile)
            }
            @Suppress("DEPRECATION")
            runCatching { res.updateConfiguration(virtualConfig, metrics) }
        }
    }

    override fun getPackageName(): String = appInfoModel.packageName

    override fun getOpPackageName(): String = baseContext.packageName

    override fun getPackageCodePath(): String =
        appInfoModel.apkPath.ifBlank { super.getPackageCodePath() }

    override fun getPackageResourcePath(): String =
        appInfoModel.apkPath.ifBlank { super.getPackageResourcePath() }

    override fun getPackageManager(): PackageManager = virtualPackageManager

    override fun getApplicationInfo(): ApplicationInfo = guestApplicationInfo ?: ApplicationInfo().apply {
        packageName = appInfoModel.packageName
        sourceDir = appInfoModel.apkPath
        publicSourceDir = appInfoModel.apkPath
        dataDir = virtualDataDir.absolutePath
        nativeLibraryDir = appInfoModel.nativeLibDir
        nonLocalizedLabel = appInfoModel.appName
        targetSdkVersion = appInfoModel.targetSdk
        minSdkVersion = appInfoModel.minSdk
    }

    override fun getApplicationContext(): Context = guestApplication ?: this

    override fun createPackageContext(packageName: String?, flags: Int): Context {
        if (packageName == appInfoModel.packageName) return this
        return super.createPackageContext(packageName, flags)
    }

    override fun getDataDir(): File = virtualDataDir

    override fun getFilesDir(): File = virtualFilesDir

    override fun getNoBackupFilesDir(): File = virtualNoBackupDir

    override fun getObbDir(): File = virtualObbDir

    override fun getObbDirs(): Array<File> = arrayOf(virtualObbDir)

    override fun getCacheDir(): File = virtualCacheDir.apply { mkdirs() }

    override fun getCodeCacheDir(): File = virtualCodeCacheDir

    override fun getExternalFilesDir(type: String?): File =
        if (type == null) virtualExtFilesDir else safeSubdir(virtualExtFilesDir, type)

    override fun getExternalFilesDirs(type: String?): Array<File> = arrayOf(getExternalFilesDir(type))

    override fun getExternalCacheDir(): File = virtualExtCacheDir

    override fun getExternalCacheDirs(): Array<File> = arrayOf(virtualExtCacheDir)

    override fun getDir(name: String?, mode: Int): File =
        safeSubdir(virtualDataDir, "app_${sanitizeName(name ?: "default")}")

    override fun getDatabasePath(name: String?): File =
        resolveSafeFile(virtualDbDir, sanitizeName(name ?: "virtual.db"))

    override fun databaseList(): Array<String> =
        virtualDbDir.list()?.toList()?.toTypedArray() ?: emptyArray()

    override fun openOrCreateDatabase(
        name: String?,
        mode: Int,
        factory: SQLiteDatabase.CursorFactory?
    ): SQLiteDatabase = openOrCreateDatabase(name, mode, factory, null)

    override fun openOrCreateDatabase(
        name: String?,
        mode: Int,
        factory: SQLiteDatabase.CursorFactory?,
        errorHandler: DatabaseErrorHandler?
    ): SQLiteDatabase {
        val dbFile = getDatabasePath(name)
        dbFile.parentFile?.mkdirs()
        return SQLiteDatabase.openOrCreateDatabase(dbFile.absolutePath, factory, errorHandler)
    }

    override fun deleteDatabase(name: String?): Boolean {
        val dbFile = getDatabasePath(name)
        return SQLiteDatabase.deleteDatabase(dbFile)
    }

    override fun openFileOutput(name: String, mode: Int): FileOutputStream {
        enforceQuota()
        val target = resolveSafeFile(virtualFilesDir, sanitizeName(name))
        return FileOutputStream(target, (mode and MODE_APPEND) != 0)
    }

    override fun openFileInput(name: String): FileInputStream {
        val target = resolveSafeFile(virtualFilesDir, sanitizeName(name))
        return FileInputStream(target)
    }

    override fun deleteFile(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        return resolveSafeFile(virtualFilesDir, sanitizeName(name)).delete()
    }

    override fun fileList(): Array<String> =
        virtualFilesDir.list()?.toList()?.toTypedArray() ?: emptyArray()

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        VirtualSharedPreferences.get(virtualPrefsDir, name ?: "default")

    override fun deleteSharedPreferences(name: String?): Boolean =
        VirtualSharedPreferences.delete(virtualPrefsDir, name ?: "default")

    override fun getClassLoader(): ClassLoader = guestClassLoader

    override fun getResources(): Resources = guestResources ?: super.getResources()

    override fun getAssets(): AssetManager = guestAssets ?: super.getAssets()

    override fun setTheme(resid: Int) {
        val res = guestResources
        if (res != null && resid != 0) {
            val theme = guestTheme ?: res.newTheme().also { guestTheme = it }
            theme.applyStyle(resid, true)
        } else {
            super.setTheme(resid)
        }
    }

    override fun getTheme(): Resources.Theme {
        val res = guestResources
        if (res != null) {
            return guestTheme ?: res.newTheme().apply {
                val themeRes = guestApplicationInfo?.theme ?: 0
                if (themeRes != 0) applyStyle(themeRes, true)
                else applyStyle(android.R.style.Theme_DeviceDefault, true)
            }.also { guestTheme = it }
        }
        return super.getTheme()
    }

    override fun createConfigurationContext(overrideConfiguration: Configuration): Context {
        val merged = DeviceIdentityVirtualizer.createVirtualConfiguration(overrideConfiguration, profile)
        val configBase = super.createConfigurationContext(merged)
        val updatedRes = guestResources?.let { res ->
            @Suppress("DEPRECATION")
            Resources(res.assets, res.displayMetrics, merged)
        }
        return VirtualContextWrapper(
            base = configBase,
            profile = profile,
            appInfoModel = appInfoModel,
            virtualDataDir = virtualDataDir,
            virtualCacheDir = virtualCacheDir,
            guestClassLoader = guestClassLoader,
            guestResources = updatedRes ?: guestResources,
            guestAssets = updatedRes?.assets ?: guestAssets,
            guestApplicationInfo = guestApplicationInfo,
            guestPackageInfo = guestPackageInfo,
            guestComponentFactory = guestComponentFactory
        ).apply {
            guestApplication = this@VirtualContextWrapper.guestApplication
        }
    }

    override fun createDeviceProtectedStorageContext(): Context = this

    override fun isDeviceProtectedStorage(): Boolean = false

    override fun checkSelfPermission(permission: String): Int {
        val granted = runCatching {
            val db = DroidSpaceDatabase.getInstance(baseContext.applicationContext)
            runBlocking {
                permissionManager.isEffectivelyGranted(
                    dao = db.virtualPermissionDao(),
                    deviceId = profile.id,
                    packageName = appInfoModel.packageName,
                    permission = permission
                )
            }
        }.getOrDefault(false)
        return if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
        checkSelfPermission(permission)

    override fun getSystemService(name: String): Any? {
        when (name) {
            LAYOUT_INFLATER_SERVICE -> {
                return guestLayoutInflater ?: android.view.LayoutInflater.from(baseContext).cloneInContext(this)
                    .also { guestLayoutInflater = it }
            }
            CAMERA_SERVICE -> {
                if (!profile.hardwareBridge.cameraEnabled) {
                    throw SecurityException("Droid Space: Camera bridge disabled for ${profile.name}")
                }
                if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    throw SecurityException("Droid Space: CAMERA permission denied for ${appInfoModel.packageName}")
                }
            }
            SENSOR_SERVICE -> {
                if (!profile.hardwareBridge.sensorsEnabled) {
                    return null
                }
            }
            LOCATION_SERVICE -> {
                if (!profile.hardwareBridge.locationEnabled) {
                    throw SecurityException("Droid Space: Location bridge disabled for ${profile.name}")
                }
            }
        }
        return super.getSystemService(name)
    }

    override fun startActivity(intent: Intent?) {
        if (intent == null) return
        val routed = VirtualRuntimeRegistry.rewriteGuestActivityIntent(this, intent)
        if (baseContext !is android.app.Activity) {
            routed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        super.startActivity(routed)
    }

    override fun startActivity(intent: Intent?, options: android.os.Bundle?) {
        if (intent == null) return
        val routed = VirtualRuntimeRegistry.rewriteGuestActivityIntent(this, intent)
        if (baseContext !is android.app.Activity) {
            routed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        super.startActivity(routed, options)
    }

    override fun startService(service: Intent?): ComponentName? {
        val target = service?.component?.className
        if (!target.isNullOrBlank() && target in appInfoModel.declaredServices) {
            return VirtualServiceManager.startVirtualService(this, target, service)
        }
        return super.startService(service)
    }

    override fun startForegroundService(service: Intent?): ComponentName? {
        val target = service?.component?.className
        if (!target.isNullOrBlank() && target in appInfoModel.declaredServices) {
            return VirtualServiceManager.startVirtualService(this, target, service)
        }
        return super.startForegroundService(service)
    }

    override fun stopService(name: Intent?): Boolean {
        val target = name?.component?.className
        if (!target.isNullOrBlank() && target in appInfoModel.declaredServices) {
            return VirtualServiceManager.stopVirtualService(target)
        }
        return super.stopService(name)
    }

    override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
        val target = service.component?.className
        if (!target.isNullOrBlank() && target in appInfoModel.declaredServices) {
            return VirtualServiceManager.bindVirtualService(this, target, service, conn)
        }
        return super.bindService(service, conn, flags)
    }

    override fun unbindService(conn: ServiceConnection) {
        runCatching { super.unbindService(conn) }
    }

    override fun sendBroadcast(intent: Intent?) {
        if (intent == null) return
        val handled = VirtualBroadcastRouter.dispatch(
            senderContext = this,
            intent = intent,
            manifestReceivers = appInfoModel.declaredReceivers,
            classLoader = guestClassLoader
        )
        if (handled == 0 && intent.component == null) {
            runCatching { super.sendBroadcast(intent) }
        }
    }

    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
        if (receiver != null && filter != null) {
            VirtualBroadcastRouter.register(this, receiver, filter)
        }
        return null
    }

    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?, flags: Int): Intent? =
        registerReceiver(receiver, filter)

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
        broadcastPermission: String?,
        scheduler: Handler?
    ): Intent? = registerReceiver(receiver, filter)

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
        broadcastPermission: String?,
        scheduler: Handler?,
        flags: Int
    ): Intent? = registerReceiver(receiver, filter)

    override fun unregisterReceiver(receiver: BroadcastReceiver?) {
        if (receiver != null) VirtualBroadcastRouter.unregister(receiver)
    }

    fun queryHardwareBridge(requestType: String) =
        hardwareClient.querySync(profile.id, appInfoModel.packageName, requestType)

    fun queryVirtualCameraBridge() = queryHardwareBridge(VirtualHardwareBridgeService.REQ_CAMERA_INFO)

    fun queryVirtualSensorsBridge() = queryHardwareBridge(VirtualHardwareBridgeService.REQ_SENSOR_INFO)

    fun queryVirtualLocationBridge() = queryHardwareBridge(VirtualHardwareBridgeService.REQ_LOCATION_INFO)

    fun virtualDisplayConfiguration(): Configuration = virtualConfig

    fun getVirtualProfileSummary(): Map<String, String> =
        DeviceIdentityVirtualizer.buildPropertiesMap(profile)

    private fun enforceQuota() {
        val quotaBytes = profile.storageQuotaMb.toLong() * 1024L * 1024L
        val used = virtualDataDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        if (used >= quotaBytes) {
            throw java.io.IOException("Droid Space storage quota exceeded (${profile.storageQuotaMb} MB) for ${profile.name}")
        }
    }

    private fun safeSubdir(parent: File, child: String): File =
        resolveSafeFile(parent, child).apply { mkdirs() }

    private fun resolveSafeFile(parent: File, relativeName: String): File {
        parent.mkdirs()
        val canonicalParent = parent.canonicalFile
        val candidate = File(canonicalParent, relativeName).canonicalFile
        require(candidate.path == canonicalParent.path || candidate.path.startsWith(canonicalParent.path + File.separator)) {
            "Blocked path traversal outside virtual app sandbox: $relativeName"
        }
        return candidate
    }

    private fun sanitizeName(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "item" }
}
