package com.mototrace.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.mototrace.app.R
import com.mototrace.app.data.MapStyleColors
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Semaphore
import kotlin.math.roundToInt

/**
 * Curated 24-color hue-shifted cartography palette (inspired by Resurrect 64 & Endesga 32)
 * tuned specifically for satellite/terrain-to-pixel-art conversion:
 * - Warm parchment sand & rocky ridges avoid muddy dark shadows.
 * - Distinct blue/teal water ramps & sage/pine forest ramps keep landscapes clean and readable
 *   underneath bright expedition track polylines.
 */
internal object PixelCartographyPalette {
    // Daylight storybook 16-bit cartography ramp: bright azure lakes, sage-to-meadow ridges,
    // warm parchment valleys (no crushed dark mud tones so bright tracks & top HUD pop cleanly).
    val argbColors: IntArray = intArrayOf(
        // Clear vintage water ramp (deep azure -> lake cerulean -> sky teal -> shallow foam)
        0xFF3A6A94.toInt(),
        0xFF4F86B0.toInt(),
        0xFF6BA3C4.toInt(),
        0xFF93C4D4.toInt(),
        // Sunlit mountain & meadow ramp (deep pine -> mountain sage -> hillside green -> bright grass -> sunlit meadow)
        0xFF4A735A.toInt(),
        0xFF608E68.toInt(),
        0xFF7FA873.toInt(),
        0xFFA2BE7E.toInt(),
        0xFFC3CF91.toInt(),
        // Warm earth, canyon & parchment ramp (warm umber -> sandstone -> dry ochre -> warm sand -> parchment -> pale cream)
        0xFF7B6554.toInt(),
        0xFF987F69.toInt(),
        0xFFB59B7E.toInt(),
        0xFFCDB696.toInt(),
        0xFFE2D1B2.toInt(),
        0xFFF0E5CE.toInt(),
        // Soft highland stone & snow ramp (cool mountain shadow -> weathered slate -> limestone -> pebble -> snow ivory)
        0xFF696873.toInt(),
        0xFF87868E.toInt(),
        0xFFA8A6A8.toInt(),
        0xFFC8C5C0.toInt(),
        0xFFECE8DE.toInt(),
        // Natural accents (terracotta ridge, warm clay, misty blue-green, olive valley)
        0xFFBC7457.toInt(),
        0xFFD69A6A.toInt(),
        0xFF5D7C72.toInt(),
        0xFF8CA68C.toInt()
    )

    val red: IntArray = IntArray(argbColors.size) { (argbColors[it] ushr 16) and 0xFF }
    val green: IntArray = IntArray(argbColors.size) { (argbColors[it] ushr 8) and 0xFF }
    val blue: IntArray = IntArray(argbColors.size) { argbColors[it] and 0xFF }

    // Normalized 4x4 Bayer ordered dithering matrix in [-0.5, +0.5]
    val bayer4x4: FloatArray = floatArrayOf(
        0f, 8f, 2f, 10f,
        12f, 4f, 14f, 6f,
        3f, 11f, 1f, 9f,
        15f, 7f, 13f, 5f
    ).map { (it / 16f) - 0.5f }.toFloatArray()
}

/**
 * Pure client-side terrain-to-pixel-art pipeline:
 * 1. Decode directly at 1/4 scale (64x64 = 4,096 px, ~16 KB RAM) to avoid full-res allocations.
 * 2. Fast 5-tap cross despeckle + edge-preserving 3x3 quadrant Kuwahara filter merges noisy
 *    foliage/roof speckles into clean painterly patches while keeping coastlines & ridges sharp.
 * 3. Daylight storybook tone lift turns dark satellite shadows into airy sunlit vintage hues and
 *    nudges dark blue-green water bodies cleanly onto the azure lake ramp.
 * 4. Ultra-clean low-spread 4x4 Bayer dithering + Redmean perceptual quantization against the
 *    24-color hue-shifted palette avoids muddy artifacts and busy checkerboard noise.
 */
internal object PixelTileProcessor {
    private const val DITHER_SPREAD = 6f
    private const val TILE_SAMPLE_SIZE = 4

    fun isPixelTaggedUrl(url: String): Boolean =
        "${MapStyleColors.PIXEL_TILE_QUERY_KEY}=${MapStyleColors.PIXEL_TILE_QUERY_VALUE}" in url

