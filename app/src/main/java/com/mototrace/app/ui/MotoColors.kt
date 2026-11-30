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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mototrace.app.R
import com.mototrace.app.data.AppThemeMode
import com.mototrace.app.data.MapStyleColors

/**
 * Unified MotoTrace Tonal Design System (Dark + Light + System Auto).
 *
 * - Dark: Warm Neutral Charcoal (#141416 / #1B1C1F / #25272C) — zero bluish-slate or M3 purple cast.
 * - Light: Warm Limestone Paper (#ECEAE4 / #F8F7F3 / #EEECE6) — soft, glare-free outdoor legibility.
 * - Multi-Route Spectrum: Curated expedition colors with crisp contrast on both dark & light maps.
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
    val onAccent: Color,
    val accentSoft: Color,
    val statusReady: Color,
    val statusWarning: Color,
    val danger: Color,
    val dragHandle: Color,
    val divider: Color,
    val mapPinFrameBg: Int
)

val DarkMotoPalette = MotoPalette(
    isDark = true,
    bgCanvas = Color(MapStyleColors.DARK_CANVAS_ARGB),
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
    actionPrimaryFg = Color(MapStyleColors.DARK_CANVAS_ARGB),
    accent = Color(0xFFF26B3A),
    onAccent = Color.White,
    accentSoft = Color(0x26F26B3A),
    statusReady = Color(0xFF6DD58C),
    statusWarning = Color(0xFFD97706),
    danger = Color(0xFFFB7185),
    dragHandle = Color(0x38FFFFFF),
    divider = Color(0x18FFFFFF),
    mapPinFrameBg = Color(0xFF25272C).toArgb()
)

val LightMotoPalette = MotoPalette(
    isDark = false,
    bgCanvas = Color(MapStyleColors.LIGHT_CANVAS_ARGB),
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
    onAccent = Color.White,
    accentSoft = Color(0x1FE05624),
    statusReady = Color(0xFF16A34A),
    statusWarning = Color(0xFFD97706),
    danger = Color(0xFFE11D48),
    dragHandle = Color(0x2E18181B),
    divider = Color(0x1618181B),
    mapPinFrameBg = Color(0xFFFAF9F6).toArgb()
)

/**
 * Classic 8-bit Famicom / NES Palette (Super Mario & Contra Jungle Red-Green Aesthetic):
 * Crisp Famicom ivory shell (#FAF6E8), sunlit meadow/jungle green cards (#E4F4DC / #CBE8BE),
 * iconic Mario crimson red (#D82800) primary actions & accents, Contra/Luigi pipe green (#189820)
 * active switches & ready states, and razor-sharp 8-bit ink outlines (#141814).
 */
val PixelMotoPalette = MotoPalette(
    isDark = false,
    bgCanvas = Color(MapStyleColors.PIXEL_CANVAS_ARGB),
    sheetSurface = Color(0xFFFAF6E8),
    cardSurface = Color(0xFFE4F4DC),
    cardElevated = Color(0xFFFFFFFF),
    pillSurface = Color(0xFFCBE8BE),
    hudGlass = Color(0xF7FAF6E8),
    topScrimStart = Color(0x36141814),
    textPrimary = Color(0xFF141814),
    textSecondary = Color(0xFF344C36),
    textMuted = Color(0xFF607A62),
    actionPrimaryBg = Color(0xFFD82800),
    actionPrimaryFg = Color(0xFFFFFFFF),
    accent = Color(0xFFD82800),
    onAccent = Color(0xFFFFFFFF),
    accentSoft = Color(0x24D82800),
    statusReady = Color(0xFF189820),
    statusWarning = Color(0xFFE47800),
    danger = Color(0xFFD82800),
    dragHandle = Color(0xFF189820),
    divider = Color(0xFFA8CC9A),
    mapPinFrameBg = Color(0xFFFAF6E8).toArgb()
)

