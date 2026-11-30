package com.mototrace.app.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mototrace.app.data.AppThemeMode
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.util.CoordTransform
import kotlin.math.cos
import kotlin.math.max

internal object PixelEasterEggSpec {
    const val REQUIRED_TAPS = 5
    const val MAX_TAP_INTERVAL_MS = 1_200L

    const val BOOT_DURATION_MS = 500
    const val GROWTH_DURATION_MS = 3_360
    const val FANFARE_HOLD_MS = 720

    const val DEMO_FALLBACK_RIDE_ID = -9_999L
    const val MAX_REPLAY_NODES = 180
}

internal sealed interface PixelTapResult {
    data object None : PixelTapResult
    data class ComboStep(val count: Int) : PixelTapResult
    data object Triggered : PixelTapResult
}

/**
 * Tracks consecutive taps on the "Pixel" theme option ONLY while already in [AppThemeMode.PIXEL].
 * Switching from another theme into Pixel mode resets the counter cleanly without counting as tap 1.
 */
internal class PixelEasterEggTapTracker(
    private val requiredTaps: Int = PixelEasterEggSpec.REQUIRED_TAPS,
    private val maxIntervalMs: Long = PixelEasterEggSpec.MAX_TAP_INTERVAL_MS
) {
    var consecutiveTaps: Int = 0
        private set
    private var lastTapElapsedMs: Long = 0L

    fun reset() {
        consecutiveTaps = 0
        lastTapElapsedMs = 0L
    }

    fun onThemeOptionTapped(
        tappedMode: AppThemeMode,
        currentMode: AppThemeMode,
        isReplayRunning: Boolean,
        nowElapsedMs: Long
    ): PixelTapResult {
        if (isReplayRunning || currentMode != AppThemeMode.PIXEL || tappedMode != AppThemeMode.PIXEL) {
            reset()
            return PixelTapResult.None
        }

        val delta = nowElapsedMs - lastTapElapsedMs
        consecutiveTaps = if (consecutiveTaps == 0 || delta < 0L || delta > maxIntervalMs) {
            1
        } else {
            consecutiveTaps + 1
        }
        lastTapElapsedMs = nowElapsedMs

        return if (consecutiveTaps >= requiredTaps) {
            reset()
            PixelTapResult.Triggered
        } else {
            PixelTapResult.ComboStep(consecutiveTaps)
        }
    }
}

internal data class RouteReplayNode(
    val lat: Double,
    val lon: Double,
    val altitudeM: Double,
    val cumMeters: Double
)

data class RouteReplayFrame(
    val rideId: Long,
    val title: String,
    val progress: Float,
    val grownCoordsWgs84: List<Pair<Double, Double>>,
    val fullBoundsCoordsWgs84: List<Pair<Double, Double>>,
    val startCoordWgs84: Pair<Double, Double>,
    val endCoordWgs84: Pair<Double, Double>,
    val headCoordWgs84: Pair<Double, Double>,
    val currentDistanceKm: Float,
    val currentMaxAltitudeM: Float,
    val isGoalReached: Boolean
)

