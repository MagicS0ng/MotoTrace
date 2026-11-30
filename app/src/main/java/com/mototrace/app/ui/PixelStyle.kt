package com.mototrace.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Pure axis-aligned stepped pixel corner shape (zero diagonal anti-aliasing).
 * Corners notch inward by [step], matching classic 16-bit hand-crafted pixel UI frames.
 */
class PixelSteppedShape(
    private val step: Dp = 2.dp,
    private val topOnly: Boolean = false
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val u = with(density) { step.toPx() }
            .coerceAtMost(minOf(size.width, size.height) * 0.35f)
            .coerceAtLeast(0f)
        val w = size.width
        val h = size.height
        val path = Path().apply {
            if (u <= 0.5f) {
                moveTo(0f, 0f)
                lineTo(w, 0f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            } else if (topOnly) {
                moveTo(u, 0f)
                lineTo(w - u, 0f)
                lineTo(w - u, u)
                lineTo(w, u)
                lineTo(w, h)
                lineTo(0f, h)
                lineTo(0f, u)
                lineTo(u, u)
                close()
            } else {
                moveTo(u, 0f)
                lineTo(w - u, 0f)
                lineTo(w - u, u)
                lineTo(w, u)
                lineTo(w, h - u)
                lineTo(w - u, h - u)
                lineTo(w - u, h)
                lineTo(u, h)
                lineTo(u, h - u)
                lineTo(0f, h - u)
                lineTo(0f, u)
                lineTo(u, u)
                close()
            }
        }
        return Outline.Generic(path)
    }
}

private fun DrawScope.drawPixelSteppedFill(
    color: Color,
    u: Float,
    dx: Float = 0f,
    dy: Float = 0f,
    topOnly: Boolean = false
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    if (topOnly) {
        drawRect(color = color, topLeft = Offset(dx + u, dy), size = Size((w - 2f * u).coerceAtLeast(0f), u))
        drawRect(color = color, topLeft = Offset(dx, dy + u), size = Size(w, (h - u).coerceAtLeast(0f)))
    } else {
        drawRect(color = color, topLeft = Offset(dx + u, dy), size = Size((w - 2f * u).coerceAtLeast(0f), h))
        drawRect(color = color, topLeft = Offset(dx, dy + u), size = Size(w, (h - 2f * u).coerceAtLeast(0f)))
    }
}

private fun DrawScope.drawPixelSteppedBorder(
    color: Color,
    u: Float,
    topOnly: Boolean = false
) {
    val w = size.width
    val h = size.height
    if (w < 2f * u || h < 2f * u) return
    // Top bar
    drawRect(color = color, topLeft = Offset(u, 0f), size = Size(w - 2f * u, u))
    // Left & right bars
    val sideHeight = if (topOnly) h - u else h - 2f * u
    drawRect(color = color, topLeft = Offset(0f, u), size = Size(u, sideHeight.coerceAtLeast(0f)))
    drawRect(color = color, topLeft = Offset(w - u, u), size = Size(u, sideHeight.coerceAtLeast(0f)))
    // Inner top-left & top-right corner pixels
    drawRect(color = color, topLeft = Offset(u, u), size = Size(u, u))
    drawRect(color = color, topLeft = Offset(w - 2f * u, u), size = Size(u, u))
    if (!topOnly) {
        // Bottom bar + inner bottom corner pixels
        drawRect(color = color, topLeft = Offset(u, h - u), size = Size(w - 2f * u, u))
        drawRect(color = color, topLeft = Offset(u, h - 2f * u), size = Size(u, u))
        drawRect(color = color, topLeft = Offset(w - 2f * u, h - 2f * u), size = Size(u, u))
    }
}

/**
 * Draws a crisp hand-crafted 16-bit stepped pixel surface:
 * optional hard offset drop shadow (zero blur), stepped background fill,
 * subtle top-left bevel highlight, and axis-aligned iron-gall ink border.
 */
fun Modifier.pixelSurface(
    fillColor: Color,
    borderColor: Color,
    shadowColor: Color = Color.Transparent,
    bevelColor: Color = Color.Transparent,
    pixelUnit: Dp = 2.dp,
    shadowOffset: Dp = 0.dp,
    topOnly: Boolean = false
): Modifier = this
    .drawBehind {
        val u = pixelUnit.toPx().coerceAtLeast(1f)
        val sOff = shadowOffset.toPx()
        if (sOff > 0f && shadowColor.alpha > 0f) {
            drawPixelSteppedFill(color = shadowColor, u = u, dx = sOff, dy = sOff, topOnly = topOnly)
        }
        drawPixelSteppedFill(color = fillColor, u = u, topOnly = topOnly)
        if (bevelColor.alpha > 0f && size.width > 4f * u && size.height > 4f * u) {
            val b = (u * 0.75f).coerceAtLeast(1f)
            // Subtle inner top & left highlight bevel for tactile 16-bit cartridge depth
            drawRect(color = bevelColor, topLeft = Offset(2f * u, u), size = Size(size.width - 4f * u, b))
            drawRect(
                color = bevelColor,
                topLeft = Offset(u, 2f * u),
                size = Size(b, (size.height - if (topOnly) 2f * u else 4f * u).coerceAtLeast(0f))
            )
        }
    }
    .drawWithContent {
        drawContent()
        if (borderColor.alpha > 0f) {
            val u = pixelUnit.toPx().coerceAtLeast(1f)
            drawPixelSteppedBorder(color = borderColor, u = u, topOnly = topOnly)
        }
    }

