package com.mototrace.app.ui

import android.content.Context
import android.graphics.*
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.compat.StorageMaintenanceHelper
import com.mototrace.app.data.MapStyle
import com.mototrace.app.data.MapTileConfig
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.util.CoordTransform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import java.util.Locale
import java.util.TimeZone
import kotlin.math.pow

private const val SRC_TRACKS = "moto-tracks-src"
private const val LYR_TRACKS_CASING = "moto-tracks-casing"
private const val LYR_TRACKS_CORE = "moto-tracks-core"

private const val SRC_ENDPOINTS = "moto-endpoints-src"
private const val LYR_ENDPOINTS_RING = "moto-endpoints-ring"
private const val LYR_ENDPOINTS_FILL = "moto-endpoints-fill"

private const val SRC_CURSOR = "moto-cursor-src"
private const val LYR_CURSOR_HALO = "moto-cursor-halo"
private const val LYR_CURSOR_RING = "moto-cursor-ring"
private const val LYR_CURSOR_CORE = "moto-cursor-core"

private const val SRC_PHOTOS = "moto-photos-src"
private const val LYR_PHOTOS = "moto-photos-layer"

private val thumbBitmapCache = object : LruCache<String, Bitmap>(160) {}
private val failedThumbUris = java.util.Collections.synchronizedSet(mutableSetOf<String>())

internal fun evictMapPhotoThumbnails(uris: Collection<String>) {
    uris.forEach { uri ->
        thumbBitmapCache.remove(uri)
        failedThumbUris.remove(uri)
    }
}

internal fun clearFailedMapPhotoThumbnails() {
    failedThumbUris.clear()
}

private data class MapPhotoCluster(
    val idKey: String,
    val lat: Double,
    val lon: Double,
    val cover: RidePhotoEntity,
    val items: List<RidePhotoEntity>
)

private class MapHolder {
    var map: MapLibreMap? by mutableStateOf(null)
    var appliedStyleKey: Triple<MapStyle, Boolean, Boolean>? = null
    var appliedLayerPaintSig: Int = 0
    var appliedMonoHardwareLayer: Boolean = false
    var activeReplayRideId: Long? = null
    var savedCameraBeforeReplay: CameraPosition? = null
    var lastFitTrigger: Int = -1
    var lastFocusTarget: Pair<Double, Double>? = null
    var isUserGesture: Boolean = false
    val currentClusterMap = mutableMapOf<String, List<RidePhotoEntity>>()
    val registeredIcons = mutableSetOf<String>()
    var lastTracksGeoSignature: Int = 0
    var lastPhotosSignature: Int = 0
}

