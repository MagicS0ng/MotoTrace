package com.mototrace.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.mototrace.app.data.AppThemeMode

/**
 * Unified MotoTrace Tonal Design System (Dark + Light + System Auto).
 *
 * - Dark: Warm Neutral Charcoal (#141416 / #1B1C1F / #25272C) — zero bluish-slate or M3 purple cast.
 * - Light: Warm Limestone Paper (#ECEAE4 / #F8F7F3 / #EEECE6) — soft, glare-free outdoor legibility.
 * - Multi-Route Spectrum: Curated expedition colors inspired by the /moto/ footprint atlas.
 */
@Immutable
data class MotoPalette(
    val isDark: Boolean,
    val bgCanvas: Color,
    val sheetSurface: Color,
    val cardSurface: Color,
    val cardElevated: Color,
    val pillSurface: Color,
    val hudGlass: Color,
    val topScrimStart: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val actionPrimaryBg: Color,
    val actionPrimaryFg: Color,
    val accent: Color,
    val accentSoft: Color,
    val statusReady: Color,
    val danger: Color,
    val dragHandle: Color,
    val divider: Color,
    val mapPinFrameBg: Int,
    val trackPrimaryArgb: Int,
    val trackMutedArgb: Int
)

val DarkMotoPalette = MotoPalette(
    isDark = true,
    bgCanvas = Color(0xFF141416),
    sheetSurface = Color(0xFF1B1C1F),
    cardSurface = Color(0xFF25272C),
    cardElevated = Color(0xFF2E3137),
    pillSurface = Color(0xFF343840),
    hudGlass = Color(0xEB1B1C1F),
    topScrimStart = Color(0x780E0E10),
    textPrimary = Color(0xFFF2F2F0),
    textSecondary = Color(0xFFA1A1AA),
    textMuted = Color(0xFF71717A),
    actionPrimaryBg = Color(0xFFF2F2F0),
    actionPrimaryFg = Color(0xFF141416),
    accent = Color(0xFFF26B3A),
    accentSoft = Color(0x26F26B3A),
    statusReady = Color(0xFF6DD58C),
    danger = Color(0xFFFB7185),
    dragHandle = Color(0x38FFFFFF),
    divider = Color(0x18FFFFFF),
    mapPinFrameBg = Color(0xFF25272C).toArgb(),
    trackPrimaryArgb = Color(0xFFF26B3A).toArgb(),
    trackMutedArgb = Color(0xFF757882).toArgb()
)

val LightMotoPalette = MotoPalette(
    isDark = false,
    bgCanvas = Color(0xFFECEAE4),
    sheetSurface = Color(0xFFF8F7F3),
    cardSurface = Color(0xFFEEECE6),
    cardElevated = Color(0xFFFFFFFF),
    pillSurface = Color(0xFFE0DDD4),
    hudGlass = Color(0xF0FAF9F5),
    topScrimStart = Color(0x4018181B),
    textPrimary = Color(0xFF18181B),
    textSecondary = Color(0xFF52525B),
    textMuted = Color(0xFF8A8A93),
    actionPrimaryBg = Color(0xFF18181B),
    actionPrimaryFg = Color(0xFFFAF9F6),
    accent = Color(0xFFE05624),
    accentSoft = Color(0x1FE05624),
    statusReady = Color(0xFF16A34A),
    danger = Color(0xFFE11D48),
    dragHandle = Color(0x2E18181B),
    divider = Color(0x1618181B),
    mapPinFrameBg = Color(0xFFFAF9F6).toArgb(),
    trackPrimaryArgb = Color(0xFFE05624).toArgb(),
    trackMutedArgb = Color(0xFF858178).toArgb()
)

/**
 * Curated multi-track color spectrum matching the user's /moto/ footprint blog aesthetic,
 * with distinct hues across consecutive rides and crisp contrast on both dark & light vector maps.
 */
object RideTrackColors {
    private val darkSpectrum = listOf(
        Color(0xFF38BDF8), // 高原冰川蓝 (Tibet Sky)
        Color(0xFFF26B3A), // 落日赤陶橙 (Sunset Terracotta)
        Color(0xFF10B981), // 琼州翡翠绿 (Tropical Emerald)
        Color(0xFFF59E0B), // 山海琥珀金 (Coastal Amber)
        Color(0xFFA78BFA), // 群山暮光紫 (Dabie Violet)
        Color(0xFFFB7185), // 海岸珊瑚粉 (Chaoshan Coral)
        Color(0xFF2DD4BF), // 峡谷松石青 (Nujiang Teal)
        Color(0xFF60A5FA), // 圣湖晴空蓝 (Namtso Azure)
        Color(0xFFFBBF24), // 金沙暖黄   (Jinsha Gold)
        Color(0xFF34D399)  // 林海松翠   (Lulang Mint)
    )

