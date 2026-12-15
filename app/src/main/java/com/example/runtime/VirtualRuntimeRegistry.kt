package com.example.runtime

import android.app.Application
import android.app.AppComponentFactory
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
    val hostPackageName: String,
    val guestComponentFactory: AppComponentFactory? = null,
    var instrumentationActive: Boolean = false,
    var executionMode: String = "PENDING"
) {
    fun resolveGuestActivityClass(requestedClass: String?): String? =
        GuestActivityResolver.resolveRequestedActivity(
            packageName = appInfo.packageName,
            requestedClass = requestedClass,
            persistedDeclarations = appInfo.declaredActivities,
            packageManagerActivities = guestPackageInfo?.activities
        )

    fun resolveGuestLaunchActivity(): String? =
        GuestActivityResolver.resolveLaunchActivity(
            packageName = appInfo.packageName,
            preferredClass = appInfo.launchActivity,
            persistedDeclarations = appInfo.declaredActivities,
            packageManagerActivities = guestPackageInfo?.activities
        )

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
        // Samsung Camera is deliberately not initialized through the guest ClassLoader. The
        // VirtualContainerActivity must hand off to the OEM-installed host package instead.
        if (SamsungCameraStartupRecovery.isSamsungCameraPackage(appInfo.packageName)) {
            val detail = "The original Samsung Camera package must run through the OEM-installed host app; " +
                "loading its imported APK inside the generic guest process is unsupported. Camera2 fallback is disabled."
            recordVerification(
                hostContext,
                "samsung_camera_preflight",
                CompatibilityStatus.UNSUPPORTED,
                detail
            )
            throw SamsungCameraUnsupportedHostException(detail)
        }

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

        // Validate persisted launch metadata against the APK's actual Activity declarations.
        // Older app rows may carry a host class; never pass that class to the guest DexClassLoader.
        val repairedLaunchActivity = GuestActivityResolver.resolveLaunchActivity(
            packageName = appInfo.packageName,
            preferredClass = appInfo.launchActivity,
            persistedDeclarations = appInfo.declaredActivities,
            packageManagerActivities = pkgInfo?.activities
        )
        if (repairedLaunchActivity.isNullOrBlank()) {
            throw IllegalStateException(
                "APK " + appInfo.packageName + " has no loadable Activity in its own manifest. " +
                    "Saved launchActivity=" + appInfo.launchActivity +
                    "; manifest Activities=" + appInfo.declaredActivities.joinToString()
            )
        }
        val runtimeAppInfo = appInfo.copy(launchActivity = repairedLaunchActivity)
        if (runtimeAppInfo.launchActivity != appInfo.launchActivity) {
            recordVerification(
                hostContext,
                "guest_activity_target",
                CompatibilityStatus.PARTIALLY_WORKING,
                "Repaired stale/invalid launch Activity '" + appInfo.launchActivity + "' to '" +
                    repairedLaunchActivity + "' using the installed APK manifest. Host Activities are never loaded from a guest APK."
            )
        } else {
            recordVerification(
                hostContext,
                "guest_activity_target",
                CompatibilityStatus.WORKING,
                "Launch Activity '" + repairedLaunchActivity + "' belongs to " +
                    appInfo.packageName + " and is declared by its APK."
            )
        }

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
        // Honor android:appComponentFactory for AndroidX/custom component wrappers.
        val guestComponentFactory = GuestAppComponentFactory.load(dexClassLoader, guestAppInfo)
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
            appInfoModel = runtimeAppInfo,
            virtualDataDir = dataDir,
            virtualCacheDir = cacheDir,
            guestClassLoader = dexClassLoader,
            guestResources = guestResources,
            guestAssets = guestResources?.assets,
            guestApplicationInfo = guestAppInfo,
            guestPackageInfo = pkgInfo,
            guestComponentFactory = guestComponentFactory
        )

        val appClassName = appInfo.applicationClassName?.takeIf { it.isNotBlank() }
            ?: Application::class.java.name
        val createdApplication = GuestAppComponentFactory.instantiateApplication(
            factory = guestComponentFactory,
            classLoader = dexClassLoader,
            className = appClassName
        )

        appVirtualContext.guestApplication = createdApplication
        val attachMethod = android.content.ContextWrapper::class.java
            .getDeclaredMethod("attachBaseContext", Context::class.java)
        attachMethod.isAccessible = true
        attachMethod.invoke(createdApplication, appVirtualContext)

        // Android initializes manifest providers after Application.attachBaseContext and before onCreate.
        // Do not set success state until every provider has completed attachInfo() successfully.
        val providerResult = VirtualContentProviderHost.registerManifestProviders(
            guestContext = appVirtualContext,
            providerSpecs = appInfo.declaredProviders,
            classLoader = dexClassLoader,
            parsedProviders = pkgInfo?.providers
        )
        if (!providerResult.allSucceeded) {
            val detail = providerResult.toDiagnosticString()
            runCatching { File(dataDir, "provider_errors.txt").writeText(detail) }
            recordVerification(
                hostContext,
                "guest_content_providers",
                CompatibilityStatus.UNSUPPORTED,
                detail
            )
            throw ProviderInitializationException(providerResult)
        }

        recordVerification(
            hostContext,
            "guest_content_providers",
            CompatibilityStatus.WORKING,
            "Initialized ${providerResult.successfulProviders.size} manifest ContentProvider(s)."
        )

        // Guest Application.onCreate must not run until all declared providers have attached.
        createdApplication.onCreate()
        val guestApplication: Application = createdApplication
        recordVerification(
            hostContext,
            "guest_application_lifecycle",
            CompatibilityStatus.WORKING,
            "Executed ${appClassName ?: "default Application"}.attachBaseContext + onCreate() inside sandbox."
        )

        val runtime = LoadedGuestRuntime(
            profile = profile,
            appInfo = runtimeAppInfo,
            dexClassLoader = dexClassLoader,
            guestResources = guestResources,
            guestPackageInfo = pkgInfo,
            guestApplicationInfo = guestAppInfo,
            appVirtualContext = appVirtualContext,
            guestApplication = guestApplication,
            dataDir = dataDir,
            cacheDir = cacheDir,
            hostPackageName = hostContext.applicationContext.packageName,
            guestComponentFactory = guestComponentFactory
        )
        activeRuntime = runtime
        return runtime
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

        // Do not classify a host Activity as guest just because caller.getPackageName() leaked
        // the host package. Only explicit guest-package components or manifest guest classes route.
        val isInternalGuest = targetClass != null &&
            (targetComp.packageName == runtime.appInfo.packageName ||
                runtime.resolveGuestActivityClass(targetClass) != null)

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
            component = ComponentName(runtime.hostPackageName, stubClass.name)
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
            guestPackageInfo = runtime.guestPackageInfo,
            guestComponentFactory = runtime.guestComponentFactory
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
    const val EXTRA_GUEST_LAUNCH_INTENT = "ds_guest_original_launch_intent"
}