@Composable
fun MotoMapView(
    trackSegments: Map<Long, List<TrackPointEntity>>,
    selectedRideId: Long?,
    viewportFocusedRideId: Long?,
    photos: List<RidePhotoEntity>,
    liveLocation: Pair<Double, Double>?,
    scrubLocation: Pair<Double, Double>?,
    followScrubCamera: Boolean,
    showPhotos: Boolean,
    tileConfig: MapTileConfig,
    isDarkTheme: Boolean,
    isPixelTheme: Boolean = false,
    isMonochromeGame: Boolean = false,
    routeReplayFrame: RouteReplayFrame? = null,
    topOverlayPaddingPx: Int,
    bottomOverlayPaddingPx: Int,
    replayBottomPaddingPx: Int = bottomOverlayPaddingPx,
    focusTarget: Pair<Double, Double>?,
    fitTrigger: Int,
    onSelectRideFromMap: (Long) -> Unit,
    onClusterClick: (List<RidePhotoEntity>) -> Unit,
    onUserPanCenterChanged: (lat: Double, lon: Double, zoom: Double) -> Unit,
    onUserPanSettled: (lat: Double, lon: Double, zoom: Double) -> Unit,
    modifier: Modifier = Modifier,
    onViewportCenterSnapshot: (lat: Double, lon: Double) -> Unit = { _, _ -> },
    onPhotoLoadError: (RidePhotoEntity) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val palette = MotoTheme.palette
    val scope = rememberCoroutineScope()
    val loadingThumbUris = remember { mutableSetOf<String>() }

    val holder = remember { MapHolder() }
    var styleTick by remember { mutableIntStateOf(0) }
    var zoomBucket by remember { mutableIntStateOf(5) }
    var thumbRefreshTick by remember { mutableIntStateOf(0) }

    // Keep latest callbacks & state accessible inside MapLibre listeners without re-registering listeners
    val currentUseGcj02 by rememberUpdatedState(tileConfig.effectiveGcj02)
    val currentTopPad by rememberUpdatedState(topOverlayPaddingPx)
    val currentBotPad by rememberUpdatedState(bottomOverlayPaddingPx)
    val currentIsReplayActive by rememberUpdatedState(routeReplayFrame != null)
    val currentOnSelectRide by rememberUpdatedState(onSelectRideFromMap)
    val currentOnClusterClick by rememberUpdatedState(onClusterClick)
    val currentOnUserPanMove by rememberUpdatedState(onUserPanCenterChanged)
    val currentOnUserPanIdle by rememberUpdatedState(onUserPanSettled)
    val currentOnViewportCenter by rememberUpdatedState(onViewportCenterSnapshot)
    val currentOnPhotoLoadError by rememberUpdatedState(onPhotoLoadError)

    val mapView = remember {
        StorageMaintenanceHelper.ensureMapLibreInitialized(context)
        val (initCenter, initZoom) = resolveInitialViewport(
            context = context,
            liveLocation = liveLocation,
            trackSegments = trackSegments,
            useGcj02 = tileConfig.effectiveGcj02
        )
        val loadBgArgb = when {
            isPixelTheme -> PixelMotoPalette.bgCanvas.toArgb()
            isDarkTheme -> DarkMotoPalette.bgCanvas.toArgb()
            else -> LightMotoPalette.bgCanvas.toArgb()
        }
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false)
            .rotateGesturesEnabled(true)
            .tiltGesturesEnabled(true)
            .minZoomPreference(MapViewportPolicy.MIN_ZOOM)
            .maxZoomPreference(MapViewportPolicy.MAX_ZOOM)
            .foregroundLoadColor(loadBgArgb)
            .localIdeographFontFamily("sans-serif")
            .camera(
                CameraPosition.Builder()
                    .target(initCenter)
                    .zoom(initZoom)
                    .build()
            )

        MapView(context, options).apply {
            onCreate(null)
            getMapAsync { mlMap ->
                holder.map = mlMap

                mlMap.addOnCameraMoveStartedListener { reason ->
                    holder.isUserGesture = (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE)
                }

                mlMap.addOnCameraMoveListener {
                    val zInt = mlMap.cameraPosition.zoom.toInt()
                    if (zInt != zoomBucket) {
                        zoomBucket = zInt
                    }
                    if (holder.isUserGesture && width > 0 && height > 0) {
                        val (wLat, wLon) = resolveVisibleCenterWgs84(
                            mlMap = mlMap,
                            viewWidth = width,
                            viewHeight = height,
                            topOverlayPaddingPx = currentTopPad,
                            bottomOverlayPaddingPx = currentBotPad,
                            useGcj02 = currentUseGcj02
                        )
                        currentOnUserPanMove(wLat, wLon, mlMap.cameraPosition.zoom)
                    }
                }

                mlMap.addOnCameraIdleListener {
                    val zInt = mlMap.cameraPosition.zoom.toInt()
                    if (zInt != zoomBucket) {
                        zoomBucket = zInt
                    }
                    if (width > 0 && height > 0) {
                        val (wLat, wLon) = resolveVisibleCenterWgs84(
                            mlMap = mlMap,
                            viewWidth = width,
                            viewHeight = height,
                            topOverlayPaddingPx = currentTopPad,
                            bottomOverlayPaddingPx = currentBotPad,
                            useGcj02 = currentUseGcj02
                        )
                        if (!currentIsReplayActive) {
                            currentOnViewportCenter(wLat, wLon)
                        }
                        if (holder.isUserGesture) {
                            holder.isUserGesture = false
                            if (!currentIsReplayActive) {
                                currentOnUserPanIdle(wLat, wLon, mlMap.cameraPosition.zoom)
                            }
                        }
                    }
                }

                mlMap.addOnMapClickListener { tapLatLng ->
                    if (currentIsReplayActive) return@addOnMapClickListener true
                    val style = mlMap.style ?: return@addOnMapClickListener false
                    if (!style.isFullyLoaded) return@addOnMapClickListener false

                    val screenPt = mlMap.projection.toScreenLocation(tapLatLng)
                    val density = context.resources.displayMetrics.density

                    // 1. Check Photo Cluster tap first
                    if (style.getLayer(LYR_PHOTOS) != null) {
                        val photoPad = 18f * density
                        val photoRect = RectF(
                            screenPt.x - photoPad,
                            screenPt.y - photoPad,
                            screenPt.x + photoPad,
                            screenPt.y + photoPad
                        )
                        val hitPhotos = mlMap.queryRenderedFeatures(photoRect, LYR_PHOTOS)
                        val cid = hitPhotos.firstOrNull()?.getStringProperty("clusterId")
                        if (cid != null) {
                            holder.currentClusterMap[cid]?.let { items ->
                                currentOnClusterClick(items)
                                return@addOnMapClickListener true
                            }
                        }
                    }

                    // 2. Check Polyline Track tap
                    if (style.getLayer(LYR_TRACKS_CORE) != null) {
                        val hitPad = 20f * density
                        val hitRect = RectF(
                            screenPt.x - hitPad,
                            screenPt.y - hitPad,
                            screenPt.x + hitPad,
                            screenPt.y + hitPad
                        )
                        val hitTracks = mlMap.queryRenderedFeatures(hitRect, LYR_TRACKS_CORE)
                        val hitId = hitTracks.firstOrNull()?.getNumberProperty("rideId")?.toLong()
                        if (hitId != null) {
                            currentOnSelectRide(hitId)
                            return@addOnMapClickListener true
                        }
                    }
                    false
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    AndroidView(
        modifier = modifier.monochromeHandheldMapEffect(isMonochromeGame),
        factory = { mapView },
        update = { mv ->
            val wantHwMono = isMonochromeGame && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
            if (holder.appliedMonoHardwareLayer != wantHwMono) {
                holder.appliedMonoHardwareLayer = wantHwMono
                if (wantHwMono) {
                    mv.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, createMonochromeHardwarePaint())
                } else {
                    mv.setLayerType(android.view.View.LAYER_TYPE_NONE, null)
                }
            }

            val mlMap = holder.map ?: return@AndroidView
            val ctx = mv.context
            // Read reactive triggers so Compose invokes update when they change
            val activeZoom = zoomBucket
            val sTick = styleTick
            val tTick = thumbRefreshTick
            if (sTick < 0 || tTick < 0) return@AndroidView

            val useGcj02 = tileConfig.effectiveGcj02

            // 1. Style Loading & Locale-Aware Vector Typography Upgrade
            val mapStyle = tileConfig.resolveStyle(isDarkTheme)
            val styleKey = Triple(mapStyle, isDarkTheme, isPixelTheme)
            if (holder.appliedStyleKey != styleKey) {
                holder.appliedStyleKey = styleKey
                holder.appliedLayerPaintSig = 0
                holder.registeredIcons.clear()
                holder.lastTracksGeoSignature = 0
                holder.lastPhotosSignature = 0
                val builder = mapStyle.toStyleBuilder()
                mlMap.setStyle(builder) { loadedStyle ->
                    upgradeVectorLabelsAndPalette(loadedStyle, mapStyle)
                    if (isPixelTheme && mapStyle is MapStyle.Remote) {
                        applyPixelVectorStyle(loadedStyle)
                    }
                    ensureMotoDataLayers(loadedStyle, isDarkTheme, isPixelTheme, isMonochromeGame)
                    holder.appliedLayerPaintSig = Triple(isDarkTheme, isPixelTheme, isMonochromeGame).hashCode()
                    styleTick++
                }
            }

            val style = mlMap.style
            if (style != null && style.isFullyLoaded) {
                ensureMotoDataLayers(style, isDarkTheme, isPixelTheme, isMonochromeGame)
                val paintSig = Triple(isDarkTheme, isPixelTheme, isMonochromeGame).hashCode()
                if (holder.appliedLayerPaintSig != paintSig) {
                    holder.appliedLayerPaintSig = paintSig
                    syncMotoDataLayerPaint(style, isDarkTheme, isPixelTheme, isMonochromeGame)
                }

                // 1b. B&W Handheld Route Growth Easter Egg Mode
                if (routeReplayFrame != null) {
                    if (holder.activeReplayRideId != routeReplayFrame.rideId) {
                        if (holder.savedCameraBeforeReplay == null) {
                            holder.savedCameraBeforeReplay = mlMap.cameraPosition
                        }
                        holder.activeReplayRideId = routeReplayFrame.rideId
                        holder.lastTracksGeoSignature = 0
                        holder.lastPhotosSignature = 0
                        holder.currentClusterMap.clear()
                        style.getSourceAs<GeoJsonSource>(SRC_PHOTOS)
                            ?.setGeoJson(emptyFeatureCollection())

                        if (mv.width > 0 && mv.height > 0 && routeReplayFrame.fullBoundsCoordsWgs84.size >= 2) {
                            val d = ctx.resources.displayMetrics.density
                            val padH = (38 * d).toInt()
                            val padTop = (topOverlayPaddingPx + (32 * d).toInt()).coerceAtMost(mv.height / 3)
                            val padBot = (replayBottomPaddingPx + (32 * d).toInt())
                                .coerceAtMost((mv.height * 0.65f).toInt())
                            val latLngs = routeReplayFrame.fullBoundsCoordsWgs84.map { (lat, lon) ->
                                val (plat, plon) = projectToMapCoord(lat, lon, useGcj02)
                                LatLng(plat, plon)
                            }
                            runCatching {
                                val bounds = LatLngBounds.Builder().includes(latLngs).build()
                                mlMap.animateCamera(
                                    CameraUpdateFactory.newLatLngBounds(bounds, padH, padTop, padH, padBot),
                                    380
                                )
                            }
                        }
                    }

                    val coordsArr = JSONArray()
                    routeReplayFrame.grownCoordsWgs84.forEach { (lat, lon) ->
                        val (plat, plon) = projectToMapCoord(lat, lon, useGcj02)
                        coordsArr.put(JSONArray().put(plon).put(plat))
                    }
                    val replayTracks = JSONArray().put(
                        JSONObject()
                            .put("type", "Feature")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("rideId", routeReplayFrame.rideId)
                                    .put("color", MotoMapColors.MonoTrackCoreHex)
                                    .put("weight", 5.6)
                                    .put("casingWeight", 10.2)
                                    .put("opacity", 1.0)
                                    .put("casingOpacity", 1.0)
                            )
                            .put(
                                "geometry",
                                JSONObject()
                                    .put("type", "LineString")
                                    .put("coordinates", coordsArr)
                            )
                    )
                    val endpointFeatures = JSONArray()
                    val (sLat, sLon) = projectToMapCoord(
                        routeReplayFrame.startCoordWgs84.first,
                        routeReplayFrame.startCoordWgs84.second,
                        useGcj02
                    )
                    endpointFeatures.put(
                        pointFeature(sLat, sLon, JSONObject().put("color", MotoMapColors.MonoTrackCoreHex))
                    )
                    if (routeReplayFrame.isGoalReached) {
                        val (eLat, eLon) = projectToMapCoord(
                            routeReplayFrame.endCoordWgs84.first,
                            routeReplayFrame.endCoordWgs84.second,
                            useGcj02
                        )
                        endpointFeatures.put(
                            pointFeature(eLat, eLon, JSONObject().put("color", MotoMapColors.MonoTrackCoreHex))
                        )
                    }

                    val (hLat, hLon) = projectToMapCoord(
                        routeReplayFrame.headCoordWgs84.first,
                        routeReplayFrame.headCoordWgs84.second,
                        useGcj02
                    )
                    val cursorFeatures = JSONArray().put(
                        pointFeature(hLat, hLon, JSONObject().put("color", MotoMapColors.MonoTrackCoreHex))
                    )

                    style.getSourceAs<GeoJsonSource>(SRC_TRACKS)
                        ?.setGeoJson(featureCollection(replayTracks).toString())
                    style.getSourceAs<GeoJsonSource>(SRC_ENDPOINTS)
                        ?.setGeoJson(featureCollection(endpointFeatures).toString())
                    style.getSourceAs<GeoJsonSource>(SRC_CURSOR)
                        ?.setGeoJson(featureCollection(cursorFeatures).toString())
                    return@AndroidView
                } else if (holder.activeReplayRideId != null) {
                    holder.activeReplayRideId = null
                    holder.lastTracksGeoSignature = 0
                    holder.lastPhotosSignature = 0
                    val restoreCam = holder.savedCameraBeforeReplay
                    holder.savedCameraBeforeReplay = null
                    if (restoreCam != null) {
                        runCatching {
                            mlMap.animateCamera(CameraUpdateFactory.newCameraPosition(restoreCam), 420)
                        }
                    }
                }

                // 2. Multi-Color Vector Polylines + Endpoints
                val tracksSig = Triple(
                    trackSegments.entries.sumOf { (k, v) -> k.hashCode() * 31 + v.size },
                    Triple(selectedRideId, viewportFocusedRideId, isDarkTheme),
                    useGcj02 to isPixelTheme
                ).hashCode()

                if (holder.lastTracksGeoSignature != tracksSig) {
                    holder.lastTracksGeoSignature = tracksSig

                    val trackFeatures = JSONArray()
                    val endpointFeatures = JSONArray()

                    // Draw dimmed/non-selected tracks first, focused/selected tracks on top
                    val orderedEntries = trackSegments.entries.sortedBy { (rid, _) ->
                        when (rid) {
                            selectedRideId -> 2
                            viewportFocusedRideId -> 1
                            else -> 0
                        }
                    }

                    orderedEntries.forEach { (rideId, pts) ->
                        if (pts.size < 2) return@forEach
                        val baseColor = RideTrackColors.colorForRide(
                            rideId,
                            isDark = tileConfig.isMapVisuallyDark(isDarkTheme),
                            isPixel = isPixelTheme
                        )
                        val hexColor = RideTrackColors.hexForColor(baseColor)

                        val isSelected = selectedRideId == rideId
                        val isDimmed = selectedRideId != null && !isSelected
                        val isViewportFocus = selectedRideId == null && viewportFocusedRideId == rideId

                        val weight = when {
                            isSelected -> 5.0
                            isViewportFocus -> 4.2
                            isDimmed -> 2.1
                            else -> 3.1
                        }
                        val opacity = when {
                            isDimmed -> 0.25
                            isSelected || isViewportFocus -> 1.0
                            else -> 0.92
                        }
                        val casingOpacity = when {
                            isDimmed -> 0.08
                            isPixelTheme -> 0.90
                            else -> 0.55
                        }

                        val coordsArr = JSONArray()
                        pts.forEach { pt ->
                            val (plat, plon) = projectToMapCoord(pt.lat, pt.lon, useGcj02)
                            coordsArr.put(JSONArray().put(plon).put(plat))
                        }

                        trackFeatures.put(
                            JSONObject()
                                .put("type", "Feature")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("rideId", rideId)
                                        .put("color", hexColor)
                                        .put("weight", weight)
                                        .put("casingWeight", weight + if (isPixelTheme) 3.0 else 2.4)
                                        .put("opacity", opacity)
                                        .put("casingOpacity", casingOpacity)
                                )
                                .put(
                                    "geometry",
                                    JSONObject()
                                        .put("type", "LineString")
                                        .put("coordinates", coordsArr)
                                )
                        )

                        if (isSelected || trackSegments.size == 1) {
                            val (sLat, sLon) = projectToMapCoord(pts.first().lat, pts.first().lon, useGcj02)
                            val (eLat, eLon) = projectToMapCoord(pts.last().lat, pts.last().lon, useGcj02)
                            val startHex = if (isPixelTheme) MotoMapColors.PixelStartEndpointHex else MotoMapColors.StartEndpointHex
                            endpointFeatures.put(
                                pointFeature(sLat, sLon, JSONObject().put("color", startHex))
                            )
                            endpointFeatures.put(
                                pointFeature(eLat, eLon, JSONObject().put("color", hexColor))
                            )
                        }
                    }

                    style.getSourceAs<GeoJsonSource>(SRC_TRACKS)
                        ?.setGeoJson(featureCollection(trackFeatures).toString())
                    style.getSourceAs<GeoJsonSource>(SRC_ENDPOINTS)
                        ?.setGeoJson(featureCollection(endpointFeatures).toString())
                }

                // 3. 120fps Live / Scrubbing Marker
                val activeDot = scrubLocation ?: liveLocation
                val cursorFeatures = JSONArray()
                if (activeDot != null) {
                    val (dLat, dLon) = projectToMapCoord(activeDot.first, activeDot.second, useGcj02)
                    val dotColor = if (selectedRideId != null) {
                        val c = RideTrackColors.colorForRide(
                            selectedRideId,
                            isDark = tileConfig.isMapVisuallyDark(isDarkTheme),
                            isPixel = isPixelTheme
                        )
                        RideTrackColors.hexForColor(c)
                    } else {
                        RideTrackColors.hexForColor(palette.accent)
                    }
                    cursorFeatures.put(pointFeature(dLat, dLon, JSONObject().put("color", dotColor)))

                    // If user is scrubbing the elevation chart and zoomed in, smoothly keep the bend visible
                    if (followScrubCamera && scrubLocation != null && !holder.isUserGesture) {
                        val screenPt = mlMap.projection.toScreenLocation(LatLng(dLat, dLon))
                        val minX = mv.width * 0.16f
                        val maxX = mv.width * 0.84f
                        val minY = topOverlayPaddingPx + mv.height * 0.08f
                        val maxY = (mv.height - bottomOverlayPaddingPx - mv.height * 0.08f).coerceAtLeast(minY + 40f)
                        if (screenPt.x !in minX..maxX || screenPt.y !in minY..maxY) {
                            mlMap.easeCamera(
                                CameraUpdateFactory.newLatLng(LatLng(dLat, dLon)),
                                140
                            )
                        }
                    }
                }
                style.getSourceAs<GeoJsonSource>(SRC_CURSOR)
                    ?.setGeoJson(featureCollection(cursorFeatures).toString())

                // 4. Clustered Polaroid / Pixel Photo Pins
                val photosSig = Triple(
                    if (showPhotos) photos.hashCode() else 0,
                    Triple(activeZoom, isDarkTheme, isPixelTheme),
                    useGcj02 to tTick
                ).hashCode()

                if (holder.lastPhotosSignature != photosSig) {
                    holder.lastPhotosSignature = photosSig
                    holder.currentClusterMap.clear()
                    val photoFeatures = JSONArray()

                    if (showPhotos && photos.isNotEmpty()) {
                        val clusters = clusterPhotosByZoom(photos, activeZoom) { lat, lon ->
                            projectToMapCoord(lat, lon, useGcj02)
                        }
                        clusters.forEach { cluster ->
                            val coverPhoto = cluster.cover
                            val uriKey = coverPhoto.contentUri
                            val cachedBmp = thumbBitmapCache.get(uriKey)
                            if (cachedBmp == null && !failedThumbUris.contains(uriKey)) {
                                scope.launch {
                                    if (!loadingThumbUris.add(uriKey)) return@launch
                                    try {
                                        val loaded = loadSquareThumbnail(ctx, uriKey)
                                        if (loaded != null) {
                                            thumbBitmapCache.put(uriKey, loaded)
                                            thumbRefreshTick++
                                        } else {
                                            failedThumbUris.add(uriKey)
                                            currentOnPhotoLoadError(coverPhoto)
                                        }
                                    } finally {
                                        loadingThumbUris.remove(uriKey)
                                    }
                                }
                            }

                            val pinModeTag = if (isPixelTheme) "px" else "cl"
                            val iconId = "pin_${pinModeTag}_${uriKey.hashCode()}_${cluster.items.size}_${palette.mapPinFrameBg}_${cachedBmp != null}"
                            if (!holder.registeredIcons.contains(iconId)) {
                                val accentArgb = RideTrackColors.colorForRide(
                                    cluster.cover.rideId,
                                    isDark = true,
                                    isPixel = isPixelTheme
                                ).toArgb()
                                val pinBmp = if (isPixelTheme) {
                                    buildPixelPinBitmap(
                                        context = ctx,
                                        thumb = cachedBmp,
                                        count = cluster.items.size,
                                        frameBgColor = palette.mapPinFrameBg,
                                        accentColor = accentArgb
                                    )
                                } else {
                                    buildPolaroidPinBitmap(
                                        context = ctx,
                                        thumb = cachedBmp,
                                        count = cluster.items.size,
                                        frameBgColor = palette.mapPinFrameBg,
                                        accentColor = accentArgb
                                    )
                                }
                                style.addImage(iconId, pinBmp)
                                holder.registeredIcons.add(iconId)
                            }

                            holder.currentClusterMap[cluster.idKey] = cluster.items
                            photoFeatures.put(
                                pointFeature(
                                    lat = cluster.lat,
                                    lon = cluster.lon,
                                    props = JSONObject()
                                        .put("clusterId", cluster.idKey)
                                        .put("iconId", iconId)
                                )
                            )
                        }
                    }

                    style.getSourceAs<GeoJsonSource>(SRC_PHOTOS)
                        ?.setGeoJson(featureCollection(photoFeatures).toString())
                }
            }

            // 5. Camera Framing & Focus Animations (Accounting for Top HUD & Bottom Sheet Padding!)
            if (focusTarget != null && focusTarget != holder.lastFocusTarget) {
                holder.lastFocusTarget = focusTarget
                val (fLat, fLon) = projectToMapCoord(focusTarget.first, focusTarget.second, useGcj02)
                mlMap.animateCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .target(LatLng(fLat, fLon))
                            .zoom(maxOf(mlMap.cameraPosition.zoom, MapViewportPolicy.FOCUS_MIN_ZOOM))
                            .padding(
                                0.0,
                                topOverlayPaddingPx.toDouble(),
                                0.0,
                                bottomOverlayPaddingPx.toDouble()
                            )
                            .build()
                    ),
                    480
                )
            } else if (focusTarget == null) {
                holder.lastFocusTarget = null
            }

            if (fitTrigger != holder.lastFitTrigger && mv.width > 0 && mv.height > 0) {
                val targetPts = if (selectedRideId != null) {
                    trackSegments[selectedRideId].orEmpty()
                } else {
                    trackSegments.values.flatten()
                }
                val latLngs = targetPts.map {
                    val (plat, plon) = projectToMapCoord(it.lat, it.lon, useGcj02)
                    LatLng(plat, plon)
                }

                if (latLngs.size >= 2) {
                    holder.lastFitTrigger = fitTrigger
                    val d = ctx.resources.displayMetrics.density
                    val padH = (36 * d).toInt()
                    val padTop = (topOverlayPaddingPx + (28 * d).toInt()).coerceAtMost(mv.height / 3)
                    val padBot = (bottomOverlayPaddingPx + (28 * d).toInt()).coerceAtMost((mv.height * 0.68f).toInt())

                    runCatching {
                        val bounds = LatLngBounds.Builder().includes(latLngs).build()
                        mlMap.animateCamera(
                            CameraUpdateFactory.newLatLngBounds(bounds, padH, padTop, padH, padBot),
                            520
                        )
                    }
                } else if (liveLocation != null) {
                    holder.lastFitTrigger = fitTrigger
                    val (lLat, lLon) = projectToMapCoord(liveLocation.first, liveLocation.second, useGcj02)
                    mlMap.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(LatLng(lLat, lLon), MapViewportPolicy.LIVE_FIT_ZOOM),
                        450
                    )
                }
            }
        }
    )
}

