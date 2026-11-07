package com.mototrace.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import com.mototrace.app.compat.PermissionCompatHelper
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
    private val cache = LruCache<String, Bitmap>(180)
    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) { cache.put(key, bmp) }
}

private val DarkTelemetryTileFilter = ColorMatrixColorFilter(
    ColorMatrix(
        floatArrayOf(
            -0.82f, 0.00f, 0.00f, 0f, 218f,
            0.00f, -0.80f, 0.00f, 0f, 222f,
            0.00f, 0.00f, -0.73f, 0f, 232f,
            0.00f, 0.00f, 0.00f, 1f, 0f
        )
    )
)

@Composable
fun MotoMapView(
    trackSegments: List<List<TrackPointEntity>>,
    photos: List<RidePhotoEntity>,
    liveLocation: Pair<Double, Double>?,
    showPhotos: Boolean,
    tileConfig: MapTileConfig,
    focusTarget: Pair<Double, Double>?,
    fitTrigger: Int,
    onClusterClick: (List<RidePhotoEntity>) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var zoomBucket by remember { mutableIntStateOf(11) }
    var thumbRefreshTick by remember { mutableIntStateOf(0) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            MapView(ctx).apply {
                setMultiTouchControls(true)
                isTilesScaledToDpi = true
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                minZoomLevel = 3.5
                maxZoomLevel = 19.0
                val (initCenter, initZoom) = resolveInitialViewport(
                    context = ctx,
                    liveLocation = liveLocation,
                    trackSegments = trackSegments,
                    useGcj02 = tileConfig.effectiveGcj02
                )
                controller.setZoom(initZoom)
                controller.setCenter(initCenter)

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
            val currentZoom = zoomBucket
            val refreshTick = thumbRefreshTick
            if (refreshTick < 0) return@AndroidView

            // 1. Tile Source + Dark Telemetry Shader
            val template = tileConfig.effectiveUrlTemplate
            val subdomains = tileConfig.effectiveSubdomains
            val expectedSourceName = "MotoTile_${template.hashCode()}_${subdomains.hashCode()}"
            if (mapView.tileProvider.tileSource.name() != expectedSourceName) {
                mapView.setTileSource(createFlexibleTileSource(expectedSourceName, template, subdomains))
            }

            val tilesOverlay = mapView.overlayManager.tilesOverlay
            if (tileConfig.effectiveDarkShader) {
                tilesOverlay.setColorFilter(DarkTelemetryTileFilter)
                tilesOverlay.loadingBackgroundColor = MotoColors.BgDeep.toArgb()
                tilesOverlay.loadingLineColor = MotoColors.SurfaceCard.toArgb()
            } else {
                tilesOverlay.setColorFilter(null)
                tilesOverlay.loadingBackgroundColor = Color.LTGRAY
                tilesOverlay.loadingLineColor = Color.GRAY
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

            // 2. Glowing Multi-Segment Track Polylines + Start/End Anchors
            val palette = MotoColors.TrackSegmentPaletteArgb

            trackSegments.forEachIndexed { idx, seg ->
                if (seg.isEmpty()) return@forEachIndexed
                val geoPts = seg.map { toDisplayGeo(it.lat, it.lon) }
                allGeoPts.addAll(geoPts)
                val mainColor = palette[idx % palette.size]

                if (geoPts.size >= 2) {
                    val glow = Polyline(mapView).apply {
                        setPoints(geoPts)
                        outlinePaint.color = Color.argb(
                            64,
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
                        outlinePaint.strokeWidth = 8.5f
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.strokeJoin = Paint.Join.ROUND
                    }
                    mapView.overlays.add(glow)
                    mapView.overlays.add(core)

                    // Start & Finish vector anchor dots
                    val startMarker = Marker(mapView).apply {
                        position = geoPts.first()
                        icon = buildEndpointDotDrawable(ctx, isStart = true)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        infoWindow = null
                    }
                    val endMarker = Marker(mapView).apply {
                        position = geoPts.last()
                        icon = buildEndpointDotDrawable(ctx, isStart = false)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        infoWindow = null
                    }
                    mapView.overlays.add(startMarker)
                    mapView.overlays.add(endMarker)
                }
            }

            // 3. Live Location Beacon (if available)
            liveLocation?.let { (lat, lon) ->
                val liveGeo = toDisplayGeo(lat, lon)
                val beacon = Marker(mapView).apply {
                    position = liveGeo
                    icon = buildLiveBeaconDrawable(ctx)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    infoWindow = null
                }
                mapView.overlays.add(beacon)
                if (allGeoPts.isEmpty()) {
                    allGeoPts.add(liveGeo)
                }
            }

            // 4. Clustered Photo Pins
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

                    val marker = Marker(mapView).apply {
                        position = gp
                        icon = buildPhotoPinDrawable(ctx, cachedThumb, cluster.items.size)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        infoWindow = null
                        setOnMarkerClickListener { _, _ ->
                            onClusterClick(cluster.items)
                            true
                        }
                    }
                    mapView.overlays.add(marker)
                }
            }

            // 5. Camera Framing
            val lastFitTag = mapView.tag as? String
            val desiredTag = "fit_${fitTrigger}_focus_${focusTarget?.first}_${focusTarget?.second}_pts_${allGeoPts.size > 0}"
            if (lastFitTag != desiredTag) {
                mapView.tag = desiredTag
                if (focusTarget != null) {
                    val targetGeo = toDisplayGeo(focusTarget.first, focusTarget.second)
                    mapView.controller.animateTo(targetGeo, 15.8, 550L)
                } else if (allGeoPts.size >= 2) {
                    mapView.post {
                        runCatching {
                            val box = BoundingBox.fromGeoPointsSafe(allGeoPts)
                            mapView.zoomToBoundingBox(box, true, 130)
                        }
                    }
                } else if (allGeoPts.size == 1) {
                    mapView.controller.animateTo(allGeoPts.first(), 14.5, 450L)
                }
            }

            mapView.invalidate()
        }
    )
}

