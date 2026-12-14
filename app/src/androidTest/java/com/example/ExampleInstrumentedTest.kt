package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.core.data.DroidSpaceRepository
import com.example.profilemanager.DeviceProfilePresets
import com.example.runtime.VirtualRuntimeRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device Android instrumentation tests for Droid Space ART + DexClassLoader runtime verification.
 */
@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {

    @Test
    fun useAppContext() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(BuildConfig.APPLICATION_ID, appContext.packageName)
    }

    @Test
    fun bundledSampleGuestApkLoadsRealApplicationAndLauncherInArt() = runBlocking {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = DroidSpaceRepository(appContext)
        assertTrue(repo.hasBundledSampleGuestApk())

        val (uri, report) = repo.inspectBundledSampleGuestApk().getOrThrow()
        assertEquals("com.droidspace.guestsample", report.packageName)
        assertEquals("com.droidspace.guestsample.GuestMainActivity", report.launchActivity)

        val profile = DeviceProfilePresets.defaultSeedProfiles().first()
        val installed = repo.installApkToDevice(profile, uri, report).getOrThrow()

        val runtime = VirtualRuntimeRegistry.loadPackage(appContext, profile, installed)
        assertEquals("com.droidspace.guestsample.GuestSampleApplication", runtime.guestApplication?.javaClass?.name)
        val mainActivityClazz = runtime.dexClassLoader.loadClass("com.droidspace.guestsample.GuestMainActivity")
        assertTrue(android.app.Activity::class.java.isAssignableFrom(mainActivityClazz))
        VirtualRuntimeRegistry.clearRuntime()
    }
}