/**
 * 2-bit (4-shade) B&W handheld console LCD palette used exclusively during the Pixel Easter egg.
 * Zero chromatic hues: crisp carbon ink (#121513), slate (#565B57), silver dot (#B5BAB3),
 * and reflective paper-white LCD (#EDF0EC).
 */
val MonochromeGamePalette = MotoPalette(
    isDark = false,
    bgCanvas = Color(0xFFEDF0EC),
    sheetSurface = Color(0xFFEDF0EC),
    cardSurface = Color(0xFFDADFD8),
    cardElevated = Color(0xFFF6F8F5),
    pillSurface = Color(0xFFB5BAB3),
    hudGlass = Color(0xF5EDF0EC),
    topScrimStart = Color(0x36121513),
    textPrimary = Color(0xFF121513),
    textSecondary = Color(0xFF565B57),
    textMuted = Color(0xFF767C77),
    actionPrimaryBg = Color(0xFF121513),
    actionPrimaryFg = Color(0xFFEDF0EC),
    accent = Color(0xFF121513),
    onAccent = Color(0xFFF6F8F5),
    accentSoft = Color(0x22121513),
    statusReady = Color(0xFF121513),
    statusWarning = Color(0xFF565B57),
    danger = Color(0xFF121513),
    dragHandle = Color(0xFF565B57),
    divider = Color(0xFFB5BAB3),
    mapPinFrameBg = Color(0xFFF6F8F5).toArgb()
)

@Immutable
data class MotoStyleTokens(
    val isPixel: Boolean,
    val inkBorder: Color,
    val hardShadow: Color,
    val bevelHighlight: Color,
    val darkBevelHighlight: Color,
    val pixelUnit: Dp,
    val numericFont: FontFamily,
    val isMonochromeGame: Boolean = false
)

val ClassicMotoStyle = MotoStyleTokens(
    isPixel = false,
    inkBorder = Color.Transparent,
    hardShadow = Color.Transparent,
    bevelHighlight = Color.Transparent,
    darkBevelHighlight = Color.Transparent,
    pixelUnit = 0.dp,
    numericFont = FontFamily.Default
)

val PixelNumericFontFamily: FontFamily = FontFamily(
    Font(R.font.silkscreen_regular, FontWeight.Normal),
    Font(R.font.silkscreen_regular, FontWeight.Medium),
    Font(R.font.silkscreen_bold, FontWeight.SemiBold),
    Font(R.font.silkscreen_bold, FontWeight.Bold)
)

val PixelMotoStyle = MotoStyleTokens(
    isPixel = true,
    inkBorder = Color(0xFF141814),
    hardShadow = Color(0xFF8CB480),
    bevelHighlight = Color(0xFFFFFFFF),
    darkBevelHighlight = Color(0xFFFF7858),
    pixelUnit = 2.dp,
    numericFont = PixelNumericFontFamily
)

val MonochromeGameStyle = MotoStyleTokens(
    isPixel = true,
    inkBorder = Color(0xFF121513),
    hardShadow = Color(0xFFB5BAB3),
    bevelHighlight = Color(0xFFFAFCF9),
    darkBevelHighlight = Color(0xFF565B57),
    pixelUnit = 2.dp,
    numericFont = PixelNumericFontFamily,
    isMonochromeGame = true
)

/**
 * Theme-invariant dark media overlay tokens for photo cards, altitude badges, and fullscreen lightbox.
 */
object MotoOverlayColors {
    val StageBackdrop = Color.Black
    val LightboxBackdrop = Color(0xFF0A0A0C)
    val ControlSurface = Color(0xFF23252A)
    val BadgeScrim = Color(0xAD141416)
    val PhotoScrimEnd = Color(0xB30E0E10)
    val OnMediaPrimary = Color(0xFFF4F4F6)
    val OnMediaSecondary = Color(0xFFD4D4D8)
    val OnMediaMuted = Color(0xFFA1A1AA)
}