internal class RouteReplayPlan(
    val rideId: Long,
    val title: String,
    private val nodes: List<RouteReplayNode>
) {
    init {
        require(nodes.size >= 2) { "RouteReplayPlan requires at least 2 nodes" }
    }

    val totalMeters: Double = nodes.last().cumMeters
    val fullCoordsWgs84: List<Pair<Double, Double>> = nodes.map { it.lat to it.lon }

    private val prefixMaxAltitudes: DoubleArray = DoubleArray(nodes.size).also { arr ->
        var runningMax = nodes.first().altitudeM
        for (i in nodes.indices) {
            runningMax = max(runningMax, nodes[i].altitudeM)
            arr[i] = runningMax
        }
    }

    fun frameAt(rawProgress: Float): RouteReplayFrame {
        val p = rawProgress.coerceIn(0f, 1f)
        val first = nodes.first()
        val last = nodes.last()

        if (p <= 0f || totalMeters <= 0.01) {
            val startPair = first.lat to first.lon
            return RouteReplayFrame(
                rideId = rideId,
                title = title,
                progress = 0f,
                grownCoordsWgs84 = listOf(startPair, startPair),
                fullBoundsCoordsWgs84 = fullCoordsWgs84,
                startCoordWgs84 = startPair,
                endCoordWgs84 = last.lat to last.lon,
                headCoordWgs84 = startPair,
                currentDistanceKm = 0f,
                currentMaxAltitudeM = first.altitudeM.coerceAtLeast(0.0).toFloat(),
                isGoalReached = false
            )
        }

        if (p >= 0.9995f) {
            return RouteReplayFrame(
                rideId = rideId,
                title = title,
                progress = 1f,
                grownCoordsWgs84 = fullCoordsWgs84,
                fullBoundsCoordsWgs84 = fullCoordsWgs84,
                startCoordWgs84 = first.lat to first.lon,
                endCoordWgs84 = last.lat to last.lon,
                headCoordWgs84 = last.lat to last.lon,
                currentDistanceKm = (totalMeters / 1000.0).toFloat(),
                currentMaxAltitudeM = prefixMaxAltitudes.last().coerceAtLeast(0.0).toFloat(),
                isGoalReached = true
            )
        }

        val targetMeters = totalMeters * p.toDouble()
        var lo = 0
        var hi = nodes.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (nodes[mid].cumMeters < targetMeters) {
                lo = mid
            } else {
                hi = mid
            }
        }

        val a = nodes[lo]
        val b = nodes[hi]
        val span = (b.cumMeters - a.cumMeters).coerceAtLeast(1e-6)
        val t = ((targetMeters - a.cumMeters) / span).coerceIn(0.0, 1.0)

        val headLat = a.lat + (b.lat - a.lat) * t
        val headLon = a.lon + (b.lon - a.lon) * t
        val headAlt = a.altitudeM + (b.altitudeM - a.altitudeM) * t
        val headPair = headLat to headLon

        val grown = ArrayList<Pair<Double, Double>>(lo + 2)
        for (i in 0..lo) {
            grown.add(nodes[i].lat to nodes[i].lon)
        }
        if (grown.last() != headPair || grown.size == 1) {
            grown.add(headPair)
        }

        val maxAltSoFar = max(prefixMaxAltitudes[lo], headAlt).coerceAtLeast(0.0)
        return RouteReplayFrame(
            rideId = rideId,
            title = title,
            progress = p,
            grownCoordsWgs84 = grown,
            fullBoundsCoordsWgs84 = fullCoordsWgs84,
            startCoordWgs84 = first.lat to first.lon,
            endCoordWgs84 = last.lat to last.lon,
            headCoordWgs84 = headPair,
            currentDistanceKm = (targetMeters / 1000.0).toFloat(),
            currentMaxAltitudeM = maxAltSoFar.toFloat(),
            isGoalReached = false
        )
    }
}

internal object RouteReplayBuilder {
    fun buildPlan(
        rides: List<RideEntity>,
        groupedPoints: Map<Long, List<TrackPointEntity>>,
        selectedRideId: Long?,
        viewportFocusedRideId: Long?,
        fallbackCenterWgs84: Pair<Double, Double>,
        demoCircuitTitle: String
    ): RouteReplayPlan {
        val chosenRideId = listOfNotNull(selectedRideId, viewportFocusedRideId)
            .firstOrNull { (groupedPoints[it]?.size ?: 0) >= 2 }
            ?: rides.firstOrNull { (groupedPoints[it.id]?.size ?: 0) >= 2 }?.id
            ?: groupedPoints.entries
                .filter { it.value.size >= 2 }
                .maxByOrNull { it.key }
                ?.key

        if (chosenRideId != null) {
            val rawPts = groupedPoints.getValue(chosenRideId)
            val rideTitle = rides.firstOrNull { it.id == chosenRideId }?.title ?: demoCircuitTitle
            return RouteReplayPlan(
                rideId = chosenRideId,
                title = rideTitle,
                nodes = resampleTrackPoints(rawPts, PixelEasterEggSpec.MAX_REPLAY_NODES)
            )
        }

        // Ephemeral in-memory pixel circuit so empty installs still enjoy the full Easter egg
        val (cLat, cLon) = fallbackCenterWgs84
        val cosLat = cos(Math.toRadians(cLat)).coerceAtLeast(0.25)
        val dLat = 0.014
        val dLon = 0.018 / cosLat
        val offsets = listOf(
            -1.0 to -0.8,
            -0.3 to -0.9,
            0.4 to -0.7,
            0.95 to -0.25,
            1.05 to 0.45,
            0.55 to 0.90,
            -0.15 to 0.85,
            -0.75 to 0.55,
            -1.05 to 0.05,
            -1.0 to -0.8
        )
        val syntheticPoints = offsets.mapIndexed { idx, (ox, oy) ->
            TrackPointEntity(
                rideId = PixelEasterEggSpec.DEMO_FALLBACK_RIDE_ID,
                timestampMs = idx * 60_000L,
                lat = (cLat + oy * dLat).coerceIn(-80.0, 80.0),
                lon = (cLon + ox * dLon).coerceIn(-179.0, 179.0),
                altitudeM = 120.0 + idx * 18.0,
                speedMps = 12f,
                accuracyM = 5f
            )
        }
        return RouteReplayPlan(
            rideId = PixelEasterEggSpec.DEMO_FALLBACK_RIDE_ID,
            title = demoCircuitTitle,
            nodes = resampleTrackPoints(syntheticPoints, PixelEasterEggSpec.MAX_REPLAY_NODES)
        )
    }

