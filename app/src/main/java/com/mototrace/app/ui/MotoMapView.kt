package com.mototrace.app.ui

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import com.mototrace.app.data.MapTileConfig
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.util.CoordTransform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import kotlin.math.pow

data class MapPhotoCluster(
    val center: GeoPoint,
    val cover: RidePhotoEntity,
    val items: List<RidePhotoEntity>
)

private object PinThumbCache {
    private val cache = LruCache<String, Bitmap>(160)
    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) { cache.put(key, bmp) }
}

@Composable
fun MotoMapView(
    trackSegments: List<List<TrackPointEntity>>,
    photos: List<RidePhotoEntity>,
    showPhotos: Boolean,
    tileConfig: MapTileConfig,
    focusTarget: Pair<Double, Double>?,
    fitTrigger: Int,
    onClusterClick: (List<RidePhotoEntity>) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var zoomBucket by remember { mutableIntStateOf(6) }
    var thumbRefreshTick by remember { mutableIntStateOf(0) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            MapView(ctx).apply {
                setMultiTouchControls(true)
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                minZoomLevel = 3.5
                maxZoomLevel = 19.0
                controller.setZoom(5.5)
                controller.setCenter(GeoPoint(30.0, 104.0))

                addMapListener(object : MapListener {
                    override fun onScroll(event: ScrollEvent?): Boolean = false
                    override fun onZoom(event: ZoomEvent?): Boolean {
                        val z = zoomLevelDouble.toInt()
                        if (z != zoomBucket) {
                            zoomBucket = z
                        }
                        return false
                    }
                })
            }
        },
        update = { mapView ->
            val ctx = mapView.context
            // Keep key states read inside update block so Compose triggers re-draw cleanly
            val currentZoom = zoomBucket
            val refreshTick = thumbRefreshTick
            if (refreshTick < 0) return@AndroidView

            // 1. Apply Tile Source dynamically (supports any custom {z}/{x}/{y}/{s} URL template)
            val template = tileConfig.effectiveUrlTemplate
            val expectedSourceName = "MotoTile_${template.hashCode()}"
            if (mapView.tileProvider.tileSource.name() != expectedSourceName) {
                mapView.setTileSource(createFlexibleTileSource(expectedSourceName, template))
            }

            fun toDisplayGeo(lat: Double, lon: Double): GeoPoint {
                return if (tileConfig.effectiveGcj02) {
                    val (glat, glon) = CoordTransform.wgs84ToGcj02(lat, lon)
                    GeoPoint(glat, glon)
                } else {
                    GeoPoint(lat, lon)
                }
            }

            mapView.overlays.clear()
            val allGeoPts = mutableListOf<GeoPoint>()

            // 2. Render Dual-Layer Glowing Polylines per ride segment
            val palette = intArrayOf(
                Color.parseColor("#38BDF8"),
                Color.parseColor("#10B981"),
                Color.parseColor("#F59E0B"),
                Color.parseColor("#A78BFA"),
                Color.parseColor("#FB7185")
            )

            trackSegments.forEachIndexed { idx, seg ->
                if (seg.isEmpty()) return@forEachIndexed
                val geoPts = seg.map { toDisplayGeo(it.lat, it.lon) }
                allGeoPts.addAll(geoPts)
                val mainColor = palette[idx % palette.size]

                if (geoPts.size >= 2) {
                    val glow = Polyline(mapView).apply {
                        setPoints(geoPts)
                        outlinePaint.color = Color.argb(
                            72,
                            Color.red(mainColor),
                            Color.green(mainColor),
                            Color.blue(mainColor)
                        )
                        outlinePaint.strokeWidth = 22f
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.strokeJoin = Paint.Join.ROUND
                    }
                    val core = Polyline(mapView).apply {
                        setPoints(geoPts)
                        outlinePaint.color = mainColor
                        outlinePaint.strokeWidth = 9.5f
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.strokeJoin = Paint.Join.ROUND
                    }
                    mapView.overlays.add(glow)
                    mapView.overlays.add(core)
                }
            }

            // 3. Render Dynamic Clustered Photo Pins
            if (showPhotos && photos.isNotEmpty()) {
                val clusters = clusterPhotosByZoom(photos, currentZoom, ::toDisplayGeo)
                clusters.forEach { cluster ->
                    val gp = cluster.center
                    allGeoPts.add(gp)
                    val cachedThumb = PinThumbCache.get(cluster.cover.contentUri)
                    if (cachedThumb == null) {
                        scope.launch {
                            val loaded = loadSquareThumbnail(ctx, cluster.cover.contentUri)
                            if (loaded != null) {
                                PinThumbCache.put(cluster.cover.contentUri, loaded)
                                thumbRefreshTick++
                            }
                        }
                    }

                    val pinDrawable = buildRoundedPhotoPinDrawable(
                        context = ctx,
                        thumb = cachedThumb,
                        count = cluster.items.size
                    )

                    val marker = Marker(mapView).apply {
                        position = gp
                        icon = pinDrawable
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        setOnMarkerClickListener { _, _ ->
                            onClusterClick(cluster.items)
                            true
                        }
                    }
                    mapView.overlays.add(marker)
                }
            }

            // 4. Camera Fit / Locate handling
            val lastFitTag = mapView.tag as? String
            val desiredTag = "fit_${fitTrigger}_focus_${focusTarget?.first}_${focusTarget?.second}"
            if (lastFitTag != desiredTag) {
                mapView.tag = desiredTag
                if (focusTarget != null) {
                    val targetGeo = toDisplayGeo(focusTarget.first, focusTarget.second)
                    mapView.controller.animateTo(targetGeo, 15.5, 650L)
                } else if (allGeoPts.size >= 2) {
                    mapView.post {
                        runCatching {
                            val box = BoundingBox.fromGeoPointsSafe(allGeoPts)
                            mapView.zoomToBoundingBox(box, true, 96)
                        }
                    }
                } else if (allGeoPts.size == 1) {
                    mapView.controller.animateTo(allGeoPts.first(), 14.0, 500L)
                }
            }

            mapView.invalidate()
        }
    )
}