    fun stripPixelTag(url: String): String {
        val token = "${MapStyleColors.PIXEL_TILE_QUERY_KEY}=${MapStyleColors.PIXEL_TILE_QUERY_VALUE}"
        if (token !in url) return url
        return url
            .replace("&$token", "")
            .replace("?$token&", "?")
            .replace("?$token", "")
    }

    fun transformTileBytes(rawBytes: ByteArray): ByteArray? {
        if (rawBytes.isEmpty()) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = TILE_SAMPLE_SIZE
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts) ?: return null
        val w = decoded.width
        val h = decoded.height
        if (w <= 0 || h <= 0) {
            decoded.recycle()
            return null
        }

        val srcPixels = IntArray(w * h)
        decoded.getPixels(srcPixels, 0, w, 0, 0, w, h)
        decoded.recycle()

        val transformed = transformPixels(srcPixels, w, h)
        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        return try {
            outBmp.setPixels(transformed, 0, w, 0, 0, w, h)
            val baos = ByteArrayOutputStream(4096)
            outBmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            baos.toByteArray()
        } finally {
            outBmp.recycle()
        }
    }

    /**
     * Pure JVM-testable pixel array transform:
     * 3x3 quadrant Kuwahara smoothing -> subtle warm cartography tone lift -> low-spread Bayer + Redmean palette match.
     */
    fun transformPixels(src: IntArray, width: Int, height: Int): IntArray {
        val count = width * height
        if (count == 0 || src.size < count) return IntArray(0)

        val desp = IntArray(count)
        // Step 0: Fast 5-tap cross despeckle removes isolated 1px roof/shadow speckles while preserving coastlines & roads
        for (y in 0 until height) {
            val yUp = (y - 1).coerceAtLeast(0)
            val yDn = (y + 1).coerceAtMost(height - 1)
            val rowOff = y * width
            for (x in 0 until width) {
                val xLt = (x - 1).coerceAtLeast(0)
                val xRt = (x + 1).coerceAtMost(width - 1)
                val c = src[rowOff + x]
                val n1 = src[yUp * width + x]
                val n2 = src[yDn * width + x]
                val n3 = src[rowOff + xLt]
                val n4 = src[rowOff + xRt]
                val lc = luma10(c)
                val l1 = luma10(n1)
                val l2 = luma10(n2)
                val l3 = luma10(n3)
                val l4 = luma10(n4)
                val minN = minOf(minOf(l1, l2), minOf(l3, l4))
                val maxN = maxOf(maxOf(l1, l2), maxOf(l3, l4))
                desp[rowOff + x] = if (lc < minN - 120 || lc > maxN + 120) {
                    averageArgb4(n1, n2, n3, n4)
                } else {
                    c
                }
            }
        }

        val smoothed = IntArray(count)
        // Step 1: 3x3 four-quadrant Kuwahara filter (each quadrant is 2x2)
        for (y in 0 until height) {
            val yUp = (y - 1).coerceAtLeast(0)
            val yDn = (y + 1).coerceAtMost(height - 1)
            val rowOff = y * width
            for (x in 0 until width) {
                val xLt = (x - 1).coerceAtLeast(0)
                val xRt = (x + 1).coerceAtMost(width - 1)

                val c00 = desp[yUp * width + xLt]
                val c10 = desp[yUp * width + x]
                val c20 = desp[yUp * width + xRt]
                val c01 = desp[rowOff + xLt]
                val c11 = desp[rowOff + x]
                val c21 = desp[rowOff + xRt]
                val c02 = desp[yDn * width + xLt]
                val c12 = desp[yDn * width + x]
                val c22 = desp[yDn * width + xRt]

                smoothed[rowOff + x] = bestKuwaharaQuad(
                    c00, c10, c20,
                    c01, c11, c21,
                    c02, c12, c22
                )
            }
        }

        // Step 2 & 3: Warm tone lift + low-spread Bayer dithering + Redmean perceptual quantization
        val out = IntArray(count)
        val pR = PixelCartographyPalette.red
        val pG = PixelCartographyPalette.green
        val pB = PixelCartographyPalette.blue
        val palette = PixelCartographyPalette.argbColors
        val bayer = PixelCartographyPalette.bayer4x4

        for (y in 0 until height) {
            val rowOff = y * width
            val bRow = (y and 3) shl 2
            for (x in 0 until width) {
                val c = smoothed[rowOff + x]
                val a = (c ushr 24) and 0xFF
                if (a < 16) {
                    out[rowOff + x] = 0
                    continue
                }

                var rf = ((c ushr 16) and 0xFF).toFloat()
                var gf = ((c ushr 8) and 0xFF).toFloat()
                var bf = (c and 0xFF).toFloat()

                // Daylight storybook tone lift: brighten dark satellite mountains into airy vintage hues
                val luma = 0.299f * rf + 0.587f * gf + 0.114f * bf
                val invLuma = (255f - luma) / 255f
                val shadowLift = invLuma * invLuma * 58f + invLuma * 14f

                // Satellite lakes & seas often photograph dark teal-green (B nearly >= R, low R);
                // nudge clear water pixels gently toward serene vintage azure while keeping land warm.
                val looksLikeWater = bf >= rf + 4f && gf >= rf + 2f && luma < 125f

                rf += shadowLift
                gf += shadowLift
                bf += shadowLift

                val avg = (rf + gf + bf) / 3f
                if (looksLikeWater) {
                    rf = avg + (rf - avg) * 1.15f - 10f
                    gf = avg + (gf - avg) * 1.12f + 4f
                    bf = avg + (bf - avg) * 1.24f + 22f
                } else {
                    rf = avg + (rf - avg) * 1.18f + 6f
                    gf = avg + (gf - avg) * 1.18f + 4f
                    bf = avg + (bf - avg) * 1.10f - 3f
                }

                val dither = bayer[bRow + (x and 3)] * DITHER_SPREAD
                val r = (rf + dither).roundToInt().coerceIn(0, 255)
                val g = (gf + dither).roundToInt().coerceIn(0, 255)
                val b = (bf + dither).roundToInt().coerceIn(0, 255)

                var bestIdx = 0
                var bestDist = Long.MAX_VALUE
                for (i in palette.indices) {
                    val dr = r - pR[i]
                    val dg = g - pG[i]
                    val db = b - pB[i]
                    val rMean = (r + pR[i]) shr 1
                    // Redmean perceptual color distance (integer arithmetic, zero allocations)
                    val dist = (((512 + rMean) * dr * dr) shr 8).toLong() +
                        (4L * dg * dg) +
                        (((767 - rMean) * db * db) shr 8).toLong()
                    if (dist < bestDist) {
                        bestDist = dist
                        bestIdx = i
                    }
                }
                out[rowOff + x] = (a shl 24) or (palette[bestIdx] and 0x00FFFFFF)
            }
        }
        return out
    }

    private fun bestKuwaharaQuad(
        c00: Int, c10: Int, c20: Int,
        c01: Int, c11: Int, c21: Int,
        c02: Int, c12: Int, c22: Int
    ): Int {
        var bestVar = Int.MAX_VALUE
        var bestColor = c11

        fun evalQuad(a: Int, b: Int, c: Int, d: Int) {
            val ra = (a ushr 16) and 0xFF
            val ga = (a ushr 8) and 0xFF
            val ba = a and 0xFF
            val rb = (b ushr 16) and 0xFF
            val gb = (b ushr 8) and 0xFF
            val bb = b and 0xFF
            val rc = (c ushr 16) and 0xFF
            val gc = (c ushr 8) and 0xFF
            val bc = c and 0xFF
            val rd = (d ushr 16) and 0xFF
            val gd = (d ushr 8) and 0xFF
            val bd = d and 0xFF

            val rm = (ra + rb + rc + rd) shr 2
            val gm = (ga + gb + gc + gd) shr 2
            val bm = (ba + bb + bc + bd) shr 2

            // Luma variance across the 2x2 sub-quadrant
            val la = (ra * 3 + ga * 6 + ba)
            val lb = (rb * 3 + gb * 6 + bb)
            val lc = (rc * 3 + gc * 6 + bc)
            val ld = (rd * 3 + gd * 6 + bd)
            val lm = (la + lb + lc + ld) shr 2
            val v = (la - lm) * (la - lm) +
                (lb - lm) * (lb - lm) +
                (lc - lm) * (lc - lm) +
                (ld - lm) * (ld - lm)

            if (v < bestVar) {
                bestVar = v
                val alpha = ((a ushr 24) and 0xFF)
                bestColor = (alpha shl 24) or (rm shl 16) or (gm shl 8) or bm
            }
        }

        evalQuad(c00, c10, c01, c11) // Top-Left
        evalQuad(c10, c20, c11, c21) // Top-Right
        evalQuad(c01, c11, c02, c12) // Bottom-Left
        evalQuad(c11, c21, c12, c22) // Bottom-Right
        return bestColor
    }

    private fun luma10(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return r * 3 + g * 6 + b
    }

    private fun averageArgb4(a: Int, b: Int, c: Int, d: Int): Int {
        val alpha = (a ushr 24) and 0xFF
        val rm = (((a ushr 16) and 0xFF) + ((b ushr 16) and 0xFF) + ((c ushr 16) and 0xFF) + ((d ushr 16) and 0xFF)) shr 2
        val gm = (((a ushr 8) and 0xFF) + ((b ushr 8) and 0xFF) + ((c ushr 8) and 0xFF) + ((d ushr 8) and 0xFF)) shr 2
        val bm = ((a and 0xFF) + (b and 0xFF) + (c and 0xFF) + (d and 0xFF)) shr 2
        return (alpha shl 24) or (rm shl 16) or (gm shl 8) or bm
    }
}