private fun projectToMapCoord(lat: Double, lon: Double, useGcj02: Boolean): Pair<Double, Double> =
    if (useGcj02) CoordTransform.wgs84ToGcj02(lat, lon) else (lat to lon)

private fun resolveVisibleCenterWgs84(
    mlMap: MapLibreMap,
    viewWidth: Int,
    viewHeight: Int,
    topOverlayPaddingPx: Int,
    bottomOverlayPaddingPx: Int,
    useGcj02: Boolean
): Pair<Double, Double> {
    val visibleTop = topOverlayPaddingPx.toFloat().coerceAtLeast(0f)
    val visibleBottom = (viewHeight - bottomOverlayPaddingPx).toFloat().coerceAtLeast(visibleTop + 40f)
    val samplePt = PointF(viewWidth / 2f, (visibleTop + visibleBottom) * 0.5f)
    val rawLatLng = mlMap.projection.fromScreenLocation(samplePt)
    return if (useGcj02) {
        CoordTransform.gcj02ToWgs84(rawLatLng.latitude, rawLatLng.longitude)
    } else {
        rawLatLng.latitude to rawLatLng.longitude
    }
}

/**
 * Localizes vector map labels to the active system locale and applies the dark charcoal canvas override.
 */
private fun upgradeVectorLabelsAndPalette(
    style: Style,
    definition: MapStyle
) {
    val labelKeys = MapViewportPolicy.preferredVectorLabelKeys(Locale.getDefault())
    val localizedExpr = Expression.coalesce(*labelKeys.map { Expression.get(it) }.toTypedArray())

    style.layers.forEach { layer ->
        when (layer) {
            is BackgroundLayer -> {
                if (definition is MapStyle.Remote && definition.url.contains("dark")) {
                    runCatching {
                        layer.setProperties(PropertyFactory.backgroundColor(MotoMapColors.DarkVectorBgArgb))
                    }
                }
            }
            is SymbolLayer -> {
                // Only localize label layers that don't display highway route shield numbers (ref)
                val lid = layer.id.lowercase(Locale.ROOT)
                if (!lid.contains("shield") && !lid.contains("oneway")) {
                    runCatching {
                        layer.setProperties(PropertyFactory.textField(localizedExpr))
                    }
                }
            }
        }
    }
}

