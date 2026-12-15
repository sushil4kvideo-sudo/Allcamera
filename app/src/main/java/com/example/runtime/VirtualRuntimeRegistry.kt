package com.example.runtime

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import com.example.core.data.DroidSpaceDatabase
import com.example.core.data.VerificationCheckEntity
import com.example.core.model.CompatibilityStatus
import com.example.core.model.VirtualAppInfo
import com.example.core.model.VirtualDeviceProfile
import com.example.profilemanager.DeviceIdentityVirtualizer
import dalvik.system.DexClassLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

data class LoadedGuestRuntime(
    val profile: VirtualDeviceProfile,
    val appInfo: VirtualAppInfo,
    val dexClassLoader: DexClassLoader,
    val guestResources: Resources?,
    val guestPackageInfo: android.content.pm.PackageInfo?,
    val guestApplicationInfo: ApplicationInfo?,
    val appVirtualContext: VirtualContextWrapper,
    val guestApplication: Application?,
    val dataDir: File,
    val cacheDir: File,
    var instrumentationActive: Boolean = false,
    var executionMode: String = "PENDING"
) {
    fun resolveActivityInfo(className: String): android.content.pm.ActivityInfo? =
        guestPackageInfo?.activities?.firstOrNull {
            val resolvedName = if (it.name?.startsWith(".") == true) "${appInfo.packageName}${it.name}" else it.name
            val resolvedTarget = if (it.targetActivity?.startsWith(".") == true) "${appInfo.packageName}${it.targetActivity}" else it.targetActivity
            resolvedName == className || resolvedTarget == className
        }

    fun resolveActivityTheme(className: String): Int {
        val actInfo = resolveActivityInfo(className)
        val actTheme = actInfo?.theme ?: 0
        if (actTheme != 0) return actTheme
        val appTheme = guestApplicationInfo?.theme ?: 0
        if (appTheme != 0) return appTheme
        return android.R.style.Theme_DeviceDefault_Light_NoActionBar
    }
}

/**
 * Process-scoped registry (lives inside `:sandbox`) managing the active loaded guest package,
 * its isolated ClassLoader, Resources, VirtualContextWrapper, Application, and Stub routing.
 */
object VirtualRuntimeRegistry {

    @Volatile
    var activeRuntime: LoadedGuestRuntime? = null
        private set

    private var stubToggle = 0

    private val stubClassNames = setOf(
        StubActivityP0::class.java.name,
        StubActivityP1::class.java.name,
        StubActivitySingleTop::class.java.name,
        StubActivitySingleTask::class.java.name
    )

    private val crashedActivities = java.util.Collections.newSetFromMap(
        java.util.WeakHashMap<android.app.Activity, Boolean>()
    )

    @Volatile
    private var lastCrashRecord: RecentGuestCrash? = null

    data class RecentGuestCrash(
        val packageName: String,
        val appName: String,
        val message: String,
        val timestampMs: Long
    )

    fun markActivityCrashed(activity: android.app.Activity) {
        synchronized(crashedActivities) {
            crashedActivities.add(activity)
        }
    }

    fun isActivityCrashed(activity: android.app.Activity?): Boolean {
        if (activity == null) return false
        synchronized(crashedActivities) {
            return crashedActivities.contains(activity)
        }
    }

    fun recordRecentCrash(packageName: String, appName: String, message: String) {
        lastCrashRecord = RecentGuestCrash(packageName, appName, message, System.currentTimeMillis())
    }

    fun recentCrashIfAny(maxAgeMs: Long = 5_000L): RecentGuestCrash? {
        val rec = lastCrashRecord ?: return null
        return if (System.currentTimeMillis() - rec.timestampMs <= maxAgeMs) rec else null
    }

    fun clearRecentCrash() {
        lastCrashRecord = null
    }

    fun isStubActivity(className: String): Boolean = className in stubClassNames

    fun belongsToGuestRuntime(activity: android.app.Activity?, runtime: LoadedGuestRuntime?): Boolean {
        if (activity == null || runtime == null) return false
        if (activity is BaseStubActivity || activity is VirtualContainerActivity || activity is SandboxCameraBridgeActivity) {
            return false
        }
        return activity.javaClass.classLoader === runtime.dexClassLoader ||
            activity.javaClass.name in runtime.appInfo.declaredActivities ||
            activity.javaClass.name.startsWith(runtime.appInfo.packageName)
    }

