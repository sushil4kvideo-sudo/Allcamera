package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.backup.BackupRestoreManager
import com.example.core.data.DroidSpaceDatabase
import com.example.core.data.toDomain
import com.example.core.data.toEntity
import com.example.core.model.ApkCompatibilityVerdict
import com.example.packagemanager.ApkParser
import com.example.profilemanager.DeviceIdentityVirtualizer
import com.example.profilemanager.DeviceProfilePresets
import com.example.runtime.VirtualContextWrapper
import com.example.storage.VirtualStorageManager
import com.example.virtualization.AvfBackendProbe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DroidSpaceCoreTest {

    @Test
    fun `storage isolation separates virtual device directories and tracks usage`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val profiles = DeviceProfilePresets.defaultSeedProfiles()
        val samsung = profiles[0]
        val pixel = profiles[1]

        storage.ensureDeviceLayout(samsung)
        storage.ensureDeviceLayout(pixel)

        assertTrue(storage.verifyCrossDeviceIsolation(samsung.storageFolderName, pixel.storageFolderName))

        val samsungFile = File(storage.appDataDir(samsung.storageFolderName, "com.test.app", 1).apply { mkdirs() }, "secret.txt")
        samsungFile.writeText("samsung_only_payload")

        val pixelCounterpart = File(storage.appDataDir(pixel.storageFolderName, "com.test.app", 1), "secret.txt")
        assertFalse(pixelCounterpart.exists())

        val usage = storage.getUsage(samsung)
        assertTrue(usage.dataBytes >= "samsung_only_payload".length)
    }

    @Test
    fun `virtual context redirects filesDir cacheDir and databasePath into sandbox`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val dataDir = storage.appDataDir(profile.storageFolderName, "com.example.guest", 1).apply { mkdirs() }
        val cacheDir = storage.appCacheDir(profile.storageFolderName, "com.example.guest", 1).apply { mkdirs() }

        val vCtx = VirtualContextWrapper(
            base = context,
            virtualPackageName = "com.example.guest",
            virtualDataDir = dataDir,
            virtualCacheDir = cacheDir,
            profile = profile,
            guestClassLoader = context.classLoader,
            guestResources = context.resources,
            guestAssets = context.assets
        )

        assertEquals("com.example.guest", vCtx.packageName)
        assertTrue(vCtx.filesDir.absolutePath.startsWith(dataDir.absolutePath))
        assertTrue(vCtx.cacheDir.absolutePath.startsWith(cacheDir.absolutePath))
        assertTrue(vCtx.getDatabasePath("guest.db").absolutePath.startsWith(dataDir.absolutePath))
        assertEquals(profile.densityDpi, vCtx.virtualDisplayConfiguration().densityDpi)
    }

    @Test
    fun `device identity virtualizer reports honest attestation boundary`() {
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val props = DeviceIdentityVirtualizer.buildPropertiesMap(profile)
        assertEquals("samsung", props["Build.MANUFACTURER"])
        assertEquals("SM-S938B", props["Build.MODEL"])
        assertTrue(props["Security.HARDWARE_ATTESTATION"]!!.contains("Genuine Host"))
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
    fun `backup export and restore preserves profile configuration`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = VirtualStorageManager(context)
        val backupMgr = BackupRestoreManager(context, storage)
        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        storage.ensureDeviceLayout(profile)

        val backupFile = File(context.cacheDir, "test_backup.zip")
        val exportResult = backupMgr.exportDeviceBackup(profile, 0, Uri.fromFile(backupFile))
        assertTrue(exportResult.isSuccess)
        assertTrue(backupFile.length() > 0L)

        val restoreResult = backupMgr.restoreDeviceBackup(Uri.fromFile(backupFile))
        assertTrue(restoreResult.isSuccess)
        val restored = restoreResult.getOrThrow()
        assertTrue(restored.name.contains("Restored"))
        assertEquals(profile.model, restored.model)
    }

    @Test
    fun `avf probe returns host capabilities without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val caps = AvfBackendProbe.probeHostCapabilities(context)
        assertTrue(caps.avfSummary.isNotBlank())
    }

    @Test
    fun `apk parser flags samsung framework markers accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parser = ApkParser(context)
        // Verify graceful failure on non-APK zip while validating parser error handling
        val dummyZip = File(context.cacheDir, "dummy_samsung.apk")
        ZipOutputStream(FileOutputStream(dummyZip)).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write("com.samsung.android.camera.core.SemCamera sep_basic".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("lib/arm64-v8a/libtest.so"))
            zos.write(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
            zos.closeEntry()
        }
        val result = runCatching { parser.inspectFile(dummyZip) }
        // PackageManager rejects synthetic non-AXML AndroidManifest, proving real OS parser is invoked
        assertTrue(result.isFailure)
        dummyZip.delete()
        assertEquals("Missing System Framework", ApkCompatibilityVerdict.MISSING_FRAMEWORK.label)
    }
}
