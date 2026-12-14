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
    val guestApplicationInfo: ApplicationInfo?,
    val appVirtualContext: VirtualContextWrapper,
    val guestApplication: Application?,
    val dataDir: File,
    val cacheDir: File,
    var instrumentationActive: Boolean = false,
    var executionMode: String = "PENDING"
)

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

    fun isStubActivity(className: String): Boolean = className in stubClassNames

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

        val apkFile = File(appInfo.apkPath)
        require(apkFile.exists()) { "Installed APK missing at ${appInfo.apkPath}" }
        apkFile.setReadOnly()

        // Include any split APKs stored alongside base.apk
        val splitApks = apkFile.parentFile?.listFiles { f ->
            f.isFile && f.name.endsWith(".apk") && f.name != apkFile.name
        }?.sortedBy { it.name }.orEmpty()
        splitApks.forEach { it.setReadOnly() }

        val dexPath = (listOf(apkFile) + splitApks).joinToString(File.pathSeparator) { it.absolutePath }

        // Use system/boot ClassLoader parent so guest Kotlin/AndroidX classes never collide with host APK!
        val dexClassLoader = DexClassLoader(
            dexPath,
            optDir.absolutePath,
            appInfo.nativeLibDir.takeIf { File(it).exists() },
            ClassLoader.getSystemClassLoader()
        )

        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                hostContext.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                hostContext.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
        }.getOrNull()

        val guestAppInfo = pkgInfo?.applicationInfo?.apply {
            sourceDir = apkFile.absolutePath
            publicSourceDir = apkFile.absolutePath
            dataDir.absolutePath.let { this.dataDir = it }
            nativeLibraryDir = appInfo.nativeLibDir
            packageName = appInfo.packageName
        }

        val guestResources = runCatching {
            guestAppInfo?.let { hostContext.packageManager.getResourcesForApplication(it) }
        }.getOrNull()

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
            guestApplicationInfo = guestAppInfo
        )

        var guestApplication: Application? = null
        var guestApplicationStartupDegraded = false
        if (!appInfo.applicationClassName.isNullOrBlank()) {
            try {
                val appClazz = dexClassLoader.loadClass(appInfo.applicationClassName)
                val created = appClazz.getDeclaredConstructor().newInstance() as Application
                val attachMethod = android.content.ContextWrapper::class.java
                    .getDeclaredMethod("attachBaseContext", Context::class.java)
                attachMethod.isAccessible = true
                attachMethod.invoke(created, appVirtualContext)
                created.onCreate()
                guestApplication = created
                recordVerification(
                    hostContext,
                    "guest_application_lifecycle",
                    CompatibilityStatus.WORKING,
                    "Executed ${appInfo.applicationClassName}.attachBaseContext + onCreate() inside sandbox."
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
                guestApplication = null
                guestApplicationStartupDegraded = true
                val detail = "Skipped ${appInfo.applicationClassName}.onCreate() after Samsung " +
                    "Camera reported an invalid/missing framework feature file. Attempting launcher " +
                    "Activity without guest Application initialization. Cause: ${failure.message}"
                recordVerification(
                    hostContext,
                    "guest_application_lifecycle",
                    CompatibilityStatus.PARTIALLY_WORKING,
                    detail
                )
            }
        }

        VirtualContentProviderHost.registerManifestProviders(
            guestContext = appVirtualContext,
            providerSpecs = appInfo.declaredProviders,
            classLoader = dexClassLoader
        )

        val runtime = LoadedGuestRuntime(
            profile = profile,
            appInfo = appInfo,
            dexClassLoader = dexClassLoader,
            guestResources = guestResources,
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

        val stubClass = nextStubClass()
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
            guestApplicationInfo = runtime.guestApplicationInfo
        )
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
