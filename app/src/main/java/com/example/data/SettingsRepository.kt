package com.example.data

import android.content.Context
import androidx.annotation.StringRes
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.prismSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "prism_engine_settings"
)

enum class AppThemeMode(@StringRes val labelRes: Int, val label: String) {
    DARK(R.string.theme_dark, "Dark"),
    LIGHT(R.string.theme_light, "Light"),
    SYSTEM(R.string.theme_system, "System")
}

enum class AppLanguage(@StringRes val labelRes: Int, val label: String) {
    SYSTEM(R.string.lang_system, "System"),
    ENGLISH(R.string.lang_english, "English"),
    PERSIAN(R.string.lang_persian, "فارسی")
}

data class EngineSettings(
    val defaultThreads: Int = 8,
    val maxConcurrentDownloads: Int = 3,
    val globalSpeedLimitKbps: Int = 0, // 0 = Unlimited
    val wifiOnly: Boolean = false,
    val autoExportToDownloads: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val appLanguage: AppLanguage = AppLanguage.SYSTEM
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_THREADS = intPreferencesKey("default_threads")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent_downloads")
        val GLOBAL_SPEED_LIMIT_KBPS = intPreferencesKey("global_speed_limit_kbps")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val AUTO_EXPORT = booleanPreferencesKey("auto_export_to_downloads")
        val THEME_MODE = intPreferencesKey("theme_mode")
        val APP_LANGUAGE = intPreferencesKey("app_language")
    }

    val settings: Flow<EngineSettings> = context.prismSettingsDataStore.data.map { prefs ->
        val themeOrdinal = prefs[Keys.THEME_MODE] ?: AppThemeMode.DARK.ordinal
        val theme = AppThemeMode.entries.getOrElse(themeOrdinal) { AppThemeMode.DARK }
        val langOrdinal = prefs[Keys.APP_LANGUAGE] ?: AppLanguage.SYSTEM.ordinal
        val lang = AppLanguage.entries.getOrElse(langOrdinal) { AppLanguage.SYSTEM }
        EngineSettings(
            defaultThreads = (prefs[Keys.DEFAULT_THREADS] ?: 8).coerceIn(1, 16),
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 3).coerceIn(1, 5),
            globalSpeedLimitKbps = (prefs[Keys.GLOBAL_SPEED_LIMIT_KBPS] ?: 0).coerceAtLeast(0),
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            autoExportToDownloads = prefs[Keys.AUTO_EXPORT] ?: true,
            themeMode = theme,
            appLanguage = lang
        )
    }

    suspend fun setDefaultThreads(threads: Int) {
        context.prismSettingsDataStore.edit { it[Keys.DEFAULT_THREADS] = threads.coerceIn(1, 16) }
    }

    suspend fun setMaxConcurrentDownloads(max: Int) {
        context.prismSettingsDataStore.edit { it[Keys.MAX_CONCURRENT] = max.coerceIn(1, 5) }
    }

    suspend fun setGlobalSpeedLimitKbps(kbps: Int) {
        context.prismSettingsDataStore.edit { it[Keys.GLOBAL_SPEED_LIMIT_KBPS] = kbps.coerceAtLeast(0) }
    }

    suspend fun setWifiOnly(wifiOnly: Boolean) {
        context.prismSettingsDataStore.edit { it[Keys.WIFI_ONLY] = wifiOnly }
    }

    suspend fun setAutoExportToDownloads(enabled: Boolean) {
        context.prismSettingsDataStore.edit { it[Keys.AUTO_EXPORT] = enabled }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.prismSettingsDataStore.edit { it[Keys.THEME_MODE] = mode.ordinal }
    }

    suspend fun setAppLanguage(language: AppLanguage) {
        context.prismSettingsDataStore.edit { it[Keys.APP_LANGUAGE] = language.ordinal }
    }
}