private fun resolveLayerThemeColors(
    isDarkTheme: Boolean,
    isPixelTheme: Boolean,
    isMonochromeGame: Boolean
): Triple<String, String, String> {
    val casingColor = when {
        isMonochromeGame -> MotoMapColors.MonoTrackCasingHex
        isPixelTheme -> MotoMapColors.PixelCasingHex
        isDarkTheme -> MotoMapColors.DarkCasingHex
        else -> MotoMapColors.LightCasingHex
    }
    val ringColor = when {
        isMonochromeGame -> MotoMapColors.MonoTrackCasingHex
        isPixelTheme -> MotoMapColors.PixelMarkerRingHex
        else -> MotoMapColors.MarkerRingHex
    }
    val strokeColor = if (isMonochromeGame) MotoMapColors.MonoTrackCoreHex else MotoMapColors.PixelCasingHex
    return Triple(casingColor, ringColor, strokeColor)
}

private fun syncMotoDataLayerPaint(
    style: Style,
    isDarkTheme: Boolean,
    isPixelTheme: Boolean,
    isMonochromeGame: Boolean
) {
    val lineCap = if (isPixelTheme || isMonochromeGame) Property.LINE_CAP_SQUARE else Property.LINE_CAP_ROUND
    val lineJoin = if (isPixelTheme || isMonochromeGame) Property.LINE_JOIN_MITER else Property.LINE_JOIN_ROUND
    val (casingColor, ringColor, strokeColor) = resolveLayerThemeColors(isDarkTheme, isPixelTheme, isMonochromeGame)
    val ringStrokeWidth = if (isMonochromeGame) 2.2f else if (isPixelTheme) 1.5f else 0f

    (style.getLayer(LYR_TRACKS_CASING) as? LineLayer)?.setProperties(
        PropertyFactory.lineCap(lineCap),
        PropertyFactory.lineJoin(lineJoin),
        PropertyFactory.lineColor(casingColor)
    )
    (style.getLayer(LYR_TRACKS_CORE) as? LineLayer)?.setProperties(
        PropertyFactory.lineCap(lineCap),
        PropertyFactory.lineJoin(lineJoin)
    )
    (style.getLayer(LYR_ENDPOINTS_RING) as? CircleLayer)?.setProperties(
        PropertyFactory.circleColor(ringColor),
        PropertyFactory.circleStrokeWidth(ringStrokeWidth),
        PropertyFactory.circleStrokeColor(strokeColor)
    )
    (style.getLayer(LYR_CURSOR_RING) as? CircleLayer)?.setProperties(
        PropertyFactory.circleColor(ringColor),
        PropertyFactory.circleStrokeWidth(ringStrokeWidth),
        PropertyFactory.circleStrokeColor(strokeColor)
    )
}