/**
 * Draws only the stepped pixel border overlay on top of clipped media/image content.
 */
fun Modifier.pixelOutline(
    borderColor: Color,
    pixelUnit: Dp = 2.dp,
    shadowColor: Color = Color.Transparent,
    shadowOffset: Dp = 0.dp
): Modifier = this
    .drawBehind {
        val sOff = shadowOffset.toPx()
        if (sOff > 0f && shadowColor.alpha > 0f) {
            val u = pixelUnit.toPx().coerceAtLeast(1f)
            drawPixelSteppedFill(color = shadowColor, u = u, dx = sOff, dy = sOff, topOnly = false)
        }
    }
    .drawWithContent {
        drawContent()
        if (borderColor.alpha > 0f) {
            val u = pixelUnit.toPx().coerceAtLeast(1f)
            drawPixelSteppedBorder(color = borderColor, u = u, topOnly = false)
        }
    }

@Composable
@ReadOnlyComposable
fun motoNumericStyle(): TextStyle {
    val style = MotoTheme.style
    return if (style.isPixel) {
        TextStyle(
            fontFamily = style.numericFont,
            fontFeatureSettings = "tnum"
        )
    } else {
        TabularStyle
    }
}

@Composable
@ReadOnlyComposable
fun pixelBevelFor(containerColor: Color): Color {
    val style = MotoTheme.style
    if (!style.isPixel) return Color.Transparent
    // Dark action buttons use a muted plum highlight; light parchment surfaces use warm ivory
    val luminance = 0.299f * containerColor.red + 0.587f * containerColor.green + 0.114f * containerColor.blue
    return when {
        luminance < 0.30f -> style.darkBevelHighlight
        luminance > 0.72f -> style.bevelHighlight
        else -> Color(0x44FFFDF7)
    }
}

/**
 * Hand-crafted 16x16 integer-grid pixel icons for primary HUD & navigation chrome.
 * Every segment is strictly axis-aligned (no diagonals/curves) to eliminate mixels.
 */