/**
 * Bounded-concurrency OkHttp interceptor that transforms tagged terrain tiles into cached 64x64
 * pixel-art PNGs on first fetch. All non-tagged requests pass straight through with zero overhead.
 */
internal class PixelTileInterceptor(
    maxConcurrentTransforms: Int = 2
) : Interceptor {
    private val transformPermits = Semaphore(maxConcurrentTransforms, true)

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val rawUrl = original.url.toString()
        if (!PixelTileProcessor.isPixelTaggedUrl(rawUrl)) {
            return chain.proceed(original)
        }

        val cleanUrl = PixelTileProcessor.stripPixelTag(rawUrl)
        val upstreamReq = original.newBuilder().url(cleanUrl).build()
        val upstreamResp = chain.proceed(upstreamReq)
        if (!upstreamResp.isSuccessful) {
            return upstreamResp
        }

        val contentType = upstreamResp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
        if (contentType.isNotEmpty() && !contentType.startsWith("image/")) {
            return upstreamResp
        }

        if (chain.call().isCanceled()) {
            upstreamResp.close()
            return upstreamResp
        }

        val rawBytes = upstreamResp.body?.bytes() ?: return upstreamResp
        if (chain.call().isCanceled()) {
            return upstreamResp.newBuilder()
                .body(rawBytes.toResponseBody("image/png".toMediaType()))
                .build()
        }

        val pixelBytes = try {
            transformPermits.acquire()
            try {
                if (chain.call().isCanceled()) rawBytes
                else PixelTileProcessor.transformTileBytes(rawBytes) ?: rawBytes
            } finally {
                transformPermits.release()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            rawBytes
        }

        return upstreamResp.newBuilder()
            .removeHeader("Content-Length")
            .header("Content-Type", "image/png")
            .body(pixelBytes.toResponseBody("image/png".toMediaType()))
            .build()
    }
}