    fun loadPackage(
        hostContext: Context,
        profile: VirtualDeviceProfile,
        appInfo: VirtualAppInfo
    ): LoadedGuestRuntime {
        val current = activeRuntime
        if (current != null &&
            current.profile.id == profile.id &&
            current.appInfo.id == appInfo.id &&
            current.appInfo.apkPath == appInfo.apkPath
        ) {
            return current
        }

        // Clean up any previous guest services/receivers/providers before switching guest runtime
        VirtualServiceManager.stopAll()
        VirtualBroadcastRouter.clear()
        VirtualContentProviderHost.clear()

        val dataDir = File(appInfo.dataDir).apply { mkdirs() }
        val cacheDir = File(appInfo.cacheDir).apply { mkdirs() }
        val optDir = File(cacheDir, "oat").apply { mkdirs() }
        runCatching { File(dataDir, "last_crash.txt").delete() }

        val apkFile = File(appInfo.apkPath)
        require(apkFile.exists()) { "Installed APK missing at ${appInfo.apkPath}" }
        apkFile.setReadOnly()

        val nativeDir = appInfo.nativeLibDir.takeIf { it.isNotBlank() }?.let { File(it) }
        if (nativeDir != null && nativeDir.exists()) {
            nativeDir.listFiles { f -> f.isFile && f.name.endsWith(".so") }?.forEach { it.setReadOnly() }
        }

        // Include any split APKs stored alongside base.apk
        val splitApks = apkFile.parentFile?.listFiles { f ->
            f.isFile && f.name.endsWith(".apk") && f.name != apkFile.name
        }?.sortedBy { it.name }.orEmpty()
        splitApks.forEach { it.setReadOnly() }

        val dexPath = (listOf(apkFile) + splitApks).joinToString(File.pathSeparator) { it.absolutePath }

        // Wrap system ClassLoader with GuestFrameworkClassLoader so only allowlisted OEM shims
        // resolve from Droid Space without ever colliding with guest AndroidX/Kotlin classes.
        val frameworkParent = GuestFrameworkClassLoader(
            shimClassLoader = VirtualRuntimeRegistry::class.java.classLoader ?: ClassLoader.getSystemClassLoader(),
            systemParent = ClassLoader.getSystemClassLoader()
        )
        val dexClassLoader = DexClassLoader(
            dexPath,
            optDir.absolutePath,
            appInfo.nativeLibDir.takeIf { File(it).exists() },
            frameworkParent
        )

        val pkgFlags = PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            PackageManager.GET_PERMISSIONS or
            PackageManager.GET_META_DATA

        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                hostContext.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(pkgFlags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                hostContext.packageManager.getPackageArchiveInfo(apkFile.absolutePath, pkgFlags)
            }
        }.getOrNull()

