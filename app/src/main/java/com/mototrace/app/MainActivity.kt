package com.mototrace.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mototrace.app.compat.LiveNotificationHelper
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.data.AppThemeMode
import com.mototrace.app.data.RideExporter
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.domain.ElevationProfileInterpolator
import com.mototrace.app.domain.ElevationSample
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.service.PassiveTrackingService
import com.mototrace.app.ui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class SheetDetent {
    PEEK,
    HALF,
    FULL
}

private object SheetMetrics {
    val PeekContentHeight = 148.dp
    val HalfMinDeltaAbovePeek = 110.dp
    val FullTopInsetOffset = 68.dp
    val TopOverlayHudHeight = 64.dp
    val ControlPillHeight = 88.dp
    val ControlPillGap = 14.dp
    const val HalfHeightRatio = 0.49f
    const val FullMaxTopRatio = 0.35f
    const val MaxBottomOverlayRatio = 0.65f
    const val OverscrollDamping = 0.24f
    const val FlingProjectionSeconds = 0.14f
    const val CompactPeekThresholdRatio = 0.52f
    const val PillVisibleAlphaFloor = 0.04f

    val SnapSpring = spring<Float>(
        dampingRatio = 0.82f,
        stiffness = 420f
    )
}

private data class LightboxSession(
    val orderedPhotoIds: List<Long>,
    val initialPhotoId: Long
)

class MainActivity : ComponentActivity() {

    private val liveNotifOpenTick = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            val vm: MainViewModel = viewModel()
            val tileConfig by vm.tileConfig.collectAsStateWithLifecycle()
            val openTick by liveNotifOpenTick.collectAsStateWithLifecycle()
            var isLightboxOpen by remember { mutableStateOf(false) }
            var isMonochromeEasterEgg by remember { mutableStateOf(false) }
            val currentLocale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
            val activeUnitSystem = remember(tileConfig.unitMode, currentLocale) {
                tileConfig.unitMode.resolve(currentLocale)
            }

            CompositionLocalProvider(LocalUnitSystem provides activeUnitSystem) {
                MotoTraceTheme(
                    themeMode = tileConfig.themeMode,
                    isMonochromeGame = isMonochromeEasterEgg
                ) {
                    val palette = MotoTheme.palette
                    val mapDark = !isMonochromeEasterEgg && tileConfig.isMapVisuallyDark(palette.isDark)

                    SideEffect {
                        enableEdgeToEdge(
                            statusBarStyle = if (isLightboxOpen || mapDark) {
                                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                            } else {
                                SystemBarStyle.light(
                                    android.graphics.Color.TRANSPARENT,
                                    android.graphics.Color.TRANSPARENT
                                )
                            },
                            navigationBarStyle = if (isLightboxOpen || (!isMonochromeEasterEgg && palette.isDark)) {
                                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                            } else {
                                SystemBarStyle.light(
                                    android.graphics.Color.TRANSPARENT,
                                    android.graphics.Color.TRANSPARENT
                                )
                            }
                        )
                    }

                    MotoTraceSpatialScreen(
                        vm = vm,
                        liveNotifOpenSignal = openTick,
                        isMonochromeEasterEgg = isMonochromeEasterEgg,
                        onMonochromeEasterEggChange = { isMonochromeEasterEgg = it },
                        onLightboxVisibilityChange = { isLightboxOpen = it }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(LiveNotificationHelper.EXTRA_FROM_LIVE_NOTIFICATION, false) == true) {
            intent.removeExtra(LiveNotificationHelper.EXTRA_FROM_LIVE_NOTIFICATION)
            liveNotifOpenTick.value += 1
        }
    }
}

@Composable
private fun MotoTraceSpatialScreen(
    vm: MainViewModel,
    liveNotifOpenSignal: Int,
    isMonochromeEasterEgg: Boolean,
    onMonochromeEasterEggChange: (Boolean) -> Unit,
    onLightboxVisibilityChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val haptics = rememberMotoHaptics()
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val chiptunePlayer = remember { ChiptuneSoundPlayer() }

    val runtime by vm.runtimeState.collectAsStateWithLifecycle()
    val tileConfig by vm.tileConfig.collectAsStateWithLifecycle()
    val rides by vm.rides.collectAsStateWithLifecycle()
    val allPoints by vm.allTrackPoints.collectAsStateWithLifecycle()
    val allPhotos by vm.allPhotos.collectAsStateWithLifecycle()
    val allMusicSegments by vm.allMusicSegments.collectAsStateWithLifecycle()
    val selectedRideId by vm.selectedRideId.collectAsStateWithLifecycle()

    var permSnapshot by remember { mutableStateOf(PermissionCompatHelper.inspect(context)) }
    var showPhotosOnMap by remember { mutableStateOf(true) }
    var statusIslandExpanded by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(OverviewTab.RIDES) }
    var showSettings by remember { mutableStateOf(false) }
    var lightboxSession by remember { mutableStateOf<LightboxSession?>(null) }
    var renameTarget by remember { mutableStateOf<RideEntity?>(null) }
    var singleExportTarget by remember { mutableStateOf<RideEntity?>(null) }
    var showBatchExportDialog by remember { mutableStateOf(false) }
    var batchSelectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var isExportBusy by remember { mutableStateOf(false) }
    var pendingSingleSaveRide by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var pendingBatchSavePayload by remember { mutableStateOf<Pair<List<Long>, String>?>(null) }
    var focusTarget by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var scrubLocation by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var externalScrubSample by remember { mutableStateOf<ElevationSample?>(null) }
    var isChartScrubbing by remember { mutableStateOf(false) }
    var viewportFocusedRideId by remember { mutableStateOf<Long?>(null) }
    var panSettleScrollTick by remember { mutableIntStateOf(0) }
    var fitTrigger by remember { mutableIntStateOf(1) }
    var detent by remember { mutableStateOf(SheetDetent.HALF) }
    var lastViewportCenter by remember {
        mutableStateOf(MapViewportPolicy.resolveFallbackCenter(TimeZone.getDefault().rawOffset))
    }
    var activeReplayFrame by remember { mutableStateOf<RouteReplayFrame?>(null) }
    var bootFlashFraction by remember { mutableFloatStateOf(0f) }
    var easterEggJob by remember { mutableStateOf<Job?>(null) }

