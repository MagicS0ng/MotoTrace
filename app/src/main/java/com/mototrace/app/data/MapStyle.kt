package com.mototrace.app.data

import com.mototrace.app.BuildConfig

object MapStyleColors {
    const val DARK_CANVAS_ARGB = 0xFF141416L
    const val LIGHT_CANVAS_ARGB = 0xFFECEAE4L
    const val PIXEL_CANVAS_ARGB = 0xFFD6F0BEL
    const val DARK_VECTOR_BG_ARGB = 0xFF16171AL
    const val SATELLITE_BG_ARGB = 0xFF0F1412L

    const val DARK_CANVAS_HEX = "#141416"
    const val LIGHT_CANVAS_HEX = "#ECEAE4"
    const val PIXEL_CANVAS_HEX = "#D6F0BE"
    const val DARK_VECTOR_BG_HEX = "#16171A"
    const val SATELLITE_BG_HEX = "#0F1412"

    const val PIXEL_TILE_QUERY_KEY = "_mt_pixel"
    const val PIXEL_TILE_QUERY_VALUE = "v3"
}

internal fun tagPixelTerrainUrl(url: String): String {
    val token = "${MapStyleColors.PIXEL_TILE_QUERY_KEY}=${MapStyleColors.PIXEL_TILE_QUERY_VALUE}"
    if (token in url) return url
    val sep = if ('?' in url) '&' else '?'
    return "$url$sep$token"
}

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
                    val background = if (target.contains("dark")) {
                        MapStyleColors.DARK_VECTOR_BG_HEX
                    } else {
                        mapBackgroundColor(isDarkTheme)
                    }
                    Raster(background, listOf(RasterMapSource("custom_raster", tiles)))
                }
                else -> Remote(target)
            }
        }
    }
}

data class RasterMapSource(
    val id: String,
    val tiles: List<String>,
    val nearestResampling: Boolean = false,
    val opacity: Float = 1f
)

enum class BuiltinMapPreset(
    val id: String,
    val defaultGcj02: Boolean,
    val visuallyDark: Boolean,
    val followsAppTheme: Boolean = false
) {
    CN_AUTO(
        id = "vector_auto",
        defaultGcj02 = BuildConfig.MAP_VECTOR_GCJ02,
        visuallyDark = false,
        followsAppTheme = true
    ),
    CN_DARK_TELEMETRY(
        id = "vector_dark",
        defaultGcj02 = BuildConfig.MAP_VECTOR_GCJ02,
        visuallyDark = true
    ),
    CN_FAST_ROAD(
        id = "vector_liberty",
        defaultGcj02 = BuildConfig.MAP_VECTOR_GCJ02,
        visuallyDark = false
    ),
    CN_FAST_SAT(
        id = "sat_hybrid",
        defaultGcj02 = BuildConfig.MAP_SATELLITE_GCJ02,
        visuallyDark = true
    ),
    PIXEL_TERRAIN(
        id = "pixel_terrain",
        defaultGcj02 = BuildConfig.MAP_SATELLITE_GCJ02,
        visuallyDark = false
    ),
    VECTOR_POSITRON(
        id = "vector_positron",
        defaultGcj02 = BuildConfig.MAP_VECTOR_GCJ02,
        visuallyDark = false
    ),
    CN_AMAP_ROAD(
        id = "cn_amap_hd",
        defaultGcj02 = BuildConfig.MAP_ROAD_GCJ02,
        visuallyDark = false
    ),
    CUSTOM_BYOK(
        id = "custom",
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
            backgroundColor = MapStyleColors.SATELLITE_BG_HEX,
            sources = buildList {
                add(RasterMapSource("sat", configuredTiles(BuildConfig.MAP_SATELLITE_TILE_URL)))
                if (BuildConfig.MAP_SATELLITE_LABEL_URL.isNotEmpty()) {
                    add(RasterMapSource("roads", configuredTiles(BuildConfig.MAP_SATELLITE_LABEL_URL)))
                }
            }
        )
        PIXEL_TERRAIN -> MapStyle.Raster(
            backgroundColor = MapStyleColors.PIXEL_CANVAS_HEX,
            sources = buildList {
                add(
                    RasterMapSource(
                        id = "pixel_sat",
                        tiles = configuredTiles(BuildConfig.MAP_SATELLITE_TILE_URL).map(::tagPixelTerrainUrl),
                        nearestResampling = true
                    )
                )
                if (BuildConfig.MAP_SATELLITE_LABEL_URL.isNotEmpty()) {
                    add(
                        RasterMapSource(
                            id = "pixel_roads",
                            tiles = configuredTiles(BuildConfig.MAP_SATELLITE_LABEL_URL),
                            nearestResampling = false,
                            opacity = 0.80f
                        )
                    )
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

private fun mapBackgroundColor(isDarkTheme: Boolean): String =
    if (isDarkTheme) MapStyleColors.DARK_CANVAS_HEX else MapStyleColors.LIGHT_CANVAS_HEX

private fun configuredTiles(template: String): List<String> =
    if ("{s}" in template) {
        BuildConfig.MAP_TILE_SUBDOMAINS.split(',').map { template.replace("{s}", it) }
    } else {
        listOf(template)
    }