/**
 * Centralized map layer & swatch preview tokens shared across MapLibre layers and Settings swatches.
 */
object MotoMapColors {
    val DarkVectorBgArgb: Int = MapStyleColors.DARK_VECTOR_BG_ARGB.toInt()
    const val DarkCasingHex = "#0B0C0E"
    const val LightCasingHex = "#FFFFFF"
    const val PixelCasingHex = "#141814"
    const val MonoTrackCoreHex = "#121513"
    const val MonoTrackCasingHex = "#F6F8F5"
    const val MarkerRingHex = "#FFFFFF"
    const val PixelMarkerRingHex = "#FFFFFF"
    const val StartEndpointHex = "#22C55E"
    const val PixelStartEndpointHex = "#189820"
    const val PinShadowArgb: Int = 0x78000000
    const val PixelPinShadowArgb: Int = 0xB8141814.toInt()
    const val PixelInkArgb: Int = 0xFF141814.toInt()
    const val PixelHighlightArgb: Int = 0xFFFFFFFF.toInt()
    val PinPlaceholderArgb: Int = Color(0xFF34373E).toArgb()

    val SwatchDark = Color(0xFF17181B)
    val SwatchLight = Color(MapStyleColors.LIGHT_CANVAS_ARGB)
    val SwatchSatellite = Color(0xFF1B2B21)
    val SwatchPixelTerrain = Color(0xFF28A828)
    val SwatchRoute = DarkMotoPalette.accent
}

/**
 * Curated multi-track color spectrum with distinct hues across consecutive rides and crisp contrast
 * on dark, light, and classic 8-bit Famicom pixel maps.
 */
object RideTrackColors {
    private val darkSpectrum = listOf(
        Color(0xFF38BDF8),
        Color(0xFFF26B3A),
        Color(0xFF10B981),
        Color(0xFFF59E0B),
        Color(0xFFA78BFA),
        Color(0xFFFB7185),
        Color(0xFF2DD4BF),
        Color(0xFF60A5FA),
        Color(0xFFFBBF24),
        Color(0xFF34D399)
    )

    private val lightSpectrum = listOf(
        Color(0xFF0284C7),
        Color(0xFFE05624),
        Color(0xFF059669),
        Color(0xFFD97706),
        Color(0xFF7C3AED),
        Color(0xFFE11D48),
        Color(0xFF0D9488),
        Color(0xFF2563EB),
        Color(0xFFCA8A04),
        Color(0xFF16A34A)
    )

    // Classic NES / Famicom 2C02 player colors tuned to pop crisply against lush green & ocean blue maps
    private val pixelSpectrum = listOf(
        Color(0xFFD82800), // 0: Mario Crimson
        Color(0xFFF8B800), // 1: Coin Gold (rideId=3)
        Color(0xFF0058F8), // 2: Contra Bill Royal Blue
        Color(0xFFE40028), // 3: Super Mario Cap Red
        Color(0xFFFC7400), // 4: Fire Flower Blaze Orange (rideId=2)
        Color(0xFFB800B8), // 5: Famicom Arcade Magenta
        Color(0xFF00B8D8), // 6: Spread-Gun Laser Cyan
        Color(0xFFD82800), // 7: 1P Classic Mario Red (rideId=1!)
        Color(0xFFE40058), // 8: Falcon Ruby Red
        Color(0xFFFFA000)  // 9: Starman Amber Gold
    )