@SuppressLint("MissingPermission")
private fun resolveInitialViewport(
    context: Context,
    liveLocation: Pair<Double, Double>?,
    trackSegments: List<List<TrackPointEntity>>,
    useGcj02: Boolean
): Pair<GeoPoint, Double> {
    fun project(lat: Double, lon: Double): GeoPoint {
        return if (useGcj02) {
            val (glat, glon) = CoordTransform.wgs84ToGcj02(lat, lon)
            GeoPoint(glat, glon)
        } else {
            GeoPoint(lat, lon)
        }
    }

    if (liveLocation != null) {
        return project(liveLocation.first, liveLocation.second) to 13.5
    }

    val lastRecorded = trackSegments.firstOrNull { it.isNotEmpty() }?.lastOrNull()
    if (lastRecorded != null) {
        return project(lastRecorded.lat, lastRecorded.lon) to 12.5
    }

    val perms = PermissionCompatHelper.inspect(context)
    if (perms.hasFineLocation || perms.hasCoarseOnly) {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val sysLoc = lm?.allProviders.orEmpty()
            .mapNotNull { runCatching { lm?.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (sysLoc != null) {
            return project(sysLoc.latitude, sysLoc.longitude) to 12.5
        }
    }

    return GeoPoint(34.5, 108.9) to 4.5
}

private fun createFlexibleTileSource(
    name: String,
    template: String,
    subdomains: List<String>
): OnlineTileSourceBase {
    val safeSubs = subdomains.ifEmpty { listOf("a", "b", "c") }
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
            val sub = safeSubs[(x + y).mod(safeSubs.size)]
            return baseUrl
                .replace("{z}", z.toString())
                .replace("{x}", x.toString())
                .replace("{y}", y.toString())
                .replace("{s}", sub)
        }
    }
}

