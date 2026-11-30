package com.mototrace.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import com.mototrace.app.R
import com.mototrace.app.data.AppThemeMode
import com.mototrace.app.data.BuiltinMapPreset
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

val TabularStyle = TextStyle(fontFeatureSettings = "tnum")

@get:StringRes
val AppThemeMode.labelRes: Int
    get() = when (this) {
        AppThemeMode.SYSTEM -> R.string.theme_mode_system
        AppThemeMode.LIGHT -> R.string.theme_mode_light
        AppThemeMode.DARK -> R.string.theme_mode_dark
        AppThemeMode.PIXEL -> R.string.theme_mode_pixel
    }

@get:StringRes
val BuiltinMapPreset.shortTitleRes: Int
    get() = when (this) {
        BuiltinMapPreset.CN_AUTO -> R.string.map_preset_auto
        BuiltinMapPreset.CN_DARK_TELEMETRY -> R.string.map_preset_dark
        BuiltinMapPreset.CN_FAST_ROAD -> R.string.map_preset_liberty
        BuiltinMapPreset.CN_FAST_SAT -> R.string.map_preset_satellite
        BuiltinMapPreset.PIXEL_TERRAIN -> R.string.map_preset_pixel_terrain
        BuiltinMapPreset.VECTOR_POSITRON -> R.string.map_preset_positron
        BuiltinMapPreset.CN_AMAP_ROAD -> R.string.map_preset_road
        BuiltinMapPreset.CUSTOM_BYOK -> R.string.map_preset_custom
    }

object UiFormatters {
    private val formatterCache = ConcurrentHashMap<String, DateTimeFormatter>()

    fun formatTimestamp(pattern: String, epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        val key = "$pattern|${zoneId.id}"
        val formatter = formatterCache.computeIfAbsent(key) {
            DateTimeFormatter.ofPattern(pattern).withZone(zoneId)
        }
        return formatter.format(Instant.ofEpochMilli(epochMs))
    }

    fun formatKmValue(km: Double): String = String.format(Locale.US, "%.1f", km.coerceAtLeast(0.0))

    fun formatKmValue(km: Float): String = formatKmValue(km.toDouble())

    fun formatMetersAsKm(meters: Double): String = formatKmValue(meters / 1000.0)

    fun formatHumanDuration(context: Context, durationMs: Long): String {
        val totalMin = (durationMs.coerceAtLeast(0L) / 60_000L).toInt()
        return when {
            totalMin >= 60 -> {
                val hours = totalMin / 60
                val minutes = totalMin % 60
                if (minutes > 0) {
                    context.getString(R.string.fmt_duration_hm, hours, minutes)
                } else {
                    context.getString(R.string.fmt_duration_h, hours)
                }
            }
            totalMin > 0 -> context.getString(R.string.fmt_duration_m, totalMin)
            else -> context.getString(R.string.fmt_duration_under_min)
        }
    }
}

@Composable
fun formatCardDate(epochMs: Long): String =
    UiFormatters.formatTimestamp(stringResource(R.string.fmt_date_card), epochMs)

@Composable
fun formatShortDate(epochMs: Long): String =
    UiFormatters.formatTimestamp(stringResource(R.string.fmt_date_short), epochMs)

@Composable
fun formatClockTime(epochMs: Long): String =
    UiFormatters.formatTimestamp(stringResource(R.string.fmt_time_clock), epochMs)

@Composable
fun formatLightboxDate(epochMs: Long): String =
    UiFormatters.formatTimestamp(stringResource(R.string.fmt_date_lightbox), epochMs)

@Composable
fun formatHumanDuration(durationMs: Long): String =
    UiFormatters.formatHumanDuration(LocalContext.current, durationMs)

/**
 * Pure map viewport & locale label policy with zero city/country hardcoding.
 */
object MapViewportPolicy {
    const val MIN_ZOOM = 2.5
    const val MAX_ZOOM = 19.5
    const val FALLBACK_GLOBAL_ZOOM = 2.5
    const val LIVE_LOCATION_INIT_ZOOM = 13.0
    const val TRACK_OVERVIEW_INIT_ZOOM = 4.2
    const val LAST_KNOWN_INIT_ZOOM = 11.5
    const val FOCUS_MIN_ZOOM = 15.2
    const val LIVE_FIT_ZOOM = 14.5

    const val VIEWPORT_FOCUS_MIN_ZOOM = 4.8
    const val VIEWPORT_FOCUS_CLOSE_ZOOM = 7.5
    const val VIEWPORT_FOCUS_CLOSE_RADIUS_M = 95_000.0
    const val VIEWPORT_FOCUS_FAR_RADIUS_M = 220_000.0

    private val TRADITIONAL_CHINESE_REGIONS = setOf("TW", "HK", "MO")

    /**
     * Derives a neutral fallback viewport center from the device's standard timezone meridian
     * (15 deg longitude per UTC hour) when neither tracks nor location permissions exist.
     */
    fun resolveFallbackCenter(rawTimeZoneOffsetMs: Int): Pair<Double, Double> {
        val offsetHours = rawTimeZoneOffsetMs / 3_600_000.0
        val meridianLon = (offsetHours * 15.0).coerceIn(-180.0, 180.0)
        return 0.0 to meridianLon
    }

    /**
     * Builds vector map symbol `name:*` fallback keys from the active device locale.
     */
    fun preferredVectorLabelKeys(locale: Locale): List<String> {
        val lang = locale.language.lowercase(Locale.ROOT)
        return when {
            lang == "zh" -> {
                val isTraditional = locale.script.equals("Hant", ignoreCase = true) ||
                    locale.country.uppercase(Locale.ROOT) in TRADITIONAL_CHINESE_REGIONS
                if (isTraditional) {
                    listOf("name:zh-Hant", "name:zh", "name")
                } else {
                    listOf("name:zh", "name:zh-Hans", "name")
                }
            }
            lang.isNotBlank() -> listOf("name:$lang", "name:latin", "name")
            else -> listOf("name")
        }
    }
}