    fun colorForRide(
        rideId: Long,
        isDark: Boolean = true,
        isPixel: Boolean = false,
        isMonochromeGame: Boolean = false
    ): Color {
        if (isMonochromeGame) return MonochromeGamePalette.textPrimary
        val list = when {
            isPixel -> pixelSpectrum
            isDark -> darkSpectrum
            else -> lightSpectrum
        }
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
val LocalMotoStyle = staticCompositionLocalOf { ClassicMotoStyle }

private val DarkM3Scheme = darkColorScheme(
    primary = DarkMotoPalette.accent,
    onPrimary = DarkMotoPalette.onAccent,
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
    onPrimary = LightMotoPalette.onAccent,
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

private val PixelM3Scheme = lightColorScheme(
    primary = PixelMotoPalette.accent,
    onPrimary = PixelMotoPalette.onAccent,
    secondary = PixelMotoPalette.statusReady,
    surface = PixelMotoPalette.sheetSurface,
    surfaceVariant = PixelMotoPalette.cardSurface,
    surfaceContainerLowest = PixelMotoPalette.bgCanvas,
    surfaceContainerLow = PixelMotoPalette.sheetSurface,
    surfaceContainer = PixelMotoPalette.cardSurface,
    surfaceContainerHigh = PixelMotoPalette.cardElevated,
    surfaceContainerHighest = PixelMotoPalette.pillSurface,
    surfaceTint = Color.Transparent,
    background = PixelMotoPalette.bgCanvas,
    onSurface = PixelMotoPalette.textPrimary,
    onSurfaceVariant = PixelMotoPalette.textSecondary,
    onBackground = PixelMotoPalette.textPrimary,
    outline = PixelMotoPalette.divider,
    outlineVariant = PixelMotoPalette.divider
)

private val MonochromeGameM3Scheme = lightColorScheme(
    primary = MonochromeGamePalette.accent,
    onPrimary = MonochromeGamePalette.onAccent,
    secondary = MonochromeGamePalette.statusReady,
    surface = MonochromeGamePalette.sheetSurface,
    surfaceVariant = MonochromeGamePalette.cardSurface,
    surfaceContainerLowest = MonochromeGamePalette.bgCanvas,
    surfaceContainerLow = MonochromeGamePalette.sheetSurface,
    surfaceContainer = MonochromeGamePalette.cardSurface,
    surfaceContainerHigh = MonochromeGamePalette.cardElevated,
    surfaceContainerHighest = MonochromeGamePalette.pillSurface,
    surfaceTint = Color.Transparent,
    background = MonochromeGamePalette.bgCanvas,
    onSurface = MonochromeGamePalette.textPrimary,
    onSurfaceVariant = MonochromeGamePalette.textSecondary,
    onBackground = MonochromeGamePalette.textPrimary,
    outline = MonochromeGamePalette.divider,
    outlineVariant = MonochromeGamePalette.divider
)

object MotoTheme {
    val palette: MotoPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalMotoPalette.current

    val style: MotoStyleTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalMotoStyle.current
}

@Composable
fun resolveIsDarkTheme(themeMode: AppThemeMode): Boolean = when (themeMode) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.DARK -> true
    AppThemeMode.LIGHT, AppThemeMode.PIXEL -> false
}

@Composable
fun MotoTraceTheme(
    themeMode: AppThemeMode,
    isMonochromeGame: Boolean = false,
    content: @Composable () -> Unit
) {
    val isPixel = themeMode == AppThemeMode.PIXEL
    val useDark = resolveIsDarkTheme(themeMode)
    val palette = when {
        isMonochromeGame -> MonochromeGamePalette
        isPixel -> PixelMotoPalette
        useDark -> DarkMotoPalette
        else -> LightMotoPalette
    }
    val m3Scheme = when {
        isMonochromeGame -> MonochromeGameM3Scheme
        isPixel -> PixelM3Scheme
        useDark -> DarkM3Scheme
        else -> LightM3Scheme
    }
    val style = when {
        isMonochromeGame -> MonochromeGameStyle
        isPixel -> PixelMotoStyle
        else -> ClassicMotoStyle
    }

    CompositionLocalProvider(
        LocalMotoPalette provides palette,
        LocalMotoStyle provides style
    ) {
        MaterialTheme(
            colorScheme = m3Scheme,
            content = content
        )
    }
}
