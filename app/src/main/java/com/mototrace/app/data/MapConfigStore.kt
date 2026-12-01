package com.mototrace.app.data

import android.content.Context
import android.icu.util.LocaleData
import android.icu.util.ULocale
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class AppThemeMode(val id: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    PIXEL("pixel");

    companion object {
        fun fromId(id: String?): AppThemeMode =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

enum class DistanceUnitMode(val id: String) {
    AUTO("auto"),
    METRIC("metric"),
    IMPERIAL("imperial");

    fun resolve(locale: Locale = Locale.getDefault()): DistanceUnitSystem = when (this) {
        METRIC -> DistanceUnitSystem.METRIC
        IMPERIAL -> DistanceUnitSystem.IMPERIAL
        AUTO -> DistanceUnitSystem.fromLocale(locale)
    }

    companion object {
        fun fromId(id: String?): DistanceUnitMode =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class DistanceUnitSystem {
    METRIC,
    IMPERIAL;

    companion object {
        private val IMPERIAL_ROAD_COUNTRIES = setOf("US", "GB", "LR", "MM")

        /**
         * Resolves road distance & elevation units from [locale]:
         * 1. Explicit Unicode `-u-ms-*` regional preference override (Android 14+ Regional Preferences).
         * 2. Android ICU [LocaleData.getMeasurementSystem] when running on device (API 28+).
         * 3. Deterministic ISO country fallback (`US`, `GB`, `LR`, `MM` use miles on road signs).
         */
        fun fromLocale(locale: Locale): DistanceUnitSystem {
            val msExt = runCatching { locale.getUnicodeLocaleType("ms") }
                .getOrNull()
                ?.lowercase(Locale.ROOT)
            when (msExt) {
                "ussystem", "uksystem", "imperial" -> return IMPERIAL
                "metric" -> return METRIC
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val icuResult = runCatching {
                    when (LocaleData.getMeasurementSystem(ULocale.forLocale(locale))) {
                        LocaleData.MeasurementSystem.US,
                        LocaleData.MeasurementSystem.UK -> IMPERIAL
                        LocaleData.MeasurementSystem.SI -> METRIC
                        else -> null
                    }
                }.getOrNull()
                if (icuResult != null) return icuResult
            }

            return if (locale.country.uppercase(Locale.ROOT) in IMPERIAL_ROAD_COUNTRIES) {
                IMPERIAL
            } else {
                METRIC
            }
        }
    }
}

data class MapTileConfig(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val unitMode: DistanceUnitMode = DistanceUnitMode.AUTO,
    val presetId: String = BuiltinMapPreset.defaultPreset.id,
    val customUrlTemplate: String = "",
    val useGcj02Offset: Boolean = false,
    val enableBluetoothAssist: Boolean = true,
    val selectedHeadsetKeys: Set<String> = emptySet(),
    val enableNavKeepAliveAssist: Boolean = true,
    val enableMusicMemory: Boolean = true
) {
    val activePreset: BuiltinMapPreset
        get() = BuiltinMapPreset.fromId(presetId)

    fun resolveStyle(isAppDarkTheme: Boolean): MapStyle = when (activePreset) {
        BuiltinMapPreset.CUSTOM_BYOK -> MapStyle.fromCustomUrl(customUrlTemplate, isAppDarkTheme)
        else -> activePreset.resolveStyle(isAppDarkTheme)
    }

    val effectiveGcj02: Boolean
        get() = when (activePreset) {
            BuiltinMapPreset.CUSTOM_BYOK -> if (customUrlTemplate.isBlank()) {
                BuiltinMapPreset.CN_AUTO.defaultGcj02
            } else {
                useGcj02Offset
            }
            else -> activePreset.defaultGcj02
        }

    fun isMapVisuallyDark(isAppDarkTheme: Boolean): Boolean = when {
        activePreset.followsAppTheme -> isAppDarkTheme
        else -> activePreset.visuallyDark
    }

    fun nextQuickStyle(): MapTileConfig {
        val cycle = BuiltinMapPreset.quickStyles
        val curIdx = cycle.indexOfFirst { it.id == presetId }
        val nextPreset = cycle[(curIdx + 1) % cycle.size]
        return copy(presetId = nextPreset.id, useGcj02Offset = nextPreset.defaultGcj02)
    }
}

class MapConfigStore(context: Context) {
    companion object {
        private const val PREFS_NAME = "mototrace_prefs"
        private const val KEY_THEME_MODE = "app_theme_mode_v1"
        private const val KEY_UNIT_MODE = "distance_unit_mode_v1"
        private const val KEY_PRESET_ID = "preset_id_v4"
        private const val KEY_CUSTOM_URL = "custom_url"
        private const val KEY_USE_GCJ02 = "use_gcj02_v4"
        private const val KEY_ENABLE_BT_ASSIST = "enable_bt_assist"
        private const val KEY_SELECTED_HEADSET_MACS = "selected_headset_macs_v2"
        private const val KEY_ENABLE_NAV_KEEPALIVE = "enable_nav_keepalive_assist"
        private const val KEY_ENABLE_MUSIC_MEMORY = "enable_music_memory_v1"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<MapTileConfig> = _config.asStateFlow()

    private fun load(): MapTileConfig {
        val savedTheme = AppThemeMode.fromId(prefs.getString(KEY_THEME_MODE, null))
        val savedUnit = DistanceUnitMode.fromId(prefs.getString(KEY_UNIT_MODE, null))
        val preset = BuiltinMapPreset.fromId(prefs.getString(KEY_PRESET_ID, BuiltinMapPreset.defaultPreset.id))
        return MapTileConfig(
            themeMode = savedTheme,
            unitMode = savedUnit,
            presetId = preset.id,
            customUrlTemplate = prefs.getString(KEY_CUSTOM_URL, "") ?: "",
            useGcj02Offset = prefs.getBoolean(KEY_USE_GCJ02, preset.defaultGcj02),
            enableBluetoothAssist = prefs.getBoolean(KEY_ENABLE_BT_ASSIST, true),
            selectedHeadsetKeys = prefs.getStringSet(KEY_SELECTED_HEADSET_MACS, emptySet())?.toSet().orEmpty(),
            enableNavKeepAliveAssist = prefs.getBoolean(KEY_ENABLE_NAV_KEEPALIVE, true),
            enableMusicMemory = prefs.getBoolean(KEY_ENABLE_MUSIC_MEMORY, true)
        )
    }

    fun update(newConfig: MapTileConfig) {
        prefs.edit()
            .putString(KEY_THEME_MODE, newConfig.themeMode.id)
            .putString(KEY_UNIT_MODE, newConfig.unitMode.id)
            .putString(KEY_PRESET_ID, newConfig.presetId)
            .putString(KEY_CUSTOM_URL, newConfig.customUrlTemplate.trim())
            .putBoolean(KEY_USE_GCJ02, newConfig.useGcj02Offset)
            .putBoolean(KEY_ENABLE_BT_ASSIST, newConfig.enableBluetoothAssist)
            .putStringSet(KEY_SELECTED_HEADSET_MACS, newConfig.selectedHeadsetKeys)
            .putBoolean(KEY_ENABLE_NAV_KEEPALIVE, newConfig.enableNavKeepAliveAssist)
            .putBoolean(KEY_ENABLE_MUSIC_MEMORY, newConfig.enableMusicMemory)
            .apply()
        _config.value = newConfig
    }
}