    fun stopPixelEasterEgg() {
        easterEggJob?.cancel()
        easterEggJob = null
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permSnapshot = PermissionCompatHelper.inspect(context)
        clearFailedMapPhotoThumbnails()
        vm.reconcilePhotosWithGallery()
        if (permSnapshot.canTrackPassively) {
            haptics.confirm()
            statusIslandExpanded = false
            PassiveTrackingService.startListening(context, forceStartRide = false)
        }
    }

    fun resolveUriDisplayName(uri: Uri, fallback: String): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull() ?: fallback

    val saveSingleGpxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri ->
        val pending = pendingSingleSaveRide
        pendingSingleSaveRide = null
        if (uri != null && pending != null) {
            isExportBusy = true
            val label = resolveUriDisplayName(uri, pending.second)
            vm.saveSingleGpxToUri(pending.first, uri, label) {
                isExportBusy = false
                singleExportTarget = null
            }
        } else {
            isExportBusy = false
        }
    }

    val saveBatchZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val pending = pendingBatchSavePayload
        pendingBatchSavePayload = null
        if (uri != null && pending != null) {
            isExportBusy = true
            val label = resolveUriDisplayName(uri, pending.second)
            vm.saveBatchZipToUri(pending.first, uri, label) {
                isExportBusy = false
                showBatchExportDialog = false
            }
        } else {
            isExportBusy = false
        }
    }

    fun openBatchExportModal() {
        if (rides.isEmpty()) return
        batchSelectedIds = rides.map { it.id }.toSet()
        showBatchExportDialog = true
    }

    fun clearScrubState() {
        scrubLocation = null
        externalScrubSample = null
        isChartScrubbing = false
    }

    fun selectRideAndFocus(rideId: Long?) {
        statusIslandExpanded = false
        focusTarget = null
        clearScrubState()
        vm.selectRide(rideId)
        if (rideId != null) {
            detent = SheetDetent.HALF
        }
        fitTrigger++
    }

    fun launchManualRideStart(collapseIsland: Boolean = false) {
        permSnapshot = PermissionCompatHelper.inspect(context)
        if (!permSnapshot.canTrackPassively) {
            permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
        } else {
            PassiveTrackingService.startListening(context, forceStartRide = true)
            if (collapseIsland) statusIslandExpanded = false
        }
    }

    fun openLightbox(list: List<RidePhotoEntity>, startIndex: Int) {
        if (list.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, list.lastIndex)
        lightboxSession = LightboxSession(
            orderedPhotoIds = list.map { it.id },
            initialPhotoId = list[safeIdx].id
        )
    }

    val activeLightboxPhotos = remember(lightboxSession, allPhotos) {
        val session = lightboxSession ?: return@remember emptyList()
        val byId = allPhotos.associateBy { it.id }
        session.orderedPhotoIds.mapNotNull { byId[it] }
    }

    LaunchedEffect(lightboxSession, activeLightboxPhotos) {
        if (lightboxSession != null && activeLightboxPhotos.isEmpty()) {
            lightboxSession = null
        }
    }

    val isLightboxVisible = lightboxSession != null && activeLightboxPhotos.isNotEmpty()
    LaunchedEffect(isLightboxVisible) {
        onLightboxVisibilityChange(isLightboxVisible)
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    permSnapshot = PermissionCompatHelper.inspect(context)
                    clearFailedMapPhotoThumbnails()
                    vm.reconcilePhotosWithGallery()
                }
                Lifecycle.Event.ON_STOP -> {
                    stopPixelEasterEgg()
                    chiptunePlayer.stopAll()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            stopPixelEasterEgg()
            chiptunePlayer.stopAll()
        }
    }

    LaunchedEffect(tileConfig.themeMode) {
        if (tileConfig.themeMode != AppThemeMode.PIXEL && isMonochromeEasterEgg) {
            stopPixelEasterEgg()
        }
    }

    LaunchedEffect(Unit) {
        vm.toastMessage.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(liveNotifOpenSignal) {
        if (liveNotifOpenSignal > 0) {
            haptics.confirm()
            focusTarget = null
            detent = SheetDetent.HALF
            fitTrigger++
        }
    }

    LaunchedEffect(selectedRideId) {
        clearScrubState()
        viewportFocusedRideId = null
        if (selectedRideId != null && detent == SheetDetent.PEEK) {
            detent = SheetDetent.HALF
        }
    }

    BackHandler(
        enabled = !isLightboxVisible &&
            (isMonochromeEasterEgg || selectedRideId != null || statusIslandExpanded || detent == SheetDetent.FULL)
    ) {
        when {
            isMonochromeEasterEgg -> {
                haptics.tick()
                stopPixelEasterEgg()
            }
            statusIslandExpanded -> statusIslandExpanded = false
            selectedRideId != null -> {
                haptics.tick()
                selectRideAndFocus(null)
            }
            detent == SheetDetent.FULL -> {
                haptics.tick()
                detent = SheetDetent.HALF
            }
        }
    }

    val selectedRide = remember(rides, selectedRideId) {
        rides.firstOrNull { it.id == selectedRideId }
    }
    val viewportFocusedRide = remember(rides, viewportFocusedRideId) {
        rides.firstOrNull { it.id == viewportFocusedRideId }
    }
    val groupedPoints = remember(allPoints) { allPoints.groupBy { it.rideId } }
    val groupedPhotos = remember(allPhotos) { allPhotos.groupBy { it.rideId } }
    val groupedMusic = remember(allMusicSegments) { allMusicSegments.groupBy { it.rideId } }

    val selectedRidePoints = remember(groupedPoints, selectedRideId) {
        selectedRideId?.let { groupedPoints[it] }.orEmpty()
    }
    val selectedProfile = remember(selectedRidePoints) {
        ElevationProfileInterpolator.buildProfile(selectedRidePoints)
    }
    val filteredPhotos = remember(allPhotos, groupedPhotos, selectedRideId) {
        if (selectedRideId == null) allPhotos
        else groupedPhotos[selectedRideId].orEmpty()
    }
    val selectedRideMusic = remember(groupedMusic, selectedRideId) {
        selectedRideId?.let { groupedMusic[it] }.orEmpty()
    }
    val liveLocation = remember(runtime.lastFixLat, runtime.lastFixLon) {
        val lat = runtime.lastFixLat
        val lon = runtime.lastFixLon
        if (lat != null && lon != null) lat to lon else null
    }

    val isRecordingOrPaused = runtime.phase == RideStateMachine.Phase.RECORDING ||
        runtime.phase == RideStateMachine.Phase.PAUSED

    val targetHeroKm = when {
        isRecordingOrPaused -> runtime.liveDistanceMeters / 1000.0
        selectedRide != null -> selectedRide.distanceMeters / 1000.0
        else -> rides.sumOf { it.distanceMeters } / 1000.0
    }.toFloat()

    val targetHeroMaxAlt = when {
        isRecordingOrPaused -> runtime.liveMaxAltM
        selectedRide != null -> selectedRide.maxAltitudeM
        else -> rides.maxOfOrNull { it.maxAltitudeM } ?: 0.0
    }.toFloat()

    val animatedHeroKm by animateFloatAsState(
        targetValue = targetHeroKm,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "rollingKm"
    )
    val animatedHeroAlt by animateFloatAsState(
        targetValue = targetHeroMaxAlt,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "rollingAlt"
    )
    val displayHeroKm = activeReplayFrame?.currentDistanceKm ?: animatedHeroKm
    val displayHeroAlt = activeReplayFrame?.currentMaxAltitudeM ?: animatedHeroAlt

    fun triggerPixelEasterEgg() {
        if (easterEggJob?.isActive == true) return
        showSettings = false
        statusIslandExpanded = false
        clearScrubState()
        focusTarget = null

        val savedDetent = detent
        val demoTitle = context.getString(R.string.pixel_easter_egg_demo_title)
        val plan = RouteReplayBuilder.buildPlan(
            rides = rides,
            groupedPoints = groupedPoints,
            selectedRideId = selectedRideId,
            viewportFocusedRideId = viewportFocusedRideId,
            fallbackCenterWgs84 = liveLocation ?: lastViewportCenter,
            demoCircuitTitle = demoTitle
        )

        easterEggJob = scope.launch {
            try {
                detent = SheetDetent.PEEK
                onMonochromeEasterEggChange(true)
                activeReplayFrame = plan.frameAt(0f)
                bootFlashFraction = 1f

                chiptunePlayer.playEasterEggSoundtrack(
                    bootMs = PixelEasterEggSpec.BOOT_DURATION_MS,
                    growthMs = PixelEasterEggSpec.GROWTH_DURATION_MS,
                    fanfareMs = PixelEasterEggSpec.FANFARE_HOLD_MS
                )

                val flashAnim = Animatable(1f)
                launch {
                    flashAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                    ) {
                        bootFlashFraction = value
                    }
                }
                delay(PixelEasterEggSpec.BOOT_DURATION_MS.toLong())

                val growthAnim = Animatable(0f)
                var lastStepBucket = 0
                growthAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = PixelEasterEggSpec.GROWTH_DURATION_MS,
                        easing = LinearEasing
                    )
                ) {
                    activeReplayFrame = plan.frameAt(value)
                    val bucket = (value * 10f).toInt()
                    if (bucket > lastStepBucket && bucket < 10) {
                        lastStepBucket = bucket
                        haptics.tick()
                    }
                }

                activeReplayFrame = plan.frameAt(1f)
                haptics.confirm()
                delay(PixelEasterEggSpec.FANFARE_HOLD_MS.toLong())
            } finally {
                chiptunePlayer.stopAll()
                bootFlashFraction = 0f
                activeReplayFrame = null
                onMonochromeEasterEggChange(false)
                detent = savedDetent
                easterEggJob = null
            }
        }
    }

    // iOS-style spatial pushback when Settings modal opens; DampingRatioNoBouncy + coerceAtLeast(0.dp)
    // ensures RoundedCornerShape never receives negative corner radii from spring overshoot.
    val stageScale by animateFloatAsState(
        targetValue = if (showSettings) 0.948f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "stageScale"
    )
    val stageCorner by animateDpAsState(
        targetValue = if (showSettings) 26.dp else 0.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "stageCorner"
    )
    val stageOffsetY by animateDpAsState(
        targetValue = if (showSettings) 10.dp else 0.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "stageOffsetY"
    )

    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MotoOverlayColors.StageBackdrop)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val safeCorner = stageCorner.coerceAtLeast(0.dp)
                    scaleX = stageScale
                    scaleY = stageScale
                    translationY = with(density) { stageOffsetY.toPx() }
                    shape = RoundedCornerShape(safeCorner)
                    clip = safeCorner > 0.dp
                }
                .background(palette.bgCanvas)
        ) {
            val containerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val peekContentPx = with(density) { SheetMetrics.PeekContentHeight.toPx() } + navBarBottomPx
            val halfContentPx = (containerHeightPx * SheetMetrics.HalfHeightRatio)
                .coerceAtLeast(peekContentPx + with(density) { SheetMetrics.HalfMinDeltaAbovePeek.toPx() })
            val yFull = (statusBarTopPx + with(density) { SheetMetrics.FullTopInsetOffset.toPx() })
                .coerceAtMost(containerHeightPx * SheetMetrics.FullMaxTopRatio)
            val yPeek = (containerHeightPx - peekContentPx).coerceAtLeast(yFull + 80f)
            val yHalf = (containerHeightPx - halfContentPx).coerceIn(yFull + 40f, yPeek - 40f)

            fun yForDetent(d: SheetDetent): Float = when (d) {
                SheetDetent.FULL -> yFull
                SheetDetent.HALF -> yHalf
                SheetDetent.PEEK -> yPeek
            }

            val sheetY = remember { Animatable(yHalf) }

            LaunchedEffect(detent, yFull, yHalf, yPeek) {
                sheetY.animateTo(
                    targetValue = yForDetent(detent),
                    animationSpec = SheetMetrics.SnapSpring
                )
            }

            val topOverlayPaddingPx = (statusBarTopPx + with(density) { SheetMetrics.TopOverlayHudHeight.toPx() }).roundToInt()
            val bottomOverlayPaddingPx = (containerHeightPx - sheetY.value)
                .coerceIn(0f, containerHeightPx * SheetMetrics.MaxBottomOverlayRatio)
                .roundToInt()
            val peekBottomPaddingPx = (containerHeightPx - yPeek)
                .coerceIn(0f, containerHeightPx * SheetMetrics.MaxBottomOverlayRatio)
                .roundToInt()

            // 1. Edge-to-Edge MapLibre GL Vector Base Map with Live Pan <-> Track Sync
            MotoMapView(
                trackSegments = groupedPoints,
                selectedRideId = selectedRideId,
                viewportFocusedRideId = viewportFocusedRideId,
                photos = filteredPhotos,
                liveLocation = liveLocation,
                scrubLocation = scrubLocation,
                followScrubCamera = isChartScrubbing,
                showPhotos = showPhotosOnMap,
                tileConfig = tileConfig,
                isDarkTheme = palette.isDark,
                isPixelTheme = style.isPixel,
                isMonochromeGame = isMonochromeEasterEgg,
                routeReplayFrame = activeReplayFrame,
                replayBottomPaddingPx = peekBottomPaddingPx,
                topOverlayPaddingPx = topOverlayPaddingPx,
                bottomOverlayPaddingPx = bottomOverlayPaddingPx,
                focusTarget = focusTarget,
                fitTrigger = fitTrigger,
                onSelectRideFromMap = { rideId -> selectRideAndFocus(rideId) },
                onClusterClick = { items ->
                    statusIslandExpanded = false
                    openLightbox(items, 0)
                },
                onUserPanCenterChanged = { lat, lon, zoom ->
                    lastViewportCenter = lat to lon
                    if (statusIslandExpanded) statusIslandExpanded = false
                    if (focusTarget != null) focusTarget = null
                    if (selectedRideId != null) {
                        val sample = ElevationProfileInterpolator.nearestSampleToLocation(
                            profile = selectedProfile,
                            targetLat = lat,
                            targetLon = lon
                        )
                        if (sample != null) {
                            isChartScrubbing = false
                            externalScrubSample = sample
                            scrubLocation = sample.lat to sample.lon
                        }
                    } else {
                        scrubLocation = null
                        externalScrubSample = null
                        if (zoom >= MapViewportPolicy.VIEWPORT_FOCUS_MIN_ZOOM) {
                            val maxRadius = if (zoom >= MapViewportPolicy.VIEWPORT_FOCUS_CLOSE_ZOOM) {
                                MapViewportPolicy.VIEWPORT_FOCUS_CLOSE_RADIUS_M
                            } else {
                                MapViewportPolicy.VIEWPORT_FOCUS_FAR_RADIUS_M
                            }
                            val closest = ElevationProfileInterpolator.findClosestRideId(
                                groupedPoints = groupedPoints,
                                targetLat = lat,
                                targetLon = lon,
                                maxDistanceMeters = maxRadius
                            )
                            if (closest != viewportFocusedRideId) {
                                viewportFocusedRideId = closest
                            }
                        } else if (viewportFocusedRideId != null) {
                            viewportFocusedRideId = null
                        }
                    }
                },
                onUserPanSettled = { _, _, _ ->
                    if (selectedRideId == null && viewportFocusedRideId != null) {
                        panSettleScrollTick++
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onViewportCenterSnapshot = { lat, lon -> lastViewportCenter = lat to lon },
                onPhotoLoadError = { vm.onPhotoLoadError(it) }
            )

            // Subtle top atmospheric scrim for status bar & floating controls
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(palette.topScrimStart, Color.Transparent)
                        )
                    )
            )

            // Tap-outside invisible catcher when Status Island is expanded
            if (statusIslandExpanded) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            statusIslandExpanded = false
                        }
                )
            }

            // 2. Top Floating HUD: Expandable Dynamic Status Island + Tonal Map/Settings Buttons
            // (Switches to the monochrome handheld cartridge replay bar while the 8-bit Easter egg runs)
            val replaySnapshot = activeReplayFrame
            if (replaySnapshot != null) {
                HandheldReplayHudBar(
                    frame = replaySnapshot,
                    statusLabel = stringResource(R.string.pixel_easter_egg_hud_tag),
                    onCancel = {
                        haptics.tick()
                        stopPixelEasterEgg()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    ExpandableStatusCapsule(
                        runtime = runtime,
                        permSnapshot = permSnapshot,
                        expanded = statusIslandExpanded,
                        onToggleExpand = { statusIslandExpanded = !statusIslandExpanded },
                        onRequestPermissions = {
                            permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                        },
                        onToggleAutoStandby = {
                            permSnapshot = PermissionCompatHelper.inspect(context)
                            if (runtime.isServiceRunning) {
                                PassiveTrackingService.stopService(context)
                            } else if (!permSnapshot.canTrackPassively) {
                                permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                            } else {
                                PassiveTrackingService.startListening(context, forceStartRide = false)
                            }
                            statusIslandExpanded = false
                        },
                        onManualStart = { launchManualRideStart(collapseIsland = true) },
                        onPauseRide = {
                            PassiveTrackingService.pauseCurrentRide(context)
                            statusIslandExpanded = false
                        },
                        onResumeRide = {
                            PassiveTrackingService.resumeCurrentRide(context)
                            statusIslandExpanded = false
                        },
                        onFinishRide = {
                            PassiveTrackingService.finishCurrentRide(context)
                            statusIslandExpanded = false
                        },
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    Spacer(Modifier.width(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassCircleButton(
                            icon = if (style.isPixel) PixelIcons.Layers else Icons.Rounded.Layers,
                            contentDescription = stringResource(R.string.cd_switch_map_style),
                            onClick = {
                                statusIslandExpanded = false
                                val next = tileConfig.nextQuickStyle()
                                vm.updateMapConfig(next)
                                val presetTitle = context.getString(next.activePreset.shortTitleRes)
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.toast_map_style_changed, presetTitle),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                        GlassCircleButton(
                            icon = if (style.isPixel) PixelIcons.Tune else Icons.Rounded.Tune,
                            contentDescription = stringResource(R.string.cd_open_settings),
                            onClick = {
                                statusIslandExpanded = false
                                showSettings = true
                            }
                        )
                    }
                }
            }

            // 3. Floating Map Control Pill (Smoothly Rides Above Sheet & Fades Near FULL)
            val pillHeightPx = with(density) { SheetMetrics.ControlPillHeight.toPx() }
            val pillGapPx = with(density) { SheetMetrics.ControlPillGap.toPx() }
            val pillFade = ((sheetY.value - yFull) / (yHalf - yFull).coerceAtLeast(1f)).coerceIn(0f, 1f)
            if (pillFade > SheetMetrics.PillVisibleAlphaFloor && activeReplayFrame == null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 16.dp)
                        .offset {
                            IntOffset(
                                x = 0,
                                y = (sheetY.value - pillHeightPx - pillGapPx)
                                    .coerceAtLeast(topOverlayPaddingPx.toFloat())
                                    .roundToInt()
                            )
                        }
                        .graphicsLayer {
                            alpha = pillFade
                            if (!style.isPixel) {
                                scaleX = 0.92f + 0.08f * pillFade
                                scaleY = 0.92f + 0.08f * pillFade
                            }
                        }
                        .then(
                            if (style.isPixel) {
                                Modifier
                                    .padding(end = 2.dp, bottom = 2.dp)
                                    .pixelSurface(
                                        fillColor = palette.hudGlass,
                                        borderColor = style.inkBorder,
                                        shadowColor = style.inkBorder.copy(alpha = 0.35f),
                                        bevelColor = style.bevelHighlight,
                                        pixelUnit = style.pixelUnit,
                                        shadowOffset = 2.dp
                                    )
                            } else {
                                Modifier
                                    .shadow(10.dp, RoundedCornerShape(22.dp))
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(palette.hudGlass)
                            }
                        )
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .tactileClickable(haptic = HapticKind.CLICK) {
                                    statusIslandExpanded = false
                                    focusTarget = null
                                    clearScrubState()
                                    viewportFocusedRideId = null
                                    fitTrigger++
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (style.isPixel) PixelIcons.CenterFocus else Icons.Rounded.CenterFocusStrong,
                                contentDescription = stringResource(R.string.cd_center_route),
                                tint = palette.textPrimary,
                                modifier = Modifier.size(if (style.isPixel) 19.dp else 20.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.width(if (style.isPixel) 26.dp else 22.dp),
                            thickness = if (style.isPixel) 2.dp else 1.dp,
                            color = palette.divider
                        )
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .tactileClickable(haptic = HapticKind.CLICK) {
                                    showPhotosOnMap = !showPhotosOnMap
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (style.isPixel) PixelIcons.Camera else Icons.Rounded.PhotoCamera,
                                contentDescription = stringResource(R.string.cd_toggle_map_photos),
                                tint = if (showPhotosOnMap) palette.accent else palette.textMuted,
                                modifier = Modifier.size(if (style.isPixel) 18.dp else 19.dp)
                            )
                        }
                    }
                }
            }

            // 4. Follow-Finger 3-Detent Spatial Bottom Sheet
            val currentSheetHeightDp = with(density) {
                (containerHeightPx - sheetY.value + 36f).coerceAtLeast(peekContentPx).toDp()
            }
            val isCompactPeek = sheetY.value > (yHalf + yPeek) * SheetMetrics.CompactPeekThresholdRatio

            Surface(
                shape = if (style.isPixel) {
                    PixelSteppedShape(step = 3.dp, topOnly = true)
                } else {
                    RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                },
                color = palette.sheetSurface,
                shadowElevation = if (style.isPixel) 0.dp else 20.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(currentSheetHeightDp)
                    .offset { IntOffset(0, sheetY.value.roundToInt()) }
                    .then(
                        if (style.isPixel) {
                            Modifier.pixelSurface(
                                fillColor = palette.sheetSurface,
                                borderColor = style.inkBorder,
                                bevelColor = style.bevelHighlight,
                                pixelUnit = 3.dp,
                                topOnly = true
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                ) {
                    // Continuous Follow-Finger Spring Drag Handle Zone
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(yFull, yHalf, yPeek) {
                                val velocityTracker = VelocityTracker()
                                var crossedUpperMid = false
                                var crossedLowerMid = false
                                val upperMid = (yFull + yHalf) * 0.5f
                                val lowerMid = (yHalf + yPeek) * 0.5f

                                detectVerticalDragGestures(
                                    onDragStart = {
                                        statusIslandExpanded = false
                                        velocityTracker.resetTracking()
                                        crossedUpperMid = sheetY.value < upperMid
                                        crossedLowerMid = sheetY.value < lowerMid
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                        val rawTarget = sheetY.value + dragAmount
                                        val damped = when {
                                            rawTarget < yFull -> yFull - (yFull - rawTarget) * SheetMetrics.OverscrollDamping
                                            rawTarget > yPeek -> yPeek + (rawTarget - yPeek) * SheetMetrics.OverscrollDamping
                                            else -> rawTarget
                                        }
                                        val nowAboveUpper = damped < upperMid
                                        val nowAboveLower = damped < lowerMid
                                        if (nowAboveUpper != crossedUpperMid) {
                                            crossedUpperMid = nowAboveUpper
                                            haptics.tick()
                                        } else if (nowAboveLower != crossedLowerMid) {
                                            crossedLowerMid = nowAboveLower
                                            haptics.tick()
                                        }
                                        scope.launch { sheetY.snapTo(damped) }
                                    },
                                    onDragEnd = {
                                        val vy = velocityTracker.calculateVelocity().y
                                        val projected = sheetY.value + vy * SheetMetrics.FlingProjectionSeconds
                                        val candidates = listOf(
                                            SheetDetent.FULL to yFull,
                                            SheetDetent.HALF to yHalf,
                                            SheetDetent.PEEK to yPeek
                                        )
                                        val chosen = candidates.minBy { (_, y) -> abs(projected - y) }.first
                                        if (chosen != detent) {
                                            haptics.tick()
                                        }
                                        detent = chosen
                                        scope.launch {
                                            sheetY.animateTo(
                                                targetValue = yForDetent(chosen),
                                                animationSpec = SheetMetrics.SnapSpring,
                                                initialVelocity = vy
                                            )
                                        }
                                    }
                                )
                            }
                            .tactileClickable(pressedScale = 0.99f, haptic = HapticKind.TICK) {
                                detent = when (detent) {
                                    SheetDetent.PEEK -> SheetDetent.HALF
                                    SheetDetent.HALF -> SheetDetent.FULL
                                    SheetDetent.FULL -> SheetDetent.HALF
                                }
                            }
                            .padding(top = 12.dp, bottom = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (style.isPixel) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                repeat(3) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .background(palette.dragHandle)
                                    )
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .width(38.dp)
                                    .height(4.5.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.dragHandle)
                            )
                        }
                    }

                    // Adaptive Sheet Body
                    AnimatedContent(
                        targetState = Triple(
                            isCompactPeek,
                            selectedRide != null && !isRecordingOrPaused,
                            selectedRide?.id
                        ),
                        transitionSpec = {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                        },
                        label = "sheetModeContent",
                        modifier = Modifier.fillMaxSize()
                    ) { (compact, showSelectedDetail, _) ->
                        when {
                            compact -> {
                                PeekSummaryContent(
                                    runtime = runtime,
                                    ridesCount = rides.size,
                                    selectedRide = selectedRide,
                                    selectedRideColor = selectedRide?.let {
                                        RideTrackColors.colorForRide(
                                            it.id,
                                            palette.isDark,
                                            style.isPixel,
                                            style.isMonochromeGame
                                        )
                                    },
                                    viewportFocusedRide = if (isMonochromeEasterEgg) null else viewportFocusedRide,
                                    viewportFocusedColor = viewportFocusedRide?.let {
                                        RideTrackColors.colorForRide(
                                            it.id,
                                            palette.isDark,
                                            style.isPixel,
                                            style.isMonochromeGame
                                        )
                                    },
                                    heroKm = displayHeroKm,
                                    heroAlt = displayHeroAlt,
                                    onClearSelectedRide = { selectRideAndFocus(null) },
                                    onSelectViewportRide = { id -> selectRideAndFocus(id) },
                                    onExpandHalf = { if (!isMonochromeEasterEgg) detent = SheetDetent.HALF },
                                    onManualStart = { launchManualRideStart() },
                                    onPauseRide = { PassiveTrackingService.pauseCurrentRide(context) },
                                    onResumeRide = { PassiveTrackingService.resumeCurrentRide(context) },
                                    onFinishRide = { PassiveTrackingService.finishCurrentRide(context) },
                                    replayTitle = activeReplayFrame?.title
                                )
                            }

                            showSelectedDetail && selectedRide != null -> {
                                SelectedRideDetailContent(
                                    ride = selectedRide,
                                    profile = selectedProfile,
                                    photos = filteredPhotos,
                                    musicSegments = selectedRideMusic,
                                    externalScrubSample = externalScrubSample,
                                    onBackToOverview = { selectRideAndFocus(null) },
                                    onScrubSampleChange = { sample, fromChart ->
                                        isChartScrubbing = fromChart
                                        if (fromChart && sample != null) {
                                            externalScrubSample = null
                                        }
                                        scrubLocation = sample?.let { it.lat to it.lon }
                                    },
                                    onLocateMusicSegment = { seg ->
                                        val matchedSample = selectedProfile
                                            .takeIf { it.isNotEmpty() && seg.startedAtMs > 0L }
                                            ?.minByOrNull { abs(it.timestampMs - seg.startedAtMs) }
                                            ?: if (seg.startLat != 0.0 || seg.startLon != 0.0) {
                                                ElevationProfileInterpolator.nearestSampleToLocation(
                                                    profile = selectedProfile,
                                                    targetLat = seg.startLat,
                                                    targetLon = seg.startLon
                                                )
                                            } else null

                                        isChartScrubbing = false
                                        externalScrubSample = matchedSample
                                        val targetCoord = matchedSample?.let { it.lat to it.lon }
                                            ?: (seg.startLat to seg.startLon).takeIf {
                                                it.first != 0.0 || it.second != 0.0
                                            }
                                        scrubLocation = targetCoord
                                        if (targetCoord != null) {
                                            focusTarget = targetCoord
                                        }
                                    },
                                    onOpenPhotoAt = { idx -> openLightbox(filteredPhotos, idx) },
                                    onPhotoLoadError = { vm.onPhotoLoadError(it) },
                                    onRescanPhotos = { vm.rescanPhotosForRide(selectedRide.id) },
                                    onRename = { renameTarget = selectedRide },
                                    onExportGpx = { singleExportTarget = selectedRide },
                                    onMergePrevious = { vm.mergeWithPreviousRide(selectedRide.id) },
                                    onDelete = { vm.deleteRide(selectedRide.id) }
                                )
                            }

                            else -> {
                                OverviewSheetContent(
                                    runtime = runtime,
                                    rides = rides,
                                    groupedPoints = groupedPoints,
                                    groupedPhotos = groupedPhotos,
                                    allPhotos = allPhotos,
                                    groupedMusic = groupedMusic,
                                    viewportFocusedRideId = viewportFocusedRideId,
                                    panSettleScrollTick = panSettleScrollTick,
                                    heroKm = displayHeroKm,
                                    heroAlt = displayHeroAlt,
                                    activeTab = activeTab,
                                    onSelectTab = { activeTab = it },
                                    onSelectRide = { id -> selectRideAndFocus(id) },
                                    onManualStart = { launchManualRideStart() },
                                    onPauseRide = { PassiveTrackingService.pauseCurrentRide(context) },
                                    onResumeRide = { PassiveTrackingService.resumeCurrentRide(context) },
                                    onFinishRide = { PassiveTrackingService.finishCurrentRide(context) },
                                    onOpenRidePhotos = { ridePhotos, rideId ->
                                        if (ridePhotos.isNotEmpty()) {
                                            openLightbox(ridePhotos, 0)
                                        } else {
                                            vm.rescanPhotosForRide(rideId)
                                        }
                                    },
                                    onOpenGalleryAt = { idx -> openLightbox(allPhotos, idx) },
                                    onPhotoLoadError = { vm.onPhotoLoadError(it) },
                                    onRescanAllPhotos = { vm.rescanPhotosForAllRides() },
                                    onRescanPhotos = { vm.rescanPhotosForRide(it) },
                                    onRenameRide = { renameTarget = it },
                                    onExportGpx = { id ->
                                        rides.firstOrNull { it.id == id }?.let { singleExportTarget = it }
                                    },
                                    onBatchExport = { openBatchExportModal() },
                                    onMergePrevious = { vm.mergeWithPreviousRide(it) },
                                    onDeleteRide = { vm.deleteRide(it) }
                                )
                            }
                        }
                    }
                }
            }

            if (isMonochromeEasterEgg) {
                MonochromeHandheldScreenOverlay(
                    bootFlashFraction = bootFlashFraction,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Fullscreen Edge-to-Edge Photo Lightbox (covers status bar & nav bar with zero map leak)
        val currentSession = lightboxSession
        if (currentSession != null && activeLightboxPhotos.isNotEmpty()) {
            val startIdx = activeLightboxPhotos
                .indexOfFirst { it.id == currentSession.initialPhotoId }
                .coerceAtLeast(0)
            PhotoLightboxDialog(
                photos = activeLightboxPhotos,
                initialIndex = startIdx,
                musicByRideId = groupedMusic,
                onLocateOnMap = { photo ->
                    lightboxSession = null
                    detent = SheetDetent.PEEK
                    focusTarget = photo.lat to photo.lon
                },
                onPhotoLoadError = { vm.onPhotoLoadError(it) },
                onDismiss = { lightboxSession = null }
            )
        }
    }

    // Unified Settings Sheet
    if (showSettings) {
        SettingsSheet(
            currentConfig = tileConfig,
            ridesCount = rides.size,
            onSaveConfig = { vm.updateMapConfig(it) },
            onOpenBatchExport = { openBatchExportModal() },
            onDismiss = { showSettings = false },
            isEasterEggRunning = isMonochromeEasterEgg,
            onPixelComboStep = { step -> chiptunePlayer.playTapBlip(step) },
            onTriggerPixelEasterEgg = { triggerPixelEasterEgg() }
        )
    }

    singleExportTarget?.let { targetRide ->
        SingleRideExportDialog(
            ride = targetRide,
            isBusy = isExportBusy,
            onSaveToDevice = {
                val suggested = RideExporter.suggestSingleGpxFileName(targetRide)
                pendingSingleSaveRide = targetRide.id to suggested
                saveSingleGpxLauncher.launch(suggested)
            },
            onShare = {
                isExportBusy = true
                vm.exportGpx(targetRide.id) {
                    isExportBusy = false
                    singleExportTarget = null
                }
            },
            onDismiss = {
                if (!isExportBusy) singleExportTarget = null
            }
        )
    }

    if (showBatchExportDialog && rides.isNotEmpty()) {
        val validIds = remember(rides, batchSelectedIds) {
            val existing = rides.map { it.id }.toSet()
            batchSelectedIds.intersect(existing)
        }
        BatchRideExportDialog(
            rides = rides,
            selectedIds = validIds,
            isBusy = isExportBusy,
            onToggleRide = { id ->
                batchSelectedIds = if (id in validIds) validIds - id else validIds + id
            },
            onSelectAll = { batchSelectedIds = rides.map { it.id }.toSet() },
            onClearAll = { batchSelectedIds = emptySet() },
            onSaveToDevice = {
                val ordered = rides.map { it.id }.filter { it in validIds }
                if (ordered.isEmpty()) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.toast_export_empty_selection),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    val suggested = RideExporter.suggestBatchZipFileName(ordered.size)
                    pendingBatchSavePayload = ordered to suggested
                    saveBatchZipLauncher.launch(suggested)
                }
            },
            onShare = {
                val ordered = rides.map { it.id }.filter { it in validIds }
                if (ordered.isEmpty()) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.toast_export_empty_selection),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    isExportBusy = true
                    vm.shareBatchZip(ordered) {
                        isExportBusy = false
                        showBatchExportDialog = false
                    }
                }
            },
            onDismiss = {
                if (!isExportBusy) showBatchExportDialog = false
            }
        )
    }

    // Unified MotoTrace Rename Modal Dialog
    renameTarget?.let { target ->
        var text by remember(target) { mutableStateOf(target.title) }
        MotoModalDialog(
            title = stringResource(R.string.dialog_rename_title),
            confirmLabel = stringResource(R.string.common_save),
            onConfirm = {
                vm.renameRide(target, text)
                renameTarget = null
            },
            onDismiss = { renameTarget = null }
        ) {
            MotoTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = stringResource(R.string.dialog_rename_placeholder),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