private fun ensureMotoDataLayers(
    style: Style,
    isDarkTheme: Boolean,
    isPixelTheme: Boolean = false,
    isMonochromeGame: Boolean = false
) {
    val lineCap = if (isPixelTheme || isMonochromeGame) Property.LINE_CAP_SQUARE else Property.LINE_CAP_ROUND
    val lineJoin = if (isPixelTheme || isMonochromeGame) Property.LINE_JOIN_MITER else Property.LINE_JOIN_ROUND
    val (casingColor, ringColor, strokeColor) = resolveLayerThemeColors(isDarkTheme, isPixelTheme, isMonochromeGame)
    val ringStrokeWidth = if (isMonochromeGame) 2.2f else if (isPixelTheme) 1.5f else 0f

    if (style.getSource(SRC_TRACKS) == null) {
        style.addSource(GeoJsonSource(SRC_TRACKS, emptyFeatureCollection()))
    }
    if (style.getLayer(LYR_TRACKS_CASING) == null) {
        style.addLayer(
            LineLayer(LYR_TRACKS_CASING, SRC_TRACKS).withProperties(
                PropertyFactory.lineCap(lineCap),
                PropertyFactory.lineJoin(lineJoin),
                PropertyFactory.lineColor(casingColor),
                PropertyFactory.lineWidth(Expression.get("casingWeight")),
                PropertyFactory.lineOpacity(Expression.get("casingOpacity"))
            )
        )
    }
    if (style.getLayer(LYR_TRACKS_CORE) == null) {
        style.addLayer(
            LineLayer(LYR_TRACKS_CORE, SRC_TRACKS).withProperties(
                PropertyFactory.lineCap(lineCap),
                PropertyFactory.lineJoin(lineJoin),
                PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.lineWidth(Expression.get("weight")),
                PropertyFactory.lineOpacity(Expression.get("opacity"))
            )
        )
    }

    if (style.getSource(SRC_ENDPOINTS) == null) {
        style.addSource(GeoJsonSource(SRC_ENDPOINTS, emptyFeatureCollection()))
    }
    if (style.getLayer(LYR_ENDPOINTS_RING) == null) {
        style.addLayer(
            CircleLayer(LYR_ENDPOINTS_RING, SRC_ENDPOINTS).withProperties(
                PropertyFactory.circleRadius(6.5f),
                PropertyFactory.circleColor(ringColor),
                PropertyFactory.circleStrokeWidth(ringStrokeWidth),
                PropertyFactory.circleStrokeColor(strokeColor)
            )
        )
    }
    if (style.getLayer(LYR_ENDPOINTS_FILL) == null) {
        style.addLayer(
            CircleLayer(LYR_ENDPOINTS_FILL, SRC_ENDPOINTS).withProperties(
                PropertyFactory.circleRadius(4.4f),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color")))
            )
        )
    }

    if (style.getSource(SRC_PHOTOS) == null) {
        style.addSource(GeoJsonSource(SRC_PHOTOS, emptyFeatureCollection()))
    }
    if (style.getLayer(LYR_PHOTOS) == null) {
        style.addLayer(
            SymbolLayer(LYR_PHOTOS, SRC_PHOTOS).withProperties(
                PropertyFactory.iconImage(Expression.get("iconId")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM)
            )
        )
    }

    if (style.getSource(SRC_CURSOR) == null) {
        style.addSource(GeoJsonSource(SRC_CURSOR, emptyFeatureCollection()))
    }
    if (style.getLayer(LYR_CURSOR_HALO) == null) {
        style.addLayer(
            CircleLayer(LYR_CURSOR_HALO, SRC_CURSOR).withProperties(
                PropertyFactory.circleRadius(16f),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.circleOpacity(0.24f)
            )
        )
    }
    if (style.getLayer(LYR_CURSOR_RING) == null) {
        style.addLayer(
            CircleLayer(LYR_CURSOR_RING, SRC_CURSOR).withProperties(
                PropertyFactory.circleRadius(8.5f),
                PropertyFactory.circleColor(ringColor),
                PropertyFactory.circleStrokeWidth(ringStrokeWidth),
                PropertyFactory.circleStrokeColor(strokeColor)
            )
        )
    }
    if (style.getLayer(LYR_CURSOR_CORE) == null) {
        style.addLayer(
            CircleLayer(LYR_CURSOR_CORE, SRC_CURSOR).withProperties(
                PropertyFactory.circleRadius(5.8f),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color")))
            )
        )
    }
}