    private val lightSpectrum = listOf(
        Color(0xFF0284C7), // 高原冰川蓝 (Deep Sky)
        Color(0xFFE05624), // 落日赤陶橙 (Deep Terracotta)
        Color(0xFF059669), // 琼州翡翠绿 (Deep Emerald)
        Color(0xFFD97706), // 山海琥珀金 (Deep Amber)
        Color(0xFF7C3AED), // 群山暮光紫 (Deep Violet)
        Color(0xFFE11D48), // 海岸珊瑚粉 (Deep Rose)
        Color(0xFF0D9488), // 峡谷松石青 (Deep Teal)
        Color(0xFF2563EB), // 圣湖晴空蓝 (Royal Blue)
        Color(0xFFCA8A04), // 金沙暖黄   (Ochre Gold)
        Color(0xFF16A34A)  // 林海松翠   (Forest Green)
    )

    fun colorForRide(rideId: Long, isDark: Boolean = true): Color {
        val list = if (isDark) darkSpectrum else lightSpectrum
        // Coprime step (gcd(7, 10) == 1) spreads consecutive ride IDs across all 10 hues without adjacent collisions
        val index = (rideId * 7L).mod(list.size)
        return list[index]
    }

    fun hexForColor(color: Color): String {
        val argb = color.toArgb()
        return String.format("#%06X", 0xFFFFFF and argb)
    }
}

val LocalMotoPalette = staticCompositionLocalOf { DarkMotoPalette }

private val DarkM3Scheme = darkColorScheme(
    primary = DarkMotoPalette.accent,
    onPrimary = Color.White,
    secondary = DarkMotoPalette.statusReady,
    surface = DarkMotoPalette.sheetSurface,
    surfaceVariant = DarkMotoPalette.cardSurface,
    surfaceContainerLowest = DarkMotoPalette.bgCanvas,
    surfaceContainerLow = DarkMotoPalette.sheetSurface,
    surfaceContainer = DarkMotoPalette.cardSurface,
    surfaceContainerHigh = DarkMotoPalette.cardElevated,
    surfaceContainerHighest = DarkMotoPalette.pillSurface,
    surfaceTint = Color.Transparent,
    background = DarkMotoPalette.bgCanvas,
    onSurface = DarkMotoPalette.textPrimary,
    onSurfaceVariant = DarkMotoPalette.textSecondary,
    onBackground = DarkMotoPalette.textPrimary,
    outline = DarkMotoPalette.divider,
    outlineVariant = DarkMotoPalette.divider
)

private val LightM3Scheme = lightColorScheme(
    primary = LightMotoPalette.accent,
    onPrimary = Color.White,
    secondary = LightMotoPalette.statusReady,
    surface = LightMotoPalette.sheetSurface,
    surfaceVariant = LightMotoPalette.cardSurface,
    surfaceContainerLowest = LightMotoPalette.bgCanvas,
    surfaceContainerLow = LightMotoPalette.sheetSurface,
    surfaceContainer = LightMotoPalette.cardSurface,
    surfaceContainerHigh = LightMotoPalette.cardElevated,
    surfaceContainerHighest = LightMotoPalette.pillSurface,
    surfaceTint = Color.Transparent,
    background = LightMotoPalette.bgCanvas,
    onSurface = LightMotoPalette.textPrimary,
    onSurfaceVariant = LightMotoPalette.textSecondary,
    onBackground = LightMotoPalette.textPrimary,
    outline = LightMotoPalette.divider,
    outlineVariant = LightMotoPalette.divider
)

object MotoTheme {
    val palette: MotoPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalMotoPalette.current
}

@Composable
fun resolveIsDarkTheme(themeMode: AppThemeMode): Boolean = when (themeMode) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.DARK -> true
    AppThemeMode.LIGHT -> false
}

@Composable
fun MotoTraceTheme(
    themeMode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val useDark = resolveIsDarkTheme(themeMode)
    val palette = if (useDark) DarkMotoPalette else LightMotoPalette
    val m3Scheme = if (useDark) DarkM3Scheme else LightM3Scheme

    CompositionLocalProvider(LocalMotoPalette provides palette) {
        MaterialTheme(
            colorScheme = m3Scheme,
            content = content
        )
    }
}
