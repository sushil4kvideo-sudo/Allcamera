package com.example

import android.Manifest
import android.app.Application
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
import com.example.runtime.VirtualBroadcastRouter
import com.example.runtime.VirtualContentProviderHost
import com.example.runtime.VirtualContextWrapper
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
    fun `Samsung camera invalid feature file startup failure uses degraded launch recovery`() {
        val failure = RuntimeException(
            "Application startup failed",
            RuntimeException("Feature file is not valid.")
        )

        assertTrue(
            SamsungCameraStartupRecovery.shouldContinueWithoutApplicationOnCreate(
                SamsungCameraStartupRecovery.SAMSUNG_CAMERA_PACKAGE,
                failure
            )
        )
    }

    @Test
    fun `Samsung camera recovery does not swallow unrelated failures or other packages`() {
        val featureFailure = RuntimeException("Feature file is not valid.")
        val unrelatedFailure = IllegalStateException("Camera service unavailable")

        assertFalse(
            SamsungCameraStartupRecovery.shouldContinueWithoutApplicationOnCreate(
                "com.example.othercamera",
                featureFailure
            )
        )
        assertFalse(
            SamsungCameraStartupRecovery.shouldContinueWithoutApplicationOnCreate(
                SamsungCameraStartupRecovery.SAMSUNG_CAMERA_PACKAGE,
                unrelatedFailure
            )
        )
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
        assertEquals(CompatibilityStatus.UNSUPPORTED, samsungLaunchStage.status)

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