    internal fun resampleTrackPoints(
        points: List<TrackPointEntity>,
        maxNodes: Int
    ): List<RouteReplayNode> {
        require(points.size >= 2) { "Track must contain at least 2 points" }
        val n = points.size
        val cumMeters = DoubleArray(n)
        val resolvedAlt = DoubleArray(n)
        var lastAlt = points.firstOrNull { it.altitudeM != null }?.altitudeM ?: 0.0

        for (i in 0 until n) {
            if (i > 0) {
                cumMeters[i] = cumMeters[i - 1] + CoordTransform.haversineMeters(
                    points[i - 1].lat,
                    points[i - 1].lon,
                    points[i].lat,
                    points[i].lon
                )
            }
            val a = points[i].altitudeM
            if (a != null) {
                lastAlt = a
            }
            resolvedAlt[i] = lastAlt
        }

        if (n <= maxNodes) {
            return List(n) { i ->
                RouteReplayNode(
                    lat = points[i].lat,
                    lon = points[i].lon,
                    altitudeM = resolvedAlt[i],
                    cumMeters = cumMeters[i]
                )
            }
        }

        val total = cumMeters.last()
        if (total <= 0.5) {
            return listOf(
                RouteReplayNode(points.first().lat, points.first().lon, resolvedAlt.first(), 0.0),
                RouteReplayNode(points.last().lat, points.last().lon, resolvedAlt.last(), total)
            )
        }

        val count = maxNodes.coerceAtLeast(2)
        var segIdx = 1
        return List(count) { s ->
            val target = total * s.toDouble() / (count - 1).toDouble()
            while (segIdx < n - 1 && cumMeters[segIdx] < target) {
                segIdx++
            }
            val prev = segIdx - 1
            val segSpan = (cumMeters[segIdx] - cumMeters[prev]).coerceAtLeast(1e-6)
            val t = ((target - cumMeters[prev]) / segSpan).coerceIn(0.0, 1.0)
            RouteReplayNode(
                lat = points[prev].lat + (points[segIdx].lat - points[prev].lat) * t,
                lon = points[prev].lon + (points[segIdx].lon - points[prev].lon) * t,
                altitudeM = resolvedAlt[prev] + (resolvedAlt[segIdx] - resolvedAlt[prev]) * t,
                cumMeters = target
            )
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object MonochromeAgslEffectFactory {
    // 2-bit (4-shade) B&W handheld LCD shader with block pixelation, 4x4 Bayer dithering,
    // and subtle dot-matrix pixel grid lines.
    private const val SHADER_SRC = """
        uniform shader content;
        uniform float pixelSize;

        half4 main(float2 fragCoord) {
            float2 cell = floor(fragCoord / pixelSize);
            float2 samplePos = (cell + 0.5) * pixelSize;
            half4 src = content.eval(samplePos);

            float luma = dot(float3(src.rgb), float3(0.299, 0.587, 0.114));
            luma = clamp((luma - 0.45) * 1.42 + 0.52, 0.0, 1.0);

            float2 p2 = mod(cell, 2.0);
            float2 p4 = floor(mod(cell, 4.0) * 0.5);
            float b2 = p2.x * 2.0 + p2.y * 3.0 - p2.x * p2.y * 4.0;
            float bSub = p4.x * 2.0 + p4.y * 3.0 - p4.x * p4.y * 4.0;
            float b4 = (b2 * 4.0 + bSub) / 16.0 - 0.46875;

            float q = clamp(luma + b4 * 0.21, 0.0, 0.999);
            int idx = int(floor(q * 4.0));

            float3 c0 = float3(0.071, 0.082, 0.075);
            float3 c1 = float3(0.337, 0.357, 0.341);
            float3 c2 = float3(0.710, 0.729, 0.702);
            float3 c3 = float3(0.929, 0.941, 0.925);
            float3 col = (idx == 0) ? c0 : ((idx == 1) ? c1 : ((idx == 2) ? c2 : c3));

            float2 local = fract(fragCoord / pixelSize);
            float grid = (local.x > 0.88 || local.y > 0.88) ? 0.92 : 1.0;
            return half4(half3(col * grid), src.a);
        }
    """

    fun create(pixelSizePx: Float): androidx.compose.ui.graphics.RenderEffect? = runCatching {
        val shader = RuntimeShader(SHADER_SRC)
        shader.setFloatUniform("pixelSize", pixelSizePx.coerceAtLeast(2f))
        RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }.getOrNull()
}

internal fun createMonochromeHardwarePaint(): android.graphics.Paint {
    // High-contrast B&W matrix for API 26..32 fallback where AGSL RuntimeShader is unavailable
    val contrast = 1.45f
    val shift = -42f
    val r = 0.299f * contrast
    val g = 0.587f * contrast
    val b = 0.114f * contrast
    val matrix = ColorMatrix(
        floatArrayOf(
            r, g, b, 0f, shift,
            r, g, b, 0f, shift,
            r, g, b, 0f, shift,
            0f, 0f, 0f, 1f, 0f
        )
    )
    return android.graphics.Paint().apply {
        colorFilter = ColorMatrixColorFilter(matrix)
    }
}

internal fun Modifier.monochromeHandheldMapEffect(enabled: Boolean): Modifier {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    return composed {
        val density = LocalDensity.current
        val pxSize = with(density) { 2.6.dp.toPx() }.coerceAtLeast(3f)
        val effect = remember(pxSize) { MonochromeAgslEffectFactory.create(pxSize) }
        if (effect != null) {
            this.graphicsLayer {
                renderEffect = effect
                clip = true
            }
        } else {
            this
        }
    }
}

/**
 * Subtle non-interactive handheld dot-matrix scanline & power-on flash overlay.
 */
@Composable
internal fun MonochromeHandheldScreenOverlay(
    bootFlashFraction: Float,
    modifier: Modifier = Modifier
) {
    val palette = MotoTheme.palette
    Canvas(modifier = modifier.fillMaxSize()) {
        // Subtle horizontal LCD scanline texture across the whole handheld viewport
        val stepPx = 3.dp.toPx().coerceAtLeast(3f)
        val lineColor = palette.textPrimary.copy(alpha = 0.045f)
        var y = 0f
        while (y < size.height) {
            drawRect(
                color = lineColor,
                topLeft = Offset(0f, y),
                size = Size(size.width, 1f)
            )
            y += stepPx
        }

        // Brief crisp LCD power-on flash when the Easter egg boots
        if (bootFlashFraction > 0.01f) {
            drawRect(
                color = palette.bgCanvas.copy(alpha = (bootFlashFraction * 0.85f).coerceIn(0f, 0.85f)),
                size = size
            )
        }
    }
}

/**
 * Top floating handheld cartridge HUD bar shown during the B&W route growth Easter egg.
 */
@Composable
internal fun HandheldReplayHudBar(
    frame: RouteReplayFrame,
    statusLabel: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val totalBlocks = 10
    val filledBlocks = (frame.progress * totalBlocks).toInt().coerceIn(
        if (frame.progress > 0.02f) 1 else 0,
        totalBlocks
    )
    val pct = (frame.progress * 100f).toInt().coerceIn(0, 100)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp, bottom = 2.dp)
                .pixelSurface(
                    fillColor = palette.hudGlass,
                    borderColor = style.inkBorder,
                    shadowColor = style.hardShadow,
                    bevelColor = style.bevelHighlight,
                    pixelUnit = style.pixelUnit,
                    shadowOffset = 2.dp
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(palette.textPrimary)
                        )
                        Text(
                            text = statusLabel,
                            style = motoNumericStyle(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
                            maxLines = 1
                        )
                        Text(
                            text = frame.title,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.width(8.dp))

                    Text(
                        text = "$pct%",
                        style = motoNumericStyle(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }

                // Segmented 10-cell monochrome LCD progress bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    for (i in 0 until totalBlocks) {
                        val filled = i < filledBlocks
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .background(if (filled) palette.textPrimary else palette.divider)
                        )
                    }
                }
            }
        }

        GlassCircleButton(
            icon = PixelIcons.Close,
            contentDescription = statusLabel,
            onClick = onCancel
        )
    }
}