private fun emptyFeatureCollection(): String =
    """{"type":"FeatureCollection","features":[]}"""

private fun featureCollection(features: JSONArray): JSONObject =
    JSONObject()
        .put("type", "FeatureCollection")
        .put("features", features)

private fun pointFeature(lat: Double, lon: Double, props: JSONObject): JSONObject =
    JSONObject()
        .put("type", "Feature")
        .put("properties", props)
        .put(
            "geometry",
            JSONObject()
                .put("type", "Point")
                .put("coordinates", JSONArray().put(lon).put(lat))
        )

private fun resolveInitialViewport(
    context: Context,
    liveLocation: Pair<Double, Double>?,
    trackSegments: Map<Long, List<TrackPointEntity>>,
    useGcj02: Boolean
): Pair<LatLng, Double> {
    fun project(lat: Double, lon: Double): LatLng {
        val (plat, plon) = projectToMapCoord(lat, lon, useGcj02)
        return LatLng(plat, plon)
    }

    if (liveLocation != null) {
        return project(liveLocation.first, liveLocation.second) to MapViewportPolicy.LIVE_LOCATION_INIT_ZOOM
    }

    val allPts = trackSegments.values.flatten()
    if (allPts.isNotEmpty()) {
        val avgLat = allPts.map { it.lat }.average()
        val avgLon = allPts.map { it.lon }.average()
        return project(avgLat, avgLon) to MapViewportPolicy.TRACK_OVERVIEW_INIT_ZOOM
    }

    val perms = PermissionCompatHelper.inspect(context)
    if (perms.hasFineLocation || perms.hasCoarseOnly) {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val sysLoc = lm?.allProviders.orEmpty()
            .mapNotNull { provider ->
                try {
                    lm?.getLastKnownLocation(provider)
                } catch (_: SecurityException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            .maxByOrNull { it.time }
        if (sysLoc != null) {
            return project(sysLoc.latitude, sysLoc.longitude) to MapViewportPolicy.LAST_KNOWN_INIT_ZOOM
        }
    }

    val (fallbackLat, fallbackLon) = MapViewportPolicy.resolveFallbackCenter(TimeZone.getDefault().rawOffset)
    return LatLng(fallbackLat, fallbackLon) to MapViewportPolicy.FALLBACK_GLOBAL_ZOOM
}

private fun clusterPhotosByZoom(
    photos: List<RidePhotoEntity>,
    zoom: Int,
    toGeo: (Double, Double) -> Pair<Double, Double>
): List<MapPhotoCluster> {
    if (photos.isEmpty()) return emptyList()
    val thresholdDeg = if (zoom >= 15) 0.00042 else (36.0 / 2.0.pow(zoom.toDouble())).coerceAtLeast(0.00045)
    val threshSq = thresholdDeg * thresholdDeg
    val clusters = mutableListOf<MapPhotoCluster>()

    photos.forEach { ph ->
        val (plat, plon) = toGeo(ph.lat, ph.lon)
        val existingIdx = clusters.indexOfFirst { cl ->
            val dLat = plat - cl.lat
            val dLon = plon - cl.lon
            (dLat * dLat + dLon * dLon) <= threshSq
        }
        if (existingIdx >= 0) {
            val old = clusters[existingIdx]
            val newItems = old.items + ph
            val bestCover = if ((ph.altitudeM ?: 0.0) > (old.cover.altitudeM ?: 0.0)) ph else old.cover
            clusters[existingIdx] = old.copy(cover = bestCover, items = newItems)
        } else {
            clusters.add(
                MapPhotoCluster(
                    idKey = "cl_${ph.id}",
                    lat = plat,
                    lon = plon,
                    cover = ph,
                    items = listOf(ph)
                )
            )
        }
    }
    return clusters
}

private suspend fun loadSquareThumbnail(context: Context, uriStr: String): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val uri = Uri.parse(uriStr)
        if (uri.scheme == "file" && uri.path != null) {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(uri.path, opts)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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

private fun buildPolaroidPinBitmap(
    context: Context,
    thumb: Bitmap?,
    count: Int,
    frameBgColor: Int,
    accentColor: Int
): Bitmap {
    val d = context.resources.displayMetrics.density
    val boxSize = (46f * d).toInt()
    val badgePad = (8f * d).toInt()
    val pointerH = (8f * d).toInt()
    val totalW = boxSize + badgePad * 2
    val totalH = boxSize + badgePad + pointerH

    val out = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    val left = badgePad.toFloat()
    val top = badgePad.toFloat()
    val right = left + boxSize
    val bottom = top + boxSize
    val frameRect = RectF(left, top, right, bottom)
    val cornerRadius = 11f * d

    // Drop shadow + frame
    paint.color = frameBgColor
    paint.setShadowLayer(4.5f * d, 0f, 2f * d, MotoMapColors.PinShadowArgb)
    canvas.drawRoundRect(frameRect, cornerRadius, cornerRadius, paint)

    val ptrPath = Path().apply {
        moveTo(totalW / 2f - 5.5f * d, bottom - 1f)
        lineTo(totalW / 2f + 5.5f * d, bottom - 1f)
        lineTo(totalW / 2f, bottom + pointerH - 1.5f * d)
        close()
    }
    canvas.drawPath(ptrPath, paint)
    paint.clearShadowLayer()

    // Photo thumbnail inside rounded frame
    val inset = 2.6f * d
    val imgRect = RectF(left + inset, top + inset, right - inset, bottom - inset)
    val imgRadius = 8.5f * d

    canvas.save()
    val clipPath = Path().apply { addRoundRect(imgRect, imgRadius, imgRadius, Path.Direction.CW) }
    canvas.clipPath(clipPath)
    if (thumb != null) {
        val srcSize = minOf(thumb.width, thumb.height)
        val sx = (thumb.width - srcSize) / 2
        val sy = (thumb.height - srcSize) / 2
        canvas.drawBitmap(thumb, Rect(sx, sy, sx + srcSize, sy + srcSize), imgRect, Paint(Paint.FILTER_BITMAP_FLAG))
    } else {
        paint.color = MotoMapColors.PinPlaceholderArgb
        canvas.drawRect(imgRect, paint)
    }
    canvas.restore()

    // Count pill badge
    if (count > 1) {
        val badgeText = if (count > 99) "99+" else count.toString()
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 10.5f * d
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val textW = textPaint.measureText(badgeText)
        val badgeH = 17f * d
        val badgeW = (textW + 10f * d).coerceAtLeast(badgeH)
        val bx = right - badgeW * 0.55f
        val by = top - badgeH * 0.32f
        val badgeRect = RectF(bx, by, bx + badgeW, by + badgeH)

        paint.color = accentColor or (0xFF shl 24)
        canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * d
        paint.color = frameBgColor
        canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, paint)
        paint.style = Paint.Style.FILL

        val fm = textPaint.fontMetrics
        val ty = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(badgeText, badgeRect.centerX(), ty, textPaint)
    }

    return out
}
