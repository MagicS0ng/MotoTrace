package com.mototrace.app.data

import com.mototrace.app.BuildConfig

sealed interface MapStyle {
    data class Remote(val url: String) : MapStyle

    data class Raster(
        val backgroundColor: String,
        val sources: List<RasterMapSource>
    ) : MapStyle

    companion object {
        fun fromCustomUrl(url: String, isDarkTheme: Boolean): MapStyle {
            val target = url.trim()
            return when {
                target.isEmpty() -> BuiltinMapPreset.CN_AUTO.resolveStyle(isDarkTheme)
                // Preserve custom values accepted by earlier versions.
                target == "builtin://amap_sat_hybrid" -> BuiltinMapPreset.CN_FAST_SAT.resolveStyle(isDarkTheme)
                target == "builtin://amap_road_hd" -> BuiltinMapPreset.CN_AMAP_ROAD.resolveStyle(isDarkTheme)
                listOf("{z}", "{x}", "{y}").all { it in target } -> {
                    val tiles = if ("{s}" in target) {
                        listOf("a", "b", "c").map { target.replace("{s}", it) }
                    } else {
                        listOf(target)
                    }
                    val background = if (target.contains("dark")) "#16171A" else mapBackgroundColor(isDarkTheme)
                    Raster(background, listOf(RasterMapSource("custom_raster", tiles)))
                }
                else -> Remote(target)
            }
        }
    }
}

data class RasterMapSource(val id: String, val tiles: List<String>)

enum class BuiltinMapPreset(
    val id: String,
    val shortTitle: String,
    val label: String,
    val defaultGcj02: Boolean,
    val visuallyDark: Boolean,
    val followsAppTheme: Boolean = false
) {
    CN_AUTO(
        id = "vector_auto",
        shortTitle = "跟随外观",
        label = "MapLibre 矢量引擎 · 自动随深浅色切换 (${coordinateLabel(BuildConfig.MAP_VECTOR_GCJ02)})",
        defaultGcj02 = BuildConfig.MAP_VECTOR_GCJ02,
        visuallyDark = false,
        followsAppTheme = true
    ),
    CN_DARK_TELEMETRY(
        id = "vector_dark",
        shortTitle = "暗夜矢量",
        label = "MapLibre 原生暗夜矢量路网 (${coordinateLabel(BuildConfig.MAP_VECTOR_GCJ02)})",
        defaultGcj02 = BuildConfig.MAP_VECTOR_GCJ02,
        visuallyDark = true
    ),
    CN_FAST_ROAD(
        id = "vector_liberty",
        shortTitle = "立体地形",
        label = "MapLibre 浅色矢量地图 (${coordinateLabel(BuildConfig.MAP_VECTOR_GCJ02)})",
        defaultGcj02 = BuildConfig.MAP_VECTOR_GCJ02,
        visuallyDark = false
    ),
    CN_FAST_SAT(
        id = "sat_hybrid",
        shortTitle = "高清卫星",
        label = "卫星影像 (${coordinateLabel(BuildConfig.MAP_SATELLITE_GCJ02)})",
        defaultGcj02 = BuildConfig.MAP_SATELLITE_GCJ02,
        visuallyDark = true
    ),
    VECTOR_POSITRON(
        id = "vector_positron",
        shortTitle = "极简浅色",
        label = "MapLibre 极简浅色地图 (${coordinateLabel(BuildConfig.MAP_VECTOR_GCJ02)})",
        defaultGcj02 = BuildConfig.MAP_VECTOR_GCJ02,
        visuallyDark = false
    ),
    CN_AMAP_ROAD(
        id = "cn_amap_hd",
        shortTitle = "国内详图",
        label = "道路瓦片地图 (${coordinateLabel(BuildConfig.MAP_ROAD_GCJ02)})",
        defaultGcj02 = BuildConfig.MAP_ROAD_GCJ02,
        visuallyDark = false
    ),
    CUSTOM_BYOK(
        id = "custom",
        shortTitle = "自定义源",
        label = "自定义 MapLibre 矢量样式或 {z}/{x}/{y} 瓦片地址",
        defaultGcj02 = false,
        visuallyDark = false
    );

    fun resolveStyle(isDarkTheme: Boolean): MapStyle = when (this) {
        CN_AUTO, CUSTOM_BYOK ->
            (if (isDarkTheme) CN_DARK_TELEMETRY else CN_FAST_ROAD).resolveStyle(isDarkTheme)
        CN_DARK_TELEMETRY -> MapStyle.Remote(BuildConfig.MAP_DARK_STYLE_URL)
        CN_FAST_ROAD -> MapStyle.Remote(BuildConfig.MAP_LIGHT_STYLE_URL)
        VECTOR_POSITRON -> MapStyle.Remote(BuildConfig.MAP_POSITRON_STYLE_URL)
        CN_FAST_SAT -> MapStyle.Raster(
            backgroundColor = "#0F1412",
            sources = buildList {
                add(RasterMapSource("sat", configuredTiles(BuildConfig.MAP_SATELLITE_TILE_URL)))
                if (BuildConfig.MAP_SATELLITE_LABEL_URL.isNotEmpty()) {
                    add(RasterMapSource("roads", configuredTiles(BuildConfig.MAP_SATELLITE_LABEL_URL)))
                }
            }
        )
        CN_AMAP_ROAD -> MapStyle.Raster(
            backgroundColor = mapBackgroundColor(isDarkTheme),
            sources = listOf(
                RasterMapSource("amap_hd", configuredTiles(BuildConfig.MAP_ROAD_TILE_URL))
            )
        )
    }

    companion object {
        val defaultPreset: BuiltinMapPreset get() = fromId(BuildConfig.MAP_DEFAULT_PRESET)

        val quickStyles: List<BuiltinMapPreset> = listOf(CN_AUTO, CN_DARK_TELEMETRY, CN_FAST_ROAD, CN_FAST_SAT)
        val additionalStyles: List<BuiltinMapPreset> = entries.filterNot { it in quickStyles }

        fun fromId(id: String?): BuiltinMapPreset = entries.firstOrNull { it.id == id } ?: CN_AUTO
    }
}

private fun mapBackgroundColor(isDarkTheme: Boolean): String = if (isDarkTheme) "#141416" else "#ECEAE4"

private fun coordinateLabel(gcj02: Boolean): String = if (gcj02) "GCJ-02" else "WGS-84"

private fun configuredTiles(template: String): List<String> =
    if ("{s}" in template) {
        BuildConfig.MAP_TILE_SUBDOMAINS.split(',').map { template.replace("{s}", it) }
    } else {
        listOf(template)
    }
