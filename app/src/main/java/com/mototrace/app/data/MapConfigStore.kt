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
    val subdomains: List<String>,
    val defaultGcj02: Boolean,
    val applyDarkShader: Boolean
) {
    CN_DARK_TELEMETRY(
        id = "cn_dark",
        shortTitle = "暗夜机能",
        label = "暗夜机能路网 (高对比度 · 免Key直连)",
        urlTemplate = "https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=8&x={x}&y={y}&z={z}",
        subdomains = listOf("1", "2", "3", "4"),
        defaultGcj02 = true,
        applyDarkShader = true
    ),
    CN_FAST_ROAD(
        id = "cn_road",
        shortTitle = "明亮街景",
        label = "标准清晰街景 (免Key直连 · GCJ-02)",
        urlTemplate = "https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=8&x={x}&y={y}&z={z}",
        subdomains = listOf("1", "2", "3", "4"),
        defaultGcj02 = true,
        applyDarkShader = false
    ),
    CN_FAST_SAT(
        id = "cn_sat",
        shortTitle = "卫星影像",
        label = "高清卫星地形 (免Key直连 · GCJ-02)",
        urlTemplate = "https://webst0{s}.is.autonavi.com/appmaptile?style=6&x={x}&y={y}&z={z}",
        subdomains = listOf("1", "2", "3", "4"),
        defaultGcj02 = true,
        applyDarkShader = false
    ),
    OSM_STANDARD(
        id = "osm",
        shortTitle = "OSM 国际",
        label = "OpenStreetMap 标准图 (WGS-84)",
        urlTemplate = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
        subdomains = listOf("a", "b", "c"),
        defaultGcj02 = false,
        applyDarkShader = true
    ),
    CYCLOSM_TOPO(
        id = "cyclosm",
        shortTitle = "等高地形",
        label = "CyclOSM 等高线地形图 (WGS-84)",
        urlTemplate = "https://{s}.tile-cyclosm.openstreetmap.fr/cyclosm/{z}/{x}/{y}.png",
        subdomains = listOf("a", "b", "c"),
        defaultGcj02 = false,
        applyDarkShader = false
    ),
    CUSTOM_BYOK(
        id = "custom",
        shortTitle = "自定义源",
        label = "自定义瓦片 / 个人免费 Key (BYOK)",
        urlTemplate = "",
        subdomains = listOf("a", "b", "c"),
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

    val effectiveSubdomains: List<String>
        get() = when (activePreset) {
            BuiltinMapPreset.CUSTOM_BYOK ->
                if (customUrlTemplate.isBlank()) BuiltinMapPreset.CN_DARK_TELEMETRY.subdomains
                else BuiltinMapPreset.CUSTOM_BYOK.subdomains
            else -> activePreset.subdomains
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
    companion object {
        private const val PREFS_NAME = "mototrace_prefs"
        private const val KEY_PRESET_ID = "preset_id_v2"
        private const val KEY_CUSTOM_URL = "custom_url"
        private const val KEY_USE_GCJ02 = "use_gcj02"
        private const val KEY_ACTIVE_GPS_BOOST = "active_gps_boost"
        private const val KEY_ENABLE_BT_ASSIST = "enable_bt_assist"
        private const val KEY_SELECTED_HEADSET_MACS = "selected_headset_macs_v2"
        private const val KEY_ENABLE_NAV_KEEPALIVE = "enable_nav_keepalive_assist"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<MapTileConfig> = _config.asStateFlow()

    private fun load(): MapTileConfig {
        val savedPreset = prefs.getString(KEY_PRESET_ID, null)
            ?: BuiltinMapPreset.CN_DARK_TELEMETRY.id
        return MapTileConfig(
            presetId = savedPreset,
            customUrlTemplate = prefs.getString(KEY_CUSTOM_URL, "") ?: "",
            useGcj02Offset = prefs.getBoolean(KEY_USE_GCJ02, true),
            activeGpsBoost = prefs.getBoolean(KEY_ACTIVE_GPS_BOOST, false),
            enableBluetoothAssist = prefs.getBoolean(KEY_ENABLE_BT_ASSIST, true),
            selectedHeadsetKeys = prefs.getStringSet(KEY_SELECTED_HEADSET_MACS, emptySet())?.toSet().orEmpty(),
            enableNavKeepAliveAssist = prefs.getBoolean(KEY_ENABLE_NAV_KEEPALIVE, true)
        )
    }

    fun update(newConfig: MapTileConfig) {
        prefs.edit()
            .putString(KEY_PRESET_ID, newConfig.presetId)
            .putString(KEY_CUSTOM_URL, newConfig.customUrlTemplate.trim())
            .putBoolean(KEY_USE_GCJ02, newConfig.useGcj02Offset)
            .putBoolean(KEY_ACTIVE_GPS_BOOST, newConfig.activeGpsBoost)
            .putBoolean(KEY_ENABLE_BT_ASSIST, newConfig.enableBluetoothAssist)
            .putStringSet(KEY_SELECTED_HEADSET_MACS, newConfig.selectedHeadsetKeys)
            .putBoolean(KEY_ENABLE_NAV_KEEPALIVE, newConfig.enableNavKeepAliveAssist)
            .apply()
        _config.value = newConfig
    }
}