private fun clusterPhotosByZoom(
    photos: List<RidePhotoEntity>,
    zoom: Int,
    toGeo: (Double, Double) -> GeoPoint
): List<MapPhotoCluster> {
    if (photos.isEmpty()) return emptyList()
    val thresholdDeg = if (zoom >= 15) 0.00042 else (40.0 / 2.0.pow(zoom.toDouble())).coerceAtLeast(0.00045)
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
            context.contentResolver.loadThumbnail(uri, Size(160, 160), null)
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

private fun buildEndpointDotDrawable(context: Context, isStart: Boolean): BitmapDrawable {
    val d = context.resources.displayMetrics.density
    val size = (18f * d).toInt().coerceAtLeast(16)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val c = size / 2f

    // Halo
    paint.color = if (isStart) Color.argb(70, 16, 185, 129) else Color.argb(70, 245, 158, 11)
    canvas.drawCircle(c, c, c, paint)

    // White ring
    paint.color = Color.WHITE
    canvas.drawCircle(c, c, 5.5f * d, paint)

    // Core
    paint.color = if (isStart) Color.parseColor("#10B981") else Color.parseColor("#0B0F19")
    canvas.drawCircle(c, c, 3.6f * d, paint)

    if (!isStart) {
        paint.color = Color.parseColor("#F59E0B")
        canvas.drawCircle(c, c, 1.8f * d, paint)
    }

    return BitmapDrawable(context.resources, bmp)
}

private fun buildLiveBeaconDrawable(context: Context): BitmapDrawable {
    val d = context.resources.displayMetrics.density
    val size = (28f * d).toInt().coerceAtLeast(24)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val c = size / 2f

    paint.color = Color.argb(55, 56, 189, 248)
    canvas.drawCircle(c, c, c, paint)

    paint.color = Color.WHITE
    canvas.drawCircle(c, c, 6.8f * d, paint)

    paint.color = Color.parseColor("#38BDF8")
    canvas.drawCircle(c, c, 4.8f * d, paint)

    return BitmapDrawable(context.resources, bmp)
}

private fun buildPhotoPinDrawable(
    context: Context,
    thumb: Bitmap?,
    count: Int
): BitmapDrawable {
    val d = context.resources.displayMetrics.density
    val boxPx = (46f * d).toInt()
    val marginPx = (8f * d).toInt()
    val pointerPx = (7f * d).toInt()
    val totalW = boxPx + marginPx * 2
    val totalH = boxPx + marginPx + pointerPx

    val out = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    val left = marginPx.toFloat()
    val top = marginPx.toFloat()
    val rect = RectF(left, top, left + boxPx, top + boxPx)
    val radius = 11f * d

    // Subtle rotated card stack when count > 1
    if (count > 1) {
        canvas.save()
        canvas.rotate(5.5f, rect.centerX(), rect.centerY())
        paint.color = Color.parseColor("#1E293B")
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f * d
        paint.color = Color.argb(180, 255, 255, 255)
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    // Crisp white frame + bottom pointer
    paint.color = Color.WHITE
    canvas.drawRoundRect(rect, radius, radius, paint)
    val pointer = Path().apply {
        val cx = rect.centerX()
        moveTo(cx - 5f * d, rect.bottom - 1f)
        lineTo(cx + 5f * d, rect.bottom - 1f)
        lineTo(cx, rect.bottom + pointerPx - 1f)
        close()
    }
    canvas.drawPath(pointer, paint)

    // Clipped photo thumbnail (or clean vector lens placeholder)
    val pad = 2.2f * d
    val innerRect = RectF(rect.left + pad, rect.top + pad, rect.right - pad, rect.bottom - pad)
    val innerRadius = (radius - pad).coerceAtLeast(4f)
    if (thumb != null) {
        val save = canvas.save()
        val clip = Path().apply { addRoundRect(innerRect, innerRadius, innerRadius, Path.Direction.CW) }
        canvas.clipPath(clip)
        canvas.drawBitmap(thumb, centerCropRect(thumb.width, thumb.height), innerRect, paint)
        canvas.restoreToCount(save)
    } else {
        paint.color = Color.parseColor("#0F172A")
        canvas.drawRoundRect(innerRect, innerRadius, innerRadius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.6f * d
        paint.color = Color.parseColor("#94A3B8")
        canvas.drawCircle(innerRect.centerX(), innerRect.centerY(), 6f * d, paint)
        paint.style = Paint.Style.FILL
    }

    // Minimalist Amber Count Pill
    if (count > 1) {
        val label = count.toString()
        paint.textSize = 10.5f * d
        paint.typeface = Typeface.DEFAULT_BOLD
        val tw = paint.measureText(label)
        val ph = 17f * d
        val pw = maxOf(ph, tw + 9f * d)
        val pill = RectF(
            rect.right - pw * 0.62f,
            rect.top - ph * 0.36f,
            rect.right + pw * 0.38f,
            rect.top + ph * 0.64f
        )
        paint.color = Color.parseColor("#F59E0B")
        canvas.drawRoundRect(pill, ph / 2f, ph / 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f * d
        paint.color = Color.parseColor("#0B0F19")
        canvas.drawRoundRect(pill, ph / 2f, ph / 2f, paint)
        paint.style = Paint.Style.FILL

        paint.color = Color.parseColor("#0B0F19")
        paint.textAlign = Paint.Align.CENTER
        val fm = paint.fontMetrics
        val baseline = pill.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, pill.centerX(), baseline, paint)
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
