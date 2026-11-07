package com.mototrace.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BuiltinMapPreset(
    val id: String,
    val shortTitle: String,
    val label: String,
    val urlTemplate: String,
    val defaultGcj02: Boolean,
    val applyDarkShader: Boolean
) {
    CN_DARK_TELEMETRY(
        id = "cn_dark",
        shortTitle = "暗夜机能",
        label = "暗夜机能路网 (高对比度 · 免Key直连)",
        urlTemplate = "https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=8&x={x}&y={y}&z={z}",
        defaultGcj02 = true,
        applyDarkShader = true
    ),
    CN_FAST_ROAD(
        id = "cn_road",
        shortTitle = "明亮街景",
        label = "标准清晰街景 (免Key直连 · GCJ-02)",
        urlTemplate = "https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=8&x={x}&y={y}&z={z}",
        defaultGcj02 = true,
        applyDarkShader = false
    ),
    CN_FAST_SAT(
        id = "cn_sat",
        shortTitle = "卫星影像",
        label = "高清卫星地形 (免Key直连 · GCJ-02)",
        urlTemplate = "https://webst0{s}.is.autonavi.com/appmaptile?style=6&x={x}&y={y}&z={z}",
        defaultGcj02 = true,
        applyDarkShader = false
    ),
    OSM_STANDARD(
        id = "osm",
        shortTitle = "OSM 国际",
        label = "OpenStreetMap 标准图 (WGS-84)",
        urlTemplate = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
        defaultGcj02 = false,
        applyDarkShader = true
    ),
    CYCLOSM_TOPO(
        id = "cyclosm",
        shortTitle = "等高地形",
        label = "CyclOSM 等高线地形图 (WGS-84)",
        urlTemplate = "https://a.tile-cyclosm.openstreetmap.fr/cyclosm/{z}/{x}/{y}.png",
        defaultGcj02 = false,
        applyDarkShader = false
    ),
    CUSTOM_BYOK(
        id = "custom",
        shortTitle = "自定义源",
        label = "自定义瓦片 / 个人免费 Key (BYOK)",
        urlTemplate = "",
        defaultGcj02 = true,
        applyDarkShader = false
    )
}

data class MapTileConfig(
    val presetId: String = BuiltinMapPreset.CN_DARK_TELEMETRY.id,
    val customUrlTemplate: String = "",
    val useGcj02Offset: Boolean = true,
    val activeGpsBoost: Boolean = false,
    val enableBluetoothAssist: Boolean = true,
    val selectedHeadsetKeys: Set<String> = emptySet(),
    val enableNavKeepAliveAssist: Boolean = true
) {
    val activePreset: BuiltinMapPreset
        get() = BuiltinMapPreset.entries.firstOrNull { it.id == presetId }
            ?: BuiltinMapPreset.CN_DARK_TELEMETRY

    val effectiveUrlTemplate: String
        get() = when (activePreset) {
            BuiltinMapPreset.CUSTOM_BYOK ->
                customUrlTemplate.ifBlank { BuiltinMapPreset.CN_DARK_TELEMETRY.urlTemplate }
            else -> activePreset.urlTemplate
        }

    val effectiveGcj02: Boolean
        get() = when (activePreset) {
            BuiltinMapPreset.CUSTOM_BYOK -> useGcj02Offset
            else -> activePreset.defaultGcj02
        }

    val effectiveDarkShader: Boolean
        get() = activePreset.applyDarkShader

    fun nextQuickStyle(): MapTileConfig {
        val cycle = listOf(
            BuiltinMapPreset.CN_DARK_TELEMETRY.id,
            BuiltinMapPreset.CN_FAST_ROAD.id,
            BuiltinMapPreset.CN_FAST_SAT.id
        )
        val nextIdx = (cycle.indexOf(presetId) + 1) % cycle.size
        return copy(presetId = cycle[nextIdx])
    }
}

class MapConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mototrace_prefs", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<MapTileConfig> = _config.asStateFlow()

    private fun load(): MapTileConfig {
        val savedPreset = prefs.getString("preset_id_v2", null)
            ?: BuiltinMapPreset.CN_DARK_TELEMETRY.id
        return MapTileConfig(
            presetId = savedPreset,
            customUrlTemplate = prefs.getString("custom_url", "") ?: "",
            useGcj02Offset = prefs.getBoolean("use_gcj02", true),
            activeGpsBoost = prefs.getBoolean("active_gps_boost", false),
            enableBluetoothAssist = prefs.getBoolean("enable_bt_assist", true),
            selectedHeadsetKeys = prefs.getStringSet("selected_headset_keys", emptySet())?.toSet().orEmpty(),
            enableNavKeepAliveAssist = prefs.getBoolean("enable_nav_keepalive_assist", true)
        )
    }

    fun update(newConfig: MapTileConfig) {
        prefs.edit()
            .putString("preset_id_v2", newConfig.presetId)
            .putString("custom_url", newConfig.customUrlTemplate.trim())
            .putBoolean("use_gcj02", newConfig.useGcj02Offset)
            .putBoolean("active_gps_boost", newConfig.activeGpsBoost)
            .putBoolean("enable_bt_assist", newConfig.enableBluetoothAssist)
            .putStringSet("selected_headset_keys", newConfig.selectedHeadsetKeys)
            .putBoolean("enable_nav_keepalive_assist", newConfig.enableNavKeepAliveAssist)
            .apply()
        _config.value = newConfig
    }
}