private fun createFlexibleTileSource(name: String, template: String): OnlineTileSourceBase {
    return object : OnlineTileSourceBase(
        name,
        1,
        19,
        256,
        ".png",
        arrayOf(template)
    ) {
        override fun getTileURLString(pMapTileIndex: Long): String {
            val z = MapTileIndex.getZoom(pMapTileIndex)
            val x = MapTileIndex.getX(pMapTileIndex)
            val y = MapTileIndex.getY(pMapTileIndex)
            val sub = ((x + y) % 4 + 1).toString()
            val subAbc = ('a' + ((x + y) % 3)).toString()
            return baseUrl
                .replace("{z}", z.toString())
                .replace("{x}", x.toString())
                .replace("{y}", y.toString())
                .replace("{s}", if (baseUrl.contains("0{s}")) sub else subAbc)
        }
    }
}

private fun clusterPhotosByZoom(
    photos: List<RidePhotoEntity>,
    zoom: Int,
    toGeo: (Double, Double) -> GeoPoint
): List<MapPhotoCluster> {
    if (photos.isEmpty()) return emptyList()
    // Approximate degrees threshold that corresponds to ~48dp on screen at current zoom
    val thresholdDeg = if (zoom >= 15) 0.00045 else (42.0 / 2.0.pow(zoom.toDouble())).coerceAtLeast(0.0005)
    val threshSq = thresholdDeg * thresholdDeg
    val clusters = mutableListOf<MapPhotoCluster>()

    photos.forEach { ph ->
        val gp = toGeo(ph.lat, ph.lon)
        val existingIdx = clusters.indexOfFirst { cl ->
            val dLat = gp.latitude - cl.center.latitude
            val dLon = gp.longitude - cl.center.longitude
            (dLat * dLat + dLon * dLon) <= threshSq
        }
        if (existingIdx >= 0) {
            val old = clusters[existingIdx]
            val newItems = old.items + ph
            val bestCover = if ((ph.altitudeM ?: 0.0) > (old.cover.altitudeM ?: 0.0)) ph else old.cover
            clusters[existingIdx] = old.copy(cover = bestCover, items = newItems)
        } else {
            clusters.add(MapPhotoCluster(center = gp, cover = ph, items = listOf(ph)))
        }
    }
    return clusters
}