        val splitPaths = splitApks.map { it.absolutePath }.toTypedArray()
        val guestAppInfo = (pkgInfo?.applicationInfo ?: ApplicationInfo()).apply {
            sourceDir = apkFile.absolutePath
            publicSourceDir = apkFile.absolutePath
            if (splitPaths.isNotEmpty()) {
                splitSourceDirs = splitPaths
                splitPublicSourceDirs = splitPaths
            }
            this.dataDir = dataDir.absolutePath
            nativeLibraryDir = appInfo.nativeLibDir
            packageName = appInfo.packageName
            if (targetSdkVersion == 0) targetSdkVersion = appInfo.targetSdk
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && minSdkVersion == 0) {
                minSdkVersion = appInfo.minSdk
            }
        }
        pkgInfo?.applicationInfo = guestAppInfo
        pkgInfo?.activities?.forEach {
            it.applicationInfo = guestAppInfo
            it.packageName = appInfo.packageName
        }
        pkgInfo?.providers?.forEach {
            it.applicationInfo = guestAppInfo
            it.packageName = appInfo.packageName
        }
        pkgInfo?.services?.forEach {
            it.applicationInfo = guestAppInfo
            it.packageName = appInfo.packageName
        }
        pkgInfo?.receivers?.forEach {
            it.applicationInfo = guestAppInfo
            it.packageName = appInfo.packageName
        }

        val guestResources = runCatching {
            hostContext.packageManager.getResourcesForApplication(guestAppInfo)
        }.getOrNull() ?: createFallbackResources(hostContext, apkFile, splitApks)

        DeviceIdentityVirtualizer.applyInSandboxProcess(profile)

        val appVirtualContext = VirtualContextWrapper(
            base = hostContext.applicationContext,
            profile = profile,
            appInfoModel = appInfo,
            virtualDataDir = dataDir,
            virtualCacheDir = cacheDir,
            guestClassLoader = dexClassLoader,
            guestResources = guestResources,
            guestAssets = guestResources?.assets,
            guestApplicationInfo = guestAppInfo,
            guestPackageInfo = pkgInfo
        )

        var guestApplication: Application? = null
        var guestApplicationStartupDegraded = false
        var providersRegistered = false
        val appClassName = appInfo.applicationClassName?.takeIf { it.isNotBlank() }
        if (appClassName != null) {
            try {
                val appClazz = dexClassLoader.loadClass(appClassName)
                val created = appClazz.getDeclaredConstructor().newInstance() as Application
                appVirtualContext.guestApplication = created
                val attachMethod = android.content.ContextWrapper::class.java
                    .getDeclaredMethod("attachBaseContext", Context::class.java)
                attachMethod.isAccessible = true
                attachMethod.invoke(created, appVirtualContext)
                // Match Android ActivityThread: ContentProviders initialize after attachBaseContext & before Application.onCreate
                VirtualContentProviderHost.registerManifestProviders(
                    guestContext = appVirtualContext,
                    providerSpecs = appInfo.declaredProviders,
                    classLoader = dexClassLoader,
                    parsedProviders = pkgInfo?.providers
                )
                providersRegistered = true
                created.onCreate()
                guestApplication = created
                recordVerification(
                    hostContext,
                    "guest_application_lifecycle",
                    CompatibilityStatus.WORKING,
                    "Executed $appClassName.attachBaseContext + onCreate() inside sandbox."
                )
            } catch (failure: Throwable) {
                if (!SamsungCameraStartupRecovery.shouldContinueWithoutApplicationOnCreate(
                        appInfo.packageName,
                        failure
                    )
                ) {
                    throw failure
                }

                // The Samsung Camera framework feature XML is not available on non-Samsung hosts.
                // Skip only this known failing Application startup hook and still try the declared
                // launcher Activity. The Activity may continue to report additional unsupported
                // Samsung framework dependencies; this is a recovery attempt, not an emulation.
                guestApplication = createDefaultGuestApplication(appVirtualContext)
                guestApplicationStartupDegraded = true
                val detail = "Skipped $appClassName.onCreate() after Samsung " +
                    "Camera reported an invalid/missing framework feature file. Attempting launcher " +
                    "Activity without guest Application initialization. Cause: ${failure.message}"
                recordVerification(
                    hostContext,
                    "guest_application_lifecycle",
                    CompatibilityStatus.PARTIALLY_WORKING,
                    detail
                )
            }
        } else {
            guestApplication = createDefaultGuestApplication(appVirtualContext)
        }

        if (!providersRegistered) {
            VirtualContentProviderHost.registerManifestProviders(
                guestContext = appVirtualContext,
                providerSpecs = appInfo.declaredProviders,
                classLoader = dexClassLoader,
                parsedProviders = pkgInfo?.providers
            )
        }

        val runtime = LoadedGuestRuntime(
            profile = profile,
            appInfo = appInfo,
            dexClassLoader = dexClassLoader,
            guestResources = guestResources,
            guestPackageInfo = pkgInfo,
            guestApplicationInfo = guestAppInfo,
            appVirtualContext = appVirtualContext,
            guestApplication = guestApplication,
            dataDir = dataDir,
            cacheDir = cacheDir,
            executionMode = if (guestApplicationStartupDegraded) {
                "SAMSUNG_APPLICATION_STARTUP_DEGRADED"
            } else {
                "PENDING"
            }
        )
        activeRuntime = runtime
        return runtime
    }

    private fun createDefaultGuestApplication(appVirtualContext: VirtualContextWrapper): Application {
        val app = Application()
        appVirtualContext.guestApplication = app
        runCatching {
            val attachMethod = android.content.ContextWrapper::class.java
                .getDeclaredMethod("attachBaseContext", Context::class.java)
            attachMethod.isAccessible = true
            attachMethod.invoke(app, appVirtualContext)
            app.onCreate()
        }
        return app
    }

    @Suppress("DEPRECATION")
    private fun createFallbackResources(
        hostContext: Context,
        apkFile: File,
        splitApks: List<File>
    ): Resources? = runCatching {
        val am = android.content.res.AssetManager::class.java.getDeclaredConstructor().newInstance()
        val addAssetPath = android.content.res.AssetManager::class.java.getDeclaredMethod("addAssetPath", String::class.java)
        addAssetPath.isAccessible = true
        addAssetPath.invoke(am, apkFile.absolutePath)
        splitApks.forEach { split -> addAssetPath.invoke(am, split.absolutePath) }
        val hostRes = hostContext.resources
        Resources(am, hostRes.displayMetrics, hostRes.configuration)
    }.getOrNull()

    fun rewriteGuestActivityIntent(caller: Context, rawIntent: Intent): Intent {
        val runtime = activeRuntime ?: return rawIntent
        val targetComp = rawIntent.component
        val targetClass = targetComp?.className

        val isInternalGuest = targetClass != null &&
            (targetComp.packageName == runtime.appInfo.packageName ||
                targetComp.packageName == caller.packageName ||
                targetClass in runtime.appInfo.declaredActivities)

        if (!isInternalGuest || isStubActivity(targetClass)) {
            return rawIntent
        }

        val actInfo = runtime.resolveActivityInfo(targetClass)
        val stubClass = when (actInfo?.launchMode) {
            android.content.pm.ActivityInfo.LAUNCH_SINGLE_TOP -> StubActivitySingleTop::class.java
            android.content.pm.ActivityInfo.LAUNCH_SINGLE_TASK,
            android.content.pm.ActivityInfo.LAUNCH_SINGLE_INSTANCE -> StubActivitySingleTask::class.java
            else -> nextStubClass()
        }
        return Intent(rawIntent).apply {
            component = ComponentName(caller.applicationContext.packageName, stubClass.name)
            putExtra(EXTRA_TARGET_ACTIVITY, targetClass)
        }
    }

    fun nextStubClass(): Class<*> {
        stubToggle = (stubToggle + 1) % 2
        return if (stubToggle == 0) StubActivityP0::class.java else StubActivityP1::class.java
    }

    fun createActivityVirtualContext(baseActivityContext: Context, runtime: LoadedGuestRuntime): VirtualContextWrapper {
        return VirtualContextWrapper(
            base = baseActivityContext,
            profile = runtime.profile,
            appInfoModel = runtime.appInfo,
            virtualDataDir = runtime.dataDir,
            virtualCacheDir = runtime.cacheDir,
            guestClassLoader = runtime.dexClassLoader,
            guestResources = runtime.guestResources,
            guestAssets = runtime.guestResources?.assets,
            guestApplicationInfo = runtime.guestApplicationInfo,
            guestPackageInfo = runtime.guestPackageInfo
        ).apply {
            guestApplication = runtime.guestApplication
        }
    }

    fun recordVerification(
        context: Context,
        key: String,
        status: CompatibilityStatus,
        detail: String
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                DroidSpaceDatabase.getInstance(context.applicationContext)
                    .verificationCheckDao()
                    .upsertCheck(
                        VerificationCheckEntity(
                            key = key,
                            status = status.name,
                            detail = detail,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
            }
        }
    }

    fun clearRuntime() {
        VirtualServiceManager.stopAll()
        VirtualBroadcastRouter.clear()
        VirtualContentProviderHost.clear()
        activeRuntime = null
    }

    const val EXTRA_TARGET_ACTIVITY = "ds_virtual_target_activity"
}
