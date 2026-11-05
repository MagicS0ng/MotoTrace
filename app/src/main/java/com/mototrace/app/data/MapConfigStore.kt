package com.mototrace.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BuiltinMapPreset(
    val id: String,
    val label: String,
    val urlTemplate: String,
    val defaultGcj02: Boolean
) {
    OSM_STANDARD(
        id = "osm",
        label = "OpenStreetMap 开源标准图 (免Key · WGS-84)",
        urlTemplate = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
        defaultGcj02 = false
    ),
    CYCLOSM_TOPO(
        id = "cyclosm",
        label = "CyclOSM 骑行等高线地形图 (免Key · WGS-84)",
        urlTemplate = "https://a.tile-cyclosm.openstreetmap.fr/cyclosm/{z}/{x}/{y}.png",
        defaultGcj02 = false
    ),
    CUSTOM_BYOK(
        id = "custom",
        label = "自定义瓦片源 / 个人免费 Key (BYOK)",
        urlTemplate = "",
        defaultGcj02 = true
    )
}

data class MapTileConfig(
    val presetId: String = BuiltinMapPreset.OSM_STANDARD.id,
    val customUrlTemplate: String = "",
    val useGcj02Offset: Boolean = false,
    val activeGpsBoost: Boolean = false
) {
    val effectiveUrlTemplate: String
        get() = when (presetId) {
            BuiltinMapPreset.CYCLOSM_TOPO.id -> BuiltinMapPreset.CYCLOSM_TOPO.urlTemplate
            BuiltinMapPreset.CUSTOM_BYOK.id -> customUrlTemplate.ifBlank { BuiltinMapPreset.OSM_STANDARD.urlTemplate }
            else -> BuiltinMapPreset.OSM_STANDARD.urlTemplate
        }

    val effectiveGcj02: Boolean
        get() = when (presetId) {
            BuiltinMapPreset.CUSTOM_BYOK.id -> useGcj02Offset
            else -> false
        }
}

class MapConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mototrace_prefs", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<MapTileConfig> = _config.asStateFlow()

    private fun load(): MapTileConfig {
        return MapTileConfig(
            presetId = prefs.getString("preset_id", BuiltinMapPreset.OSM_STANDARD.id) ?: BuiltinMapPreset.OSM_STANDARD.id,
            customUrlTemplate = prefs.getString("custom_url", "") ?: "",
            useGcj02Offset = prefs.getBoolean("use_gcj02", true),
            activeGpsBoost = prefs.getBoolean("active_gps_boost", false)
        )
    }

    fun update(newConfig: MapTileConfig) {
        prefs.edit()
            .putString("preset_id", newConfig.presetId)
            .putString("custom_url", newConfig.customUrlTemplate.trim())
            .putBoolean("use_gcj02", newConfig.useGcj02Offset)
            .putBoolean("active_gps_boost", newConfig.activeGpsBoost)
            .apply()
        _config.value = newConfig
    }
}