private suspend fun loadSquareThumbnail(context: Context, uriStr: String): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val uri = Uri.parse(uriStr)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.loadThumbnail(uri, Size(144, 144), null)
        } else {
            val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
            val raw = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return@runCatching null

            val rotation = context.contentResolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f

            if (rotation != 0f) {
                val m = Matrix().apply { postRotate(rotation) }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            } else {
                raw
            }
        }
    }.getOrNull()
}

private fun buildRoundedPhotoPinDrawable(
    context: Context,
    thumb: Bitmap?,
    count: Int
): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val boxPx = (46f * density).toInt()
    val badgeMarginPx = (8f * density).toInt()
    val pointerPx = (8f * density).toInt()
    val totalW = boxPx + badgeMarginPx * 2
    val totalH = boxPx + badgeMarginPx + pointerPx

    val out = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    val left = badgeMarginPx.toFloat()
    val top = badgeMarginPx.toFloat()
    val rect = RectF(left, top, left + boxPx, top + boxPx)
    val radius = 10f * density

    // Stacked card shadow if cluster > 1
    if (count > 1) {
        canvas.save()
        canvas.rotate(6f, rect.centerX(), rect.centerY())
        paint.color = Color.parseColor("#334155")
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.8f * density
        paint.color = Color.WHITE
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    // Outer white frame + cyan ring
    paint.color = Color.WHITE
    canvas.drawRoundRect(rect, radius, radius, paint)

    // Pointer triangle at bottom center
    val path = Path().apply {
        val cx = rect.centerX()
        moveTo(cx - 5.5f * density, rect.bottom - 1f)
        lineTo(cx + 5.5f * density, rect.bottom - 1f)
        lineTo(cx, rect.bottom + pointerPx - 1f)
        close()
    }
    canvas.drawPath(path, paint)

    // Inner photo thumbnail clipped to rounded rect
    val pad = 2.6f * density
    val innerRect = RectF(rect.left + pad, rect.top + pad, rect.right - pad, rect.bottom - pad)
    val innerRadius = (radius - pad).coerceAtLeast(4f)
    if (thumb != null) {
        val save = canvas.save()
        val clipPath = Path().apply { addRoundRect(innerRect, innerRadius, innerRadius, Path.Direction.CW) }
        canvas.clipPath(clipPath)
        val srcRect = centerCropRect(thumb.width, thumb.height)
        canvas.drawBitmap(thumb, srcRect, innerRect, paint)
        canvas.restoreToCount(save)
    } else {
        paint.color = Color.parseColor("#0F172A")
        canvas.drawRoundRect(innerRect, innerRadius, innerRadius, paint)
        paint.color = Color.parseColor("#38BDF8")
        paint.textSize = 14f * density
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("📷", innerRect.centerX(), innerRect.centerY() + 5f * density, paint)
    }

    // Accent outline
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 1.4f * density
    paint.color = Color.parseColor("#38BDF8")
    canvas.drawRoundRect(rect, radius, radius, paint)
    paint.style = Paint.Style.FILL

    // Cluster count pill badge
    if (count > 1) {
        val badgeText = count.toString()
        paint.textSize = 10.5f * density
        paint.typeface = Typeface.DEFAULT_BOLD
        val textW = paint.measureText(badgeText)
        val pillH = 18f * density
        val pillW = maxOf(pillH, textW + 9f * density)
        val pillRect = RectF(
            rect.right - pillW * 0.65f,
            rect.top - pillH * 0.38f,
            rect.right + pillW * 0.35f,
            rect.top + pillH * 0.62f
        )
        paint.color = Color.parseColor("#38BDF8")
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * density
        paint.color = Color.WHITE
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#0F172A")
        paint.textAlign = Paint.Align.CENTER
        val fm = paint.fontMetrics
        val baseline = pillRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(badgeText, pillRect.centerX(), baseline, paint)
    }

    return BitmapDrawable(context.resources, out)
}

private fun centerCropRect(w: Int, h: Int): Rect {
    return if (w > h) {
        val off = (w - h) / 2
        Rect(off, 0, off + h, h)
    } else {
        val off = (h - w) / 2
        Rect(0, off, w, off + w)
    }
}
