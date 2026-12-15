package com.example

import android.Manifest
import android.app.Application
import android.app.AppComponentFactory
import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.IBinder
import androidx.test.core.app.ApplicationProvider
import com.example.backup.BackupRestoreManager
import com.example.core.data.DroidSpaceDatabase
import com.example.core.data.DroidSpaceRepository
import com.example.core.data.VirtualPermissionEntity
import com.example.core.data.toDomain
import com.example.core.data.toEntity
import com.example.core.model.ApkCompatibilityVerdict
import com.example.core.model.CompatibilityStatus
import com.example.core.model.VirtualAppInfo
import com.example.packagemanager.ApkParser
import com.example.profilemanager.DeviceIdentityVirtualizer
import com.example.profilemanager.DeviceProfilePresets
import com.example.runtime.StubActivityP0
import com.example.runtime.StubActivityP1
import com.example.runtime.SamsungCameraStartupRecovery
import com.example.runtime.VirtualContainerActivity
import com.example.runtime.VirtualBroadcastRouter
import com.example.runtime.VirtualContentProviderHost
import com.example.runtime.VirtualContextWrapper
import com.example.runtime.GuestActivityIntentMapper
import com.example.runtime.GuestAppComponentFactory
import com.example.runtime.GuestActivityResolver
import com.example.runtime.VirtualRuntimeRegistry
import com.example.runtime.VirtualServiceManager
import com.example.runtime.VirtualSharedPreferences
import com.example.security.PermissionSandboxManager
import com.example.security.PermissionTier
import com.example.storage.VirtualStorageManager
import com.example.ui.DroidSpaceViewModel
import com.example.virtualization.AvfBackendProbe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DroidSpaceCoreTest {

    @After
    fun tearDown() {
        VirtualRuntimeRegistry.clearRuntime()
        VirtualSharedPreferences.clearCache()
    }

    @Test
    fun `storage isolation separates devices slots and blocks path traversal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val profiles = DeviceProfilePresets.defaultSeedProfiles()
        val samsung = profiles[0]
        val pixel = profiles[1]

        storage.ensureDeviceLayout(samsung)
        storage.ensureDeviceLayout(pixel)

        assertTrue(storage.verifyCrossDeviceIsolation(samsung.storageFolderName, pixel.storageFolderName))

        val samsungSlot1 = storage.appDataDir(samsung.storageFolderName, "com.test.app", 1).apply { mkdirs() }
        val samsungSlot2 = storage.appDataDir(samsung.storageFolderName, "com.test.app", 2).apply { mkdirs() }
        val pixelSlot1 = storage.appDataDir(pixel.storageFolderName, "com.test.app", 1).apply { mkdirs() }

        File(samsungSlot1, "secret.txt").writeText("samsung_slot1_only")
        assertFalse(File(samsungSlot2, "secret.txt").exists())
        assertFalse(File(pixelSlot1, "secret.txt").exists())

        val usage = storage.getUsage(samsung)
        assertTrue(usage.dataBytes >= "samsung_slot1_only".length)
        assertTrue(storage.isWithinQuota(samsung, 1024L))

        val blocked = runCatching { storage.resolveSafeChild(samsungSlot1, "../../escape.txt") }
        assertTrue(blocked.isFailure)
    }

    @Test
    fun `virtual shared preferences isolate across devices and slots with zero host leakage`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val profiles = DeviceProfilePresets.defaultSeedProfiles()
        val deviceA = profiles[0]
        val deviceB = profiles[1]

        val ctxA1 = createTestVirtualContext(context, storage, deviceA, "com.test.prefs", 1)
        val ctxA2 = createTestVirtualContext(context, storage, deviceA, "com.test.prefs", 2)
        val ctxB1 = createTestVirtualContext(context, storage, deviceB, "com.test.prefs", 1)

        assertTrue(ctxA1.getSharedPreferences("auth", Context.MODE_PRIVATE).edit().putString("user", "alice").commit())
        assertTrue(ctxA2.getSharedPreferences("auth", Context.MODE_PRIVATE).edit().putString("user", "bob").commit())
        assertTrue(ctxB1.getSharedPreferences("auth", Context.MODE_PRIVATE).edit().putString("user", "charlie").commit())

        assertEquals("alice", ctxA1.getSharedPreferences("auth", Context.MODE_PRIVATE).getString("user", null))
        assertEquals("bob", ctxA2.getSharedPreferences("auth", Context.MODE_PRIVATE).getString("user", null))
        assertEquals("charlie", ctxB1.getSharedPreferences("auth", Context.MODE_PRIVATE).getString("user", null))

        // Host SharedPreferences must NOT receive any virtual guest keys
        val hostPrefs = context.getSharedPreferences("auth", Context.MODE_PRIVATE)
        assertFalse(hostPrefs.contains("user"))
    }

    @Test
    fun `virtual context redirects files cache databases and blocks path traversal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val vCtx = createTestVirtualContext(context, storage, profile, "com.example.guest", 1)

        assertEquals("com.example.guest", vCtx.packageName)
        assertTrue(vCtx.filesDir.absolutePath.contains(profile.storageFolderName))
        assertTrue(vCtx.getDatabasePath("guest.db").parentFile!!.absolutePath.contains(profile.storageFolderName))
        assertEquals(profile.densityDpi, vCtx.virtualDisplayConfiguration().densityDpi)

        vCtx.openFileOutput("hello.txt", Context.MODE_PRIVATE).use {
            it.write("sandbox-io-ok".toByteArray())
        }
        val read = vCtx.openFileInput("hello.txt").bufferedReader().readText()
        assertEquals("sandbox-io-ok", read)
        assertTrue(vCtx.fileList().contains("hello.txt"))

        val db = vCtx.openOrCreateDatabase("notes.db", Context.MODE_PRIVATE, null)
        db.execSQL("CREATE TABLE IF NOT EXISTS t(id INTEGER PRIMARY KEY, v TEXT)")
        db.execSQL("INSERT INTO t(v) VALUES('isolated-sqlite')")
        db.rawQuery("SELECT v FROM t", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("isolated-sqlite", cursor.getString(0))
        }
        db.close()
        assertTrue(vCtx.databaseList().contains("notes.db"))
    }

    @Test
    fun `permission sandbox defaults dangerous permissions to denied and enforces host plus sandbox grant`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = DroidSpaceDatabase.getInstance(context)
        val permDao = db.virtualPermissionDao()
        val mgr = PermissionSandboxManager(context)
        val storage = VirtualStorageManager(context)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()

        assertEquals(PermissionTier.NORMAL_INSTALL_TIME, mgr.classifyPermission(Manifest.permission.VIBRATE))
        assertEquals(PermissionTier.RUNTIME_DANGEROUS, mgr.classifyPermission(Manifest.permission.CAMERA))
        assertEquals(PermissionTier.PRIVILEGED_UNAVAILABLE, mgr.classifyPermission("android.permission.MANAGE_VIRTUAL_MACHINE"))

        assertTrue(mgr.defaultGrantStateForInstall(Manifest.permission.VIBRATE))
        assertFalse(mgr.defaultGrantStateForInstall(Manifest.permission.CAMERA))
        assertFalse(mgr.defaultGrantStateForInstall("android.permission.MANAGE_VIRTUAL_MACHINE"))

        // Attempting to grant a privileged permission must return false
        assertFalse(mgr.grantInSandbox(permDao, profile.id, "com.test.perm", "android.permission.MANAGE_VIRTUAL_MACHINE"))

        val vCtx = createTestVirtualContext(context, storage, profile, "com.test.perm", 1)

        // Ensure CAMERA defaults to DENIED even before toggling
        permDao.upsertPermission(VirtualPermissionEntity(profile.id, "com.test.perm", Manifest.permission.CAMERA, false))
        assertEquals(PackageManager.PERMISSION_DENIED, vCtx.checkSelfPermission(Manifest.permission.CAMERA))

        // Grant only on sandbox Room -> still DENIED because host OS doesn't have CAMERA granted
        mgr.grantInSandbox(permDao, profile.id, "com.test.perm", Manifest.permission.CAMERA)
        shadowOf(context.applicationContext as Application).denyPermissions(Manifest.permission.CAMERA)
        assertEquals(PackageManager.PERMISSION_DENIED, vCtx.checkSelfPermission(Manifest.permission.CAMERA))

        // Calling getSystemService(CAMERA_SERVICE) while denied throws SecurityException
        val blockedCam = runCatching { vCtx.getSystemService(Context.CAMERA_SERVICE) }
        assertTrue(blockedCam.isFailure)

        // Grant BOTH host OS + sandbox policy -> GRANTED
        shadowOf(context.applicationContext as Application).grantPermissions(Manifest.permission.CAMERA)
        assertEquals(PackageManager.PERMISSION_GRANTED, vCtx.checkSelfPermission(Manifest.permission.CAMERA))
    }

    @Test
    fun `bundled sample guest apk is parsed accurately by binary AXML manifest parser`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = DroidSpaceRepository(context)
        assertTrue("Expected bundled assets/sample_guest.apk", repo.hasBundledSampleGuestApk())

        val (uri, report) = repo.inspectBundledSampleGuestApk().getOrThrow()
        assertEquals("com.droidspace.guestsample", report.packageName)
        assertEquals("com.droidspace.guestsample.GuestMainActivity", report.launchActivity)
        assertEquals("com.droidspace.guestsample.GuestSampleApplication", report.applicationClassName)
        assertTrue(report.activities.contains("com.droidspace.guestsample.GuestMainActivity"))
        assertTrue(report.activities.contains("com.droidspace.guestsample.GuestSettingsActivity"))
        assertTrue(report.services.contains("com.droidspace.guestsample.GuestSampleService"))
        assertTrue(report.receivers.contains("com.droidspace.guestsample.GuestSampleReceiver"))
        assertTrue(report.providers.any { it.contains("GuestSampleProvider|com.droidspace.guestsample.provider") })
        assertTrue(report.requestedPermissions.contains(Manifest.permission.CAMERA))
        assertTrue(report.requestedPermissions.contains(Manifest.permission.VIBRATE))
        assertEquals(ApkCompatibilityVerdict.COMPATIBLE, report.verdict)
        assertEquals("Static checks passed", report.verdict.label)
        assertTrue(report.verdictReason.contains("Runtime launch is not verified"))

        // Install into two separate virtual devices and confirm default permission policies
        val devices = DeviceProfilePresets.defaultSeedProfiles()
        val installed = repo.installApkToDevice(devices[0], uri, report).getOrThrow()
        val apkFile = File(installed.apkPath)
        assertTrue(apkFile.exists())
        val permsPosix = java.nio.file.Files.getPosixFilePermissions(apkFile.toPath())
        assertFalse(permsPosix.contains(java.nio.file.attribute.PosixFilePermission.OWNER_WRITE))

        val perms = repo.observePermissions(devices[0].id).first().filter { it.packageName == installed.packageName }
        assertTrue(perms.first { it.permissionName == Manifest.permission.VIBRATE }.grantedInSandbox)
        assertFalse(perms.first { it.permissionName == Manifest.permission.CAMERA }.grantedInSandbox)
    }

    @Test
    fun `virtual service broadcast content provider and activity intent routing work in sandbox`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()

        val appInfo = VirtualAppInfo(
            id = "vm-test-1",
            deviceId = profile.id,
            packageName = "com.test.runtime",
            appName = "Runtime Test",
            versionName = "1.0",
            versionCode = 1L,
            minSdk = 24,
            targetSdk = 36,
            launchActivity = TestGuestActivity::class.java.name,
            applicationClassName = null,
            apkPath = File(context.cacheDir, "dummy.apk").absolutePath,
            nativeLibDir = "",
            dataDir = storage.appDataDir(profile.storageFolderName, "com.test.runtime", 1).apply { mkdirs() }.absolutePath,
            cacheDir = storage.appCacheDir(profile.storageFolderName, "com.test.runtime", 1).apply { mkdirs() }.absolutePath,
            supportedAbis = listOf("arm64-v8a"),
            dexCount = 1,
            requestedPermissions = emptyList(),
            missingFrameworkDeps = emptyList(),
            compatibilityVerdict = ApkCompatibilityVerdict.COMPATIBLE,
            compatibilityNotes = "Unit test guest",
            declaredActivities = listOf(TestGuestActivity::class.java.name, TestSecondaryActivity::class.java.name),
            declaredServices = listOf(TestGuestService::class.java.name),
            declaredReceivers = listOf(TestGuestReceiver::class.java.name),
            declaredProviders = listOf("${TestGuestProvider::class.java.name}|com.test.runtime.provider")
        )

        val vCtx = VirtualContextWrapper(
            base = context,
            profile = profile,
            appInfoModel = appInfo,
            virtualDataDir = File(appInfo.dataDir),
            virtualCacheDir = File(appInfo.cacheDir),
            guestClassLoader = context.classLoader,
            guestResources = context.resources,
            guestAssets = context.assets
        )

        // 1. Service lifecycle
        TestGuestService.started = false
        TestGuestService.destroyed = false
        val svcIntent = Intent(vCtx, TestGuestService::class.java)
        assertNotNull(vCtx.startService(svcIntent))
        assertTrue(TestGuestService.started)
        assertTrue(vCtx.stopService(svcIntent))
        assertTrue(TestGuestService.destroyed)

        // 2. Dynamic + Manifest Broadcast routing
        TestGuestReceiver.receivedCount = 0
        var dynamicReceived = false
        val dynReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                dynamicReceived = true
            }
        }
        vCtx.registerReceiver(dynReceiver, IntentFilter("com.test.runtime.PING"))
        vCtx.sendBroadcast(Intent("com.test.runtime.PING").setClassName("com.test.runtime", TestGuestReceiver::class.java.name))
        assertTrue(dynamicReceived)
        assertEquals(1, TestGuestReceiver.receivedCount)

        // 3. ContentProvider proxy routing (direct + .vprovider)
        VirtualContentProviderHost.registerManifestProviders(vCtx, appInfo.declaredProviders, context.classLoader)
        val insertedDirect = VirtualContentProviderHost.insert(
            Uri.parse("content://com.test.runtime.provider/items"),
            ContentValues().apply { put("k", "v1") }
        )
        assertNotNull(insertedDirect)
        val cursorViaProxy = VirtualContentProviderHost.query(
            Uri.parse("content://com.droidspace.platform.vprovider/com.test.runtime.provider/items"),
            null, null, null, null
        )
        assertNotNull(cursorViaProxy)
        cursorViaProxy?.use { assertEquals(1, it.count) }
    }

    @Test
    fun `diagnostic matrices report NOT_TESTED until runtime checks are recorded`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = DroidSpaceDatabase.getInstance(context)
        db.verificationCheckDao().clearChecks()

        // Register a host Camera2 lens in Robolectric so Camera bridge stage is eligible
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
        val chars = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
        shadowOf(chars).set(
            android.hardware.camera2.CameraCharacteristics.LENS_FACING,
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
        )
        shadowOf(cm).addCamera("0", chars)

        val vm = DroidSpaceViewModel(context.applicationContext as Application)
        val initialSamsung = vm.buildSamsungCameraMatrix(emptyMap())
        val initialPlatform = vm.buildPlatformCompatibilityMatrix(emptyMap())

        // Without runtime camera verification, Preview/Photo/Video must NOT falsely report WORKING
        val previewStage = initialSamsung.first { it.stage.contains("Camera Preview") }
        assertTrue(previewStage.status == CompatibilityStatus.NOT_TESTED || previewStage.status == CompatibilityStatus.PARTIALLY_WORKING)
        val samsungLaunchStage = initialSamsung.first { it.stage.contains("Application Launch") }
        assertTrue(
            samsungLaunchStage.status == CompatibilityStatus.PARTIALLY_WORKING ||
                samsungLaunchStage.status == CompatibilityStatus.NOT_TESTED
        )

        val engineStage = initialPlatform.first { it.module == "Virtualization Engine" }
        assertEquals(CompatibilityStatus.NOT_TESTED, engineStage.status)

        // Once verified, status updates accurately
        val repo = DroidSpaceRepository(context)
        repo.recordVerification("camera_preview", CompatibilityStatus.WORKING, "Verified live preview")
        repo.recordVerification("guest_activity_execution", CompatibilityStatus.WORKING, "Verified guest Activity execution")
        val updatedChecks = repo.verificationChecksFlow.first()
        val updatedSamsung = vm.buildSamsungCameraMatrix(updatedChecks)
        val updatedPlatform = vm.buildPlatformCompatibilityMatrix(updatedChecks)
        assertEquals(CompatibilityStatus.WORKING, updatedSamsung.first { it.stage.contains("Camera Preview") }.status)
        assertEquals(CompatibilityStatus.WORKING, updatedPlatform.first { it.module == "Virtualization Engine" }.status)
    }

    @Test
    fun `backup export and restore preserves virtual shared prefs and rejects zip slip`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val backupMgr = BackupRestoreManager(context, storage)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        storage.ensureDeviceLayout(profile)

        val dataDir = storage.appDataDir(profile.storageFolderName, "com.test.backup", 1).apply { mkdirs() }
        val prefs = VirtualSharedPreferences.get(File(dataDir, "shared_prefs"), "state")
        assertTrue(prefs.edit().putString("token", "restore-me").commit())

        val backupFile = File(context.cacheDir, "test_backup_isolated.zip")
        val exportResult = backupMgr.exportDeviceBackup(profile, 1, Uri.fromFile(backupFile))
        assertTrue(exportResult.isSuccess)
        assertTrue(backupFile.length() > 0L)

        val restoreResult = backupMgr.restoreDeviceBackup(Uri.fromFile(backupFile))
        assertTrue(restoreResult.isSuccess)
        val restored = restoreResult.getOrThrow()
        assertEquals(profile.model, restored.model)

        val restoredPrefsDir = File(storage.appDataDir(restored.storageFolderName, "com.test.backup", 1), "shared_prefs")
        assertEquals("restore-me", VirtualSharedPreferences.get(restoredPrefsDir, "state").getString("token", null))

        // Zip Slip rejection test
        val maliciousZip = File(context.cacheDir, "zip_slip.zip")
        ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
            zos.putNextEntry(ZipEntry("device/../../evil.txt"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }
        assertTrue(backupMgr.restoreDeviceBackup(Uri.fromFile(maliciousZip)).isFailure)
        maliciousZip.delete()
        backupFile.delete()
    }

    @Test
    fun `device identity virtualizer and avf probe report honest host boundaries`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val props = DeviceIdentityVirtualizer.buildPropertiesMap(profile)
        assertTrue(props["Manufacturer"]!!.contains("samsung"))
        assertTrue(props["Model"]!!.contains("SM-S938B"))
        assertTrue(props["Host OS SDK_INT (ART)"]!!.contains("unchanged"))
        assertTrue(props["Keystore Attestation / IMEI"]!!.contains("Genuine Host"))

        val caps = AvfBackendProbe.probeHostCapabilities(context)
        assertTrue(caps.avfSummary.isNotBlank())
    }

    @Test
    fun `apk parser flags invalid non-apk archives`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parser = ApkParser(context)
        val dummyZip = File(context.cacheDir, "dummy_invalid.apk")
        ZipOutputStream(FileOutputStream(dummyZip)).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write("com.samsung.android.camera.core.SemCamera".toByteArray())
            zos.closeEntry()
        }
        val result = runCatching { parser.inspectFile(dummyZip) }
        assertTrue(result.isFailure)
        dummyZip.delete()
        assertEquals("Missing System Framework", ApkCompatibilityVerdict.MISSING_FRAMEWORK.label)
    }

    @Test
    fun `virtual instrumentation stub pool alternation works`() {
        val a = VirtualRuntimeRegistry.nextStubClass()
        val b = VirtualRuntimeRegistry.nextStubClass()
        assertTrue(a == StubActivityP0::class.java || a == StubActivityP1::class.java)
        assertTrue(b != a)
    }

    @Test
    fun `room database persists virtual device profiles`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = DroidSpaceDatabase.getInstance(context)
        val dao = db.virtualDeviceDao()
        val profile = DeviceProfilePresets.createFromTemplate(DeviceProfilePresets.templates[2], "Pixel QA")

        dao.upsertDevice(profile.toEntity())
        val loaded = dao.getDeviceById(profile.id)?.toDomain()
        assertEquals("Pixel QA", loaded?.name)
        assertEquals("Pixel 9 Pro", loaded?.model)

        dao.deleteDeviceById(profile.id)
    }

    @Test
    fun `virtual context exposes guest Application, VirtualPackageManager, and cloned LayoutInflater`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()

        val guestAppInfo = android.content.pm.ApplicationInfo().apply {
            packageName = "com.test.guestpm"
            theme = android.R.style.Theme_Material_Light
        }
        val guestActivityInfo = android.content.pm.ActivityInfo().apply {
            packageName = "com.test.guestpm"
            name = "com.test.guestpm.MainActivity"
            theme = android.R.style.Theme_Material_NoActionBar
            applicationInfo = guestAppInfo
        }
        val guestProviderInfo = android.content.pm.ProviderInfo().apply {
            packageName = "com.test.guestpm"
            name = "com.test.guestpm.InitProvider"
            authority = "com.test.guestpm.androidx-startup"
            applicationInfo = guestAppInfo
        }
        val guestPkgInfo = android.content.pm.PackageInfo().apply {
            packageName = "com.test.guestpm"
            versionName = "2.4.1"
            applicationInfo = guestAppInfo
            activities = arrayOf(guestActivityInfo)
            providers = arrayOf(guestProviderInfo)
        }
        val guestApp = Application()
        val dataDir = storage.appDataDir(profile.storageFolderName, "com.test.guestpm", 1).apply { mkdirs() }
        val cacheDir = storage.appCacheDir(profile.storageFolderName, "com.test.guestpm", 1).apply { mkdirs() }
        val appInfoModel = VirtualAppInfo(
            id = "vm-pm-1",
            deviceId = profile.id,
            packageName = "com.test.guestpm",
            appName = "Guest PM App",
            versionName = "2.4.1",
            versionCode = 24L,
            minSdk = 24,
            targetSdk = 36,
            launchActivity = "com.test.guestpm.MainActivity",
            applicationClassName = null,
            apkPath = "",
            nativeLibDir = "",
            dataDir = dataDir.absolutePath,
            cacheDir = cacheDir.absolutePath,
            supportedAbis = listOf("arm64-v8a"),
            dexCount = 1,
            requestedPermissions = emptyList(),
            missingFrameworkDeps = emptyList(),
            compatibilityVerdict = ApkCompatibilityVerdict.COMPATIBLE,
            compatibilityNotes = "Test"
        )
        val vCtx = VirtualContextWrapper(
            base = context,
            profile = profile,
            appInfoModel = appInfoModel,
            virtualDataDir = dataDir,
            virtualCacheDir = cacheDir,
            guestClassLoader = context.classLoader,
            guestResources = context.resources,
            guestAssets = context.assets,
            guestApplicationInfo = guestAppInfo,
            guestPackageInfo = guestPkgInfo
        ).apply {
            guestApplication = guestApp
        }

        // 1. applicationContext must be an Application (prevents ClassCastException in AndroidViewModel / Hilt)
        assertTrue(vCtx.applicationContext is Application)
        assertEquals(guestApp, vCtx.applicationContext)

        // 2. VirtualPackageManager resolves guest package/activity/provider without OS installation
        val resolvedPkg = vCtx.packageManager.getPackageInfo("com.test.guestpm", PackageManager.GET_PROVIDERS)
        assertEquals("2.4.1", resolvedPkg.versionName)
        val resolvedAct = vCtx.packageManager.getActivityInfo(
            android.content.ComponentName("com.test.guestpm", "com.test.guestpm.MainActivity"),
            0
        )
        assertEquals(android.R.style.Theme_Material_NoActionBar, resolvedAct.theme)
        val resolvedProvider = vCtx.packageManager.resolveContentProvider("com.test.guestpm.androidx-startup", 0)
        assertNotNull(resolvedProvider)
        assertEquals("com.test.guestpm.InitProvider", resolvedProvider?.name)

        // 3. LayoutInflater must be cloned to VirtualContextWrapper
        val inflater = vCtx.getSystemService(Context.LAYOUT_INFLATER_SERVICE) as android.view.LayoutInflater
        assertEquals(vCtx, inflater.context)

        // 4. API 26+ 5-arg registerReceiver overload works with flags
        var received = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                received = true
            }
        }
        vCtx.registerReceiver(receiver, IntentFilter("com.test.guestpm.EVT"), null, null, Context.RECEIVER_NOT_EXPORTED)
        vCtx.sendBroadcast(Intent("com.test.guestpm.EVT"))
        assertTrue(received)
    }

    @Test
    fun `binary AXML parser isolates intent filters and resolves attribute names via resource map`() {
        val strings = listOf(
            "", // idx 0: blank attr name resolved via CHUNK_XML_RESOURCE_MAP -> android:name (0x01010003)
            "manifest",
            "package",
            "com.example.splitfilter",
            "application",
            "activity",
            ".DeepLinkOnly",
            "intent-filter",
            "action",
            "android.intent.action.MAIN",
            "category",
            "android.intent.category.DEFAULT",
            "android.intent.category.LAUNCHER",
            ".RealLauncher"
        )
        val axml = buildSyntheticAxml(
            strings = strings,
            resourceMap = intArrayOf(0x01010003), // idx 0 -> android:name
            tags = listOf(
                SyntheticTag.Start("manifest", listOf(Triple(-1, 2, 3))),
                SyntheticTag.Start("application", emptyList()),
                // Activity 1 has MAIN in filter 1 and LAUNCHER in filter 2 -> must NOT be chosen as MAIN+LAUNCHER
                SyntheticTag.Start("activity", listOf(Triple(-1, 0, 6))),
                SyntheticTag.Start("intent-filter", emptyList()),
                SyntheticTag.Start("action", listOf(Triple(-1, 0, 9))),
                SyntheticTag.End("intent-filter"),
                SyntheticTag.Start("intent-filter", emptyList()),
                SyntheticTag.Start("category", listOf(Triple(-1, 0, 12))),
                SyntheticTag.End("intent-filter"),
                SyntheticTag.End("activity"),
                // Activity 2 has MAIN + LAUNCHER together in the same filter
                SyntheticTag.Start("activity", listOf(Triple(-1, 0, 13))),
                SyntheticTag.Start("intent-filter", emptyList()),
                SyntheticTag.Start("action", listOf(Triple(-1, 0, 9))),
                SyntheticTag.Start("category", listOf(Triple(-1, 0, 12))),
                SyntheticTag.End("intent-filter"),
                SyntheticTag.End("activity"),
                SyntheticTag.End("application"),
                SyntheticTag.End("manifest")
            )
        )

        val summary = com.example.packagemanager.BinaryXmlManifestParser.parse(axml)
        assertEquals("com.example.splitfilter", summary.packageName)
        assertEquals("com.example.splitfilter.RealLauncher", summary.mainLauncherActivity)
    }

    @Test
    fun `Samsung preflight cleanup removes only synthetic compatibility crash records`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dataDir = File(context.cacheDir, "samsung_preflight_cleanup_test").apply { mkdirs() }
        val crashFile = File(dataDir, "last_crash.txt")

        crashFile.writeText(
            "com.example.runtime.SamsungCameraUnsupportedHostException: Physical host is motorola/motorola"
        )
        assertTrue(SamsungCameraStartupRecovery.clearExpectedPreflightCrashReport(dataDir))
        assertFalse(crashFile.exists())

        crashFile.writeText("java.lang.IllegalStateException: genuine guest crash")
        assertFalse(SamsungCameraStartupRecovery.clearExpectedPreflightCrashReport(dataDir))
        assertTrue(crashFile.exists())
        crashFile.delete()
    }

    @Test
    fun `manifest provider initializes successfully and is idempotent for one guest ClassLoader`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val guestContext = createTestVirtualContext(
            context,
            VirtualStorageManager(context),
            profile,
            "com.test.provider.success",
            91
        )
        CountingGuestProvider.initializationCount = 0
        VirtualContentProviderHost.clear()

        val first = VirtualContentProviderHost.registerManifestProviders(
            guestContext,
            listOf("${CountingGuestProvider::class.java.name}|com.test.provider.success"),
            CountingGuestProvider::class.java.classLoader!!
        )
        val second = VirtualContentProviderHost.registerManifestProviders(
            guestContext,
            listOf("${CountingGuestProvider::class.java.name}|com.test.provider.success"),
            CountingGuestProvider::class.java.classLoader!!
        )

        assertTrue(first.allSucceeded)
        assertTrue(second.allSucceeded)
        assertEquals(1, CountingGuestProvider.initializationCount)
        assertTrue("com.test.provider.success" in VirtualContentProviderHost.registeredAuthorities())
    }

    @Test
    fun `provider attachInfo failure is reported and never retried with the same ClassLoader`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val guestContext = createTestVirtualContext(
            context,
            VirtualStorageManager(context),
            profile,
            "com.test.provider.failure",
            92
        )
        FailingGuestProvider.initializationCount = 0
        VirtualContentProviderHost.clear()
        val providerSpec = "${FailingGuestProvider::class.java.name}|com.test.provider.failure"
        val loader = FailingGuestProvider::class.java.classLoader!!

        val first = VirtualContentProviderHost.registerManifestProviders(
            guestContext,
            listOf(providerSpec),
            loader
        )
        val second = VirtualContentProviderHost.registerManifestProviders(
            guestContext,
            listOf(providerSpec),
            loader
        )

        assertFalse(first.allSucceeded)
        assertTrue(first.successfulProviders.isEmpty())
        assertEquals(1, first.failedProviders.size)
        assertEquals(FailingGuestProvider::class.java.name, first.failedProviders.first().providerClassName)
        assertEquals("com.test.provider.failure", first.failedProviders.first().authority)
        assertTrue(first.failedProviders.first().stackTrace.contains("intentional attachInfo failure"))
        assertFalse("com.test.provider.failure" in VirtualContentProviderHost.registeredAuthorities())
        assertFalse(second.allSucceeded)
        assertTrue(second.failedProviders.first().message.contains("Not retried"))
        assertEquals(1, FailingGuestProvider.initializationCount)

        val diagnostic = first.toDiagnosticString()
        assertTrue(diagnostic.contains(FailingGuestProvider::class.java.name))
        assertTrue(diagnostic.contains("com.test.provider.failure"))
        assertTrue(diagnostic.contains("intentional attachInfo failure"))

        val report = com.example.core.model.CrashDiagnosisReport(
            id = "provider-failure",
            appName = "Provider test",
            packageName = "com.test.provider.failure",
            deviceProfileName = profile.name,
            virtualDeviceModel = profile.model,
            errorHeadline = "ContentProvider initialization failed",
            stackTrace = diagnostic
        )
        val aiDiagnosis = com.example.core.model.CrashDiagnosisFormatter.formatForAi(report)
        assertTrue(aiDiagnosis.contains("com.test.provider.failure"))
        assertTrue(aiDiagnosis.contains("intentional attachInfo failure"))
    }

    @Test
    fun `official Samsung Camera launches only from a Samsung host with the preinstalled system package`() {
        assertTrue(
            SamsungCameraStartupRecovery.shouldLaunchOfficialHostCamera(
                SamsungCameraStartupRecovery.SAMSUNG_CAMERA_PACKAGE,
                "samsung",
                "samsung",
                cameraPackageInstalled = true,
                cameraPackageIsSystemApp = true
            )
        )
        assertFalse(
            SamsungCameraStartupRecovery.shouldLaunchOfficialHostCamera(
                SamsungCameraStartupRecovery.SAMSUNG_CAMERA_PACKAGE,
                "motorola",
                "motorola",
                cameraPackageInstalled = true,
                cameraPackageIsSystemApp = true
            )
        )
        assertFalse(
            SamsungCameraStartupRecovery.shouldLaunchOfficialHostCamera(
                SamsungCameraStartupRecovery.SAMSUNG_CAMERA_PACKAGE,
                "samsung",
                "samsung",
                cameraPackageInstalled = false,
                cameraPackageIsSystemApp = false
            )
        )
        assertFalse(
            SamsungCameraStartupRecovery.shouldLaunchOfficialHostCamera(
                SamsungCameraStartupRecovery.SAMSUNG_CAMERA_PACKAGE,
                "samsung",
                "samsung",
                cameraPackageInstalled = true,
                cameraPackageIsSystemApp = false
            )
        )
        assertFalse(
            SamsungCameraStartupRecovery.shouldLaunchOfficialHostCamera(
                "com.example.normalguest",
                "samsung",
                "samsung",
                cameraPackageInstalled = true,
                cameraPackageIsSystemApp = true
            )
        )
    }

    @Test
    fun `loadPackage initializes fallback Application, resources, PackageManager, and activity routing`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = DroidSpaceRepository(context)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val (uri, report) = repo.inspectBundledSampleGuestApk().getOrThrow()
        val installed = repo.installApkToDevice(profile, uri, report).getOrThrow()

        // On JVM Robolectric, DexClassLoader cannot execute Android .dex bytecode, so test loadPackage
        // with applicationClassName = null to verify default Application, VirtualContextWrapper,
        // VirtualPackageManager, Resources, and Stub intent routing.
        val runtime = VirtualRuntimeRegistry.loadPackage(
            context,
            profile,
            installed.copy(applicationClassName = null, declaredProviders = emptyList())
        )
        assertNotNull(runtime.guestApplication)
        assertEquals(runtime.guestApplication, runtime.appVirtualContext.applicationContext)
        assertTrue(runtime.appVirtualContext.packageManager is com.example.runtime.VirtualPackageManager)
        assertNotNull(runtime.guestResources)
        assertTrue(runtime.resolveActivityTheme("com.droidspace.guestsample.GuestMainActivity") != 0)

        val rewritten = VirtualRuntimeRegistry.rewriteGuestActivityIntent(
            runtime.appVirtualContext,
            Intent().setClassName(installed.packageName, "com.droidspace.guestsample.GuestSettingsActivity")
        )
        assertEquals(
            "com.droidspace.guestsample.GuestSettingsActivity",
            rewritten.getStringExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY)
        )

        // createConfigurationContext must retain VirtualContextWrapper isolation
        val cfgCtx = runtime.appVirtualContext.createConfigurationContext(android.content.res.Configuration())
        assertTrue(cfgCtx is VirtualContextWrapper)
        assertEquals(installed.packageName, cfgCtx.packageName)
        assertEquals(runtime.guestApplication, cfgCtx.applicationContext)
        assertTrue(cfgCtx.packageManager is com.example.runtime.VirtualPackageManager)

        // Crash tracking & ProviderInfo metaData preservation
        VirtualRuntimeRegistry.clearRecentCrash()
        VirtualRuntimeRegistry.recordRecentCrash("com.test.crash", "CrashApp", "RootCause: boom")
        assertEquals("RootCause: boom", VirtualRuntimeRegistry.recentCrashIfAny()?.message)
        VirtualRuntimeRegistry.clearRecentCrash()
        assertEquals(null, VirtualRuntimeRegistry.recentCrashIfAny())

        val metaBundle = android.os.Bundle().apply { putString("androidx.startup.test", "androidx.startup") }
        val parsedProv = android.content.pm.ProviderInfo().apply {
            name = TestGuestProvider::class.java.name
            authority = "com.test.meta.provider"
            metaData = metaBundle
        }
        VirtualContentProviderHost.clear()
        VirtualContentProviderHost.registerManifestProviders(
            guestContext = runtime.appVirtualContext,
            providerSpecs = listOf("${TestGuestProvider::class.java.name}|com.test.meta.provider"),
            classLoader = context.classLoader,
            parsedProviders = arrayOf(parsedProv)
        )
        assertEquals("androidx.startup", parsedProv.metaData.getString("androidx.startup.test"))
    }

    @Test
    fun `crash diagnosis formats AI report and reads last_crash file from sandbox data`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = DroidSpaceRepository(context)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val (uri, report) = repo.inspectBundledSampleGuestApk().getOrThrow()
        val installed = repo.installApkToDevice(profile, uri, report).getOrThrow()

        val crashFile = File(installed.dataDir, "last_crash.txt")
        crashFile.writeText(
            "Thread: main\njava.lang.NoClassDefFoundError: Failed resolution of: Lcom/samsung/android/camera/core/SemCamera;\n\tat com.sec.android.app.camera.Camera.onCreate(Camera.java:42)"
        )

        val reports = repo.loadCrashReports(listOf(installed), listOf(profile))
        assertTrue(reports.isNotEmpty())
        val parsed = reports.first { it.id == installed.id }
        assertTrue(parsed.errorHeadline.contains("NoClassDefFoundError"))

        val aiText = com.example.core.model.CrashDiagnosisFormatter.formatForAi(parsed)
        assertTrue(aiText.contains("=== DROID SPACE CRASH DIAGNOSIS ==="))
        assertTrue(aiText.contains(installed.packageName))
        assertTrue(aiText.contains("SemCamera"))
        assertTrue(aiText.contains("--- Prompt for AI ---"))

        repo.clearCrashReport(installed.dataDir, installed.id, false)
        assertFalse(crashFile.exists())
    }

    @Test
    fun `samsung framework shims and classloader resolve SemFloatingFeature and SemWindowManager cleanly`() {
        val floating = com.samsung.android.feature.SemFloatingFeature.getInstance()
        assertEquals("droidspace.camera2.bridge", floating.getString("SEC_FLOATING_FEATURE_CAMERA_CONFIG_VENDOR_LIB_INFO"))
        assertEquals(120, floating.getInt("SEC_FLOATING_FEATURE_LCD_CONFIG_HFR_DEFAULT_REFRESH_RATE"))
        assertFalse(floating.getBoolean("NON_EXISTENT_FLAG", false))

        val csc = com.samsung.android.feature.SemCscFeature.getInstance()
        assertEquals("fallback", csc.getString("SOME_KEY", "fallback"))

        com.samsung.android.view.SemWindowManager.getInstance().setDeadZone(null, 0, 0, 10, 10)
        com.samsung.android.os.SemPerfManager.onSmoothScrollEvent(true)
        com.samsung.android.os.SemDvfsManager.createInstance(null, "cam").apply {
            acquire()
            release()
        }
        assertEquals("70000", android.os.SemSystemProperties.get("ro.build.version.oneui"))

        val loader = com.example.runtime.GuestFrameworkClassLoader(
            shimClassLoader = javaClass.classLoader!!,
            systemParent = ClassLoader.getSystemClassLoader()
        )
        val loaded = loader.loadClass("com.samsung.android.feature.SemFloatingFeature")
        assertNotNull(loaded)
        assertTrue(com.example.runtime.GuestFrameworkClassLoader.isShimmedOemClass("com.samsung.android.feature.SemFloatingFeature"))
        assertFalse(com.example.runtime.GuestFrameworkClassLoader.isShimmedOemClass("androidx.core.app.ActivityCompat"))
    }

    @Test
    fun `sandbox crash bridge preserves OEM Samsung camera and orphan stub never stays open`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val camApp = VirtualAppInfo(
            id = "cam-1",
            deviceId = profile.id,
            packageName = "com.sec.android.app.camera",
            appName = "Camera",
            versionName = "15.0",
            versionCode = 15L,
            minSdk = 33,
            targetSdk = 36,
            launchActivity = "com.sec.android.app.camera.Camera",
            applicationClassName = null,
            apkPath = "",
            nativeLibDir = "",
            dataDir = File(context.filesDir, "cam_data").apply { mkdirs() }.absolutePath,
            cacheDir = File(context.cacheDir, "cam_cache").apply { mkdirs() }.absolutePath,
            supportedAbis = listOf("arm64-v8a"),
            dexCount = 1,
            requestedPermissions = emptyList(),
            missingFrameworkDeps = listOf("SemCamera", "SemFloatingFeature"),
            compatibilityVerdict = ApkCompatibilityVerdict.PARTIAL,
            compatibilityNotes = "Shim + Bridge"
        )

        // The runtime must reject this package before touching the (deliberately blank) APK path.
        val preflightFailure = runCatching {
            VirtualRuntimeRegistry.loadPackage(context, profile, camApp)
        }.exceptionOrNull()
        assertTrue(preflightFailure is com.example.runtime.SamsungCameraUnsupportedHostException)

        // Samsung Camera must stay on the OEM-only path; never substitute the generic Camera2 UI.
        val recoveryHost = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val recoveryStarted = com.example.runtime.SandboxCrashBridge.launchRecoveryOrCameraBridge(
            caller = recoveryHost,
            appInfo = camApp,
            profile = profile,
            fallbackAppName = camApp.appName,
            fallbackPackageName = camApp.packageName,
            errorText = "Samsung Camera preflight: unsupported physical host."
        )
        assertTrue(recoveryStarted)
        val recoveryIntent = shadowOf(recoveryHost).nextStartedActivity
        assertEquals(
            VirtualContainerActivity::class.java.name,
            recoveryIntent?.component?.className
        )
        assertTrue(
            recoveryIntent?.getStringExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE)
                ?.contains("Original Samsung Camera was not replaced by Camera2 fallback.") == true
        )
        assertEquals("Camera", recoveryIntent?.getStringExtra(VirtualContainerActivity.EXTRA_APP_NAME))
        assertEquals(
            "com.sec.android.app.camera",
            recoveryIntent?.getStringExtra(VirtualContainerActivity.EXTRA_PACKAGE_NAME)
        )
        assertEquals(profile.name, recoveryIntent?.getStringExtra(VirtualContainerActivity.EXTRA_DEVICE_NAME))

        assertTrue(com.example.runtime.SandboxCrashBridge.isCameraFallbackEligible(camApp, "NoClassDefFoundError: SemFloatingFeature"))
        com.example.runtime.SandboxCrashBridge.savePendingCrash(
            context = context,
            appInfo = camApp,
            profile = profile,
            packageName = camApp.packageName,
            appName = camApp.appName,
            errorText = "NoClassDefFoundError: SemCamera"
        )
        val consumed = com.example.runtime.SandboxCrashBridge.consumePendingCrash(context)
        assertNotNull(consumed)
        assertEquals("com.sec.android.app.camera", consumed?.packageName)
        assertTrue(consumed?.isCameraFallbackEligible == true)

        // Orphan StubActivityP0 with activeRuntime == null must finish immediately instead of hanging white
        VirtualRuntimeRegistry.clearRuntime()
        val controller = org.robolectric.Robolectric.buildActivity(StubActivityP0::class.java).setup()
        assertTrue(controller.get().isFinishing)
    }

    @Test
    fun `guest launcher intent is restored instead of leaking the Droid Space stub intent`() {
        val guestPackage = "com.example.deviceinfo"
        val guestActivity = "$guestPackage.MainActivity"
        val originalLaunch = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(guestPackage, guestActivity)
            .putExtra("launch_source", "launcher")

        val stubLaunch = Intent().apply {
            component = android.content.ComponentName(
                "com.droidspace.platform",
                "com.example.runtime.StubActivityP0"
            )
            putExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY, guestActivity)
            putExtra(VirtualRuntimeRegistry.EXTRA_GUEST_LAUNCH_INTENT, originalLaunch)
        }

        val mapped = GuestActivityIntentMapper.toGuestIntent(stubLaunch, guestPackage, guestActivity)
        assertEquals(guestPackage, mapped.component?.packageName)
        assertEquals(guestActivity, mapped.component?.className)
        assertEquals(Intent.ACTION_MAIN, mapped.action)
        assertTrue(mapped.hasCategory(Intent.CATEGORY_LAUNCHER))
        assertEquals("launcher", mapped.getStringExtra("launch_source"))
        assertFalse(mapped.hasExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY))
        assertFalse(mapped.hasExtra(VirtualRuntimeRegistry.EXTRA_GUEST_LAUNCH_INTENT))

        val internal = Intent("com.example.deviceinfo.OPEN_DETAILS")
            .setData(Uri.parse("deviceinfo://details/cpu"))
            .putExtra("tab", "cpu")
            .putExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY, "$guestPackage.DetailsActivity")
            .setClassName("com.droidspace.platform", "com.example.runtime.StubActivityP1")
        val mappedInternal = GuestActivityIntentMapper.toGuestIntent(
            internal,
            guestPackage,
            "$guestPackage.DetailsActivity"
        )
        assertEquals("com.example.deviceinfo.OPEN_DETAILS", mappedInternal.action)
        assertEquals("deviceinfo://details/cpu", mappedInternal.dataString)
        assertEquals("cpu", mappedInternal.getStringExtra("tab"))
        assertEquals("$guestPackage.DetailsActivity", mappedInternal.component?.className)
        assertFalse(mappedInternal.hasExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY))
    }

    @Test
    fun `guest app component factory is loaded and used to instantiate guest activities`() {
        TestGuestAppComponentFactory.activityInstantiations = 0
        val appInfo = android.content.pm.ApplicationInfo().apply {
            packageName = "com.example.factoryguest"
            appComponentFactory = TestGuestAppComponentFactory::class.java.name
        }
        val factory = GuestAppComponentFactory.load(javaClass.classLoader!!, appInfo)
        assertNotNull(factory)

        val created = GuestAppComponentFactory.instantiateActivity(
            factory = factory,
            classLoader = javaClass.classLoader!!,
            className = TestGuestActivity::class.java.name,
            intent = Intent(Intent.ACTION_MAIN)
        )
        assertTrue(created is TestGuestActivity)
        assertEquals(1, TestGuestAppComponentFactory.activityInstantiations)
    }

    @Test
    fun `host Droid Space Activity is rejected as guest launch target and valid guest launcher is restored`() {
        val guestPackage = "ru.andr7e.deviceinfohw"
        val guestLauncher = "$guestPackage.MainActivity"
        val guestSettings = "$guestPackage.SettingsActivity"
        val hostContainer = "com.example.runtime.VirtualContainerActivity"
        val packageActivities = arrayOf(
            android.content.pm.ActivityInfo().apply {
                packageName = guestPackage
                name = guestLauncher
            },
            android.content.pm.ActivityInfo().apply {
                packageName = guestPackage
                name = guestSettings
            }
        )
        val declared = listOf(guestLauncher, guestSettings)

        assertEquals(
            null,
            GuestActivityResolver.resolveRequestedActivity(
                guestPackage,
                hostContainer,
                declared,
                packageActivities
            )
        )
        assertEquals(
            guestLauncher,
            GuestActivityResolver.resolveLaunchActivity(
                guestPackage,
                hostContainer,
                declared,
                packageActivities
            )
        )
        assertEquals(
            guestSettings,
            GuestActivityResolver.resolveRequestedActivity(
                guestPackage,
                guestSettings,
                declared,
                packageActivities
            )
        )
    }

    @Test
    fun `guest activity resolver normalizes relative names but rejects other package classes`() {
        val guestPackage = "ru.andr7e.deviceinfohw"
        val packageActivities = arrayOf(
            android.content.pm.ActivityInfo().apply {
                name = ".MainActivity"
                packageName = guestPackage
            }
        )
        assertEquals(
            "$guestPackage.MainActivity",
            GuestActivityResolver.resolveLaunchActivity(
                guestPackage,
                ".MainActivity",
                listOf(".MainActivity"),
                packageActivities
            )
        )
        assertEquals(
            null,
            GuestActivityResolver.resolveRequestedActivity(
                guestPackage,
                "com.other.app.MainActivity",
                listOf(".MainActivity"),
                packageActivities
            )
        )
    }

    private sealed interface SyntheticTag {
        data class Start(val name: String, val attrs: List<Triple<Int, Int, Int>>) : SyntheticTag
        data class End(val name: String) : SyntheticTag
    }

    private fun buildSyntheticAxml(
        strings: List<String>,
        resourceMap: IntArray,
        tags: List<SyntheticTag>
    ): ByteArray {
        val idxOf = strings.withIndex().associate { it.value to it.index }
        // Build UTF-16LE string pool chunk
        val strPayloads = strings.map { s ->
            val chars = s.toCharArray()
            val bb = java.nio.ByteBuffer.allocate(2 + chars.size * 2 + 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            bb.putShort(chars.size.toShort())
            chars.forEach { bb.putShort(it.code.toShort()) }
            bb.putShort(0)
            bb.array()
        }
        val headerSize = 28
        val offsetsSize = strings.size * 4
        val rawStringsSize = strPayloads.sumOf { it.size }
        val paddedStringsSize = (rawStringsSize + 3) and 3.inv()
        val stringsOffset = headerSize + offsetsSize
        val poolChunkSize = stringsOffset + paddedStringsSize
        val poolBuf = java.nio.ByteBuffer.allocate(poolChunkSize).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        poolBuf.putInt(0x001C0001)
        poolBuf.putInt(poolChunkSize)
        poolBuf.putInt(strings.size)
        poolBuf.putInt(0) // styleCount
        poolBuf.putInt(0) // flags (UTF-16)
        poolBuf.putInt(stringsOffset)
        poolBuf.putInt(0) // stylesOffset
        var curOffset = 0
        strPayloads.forEach { p ->
            poolBuf.putInt(curOffset)
            curOffset += p.size
        }
        strPayloads.forEach { poolBuf.put(it) }

        val resChunkSize = 8 + resourceMap.size * 4
        val resBuf = java.nio.ByteBuffer.allocate(resChunkSize).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        resBuf.putInt(0x00080180)
        resBuf.putInt(resChunkSize)
        resourceMap.forEach { resBuf.putInt(it) }

        val tagChunks = tags.map { tag ->
            when (tag) {
                is SyntheticTag.Start -> {
                    val size = 36 + tag.attrs.size * 20
                    val b = java.nio.ByteBuffer.allocate(size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    b.putInt(0x00100102)
                    b.putInt(size)
                    b.putInt(1) // line
                    b.putInt(-1) // comment
                    b.putInt(-1) // ns
                    b.putInt(idxOf.getValue(tag.name))
                    b.putShort(20) // attrStart
                    b.putShort(20) // attrSize
                    b.putShort(tag.attrs.size.toShort())
                    b.putShort(0)
                    b.putShort(0)
                    b.putShort(0)
                    tag.attrs.forEach { (nsIdx, nameIdx, valIdx) ->
                        b.putInt(nsIdx)
                        b.putInt(nameIdx)
                        b.putInt(valIdx)
                        b.putInt(0x03000008) // TYPE_STRING
                        b.putInt(valIdx)
                    }
                    b.array()
                }
                is SyntheticTag.End -> {
                    val b = java.nio.ByteBuffer.allocate(24).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    b.putInt(0x00100103)
                    b.putInt(24)
                    b.putInt(1)
                    b.putInt(-1)
                    b.putInt(-1)
                    b.putInt(idxOf.getValue(tag.name))
                    b.array()
                }
            }
        }

        val totalSize = 8 + poolChunkSize + resChunkSize + tagChunks.sumOf { it.size }
        val out = java.nio.ByteBuffer.allocate(totalSize).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x00080003)
        out.putInt(totalSize)
        out.put(poolBuf.array())
        out.put(resBuf.array())
        tagChunks.forEach { out.put(it) }
        return out.array()
    }

    private fun createTestVirtualContext(
        base: Context,
        storage: VirtualStorageManager,
        profile: com.example.core.model.VirtualDeviceProfile,
        pkg: String,
        slot: Int
    ): VirtualContextWrapper {
        val dataDir = storage.appDataDir(profile.storageFolderName, pkg, slot).apply { mkdirs() }
        val cacheDir = storage.appCacheDir(profile.storageFolderName, pkg, slot).apply { mkdirs() }
        val appInfo = VirtualAppInfo(
            id = "${profile.id}_${pkg}_$slot",
            deviceId = profile.id,
            packageName = pkg,
            appName = pkg,
            versionName = "1.0",
            versionCode = 1L,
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
            compatibilityVerdict = ApkCompatibilityVerdict.COMPATIBLE,
            compatibilityNotes = "Test"
        )
        return VirtualContextWrapper(
            base = base,
            profile = profile,
            appInfoModel = appInfo,
            virtualDataDir = dataDir,
            virtualCacheDir = cacheDir,
            guestClassLoader = base.classLoader,
            guestResources = base.resources,
            guestAssets = base.assets
        )
    }

    class TestGuestAppComponentFactory : AppComponentFactory() {
        override fun instantiateActivity(cl: ClassLoader, className: String, intent: Intent?): Activity {
            activityInstantiations++
            return super.instantiateActivity(cl, className, intent)
        }
        companion object { var activityInstantiations = 0 }
    }

    class TestGuestActivity : android.app.Activity()
    class TestSecondaryActivity : android.app.Activity()

    class TestGuestService : Service() {
        override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
            started = true
            return START_NOT_STICKY
        }

        override fun onDestroy() {
            destroyed = true
            super.onDestroy()
        }

        override fun onBind(intent: Intent?): IBinder? = null

        companion object {
            var started = false
            var destroyed = false
        }
    }

    class TestGuestReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            receivedCount++
        }

        companion object {
            var receivedCount = 0
        }
    }

    class CountingGuestProvider : ContentProvider() {
        override fun onCreate(): Boolean {
            initializationCount++
            return true
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf("k"))
        override fun getType(uri: Uri): String = "vnd.android.cursor.dir/counting"
        override fun insert(uri: Uri, values: ContentValues?): Uri = uri
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        companion object {
            var initializationCount = 0
        }
    }

    class FailingGuestProvider : ContentProvider() {
        override fun onCreate(): Boolean {
            initializationCount++
            throw IllegalStateException("intentional attachInfo failure for regression test")
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf("k"))
        override fun getType(uri: Uri): String = "vnd.android.cursor.dir/failing"
        override fun insert(uri: Uri, values: ContentValues?): Uri = uri
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        companion object {
            var initializationCount = 0
        }
    }

    class TestGuestProvider : ContentProvider() {
        private val items = mutableListOf<String>()
        override fun onCreate(): Boolean = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            return MatrixCursor(arrayOf("k")).apply {
                items.forEach { addRow(arrayOf(it)) }
            }
        }
        override fun getType(uri: Uri): String = "vnd.android.cursor.dir/test"
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            items += values?.getAsString("k") ?: "row"
            return Uri.withAppendedPath(uri, items.size.toString())
        }
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
