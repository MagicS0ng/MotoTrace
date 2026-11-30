package com.mototrace.app

import com.mototrace.app.data.AppThemeMode
import com.mototrace.app.data.BuiltinMapPreset
import com.mototrace.app.data.MapStyle
import com.mototrace.app.data.MapTileConfig
import com.mototrace.app.data.RasterMapSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapStyleTest {
    @Test
    fun `theme-aware CN_AUTO preset syncs MapLibre vector style with app theme while explicit presets override cleanly`() {
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromId(null))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromId("light"))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromId("dark"))

        val autoCfg = MapTileConfig(presetId = BuiltinMapPreset.CN_AUTO.id)
        assertEquals(
            MapStyle.Remote(BuildConfig.MAP_DARK_STYLE_URL),
            autoCfg.resolveStyle(isAppDarkTheme = true)
        )
        assertEquals(
            MapStyle.Remote(BuildConfig.MAP_LIGHT_STYLE_URL),
            autoCfg.resolveStyle(isAppDarkTheme = false)
        )
        assertTrue(autoCfg.isMapVisuallyDark(isAppDarkTheme = true))
        assertFalse(autoCfg.isMapVisuallyDark(isAppDarkTheme = false))
        assertEquals(BuildConfig.MAP_VECTOR_GCJ02, autoCfg.effectiveGcj02)

        val roadCfg = MapTileConfig(presetId = BuiltinMapPreset.CN_FAST_ROAD.id)
        assertEquals(
            MapStyle.Remote(BuildConfig.MAP_LIGHT_STYLE_URL),
            roadCfg.resolveStyle(isAppDarkTheme = true)
        )

        val darkCfg = MapTileConfig(presetId = BuiltinMapPreset.CN_DARK_TELEMETRY.id)
        assertEquals(
            MapStyle.Remote(BuildConfig.MAP_DARK_STYLE_URL),
            darkCfg.resolveStyle(isAppDarkTheme = false)
        )

        val satCfg = MapTileConfig(presetId = BuiltinMapPreset.CN_FAST_SAT.id)
        assertTrue(satCfg.isMapVisuallyDark(isAppDarkTheme = false))
        assertEquals(BuildConfig.MAP_SATELLITE_GCJ02, satCfg.effectiveGcj02)
    }

    @Test
    fun `saved preset IDs select their configured coordinate system`() {
        val ids = listOf("vector_auto", "vector_dark", "vector_liberty", "sat_hybrid", "vector_positron", "cn_amap_hd", "custom")
        assertEquals(ids, BuiltinMapPreset.entries.map { it.id })
        ids.forEach { id ->
            val config = MapTileConfig(presetId = id)
            assertEquals(id, config.activePreset.id)
            val expectedGcj02 = when (id) {
                "sat_hybrid" -> BuildConfig.MAP_SATELLITE_GCJ02
                "cn_amap_hd" -> BuildConfig.MAP_ROAD_GCJ02
                else -> BuildConfig.MAP_VECTOR_GCJ02
            }
            assertEquals(expectedGcj02, config.effectiveGcj02)
        }
        assertEquals(BuiltinMapPreset.CN_AUTO, BuiltinMapPreset.fromId("unknown"))
        assertEquals(BuiltinMapPreset.CN_AUTO, BuiltinMapPreset.fromId(null))
    }

    @Test
    fun `satellite labels stay above imagery and can be omitted`() {
        val style = MapTileConfig(presetId = "sat_hybrid").resolveStyle(false) as MapStyle.Raster
        assertEquals("#0F1412", style.backgroundColor)
        val hasLabels = BuildConfig.MAP_SATELLITE_LABEL_URL.isNotEmpty()
        assertEquals(if (hasLabels) listOf("sat", "roads") else listOf("sat"), style.sources.map { it.id })
        assertTileTemplate(BuildConfig.MAP_SATELLITE_TILE_URL, style.sources[0].tiles)
        if (hasLabels) assertTileTemplate(BuildConfig.MAP_SATELLITE_LABEL_URL, style.sources[1].tiles)
        assertEquals(style, MapTileConfig(presetId = "sat_hybrid").resolveStyle(true))
    }

    @Test
    fun `road map uses configured tiles without changing themed background`() {
        val config = MapTileConfig(presetId = "cn_amap_hd")
        val light = config.resolveStyle(false) as MapStyle.Raster
        val dark = config.resolveStyle(true) as MapStyle.Raster
        assertEquals("#ECEAE4", light.backgroundColor)
        assertEquals("#141416", dark.backgroundColor)
        assertEquals(light.sources, dark.sources)
        assertEquals("amap_hd", light.sources.single().id)
        assertTileTemplate(BuildConfig.MAP_ROAD_TILE_URL, light.sources.single().tiles)
    }

    @Test
    fun `build default applies to new configurations without replacing explicit choices`() {
        assertEquals(BuildConfig.MAP_DEFAULT_PRESET, MapTileConfig().presetId)
        assertEquals("vector_auto", MapTileConfig(presetId = "vector_auto").presetId)
        val fallback = MapTileConfig(presetId = "custom", customUrlTemplate = "  ")
        assertEquals(BuildConfig.MAP_VECTOR_GCJ02, fallback.effectiveGcj02)
        assertEquals(MapStyle.Remote(BuildConfig.MAP_LIGHT_STYLE_URL), fallback.resolveStyle(false))
    }

    private fun assertTileTemplate(template: String, tiles: List<String>) {
        if ("{s}" !in template) {
            assertEquals(listOf(template), tiles)
        } else {
            val subdomains = BuildConfig.MAP_TILE_SUBDOMAINS.split(',')
            assertEquals(subdomains.size, tiles.size)
            subdomains.zip(tiles).forEach { (subdomain, tile) ->
                assertEquals(template.replace("{s}", subdomain), tile)
            }
        }
    }

    @Test
    fun `custom tile sources expand subdomains without changing query parameters`() {
        val style = MapTileConfig(
            presetId = "custom",
            customUrlTemplate = "  https://{s}.example.test/{z}/{x}/{y}.png?token=abc&scale=2  ",
            useGcj02Offset = true
        ).resolveStyle(true)
        assertEquals(
            MapStyle.Raster(
                "#141416",
                listOf(RasterMapSource("custom_raster", listOf(
                    "https://a.example.test/{z}/{x}/{y}.png?token=abc&scale=2",
                    "https://b.example.test/{z}/{x}/{y}.png?token=abc&scale=2",
                    "https://c.example.test/{z}/{x}/{y}.png?token=abc&scale=2"
                )))
            ),
            style
        )
        val single = MapStyle.fromCustomUrl("https://example.test/{z}/{x}/{y}.png", false) as MapStyle.Raster
        assertEquals(listOf("https://example.test/{z}/{x}/{y}.png"), single.sources.single().tiles)
    }

    @Test
    fun `custom raster dark palette depends on the original URL before subdomain expansion`() {
        for (isDark in listOf(false, true)) {
            val dark = MapStyle.fromCustomUrl("https://example.test/dark/{z}/{x}/{y}.png", isDark) as MapStyle.Raster
            assertEquals("#16171A", dark.backgroundColor)
        }
        val expanded = MapStyle.fromCustomUrl("https://d{s}rk.example.test/{z}/{x}/{y}.png", false) as MapStyle.Raster
        assertEquals("#ECEAE4", expanded.backgroundColor)
    }

    @Test
    fun `custom remote styles blank fallback and legacy aliases remain supported`() {
        assertEquals(
            MapStyle.Remote("https://example.test/style.json?key=abc"),
            MapTileConfig(presetId = "custom", customUrlTemplate = "  https://example.test/style.json?key=abc  ").resolveStyle(false)
        )
        assertEquals(
            MapStyle.Remote(BuildConfig.MAP_DARK_STYLE_URL),
            MapTileConfig(presetId = "custom", customUrlTemplate = "  ").resolveStyle(true)
        )
        assertEquals(
            MapStyle.Remote(BuildConfig.MAP_POSITRON_STYLE_URL),
            MapTileConfig(presetId = "vector_positron").resolveStyle(true)
        )
        assertEquals(
            MapTileConfig(presetId = "sat_hybrid").resolveStyle(false),
            MapStyle.fromCustomUrl("builtin://amap_sat_hybrid", false)
        )
        assertEquals(
            MapTileConfig(presetId = "cn_amap_hd").resolveStyle(true),
            MapStyle.fromCustomUrl("builtin://amap_road_hd", true)
        )
    }

    @Test
    fun `quick style cycle preserves unrelated preferences and recovers from additional or unknown presets`() {
        var config = MapTileConfig(
            presetId = "vector_auto",
            enableNavKeepAliveAssist = false,
            enableMusicMemory = false,
            selectedHeadsetKeys = setOf("test-headset"),
            customUrlTemplate = "https://example.test/style.json"
        )
        val initial = config
        for (expected in listOf("vector_dark", "vector_liberty", "sat_hybrid", "vector_auto")) {
            config = config.nextQuickStyle()
            assertEquals(expected, config.presetId)
            assertEquals(initial, config.copy(presetId = initial.presetId, useGcj02Offset = initial.useGcj02Offset))
        }
        for (id in listOf("vector_positron", "cn_amap_hd", "custom", "unknown")) {
            assertEquals("vector_auto", MapTileConfig(presetId = id).nextQuickStyle().presetId)
        }
    }
}
