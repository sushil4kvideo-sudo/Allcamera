package com.example.runtime

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ChangedPackages
import android.content.pm.FeatureInfo
import android.content.pm.InstrumentationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.PermissionGroupInfo
import android.content.pm.PermissionInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.pm.SharedLibraryInfo
import android.content.pm.VersionedPackage
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.UserHandle
import androidx.annotation.RequiresApi

/**
 * Virtualized PackageManager wrapper for guest contexts in `:sandbox`.
 *
 * Resolves metadata, component infos (Activity/Service/Receiver/Provider), PackageInfo,
 * ApplicationInfo, and launch intents for the guest APK without requiring the guest package
 * to be installed in the host OS PackageManagerService. Delegates all other queries to [base].
 */
@Suppress("OVERRIDE_DEPRECATION")
class VirtualPackageManager(
    private val base: PackageManager,
    private val guestPackageName: String,
    private val guestPackageInfo: PackageInfo?,
    private val guestAppInfo: ApplicationInfo?,
    private val guestResources: Resources?,
    private val launchActivity: String?,
    private val appName: String
) : PackageManager() {

    private fun isGuestPackage(packageName: String?): Boolean =
        packageName == guestPackageName

    private fun isGuestComponent(component: ComponentName?): Boolean =
        component != null && component.packageName == guestPackageName

    private fun matchesName(declared: String?, target: String): Boolean {
        if (declared.isNullOrBlank()) return false
        if (declared == target) return true
        val normalized = if (declared.startsWith(".")) "$guestPackageName$declared" else declared
        return normalized == target
    }

    private fun resolvedAppInfo(): ApplicationInfo {
        return guestAppInfo ?: ApplicationInfo().apply {
            packageName = guestPackageName
            name = guestPackageInfo?.applicationInfo?.name
            nonLocalizedLabel = appName
        }
    }

    private fun resolvedPackageInfo(): PackageInfo {
        return guestPackageInfo ?: PackageInfo().apply {
            packageName = guestPackageName
            versionName = "1.0"
            @Suppress("DEPRECATION")
            versionCode = 1
            applicationInfo = resolvedAppInfo()
        }
    }

    override fun getPackageInfo(packageName: String, flags: Int): PackageInfo {
        if (isGuestPackage(packageName)) return resolvedPackageInfo()
        return base.getPackageInfo(packageName, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getPackageInfo(packageName: String, flags: PackageInfoFlags): PackageInfo {
        if (isGuestPackage(packageName)) return resolvedPackageInfo()
        return base.getPackageInfo(packageName, flags)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun getPackageInfo(versionedPackage: VersionedPackage, flags: Int): PackageInfo {
        if (isGuestPackage(versionedPackage.packageName)) return resolvedPackageInfo()
        return base.getPackageInfo(versionedPackage, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getPackageInfo(versionedPackage: VersionedPackage, flags: PackageInfoFlags): PackageInfo {
        if (isGuestPackage(versionedPackage.packageName)) return resolvedPackageInfo()
        return base.getPackageInfo(versionedPackage, flags)
    }

    override fun currentToCanonicalPackageNames(packageNames: Array<out String>): Array<String> =
        base.currentToCanonicalPackageNames(packageNames)

    override fun canonicalToCurrentPackageNames(packageNames: Array<out String>): Array<String> =
        base.canonicalToCurrentPackageNames(packageNames)

    override fun getLaunchIntentForPackage(packageName: String): Intent? {
        if (isGuestPackage(packageName) && !launchActivity.isNullOrBlank()) {
            return Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName(guestPackageName, launchActivity)
            }
        }
        return base.getLaunchIntentForPackage(packageName)
    }

    override fun getLeanbackLaunchIntentForPackage(packageName: String): Intent? =
        base.getLeanbackLaunchIntentForPackage(packageName)

    override fun getPackageGids(packageName: String): IntArray =
        if (isGuestPackage(packageName)) intArrayOf() else base.getPackageGids(packageName)

    override fun getPackageGids(packageName: String, flags: Int): IntArray =
        if (isGuestPackage(packageName)) intArrayOf() else base.getPackageGids(packageName, flags)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getPackageGids(packageName: String, flags: PackageInfoFlags): IntArray =
        if (isGuestPackage(packageName)) intArrayOf() else (base.getPackageGids(packageName, flags) ?: intArrayOf())

    override fun getPackageUid(packageName: String, flags: Int): Int =
        if (isGuestPackage(packageName)) android.os.Process.myUid() else base.getPackageUid(packageName, flags)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getPackageUid(packageName: String, flags: PackageInfoFlags): Int =
        if (isGuestPackage(packageName)) android.os.Process.myUid() else base.getPackageUid(packageName, flags)

    override fun getPermissionInfo(permName: String, flags: Int): PermissionInfo =
        base.getPermissionInfo(permName, flags)

    override fun queryPermissionsByGroup(permissionGroup: String?, flags: Int): MutableList<PermissionInfo> =
        base.queryPermissionsByGroup(permissionGroup, flags)

    override fun getPermissionGroupInfo(groupName: String, flags: Int): PermissionGroupInfo =
        base.getPermissionGroupInfo(groupName, flags)

    override fun getAllPermissionGroups(flags: Int): MutableList<PermissionGroupInfo> =
        base.getAllPermissionGroups(flags)

    override fun getApplicationInfo(packageName: String, flags: Int): ApplicationInfo {
        if (isGuestPackage(packageName)) return resolvedAppInfo()
        return base.getApplicationInfo(packageName, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getApplicationInfo(packageName: String, flags: ApplicationInfoFlags): ApplicationInfo {
        if (isGuestPackage(packageName)) return resolvedAppInfo()
        return base.getApplicationInfo(packageName, flags)
    }

    override fun getActivityInfo(component: ComponentName, flags: Int): ActivityInfo {
        if (isGuestComponent(component)) {
            return guestPackageInfo?.activities?.firstOrNull {
                matchesName(it.name, component.className) || matchesName(it.targetActivity, component.className)
            } ?: ActivityInfo().apply {
                packageName = guestPackageName
                name = component.className
                applicationInfo = resolvedAppInfo()
            }
        }
        return base.getActivityInfo(component, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getActivityInfo(component: ComponentName, flags: ComponentInfoFlags): ActivityInfo {
        if (isGuestComponent(component)) {
            return getActivityInfo(component, flags.value.toInt())
        }
        return base.getActivityInfo(component, flags)
    }

    override fun getReceiverInfo(component: ComponentName, flags: Int): ActivityInfo {
        if (isGuestComponent(component)) {
            return guestPackageInfo?.receivers?.firstOrNull { matchesName(it.name, component.className) }
                ?: ActivityInfo().apply {
                    packageName = guestPackageName
                    name = component.className
                    applicationInfo = resolvedAppInfo()
                }
        }
        return base.getReceiverInfo(component, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getReceiverInfo(component: ComponentName, flags: ComponentInfoFlags): ActivityInfo {
        if (isGuestComponent(component)) {
            return getReceiverInfo(component, flags.value.toInt())
        }
        return base.getReceiverInfo(component, flags)
    }

    override fun getServiceInfo(component: ComponentName, flags: Int): ServiceInfo {
        if (isGuestComponent(component)) {
            return guestPackageInfo?.services?.firstOrNull { matchesName(it.name, component.className) }
                ?: ServiceInfo().apply {
                    packageName = guestPackageName
                    name = component.className
                    applicationInfo = resolvedAppInfo()
                }
        }
        return base.getServiceInfo(component, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getServiceInfo(component: ComponentName, flags: ComponentInfoFlags): ServiceInfo {
        if (isGuestComponent(component)) {
            return getServiceInfo(component, flags.value.toInt())
        }
        return base.getServiceInfo(component, flags)
    }

    override fun getProviderInfo(component: ComponentName, flags: Int): ProviderInfo {
        if (isGuestComponent(component)) {
            return guestPackageInfo?.providers?.firstOrNull { matchesName(it.name, component.className) }
                ?: ProviderInfo().apply {
                    packageName = guestPackageName
                    name = component.className
                    applicationInfo = resolvedAppInfo()
                }
        }
        return base.getProviderInfo(component, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun getProviderInfo(component: ComponentName, flags: ComponentInfoFlags): ProviderInfo {
        if (isGuestComponent(component)) {
            return getProviderInfo(component, flags.value.toInt())
        }
        return base.getProviderInfo(component, flags)
    }

    override fun getInstalledPackages(flags: Int): MutableList<PackageInfo> =
        base.getInstalledPackages(flags)

    override fun getPackagesHoldingPermissions(permissions: Array<out String>, flags: Int): MutableList<PackageInfo> =
        base.getPackagesHoldingPermissions(permissions, flags)

    override fun checkPermission(permName: String, packageName: String): Int =
        base.checkPermission(permName, if (isGuestPackage(packageName)) "com.droidspace.platform" else packageName)

    override fun isPermissionRevokedByPolicy(permName: String, packageName: String): Boolean =
        base.isPermissionRevokedByPolicy(permName, packageName)

    override fun addPermission(info: PermissionInfo): Boolean = base.addPermission(info)
    override fun addPermissionAsync(info: PermissionInfo): Boolean = base.addPermissionAsync(info)
    override fun removePermission(permName: String) = base.removePermission(permName)

    override fun checkSignatures(packageName1: String, packageName2: String): Int =
        base.checkSignatures(packageName1, packageName2)

    override fun checkSignatures(uid1: Int, uid2: Int): Int =
        base.checkSignatures(uid1, uid2)

    override fun getPackagesForUid(uid: Int): Array<String>? = base.getPackagesForUid(uid)
    override fun getNameForUid(uid: Int): String? = base.getNameForUid(uid)

    override fun getInstalledApplications(flags: Int): MutableList<ApplicationInfo> =
        base.getInstalledApplications(flags)

    @RequiresApi(Build.VERSION_CODES.O)
    override fun isInstantApp(): Boolean = false

    @RequiresApi(Build.VERSION_CODES.O)
    override fun isInstantApp(packageName: String): Boolean = false

    @RequiresApi(Build.VERSION_CODES.O)
    override fun getInstantAppCookieMaxBytes(): Int = base.instantAppCookieMaxBytes

    @RequiresApi(Build.VERSION_CODES.O)
    override fun getInstantAppCookie(): ByteArray = byteArrayOf()

    @RequiresApi(Build.VERSION_CODES.O)
    override fun clearInstantAppCookie() = Unit

    @RequiresApi(Build.VERSION_CODES.O)
    override fun updateInstantAppCookie(cookie: ByteArray?) = Unit

    override fun getSystemSharedLibraryNames(): Array<String>? = base.systemSharedLibraryNames

    @RequiresApi(Build.VERSION_CODES.O)
    override fun getSharedLibraries(flags: Int): MutableList<SharedLibraryInfo> =
        base.getSharedLibraries(flags)

    @RequiresApi(Build.VERSION_CODES.O)
    override fun getChangedPackages(sequenceNumber: Int): ChangedPackages? =
        base.getChangedPackages(sequenceNumber)

    override fun getSystemAvailableFeatures(): Array<FeatureInfo> = base.systemAvailableFeatures
    override fun hasSystemFeature(featureName: String): Boolean = base.hasSystemFeature(featureName)
    override fun hasSystemFeature(featureName: String, version: Int): Boolean =
        base.hasSystemFeature(featureName, version)

    override fun resolveActivity(intent: Intent, flags: Int): ResolveInfo? {
        val comp = intent.component
        if (isGuestComponent(comp) ||
            (intent.`package` == guestPackageName && intent.action == Intent.ACTION_MAIN && !launchActivity.isNullOrBlank())
        ) {
            val targetClass = comp?.className ?: launchActivity ?: return null
            val actInfo = getActivityInfo(ComponentName(guestPackageName, targetClass), flags)
            return ResolveInfo().apply { activityInfo = actInfo }
        }
        return base.resolveActivity(intent, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun resolveActivity(intent: Intent, flags: ResolveInfoFlags): ResolveInfo? =
        resolveActivity(intent, flags.value.toInt())

    override fun queryIntentActivities(intent: Intent, flags: Int): MutableList<ResolveInfo> {
        val comp = intent.component
        if (isGuestComponent(comp) || intent.`package` == guestPackageName) {
            val resolved = resolveActivity(intent, flags)
            if (resolved != null) return mutableListOf(resolved)
        }
        return base.queryIntentActivities(intent, flags)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun queryIntentActivities(intent: Intent, flags: ResolveInfoFlags): MutableList<ResolveInfo> =
        queryIntentActivities(intent, flags.value.toInt())

    override fun queryIntentActivityOptions(
        caller: ComponentName?,
        specifics: Array<out Intent>?,
        intent: Intent,
        flags: Int
    ): MutableList<ResolveInfo> = base.queryIntentActivityOptions(caller, specifics, intent, flags)

    override fun queryBroadcastReceivers(intent: Intent, flags: Int): MutableList<ResolveInfo> =
        base.queryBroadcastReceivers(intent, flags)

    override fun resolveService(intent: Intent, flags: Int): ResolveInfo? =
        base.resolveService(intent, flags)

    override fun queryIntentServices(intent: Intent, flags: Int): MutableList<ResolveInfo> =
        base.queryIntentServices(intent, flags)

    override fun queryIntentContentProviders(intent: Intent, flags: Int): MutableList<ResolveInfo> =
        base.queryIntentContentProviders(intent, flags)

    override fun resolveContentProvider(authority: String, flags: Int): ProviderInfo? {
        val match = guestPackageInfo?.providers?.firstOrNull {
            it.authority?.split(';')?.contains(authority) == true
        }
        if (match != null) return match
        return base.resolveContentProvider(authority, flags)
    }

    override fun queryContentProviders(processName: String?, uid: Int, flags: Int): MutableList<ProviderInfo> =
        base.queryContentProviders(processName, uid, flags)

    override fun getInstrumentationInfo(className: ComponentName, flags: Int): InstrumentationInfo =
        base.getInstrumentationInfo(className, flags)

    override fun queryInstrumentation(targetPackage: String, flags: Int): MutableList<InstrumentationInfo> =
        base.queryInstrumentation(targetPackage, flags)

    override fun getDrawable(packageName: String, resid: Int, appInfo: ApplicationInfo?): Drawable? {
        val res = guestResources
        if (isGuestPackage(packageName) && res != null) {
            return runCatching { res.getDrawable(resid, null) }.getOrNull()
        }
        return base.getDrawable(packageName, resid, appInfo)
    }

    override fun getActivityIcon(activityName: ComponentName): Drawable {
        if (isGuestComponent(activityName)) return getApplicationIcon(resolvedAppInfo())
        return base.getActivityIcon(activityName)
    }

    override fun getActivityIcon(intent: Intent): Drawable {
        val comp = intent.component
        if (isGuestComponent(comp)) return getApplicationIcon(resolvedAppInfo())
        return base.getActivityIcon(intent)
    }

    override fun getActivityBanner(activityName: ComponentName): Drawable? =
        if (isGuestComponent(activityName)) null else base.getActivityBanner(activityName)

    override fun getActivityBanner(intent: Intent): Drawable? =
        if (isGuestComponent(intent.component)) null else base.getActivityBanner(intent)

    override fun getDefaultActivityIcon(): Drawable = base.defaultActivityIcon

    override fun getApplicationIcon(info: ApplicationInfo): Drawable {
        val res = guestResources
        if (isGuestPackage(info.packageName) && res != null && info.icon != 0) {
            runCatching { res.getDrawable(info.icon, null) }.getOrNull()?.let { return it }
        }
        return runCatching { base.getApplicationIcon(info) }.getOrElse { base.defaultActivityIcon }
    }

    override fun getApplicationIcon(packageName: String): Drawable {
        if (isGuestPackage(packageName)) return getApplicationIcon(resolvedAppInfo())
        return base.getApplicationIcon(packageName)
    }

    override fun getApplicationBanner(info: ApplicationInfo): Drawable? = base.getApplicationBanner(info)
    override fun getApplicationBanner(packageName: String): Drawable? = base.getApplicationBanner(packageName)
    override fun getActivityLogo(activityName: ComponentName): Drawable? = base.getActivityLogo(activityName)
    override fun getActivityLogo(intent: Intent): Drawable? = base.getActivityLogo(intent)
    override fun getApplicationLogo(info: ApplicationInfo): Drawable? = base.getApplicationLogo(info)
    override fun getApplicationLogo(packageName: String): Drawable? = base.getApplicationLogo(packageName)

    override fun getUserBadgedIcon(drawable: Drawable, user: UserHandle): Drawable =
        base.getUserBadgedIcon(drawable, user)

    override fun getUserBadgedDrawableForDensity(
        drawable: Drawable,
        user: UserHandle,
        badgeLocation: Rect?,
        badgeDensity: Int
    ): Drawable = base.getUserBadgedDrawableForDensity(drawable, user, badgeLocation, badgeDensity)

    override fun getUserBadgedLabel(label: CharSequence, user: UserHandle): CharSequence =
        base.getUserBadgedLabel(label, user)

    override fun getText(packageName: String, resid: Int, appInfo: ApplicationInfo?): CharSequence? {
        val res = guestResources
        if (isGuestPackage(packageName) && res != null) {
            return runCatching { res.getText(resid) }.getOrNull()
        }
        return base.getText(packageName, resid, appInfo)
    }

    override fun getXml(packageName: String, resid: Int, appInfo: ApplicationInfo?): XmlResourceParser? {
        val res = guestResources
        if (isGuestPackage(packageName) && res != null) {
            return runCatching { res.getXml(resid) }.getOrNull()
        }
        return base.getXml(packageName, resid, appInfo)
    }

    override fun getApplicationLabel(info: ApplicationInfo): CharSequence {
        if (isGuestPackage(info.packageName)) {
            val res = guestResources
            if (res != null && info.labelRes != 0) {
                runCatching { res.getText(info.labelRes) }.getOrNull()?.let { return it }
            }
            return info.nonLocalizedLabel ?: appName
        }
        return base.getApplicationLabel(info)
    }

    override fun getResourcesForActivity(activityName: ComponentName): Resources {
        if (isGuestComponent(activityName) && guestResources != null) return guestResources
        return base.getResourcesForActivity(activityName)
    }

    override fun getResourcesForApplication(app: ApplicationInfo): Resources {
        if (isGuestPackage(app.packageName) && guestResources != null) return guestResources
        return base.getResourcesForApplication(app)
    }

    override fun getResourcesForApplication(packageName: String): Resources {
        if (isGuestPackage(packageName) && guestResources != null) return guestResources
        return base.getResourcesForApplication(packageName)
    }

    override fun verifyPendingInstall(id: Int, verificationCode: Int) =
        base.verifyPendingInstall(id, verificationCode)

    override fun extendVerificationTimeout(id: Int, verificationCodeAtTimeout: Int, millisecondsToDelay: Long) =
        base.extendVerificationTimeout(id, verificationCodeAtTimeout, millisecondsToDelay)

    override fun setInstallerPackageName(targetPackage: String, installerPackageName: String?) =
        base.setInstallerPackageName(targetPackage, installerPackageName)

    override fun getInstallerPackageName(packageName: String): String? =
        if (isGuestPackage(packageName)) "com.droidspace.platform" else base.getInstallerPackageName(packageName)

    override fun addPackageToPreferred(packageName: String) = base.addPackageToPreferred(packageName)
    override fun removePackageFromPreferred(packageName: String) = base.removePackageFromPreferred(packageName)
    override fun getPreferredPackages(flags: Int): MutableList<PackageInfo> = base.getPreferredPackages(flags)

    override fun addPreferredActivity(
        filter: IntentFilter,
        match: Int,
        set: Array<out ComponentName>?,
        activity: ComponentName
    ) = base.addPreferredActivity(filter, match, set, activity)

    override fun clearPackagePreferredActivities(packageName: String) =
        base.clearPackagePreferredActivities(packageName)

    override fun getPreferredActivities(
        outFilters: MutableList<IntentFilter>,
        outActivities: MutableList<ComponentName>,
        packageName: String?
    ): Int = base.getPreferredActivities(outFilters, outActivities, packageName)

    override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) {
        if (!isGuestComponent(componentName)) base.setComponentEnabledSetting(componentName, newState, flags)
    }

    override fun getComponentEnabledSetting(componentName: ComponentName): Int {
        if (isGuestComponent(componentName)) return COMPONENT_ENABLED_STATE_ENABLED
        return base.getComponentEnabledSetting(componentName)
    }

    override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) {
        if (!isGuestPackage(packageName)) base.setApplicationEnabledSetting(packageName, newState, flags)
    }

    override fun getApplicationEnabledSetting(packageName: String): Int {
        if (isGuestPackage(packageName)) return COMPONENT_ENABLED_STATE_ENABLED
        return base.getApplicationEnabledSetting(packageName)
    }

    override fun isSafeMode(): Boolean = base.isSafeMode

    @RequiresApi(Build.VERSION_CODES.O)
    override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) {
        if (!isGuestPackage(packageName)) base.setApplicationCategoryHint(packageName, categoryHint)
    }

    override fun getPackageInstaller(): PackageInstaller = base.packageInstaller

    @RequiresApi(Build.VERSION_CODES.O)
    override fun canRequestPackageInstalls(): Boolean = base.canRequestPackageInstalls()
}