object PixelIcons {
    private fun pixelIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = "Pixel.$name",
            defaultWidth = 16.dp,
            defaultHeight = 16.dp,
            viewportWidth = 16f,
            viewportHeight = 16f
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathFillType = PathFillType.NonZero,
                strokeLineCap = StrokeCap.Butt,
                strokeLineJoin = StrokeJoin.Miter
            ) {
                block()
            }
        }.build()

    private fun PathBuilder.px(x: Float, y: Float, w: Float = 1f, h: Float = 1f) {
        moveTo(x, y)
        horizontalLineToRelative(w)
        verticalLineToRelative(h)
        horizontalLineToRelative(-w)
        close()
    }

    val Layers: ImageVector by lazy {
        pixelIcon("Layers") {
            // Top diamond tile
            px(7f, 2f, 2f, 1f)
            px(5f, 3f, 6f, 1f)
            px(3f, 4f, 10f, 1f)
            px(2f, 5f, 12f, 1f)
            px(3f, 6f, 10f, 1f)
            px(5f, 7f, 6f, 1f)
            px(7f, 8f, 2f, 1f)
            // Middle layer rim
            px(2f, 8f, 2f, 1f); px(12f, 8f, 2f, 1f)
            px(4f, 9f, 2f, 1f); px(10f, 9f, 2f, 1f)
            px(6f, 10f, 4f, 1f)
            // Bottom layer rim
            px(2f, 11f, 2f, 1f); px(12f, 11f, 2f, 1f)
            px(4f, 12f, 2f, 1f); px(10f, 12f, 2f, 1f)
            px(6f, 13f, 4f, 1f)
        }
    }

    val Tune: ImageVector by lazy {
        pixelIcon("Tune") {
            // Row 1
            px(2f, 3f, 12f, 2f)
            px(4f, 2f, 3f, 4f)
            // Row 2
            px(2f, 7f, 12f, 2f)
            px(9f, 6f, 3f, 4f)
            // Row 3
            px(2f, 11f, 12f, 2f)
            px(5f, 10f, 3f, 4f)
        }
    }

    val CenterFocus: ImageVector by lazy {
        pixelIcon("CenterFocus") {
            // Four corner brackets
            px(2f, 2f, 4f, 2f); px(2f, 4f, 2f, 2f)
            px(10f, 2f, 4f, 2f); px(12f, 4f, 2f, 2f)
            px(2f, 10f, 2f, 2f); px(2f, 12f, 4f, 2f)
            px(12f, 10f, 2f, 2f); px(10f, 12f, 4f, 2f)
            // Center reticle dot
            px(6f, 6f, 4f, 4f)
        }
    }

    val Camera: ImageVector by lazy {
        pixelIcon("Camera") {
            // Top viewfinder hump
            px(5f, 2f, 6f, 2f)
            // Body top & bottom rails
            px(2f, 4f, 12f, 2f)
            px(2f, 12f, 12f, 2f)
            // Body sides around lens
            px(2f, 6f, 3f, 6f)
            px(11f, 6f, 3f, 6f)
            // Center lens pupil
            px(7f, 8f, 2f, 2f)
        }
    }

    val Add: ImageVector by lazy {
        pixelIcon("Add") {
            px(7f, 3f, 2f, 10f)
            px(3f, 7f, 10f, 2f)
        }
    }

    val Pause: ImageVector by lazy {
        pixelIcon("Pause") {
            px(4f, 3f, 3f, 10f)
            px(9f, 3f, 3f, 10f)
        }
    }

    val ArrowBack: ImageVector by lazy {
        pixelIcon("ArrowBack") {
            px(3f, 7f, 10f, 2f)
            px(5f, 5f, 2f, 2f)
            px(7f, 3f, 2f, 2f)
            px(5f, 9f, 2f, 2f)
            px(7f, 11f, 2f, 2f)
        }
    }

    val ChevronDown: ImageVector by lazy {
        pixelIcon("ChevronDown") {
            px(3f, 5f, 2f, 2f); px(11f, 5f, 2f, 2f)
            px(5f, 7f, 2f, 2f); px(9f, 7f, 2f, 2f)
            px(7f, 9f, 2f, 2f)
        }
    }

    val ChevronUp: ImageVector by lazy {
        pixelIcon("ChevronUp") {
            px(7f, 5f, 2f, 2f)
            px(5f, 7f, 2f, 2f); px(9f, 7f, 2f, 2f)
            px(3f, 9f, 2f, 2f); px(11f, 9f, 2f, 2f)
        }
    }

    val MoreHoriz: ImageVector by lazy {
        pixelIcon("MoreHoriz") {
            px(2f, 7f, 2f, 2f)
            px(7f, 7f, 2f, 2f)
            px(12f, 7f, 2f, 2f)
        }
    }

    val MusicNote: ImageVector by lazy {
        pixelIcon("MusicNote") {
            // Beam + stems
            px(6f, 2f, 8f, 2f)
            px(6f, 4f, 2f, 7f)
            px(12f, 4f, 2f, 6f)
            // Left & right note heads
            px(3f, 10f, 5f, 3f)
            px(9f, 9f, 5f, 3f)
        }
    }

    val MyLocation: ImageVector by lazy {
        pixelIcon("MyLocation") {
            // Outer crosshair prongs
            px(7f, 1f, 2f, 2f)
            px(7f, 13f, 2f, 2f)
            px(1f, 7f, 2f, 2f)
            px(13f, 7f, 2f, 2f)
            // Pixel ring
            px(5f, 3f, 6f, 2f)
            px(5f, 11f, 6f, 2f)
            px(3f, 5f, 2f, 6f)
            px(11f, 5f, 2f, 6f)
            // Center dot
            px(7f, 7f, 2f, 2f)
        }
    }

    val Close: ImageVector by lazy {
        pixelIcon("Close") {
            px(3f, 3f, 2f, 2f); px(11f, 3f, 2f, 2f)
            px(5f, 5f, 2f, 2f); px(9f, 5f, 2f, 2f)
            px(7f, 7f, 2f, 2f)
            px(5f, 9f, 2f, 2f); px(9f, 9f, 2f, 2f)
            px(3f, 11f, 2f, 2f); px(11f, 11f, 2f, 2f)
        }
    }

    val Check: ImageVector by lazy {
        pixelIcon("Check") {
            px(2f, 8f, 2f, 2f)
            px(4f, 10f, 2f, 2f)
            px(6f, 11f, 2f, 2f)
            px(8f, 9f, 2f, 2f)
            px(10f, 7f, 2f, 2f)
            px(12f, 5f, 2f, 2f)
        }
    }
}