internal fun createMapLibrePixelHttpClient(): OkHttpClient =
    OkHttpClient.Builder()
        .addInterceptor(PixelTileInterceptor(maxConcurrentTransforms = 2))
        .build()

/**
 * Restyles an OpenFreeMap / OpenMapTiles vector style in-place into a serene, high-legibility
 * 16-bit vintage cartography map (warm parchment land, clear vintage azure lakes, sage forests,
 * quiet secondary roads, hidden commercial POI clutter, and crisp iron-gall ink place names).
 */
internal fun applyPixelVectorStyle(style: Style) {
    style.layers.forEach { layer ->
        val lid = layer.id.lowercase(Locale.ROOT)
        if (lid.startsWith("moto-")) return@forEach

        when (layer) {
            is BackgroundLayer -> {
                runCatching {
                    layer.setProperties(PropertyFactory.backgroundColor(0xFFEFE7D3.toInt()))
                }
            }

            is FillExtrusionLayer -> {
                // Flat 2D pixel cartography clashes with 3D extruded gray buildings
                runCatching {
                    layer.setProperties(PropertyFactory.visibility(Property.NONE))
                }
            }

            is FillLayer -> {
                runCatching {
                    when {
                        lid.contains("water") || lid.contains("ocean") || lid.contains("lake") -> {
                            layer.setProperties(
                                PropertyFactory.fillColor(0xFF72AAC8.toInt()),
                                PropertyFactory.fillOutlineColor(0xFF477B9E.toInt()),
                                PropertyFactory.fillAntialias(false)
                            )
                        }

                        lid.contains("wood") || lid.contains("forest") -> {
                            layer.setProperties(
                                PropertyFactory.fillColor(0xFFA2BD8E.toInt()),
                                PropertyFactory.fillAntialias(false)
                            )
                        }

                        lid.contains("park") || lid.contains("grass") || lid.contains("meadow") ||
                            lid.contains("green") || lid.contains("landcover") || lid.contains("natural") -> {
                            layer.setProperties(
                                PropertyFactory.fillColor(0xFFC1D2A6.toInt()),
                                PropertyFactory.fillAntialias(false)
                            )
                        }

                        lid.contains("sand") || lid.contains("beach") || lid.contains("desert") -> {
                            layer.setProperties(
                                PropertyFactory.fillColor(0xFFE6D5AB.toInt()),
                                PropertyFactory.fillAntialias(false)
                            )
                        }

                        lid.contains("ice") || lid.contains("glacier") || lid.contains("snow") -> {
                            layer.setProperties(
                                PropertyFactory.fillColor(0xFFF6F1E4.toInt()),
                                PropertyFactory.fillAntialias(false)
                            )
                        }

                        lid.contains("building") -> {
                            layer.setProperties(
                                PropertyFactory.fillColor(0xFFE1D5BB.toInt()),
                                PropertyFactory.fillOutlineColor(0xFFC2B093.toInt()),
                                PropertyFactory.fillAntialias(false)
                            )
                        }

                        lid.contains("residential") || lid.contains("urban") ||
                            lid.contains("commercial") || lid.contains("industrial") || lid.contains("landuse") -> {
                            layer.setProperties(
                                PropertyFactory.fillColor(0xFFE8DEC6.toInt()),
                                PropertyFactory.fillAntialias(false)
                            )
                        }
                    }
                }
            }

            is LineLayer -> {
                runCatching {
                    val lineColor = when {
                        lid.contains("waterway") || lid.contains("river") || lid.contains("stream") ->
                            0xFF6AA4C4.toInt()
                        lid.contains("boundary") || lid.contains("admin") ->
                            0xFF9A8672.toInt()
                        lid.contains("rail") ->
                            0xFF7B6D62.toInt()
                        lid.contains("casing") || lid.contains("outline") ->
                            if (lid.contains("motorway") || lid.contains("trunk")) 0xFF8C5B35.toInt()
                            else 0xFFB8A385.toInt()
                        lid.contains("motorway") || lid.contains("trunk") ->
                            0xFFE09B57.toInt()
                        lid.contains("primary") || lid.contains("secondary") ->
                            0xFFF6E3A6.toInt()
                        lid.contains("tertiary") || lid.contains("road") || lid.contains("highway") ->
                            0xFFFBF5E4.toInt()
                        else ->
                            0xFFD9CCB2.toInt()
                    }
                    layer.setProperties(
                        PropertyFactory.lineColor(lineColor),
                        PropertyFactory.lineCap(Property.LINE_CAP_SQUARE),
                        PropertyFactory.lineJoin(Property.LINE_JOIN_MITER)
                    )
                }
            }

            is SymbolLayer -> {
                runCatching {
                    val isClutterPoi = lid.contains("poi") || lid.contains("housenumber") || lid.contains("oneway")
                    if (isClutterPoi) {
                        layer.setProperties(PropertyFactory.visibility(Property.NONE))
                    } else if (!lid.contains("shield")) {
                        val isWaterLabel = lid.contains("water") || lid.contains("lake") || lid.contains("river")
                        layer.setProperties(
                            PropertyFactory.textColor(if (isWaterLabel) 0xFF2B4C7E.toInt() else 0xFF2B2328.toInt()),
                            PropertyFactory.textHaloColor(if (isWaterLabel) 0xFFDCEBF2.toInt() else 0xFFF5EFE0.toInt()),
                            PropertyFactory.textHaloWidth(1.5f)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Hand-crafted stepped pixel photo pin for MapLibre SymbolLayer:
 * keeps the road photo crisp inside a stepped parchment cartridge frame with iron-gall ink border,
 * hard offset shadow, stepped triangular pointer, and Silkscreen count badge.
 */
internal fun buildPixelPinBitmap(
    context: Context,
    thumb: Bitmap?,
    count: Int,
    frameBgColor: Int,
    accentColor: Int
): Bitmap {
    val d = context.resources.displayMetrics.density
    val u = (2f * d).roundToInt().coerceAtLeast(2)
    val boxSize = (46f * d).roundToInt()
    val pad = (8f * d).roundToInt()
    val pointerH = u * 4
    val shadowOff = u
    val totalW = boxSize + pad * 2 + shadowOff
    val totalH = boxSize + pad + pointerH + shadowOff

    val out = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint().apply { isAntiAlias = false }

    val left = pad
    val top = pad
    val right = left + boxSize
    val bottom = top + boxSize
    val cx = (left + right) / 2

    fun drawSteppedRect(l: Int, t: Int, r: Int, b: Int, color: Int) {
        paint.color = color
        canvas.drawRect((l + u).toFloat(), t.toFloat(), (r - u).toFloat(), b.toFloat(), paint)
        canvas.drawRect(l.toFloat(), (t + u).toFloat(), r.toFloat(), (b - u).toFloat(), paint)
    }

    // 1. Hard offset pixel shadow (zero blur)
    drawSteppedRect(left + shadowOff, top + shadowOff, right + shadowOff, bottom + shadowOff, MotoMapColors.PixelPinShadowArgb)
    paint.color = MotoMapColors.PixelPinShadowArgb
    canvas.drawRect((cx - u * 2 + shadowOff).toFloat(), (bottom + shadowOff).toFloat(), (cx + u * 2 + shadowOff).toFloat(), (bottom + u + shadowOff).toFloat(), paint)
    canvas.drawRect((cx - u + shadowOff).toFloat(), (bottom + u + shadowOff).toFloat(), (cx + u + shadowOff).toFloat(), (bottom + u * 2 + shadowOff).toFloat(), paint)

    // 2. Iron-gall ink stepped outer border
    drawSteppedRect(left, top, right, bottom, MotoMapColors.PixelInkArgb)

    // 3. Warm parchment inner frame fill
    drawSteppedRect(left + u, top + u, right - u, bottom - u, frameBgColor)

    // 4. Stepped pixel pointer under bottom edge
    paint.color = MotoMapColors.PixelInkArgb
    canvas.drawRect((cx - u * 3).toFloat(), (bottom - u).toFloat(), (cx + u * 3).toFloat(), (bottom + u).toFloat(), paint)
    canvas.drawRect((cx - u * 2).toFloat(), (bottom + u).toFloat(), (cx + u * 2).toFloat(), (bottom + u * 2).toFloat(), paint)
    canvas.drawRect((cx - u).toFloat(), (bottom + u * 2).toFloat(), (cx + u).toFloat(), (bottom + u * 3).toFloat(), paint)
    paint.color = frameBgColor
    canvas.drawRect((cx - u * 2).toFloat(), (bottom - u).toFloat(), (cx + u * 2).toFloat(), bottom.toFloat(), paint)
    canvas.drawRect((cx - u).toFloat(), bottom.toFloat(), (cx + u).toFloat(), (bottom + u).toFloat(), paint)

    // 5. Crisp un-blurred road photo inside rectangular pixel inset
    val inset = u * 2
    val imgRect = Rect(left + inset, top + inset, right - inset, bottom - inset)
    if (thumb != null) {
        val srcSize = minOf(thumb.width, thumb.height)
        val sx = (thumb.width - srcSize) / 2
        val sy = (thumb.height - srcSize) / 2
        canvas.drawBitmap(thumb, Rect(sx, sy, sx + srcSize, sy + srcSize), imgRect, Paint(Paint.FILTER_BITMAP_FLAG))
    } else {
        paint.color = MotoMapColors.PinPlaceholderArgb
        canvas.drawRect(imgRect, paint)
    }

    // 6. Stepped pixel count badge
    if (count > 1) {
        val badgeText = if (count > 99) "99+" else count.toString()
        val pixelTypeface = runCatching {
            ResourcesCompat.getFont(context, R.font.silkscreen_bold)
        }.getOrNull() ?: Typeface.MONOSPACE
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 9.5f * d
            typeface = pixelTypeface
            textAlign = Paint.Align.CENTER
        }
        val textW = textPaint.measureText(badgeText)
        val badgeH = (16f * d).roundToInt().coerceAtLeast(u * 6)
        val badgeW = (textW + 10f * d).roundToInt().coerceAtLeast(badgeH)
        val bx = right - (badgeW * 0.52f).roundToInt()
        val by = top - (badgeH * 0.34f).roundToInt()

        // Ink border + fill
        paint.color = MotoMapColors.PixelInkArgb
        canvas.drawRect((bx - u).toFloat(), (by - u).toFloat(), (bx + badgeW + u).toFloat(), (by + badgeH + u).toFloat(), paint)
        paint.color = accentColor or (0xFF shl 24)
        canvas.drawRect(bx.toFloat(), by.toFloat(), (bx + badgeW).toFloat(), (by + badgeH).toFloat(), paint)

        val fm = textPaint.fontMetrics
        val ty = by + badgeH / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(badgeText, bx + badgeW / 2f, ty, textPaint)
    }

    return out
}
