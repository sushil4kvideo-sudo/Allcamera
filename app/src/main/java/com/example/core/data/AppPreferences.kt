package com.example.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.droidSpaceDataStore by preferencesDataStore(name = "droid_space_settings")

data class DroidSpaceSettings(
    val darkTheme: Boolean = false,
    val dynamicColor: Boolean = false,
    val sandboxProcessIsolation: Boolean = true,
    val readOnlyDexEnforcement: Boolean = true,
    val autoCrashRecovery: Boolean = true,
    val defaultRamMb: Int = 4096,
    val defaultStorageQuotaMb: Int = 8192,
    val preferredEngineBackend: String = "SANDBOX_USER_SPACE"
)

class AppPreferencesRepository(private val context: Context) {

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val SANDBOX_ISOLATION = booleanPreferencesKey("sandbox_isolation")
        val READ_ONLY_DEX = booleanPreferencesKey("read_only_dex")
        val AUTO_CRASH_RECOVERY = booleanPreferencesKey("auto_crash_recovery")
        val DEFAULT_RAM_MB = intPreferencesKey("default_ram_mb")
        val DEFAULT_STORAGE_QUOTA_MB = intPreferencesKey("default_storage_quota_mb")
        val PREFERRED_BACKEND = stringPreferencesKey("preferred_backend")
    }

    val settingsFlow: Flow<DroidSpaceSettings> = context.droidSpaceDataStore.data.map { prefs ->
        DroidSpaceSettings(
            darkTheme = prefs[Keys.DARK_THEME] ?: false,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: false,
            sandboxProcessIsolation = prefs[Keys.SANDBOX_ISOLATION] ?: true,
            readOnlyDexEnforcement = prefs[Keys.READ_ONLY_DEX] ?: true,
            autoCrashRecovery = prefs[Keys.AUTO_CRASH_RECOVERY] ?: true,
            defaultRamMb = prefs[Keys.DEFAULT_RAM_MB] ?: 4096,
            defaultStorageQuotaMb = prefs[Keys.DEFAULT_STORAGE_QUOTA_MB] ?: 8192,
            preferredEngineBackend = prefs[Keys.PREFERRED_BACKEND] ?: "SANDBOX_USER_SPACE"
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.droidSpaceDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.droidSpaceDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setSandboxProcessIsolation(enabled: Boolean) {
        context.droidSpaceDataStore.edit { it[Keys.SANDBOX_ISOLATION] = enabled }
    }

    suspend fun setReadOnlyDexEnforcement(enabled: Boolean) {
        context.droidSpaceDataStore.edit { it[Keys.READ_ONLY_DEX] = enabled }
    }

    suspend fun setAutoCrashRecovery(enabled: Boolean) {
        context.droidSpaceDataStore.edit { it[Keys.AUTO_CRASH_RECOVERY] = enabled }
    }

    suspend fun setDefaultResourceLimits(ramMb: Int, storageQuotaMb: Int) {
        context.droidSpaceDataStore.edit {
            it[Keys.DEFAULT_RAM_MB] = ramMb
            it[Keys.DEFAULT_STORAGE_QUOTA_MB] = storageQuotaMb
        }
    }

    suspend fun setPreferredBackend(backend: String) {
        context.droidSpaceDataStore.edit { it[Keys.PREFERRED_BACKEND] = backend }
    }
}
