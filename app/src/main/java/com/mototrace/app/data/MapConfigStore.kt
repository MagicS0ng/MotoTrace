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
    CN_FAST_ROAD(
        id = "cn_road",
        label = "国内高清路网图 (免Key直连 · GCJ-02)",
        urlTemplate = "https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=8&x={x}&y={y}&z={z}",
        defaultGcj02 = true
    ),
    CN_FAST_SAT(
        id = "cn_sat",
        label = "国内卫星影像图 (免Key直连 · GCJ-02)",
        urlTemplate = "https://webst0{s}.is.autonavi.com/appmaptile?style=6&x={x}&y={y}&z={z}",
        defaultGcj02 = true
    ),
    OSM_STANDARD(
        id = "osm",
        label = "OpenStreetMap 国际标准图 (免Key · WGS-84)",
        urlTemplate = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
        defaultGcj02 = false
    ),
    CYCLOSM_TOPO(
        id = "cyclosm",
        label = "CyclOSM 等高线地形图 (免Key · WGS-84)",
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
    val presetId: String = BuiltinMapPreset.CN_FAST_ROAD.id,
    val customUrlTemplate: String = "",
    val useGcj02Offset: Boolean = true,
    val activeGpsBoost: Boolean = false
) {
    val effectiveUrlTemplate: String
        get() = when (presetId) {
            BuiltinMapPreset.CN_FAST_ROAD.id -> BuiltinMapPreset.CN_FAST_ROAD.urlTemplate
            BuiltinMapPreset.CN_FAST_SAT.id -> BuiltinMapPreset.CN_FAST_SAT.urlTemplate
            BuiltinMapPreset.OSM_STANDARD.id -> BuiltinMapPreset.OSM_STANDARD.urlTemplate
            BuiltinMapPreset.CYCLOSM_TOPO.id -> BuiltinMapPreset.CYCLOSM_TOPO.urlTemplate
            BuiltinMapPreset.CUSTOM_BYOK.id -> customUrlTemplate.ifBlank { BuiltinMapPreset.CN_FAST_ROAD.urlTemplate }
            else -> BuiltinMapPreset.CN_FAST_ROAD.urlTemplate
        }

    val effectiveGcj02: Boolean
        get() = when (presetId) {
            BuiltinMapPreset.CN_FAST_ROAD.id, BuiltinMapPreset.CN_FAST_SAT.id -> true
            BuiltinMapPreset.OSM_STANDARD.id, BuiltinMapPreset.CYCLOSM_TOPO.id -> false
            BuiltinMapPreset.CUSTOM_BYOK.id -> useGcj02Offset
            else -> true
        }
}

class MapConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mototrace_prefs", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<MapTileConfig> = _config.asStateFlow()

    private fun load(): MapTileConfig {
        return MapTileConfig(
            presetId = prefs.getString("preset_id", BuiltinMapPreset.CN_FAST_ROAD.id) ?: BuiltinMapPreset.CN_FAST_ROAD.id,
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
