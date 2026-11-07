package com.mototrace.app.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * Centralized Obsidian Telemetry design tokens.
 * Eliminates scattered hex literals across Compose screens and Android Canvas drawables.
 */
object MotoColors {
    val BgDeep = Color(0xFF080C14)
    val SurfaceSheet = Color(0xFF0C111C)
    val SurfaceDock = Color(0xF20B101B)
    val SurfaceHud = Color(0xD90B101C)
    val SurfaceDialog = Color(0xFF111827)
    val SurfaceCard = Color(0xFF141C2B)
    val SurfaceCardSubtle = Color(0xFF0E1522)
    val SurfaceCardIdle = Color(0xFF121927)
    val SurfaceCardSelected = Color(0xFF162033)
    val SurfaceControl = Color(0xFF161F30)

    val AmberPrimary = Color(0xFFF59E0B)
    val AmberFill = Color(0x26F59E0B)
    val AmberBorder = Color(0x80F59E0B)
    val AmberWarningText = Color(0xFFFDE68A)

    val CyanTelemetry = Color(0xFF38BDF8)
    val CyanFill = Color(0x1F38BDF8)
    val CyanBorder = Color(0x5938BDF8)
    val CyanTextLight = Color(0xFFE0F2FE)

    val EmeraldSignal = Color(0xFF10B981)
    val VioletAccent = Color(0xFFA78BFA)
    val CoralDanger = Color(0xFFFB7185)

    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFFCBD5E1)
    val TextMuted = Color(0xFF94A3B8)
    val TextDim = Color(0xFF64748B)
    val OnAmberDark = Color(0xFF0A0E17)

    val BorderSubtle = Color(0x14FFFFFF)
    val BorderGlass = Color(0x1FFFFFFF)
    val DividerSubtle = Color(0x1AFFFFFF)
    val DragHandle = Color(0xFF334155)

    val TrackSegmentPaletteArgb = intArrayOf(
        AmberPrimary.toArgb(),
        CyanTelemetry.toArgb(),
        EmeraldSignal.toArgb(),
        VioletAccent.toArgb(),
        CoralDanger.toArgb()
    )

    val ColorScheme = darkColorScheme(
        primary = AmberPrimary,
        onPrimary = OnAmberDark,
        secondary = CyanTelemetry,
        surface = SurfaceSheet,
        background = BgDeep,
        onSurface = TextPrimary,
        onBackground = TextPrimary
    )
}
