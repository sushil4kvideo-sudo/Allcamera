package com.example.runtime

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import com.example.core.model.VirtualDeviceProfile
import com.example.profilemanager.DeviceIdentityVirtualizer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Isolated guest ContextWrapper that redirects every storage, database, cache, SharedPreferences,
 * and display Configuration lookup into the virtual device's sandbox directory.
 */
class VirtualContextWrapper(
    base: Context,
    private val virtualPackageName: String,
    private val virtualDataDir: File,
    private val virtualCacheDir: File,
    private val profile: VirtualDeviceProfile,
    private val guestClassLoader: ClassLoader,
    private val guestResources: Resources?,
    private val guestAssets: AssetManager?
) : ContextWrapper(base) {

    private val virtualFilesDir = File(virtualDataDir, "files").apply { mkdirs() }
    private val virtualPrefsDir = File(virtualDataDir, "shared_prefs").apply { mkdirs() }
    private val virtualDbDir = File(virtualDataDir, "databases").apply { mkdirs() }
    private val virtualExtFilesDir = File(virtualDataDir, "external_files").apply { mkdirs() }

    private val virtualConfig: Configuration =
        DeviceIdentityVirtualizer.createVirtualConfiguration(base.resources.configuration, profile)

    override fun getPackageName(): String = virtualPackageName

    override fun getDataDir(): File = virtualDataDir

    override fun getFilesDir(): File = virtualFilesDir

    override fun getCacheDir(): File = virtualCacheDir.apply { mkdirs() }

    override fun getCodeCacheDir(): File = File(virtualCacheDir, "code_cache").apply { mkdirs() }

    override fun getExternalFilesDir(type: String?): File =
        if (type == null) virtualExtFilesDir else File(virtualExtFilesDir, type).apply { mkdirs() }

    override fun getDir(name: String?, mode: Int): File =
        File(virtualDataDir, "app_${name ?: "default"}").apply { mkdirs() }

    override fun getDatabasePath(name: String?): File =
        File(virtualDbDir, name ?: "virtual.db")

    override fun openFileOutput(name: String, mode: Int): FileOutputStream {
        val target = File(virtualFilesDir, name)
        return FileOutputStream(target, (mode and MODE_APPEND) != 0)
    }

    override fun openFileInput(name: String): FileInputStream =
        FileInputStream(File(virtualFilesDir, name))

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
        val scopedName = "ds_${virtualPackageName}_${name ?: "default"}"
        return super.getSharedPreferences(scopedName, mode)
    }

    override fun getClassLoader(): ClassLoader = guestClassLoader

    override fun getResources(): Resources = guestResources ?: super.getResources()

    override fun getAssets(): AssetManager = guestAssets ?: super.getAssets()

    override fun createConfigurationContext(overrideConfiguration: Configuration): Context {
        val merged = DeviceIdentityVirtualizer.createVirtualConfiguration(overrideConfiguration, profile)
        return super.createConfigurationContext(merged)
    }

    fun virtualDisplayConfiguration(): Configuration = virtualConfig
}
