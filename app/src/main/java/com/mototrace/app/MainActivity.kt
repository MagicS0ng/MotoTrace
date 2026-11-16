package com.mototrace.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.mototrace.app.compat.LiveNotificationHelper
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.compat.PermissionSnapshot
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideMusicSegmentEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.RideStatus
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.DetectedTransport
import com.mototrace.app.domain.ElevationProfileInterpolator
import com.mototrace.app.domain.ElevationSample
import com.mototrace.app.domain.RideSoundtrackMatcher
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.service.PassiveTrackingService
import com.mototrace.app.service.TrackingRuntimeState
import com.mototrace.app.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val cardDateFmt = DateTimeFormatter.ofPattern("MM月dd日 HH:mm")
    .withZone(ZoneId.systemDefault())

private val shortDateFmt = DateTimeFormatter.ofPattern("MM.dd HH:mm")
    .withZone(ZoneId.systemDefault())

private val clockTimeFmt = DateTimeFormatter.ofPattern("HH:mm")
    .withZone(ZoneId.systemDefault())

private val TabularStyle = TextStyle(fontFeatureSettings = "tnum")

private enum class SheetDetent {
    PEEK,
    HALF,
    FULL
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

            MotoTraceTheme(themeMode = tileConfig.themeMode) {
                val palette = MotoTheme.palette
                val mapDark = tileConfig.isMapVisuallyDark(palette.isDark)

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
                        navigationBarStyle = if (isLightboxOpen || palette.isDark) {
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
                    onLightboxVisibilityChange = { isLightboxOpen = it }
                )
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
    onLightboxVisibilityChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val palette = MotoTheme.palette
    val haptics = rememberMotoHaptics()
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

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
    var activeTab by remember { mutableIntStateOf(0) } // 0 = 最近行程, 1 = 途经相册
    var showSettings by remember { mutableStateOf(false) }
    var lightboxSession by remember { mutableStateOf<LightboxSession?>(null) }
    var renameTarget by remember { mutableStateOf<RideEntity?>(null) }
    var focusTarget by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var scrubLocation by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var externalScrubSample by remember { mutableStateOf<ElevationSample?>(null) }
    var isChartScrubbing by remember { mutableStateOf(false) }
    var viewportFocusedRideId by remember { mutableStateOf<Long?>(null) }
    var panSettleScrollTick by remember { mutableIntStateOf(0) }
    var fitTrigger by remember { mutableIntStateOf(1) }
    var detent by remember { mutableStateOf(SheetDetent.HALF) }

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
            if (event == Lifecycle.Event.ON_RESUME) {
                permSnapshot = PermissionCompatHelper.inspect(context)
                clearFailedMapPhotoThumbnails()
                vm.reconcilePhotosWithGallery()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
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

    // Clear elevation scrub marker & pan state whenever trip selection changes
    LaunchedEffect(selectedRideId) {
        scrubLocation = null
        externalScrubSample = null
        isChartScrubbing = false
        viewportFocusedRideId = null
        if (selectedRideId != null && detent == SheetDetent.PEEK) {
            detent = SheetDetent.HALF
        }
    }

    BackHandler(
        enabled = !isLightboxVisible &&
            (selectedRideId != null || statusIslandExpanded || detent == SheetDetent.FULL)
    ) {
        when {
            statusIslandExpanded -> statusIslandExpanded = false
            selectedRideId != null -> {
                haptics.tick()
                scrubLocation = null
                externalScrubSample = null
                isChartScrubbing = false
                vm.selectRide(null)
                fitTrigger++
            }
            detent == SheetDetent.FULL -> {
                haptics.tick()
                detent = SheetDetent.HALF
            }
        }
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

    val selectedRide = remember(rides, selectedRideId) {
        rides.firstOrNull { it.id == selectedRideId }
    }

    val viewportFocusedRide = remember(rides, viewportFocusedRideId) {
        rides.firstOrNull { it.id == viewportFocusedRideId }
    }

    val groupedPoints = remember(allPoints) {
        allPoints.groupBy { it.rideId }
    }

    val selectedRidePoints = remember(groupedPoints, selectedRideId) {
        selectedRideId?.let { groupedPoints[it] }.orEmpty()
    }

    val selectedProfile = remember(selectedRidePoints) {
        ElevationProfileInterpolator.buildProfile(selectedRidePoints)
    }

    val filteredPhotos = remember(allPhotos, selectedRideId) {
        if (selectedRideId == null) allPhotos
        else allPhotos.filter { it.rideId == selectedRideId }
    }

    val groupedMusic = remember(allMusicSegments) {
        allMusicSegments.groupBy { it.rideId }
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

    // Smooth rolling telemetry numerals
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

    // iOS-style spatial pushback when Settings modal opens
    // Note: Use DampingRatioNoBouncy + coerceAtLeast(0.dp) on corner radius so spring overshoot
    // never passes a negative Px corner size to RoundedCornerShape!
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
            .background(Color.Black)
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
            val peekContentPx = with(density) { 148.dp.toPx() } + navBarBottomPx
            val halfContentPx = (containerHeightPx * 0.49f)
                .coerceAtLeast(peekContentPx + with(density) { 110.dp.toPx() })
            val yFull = (statusBarTopPx + with(density) { 68.dp.toPx() })
                .coerceAtMost(containerHeightPx * 0.35f)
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
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = 420f
                    )
                )
            }

            val topOverlayPaddingPx = (statusBarTopPx + with(density) { 64.dp.toPx() }).roundToInt()
            val bottomOverlayPaddingPx = (containerHeightPx - sheetY.value)
                .coerceIn(0f, containerHeightPx * 0.65f)
                .roundToInt()

            // 1. Edge-to-Edge MapLibre GL Vector Base Map with Live Pan <-> Track Sync
            MotoMapView(
                rides = rides,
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
                topOverlayPaddingPx = topOverlayPaddingPx,
                bottomOverlayPaddingPx = bottomOverlayPaddingPx,
                focusTarget = focusTarget,
                fitTrigger = fitTrigger,
                onSelectRideFromMap = { rideId ->
                    statusIslandExpanded = false
                    focusTarget = null
                    scrubLocation = null
                    externalScrubSample = null
                    isChartScrubbing = false
                    vm.selectRide(rideId)
                    detent = SheetDetent.HALF
                    fitTrigger++
                },
                onClusterClick = { items ->
                    statusIslandExpanded = false
                    openLightbox(items, 0)
                },
                onUserPanCenterChanged = { lat, lon, zoom ->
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
                        if (zoom >= 4.8) {
                            val closest = ElevationProfileInterpolator.findClosestRideId(
                                groupedPoints = groupedPoints,
                                targetLat = lat,
                                targetLon = lon,
                                maxDistanceMeters = if (zoom >= 7.5) 95_000.0 else 220_000.0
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
                onPhotoLoadError = { vm.onPhotoLoadError(it) },
                modifier = Modifier.fillMaxSize()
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
                    onManualStart = {
                        permSnapshot = PermissionCompatHelper.inspect(context)
                        if (!permSnapshot.canTrackPassively) {
                            permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                        } else {
                            PassiveTrackingService.startListening(context, forceStartRide = true)
                            statusIslandExpanded = false
                        }
                    },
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
                        icon = Icons.Rounded.Layers,
                        contentDescription = "切换地图样式",
                        onClick = {
                            statusIslandExpanded = false
                            val next = tileConfig.nextQuickStyle()
                            vm.updateMapConfig(next)
                            Toast.makeText(
                                context,
                                "地图样式：${next.activePreset.shortTitle}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    GlassCircleButton(
                        icon = Icons.Rounded.Tune,
                        contentDescription = "设置",
                        onClick = {
                            statusIslandExpanded = false
                            showSettings = true
                        }
                    )
                }
            }

            // 3. Floating Map Control Pill (Smoothly Rides Above Sheet & Fades Near FULL)
            val pillHeightPx = with(density) { 88.dp.toPx() }
            val pillGapPx = with(density) { 14.dp.toPx() }
            val pillFade = ((sheetY.value - yFull) / (yHalf - yFull).coerceAtLeast(1f)).coerceIn(0f, 1f)
            if (pillFade > 0.04f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 16.dp)
                        .offset {
                            IntOffset(
                                x = 0,
                                y = (sheetY.value - pillHeightPx - pillGapPx)
                                    .coerceAtLeast(statusBarTopPx + with(density) { 64.dp.toPx() })
                                    .roundToInt()
                            )
                        }
                        .graphicsLayer {
                            alpha = pillFade
                            scaleX = 0.92f + 0.08f * pillFade
                            scaleY = 0.92f + 0.08f * pillFade
                        }
                        .shadow(10.dp, RoundedCornerShape(22.dp))
                        .clip(RoundedCornerShape(22.dp))
                        .background(palette.hudGlass)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .tactileClickable(haptic = HapticKind.CLICK) {
                                    statusIslandExpanded = false
                                    focusTarget = null
                                    scrubLocation = null
                                    externalScrubSample = null
                                    isChartScrubbing = false
                                    viewportFocusedRideId = null
                                    fitTrigger++
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CenterFocusStrong,
                                contentDescription = "居中路线",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.width(22.dp),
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
                                imageVector = Icons.Rounded.PhotoCamera,
                                contentDescription = "沿途照片标记",
                                tint = if (showPhotosOnMap) palette.accent else palette.textMuted,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }

            // 4. Follow-Finger 3-Detent Spatial Bottom Sheet
            val currentSheetHeightDp = with(density) {
                (containerHeightPx - sheetY.value + 36f).coerceAtLeast(peekContentPx).toDp()
            }
            val isCompactPeek = sheetY.value > (yHalf + yPeek) * 0.52f

            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = palette.sheetSurface,
                shadowElevation = 20.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(currentSheetHeightDp)
                    .offset { IntOffset(0, sheetY.value.roundToInt()) }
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
                                            rawTarget < yFull -> yFull - (yFull - rawTarget) * 0.24f
                                            rawTarget > yPeek -> yPeek + (rawTarget - yPeek) * 0.24f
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
                                        val projected = sheetY.value + vy * 0.14f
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
                                                animationSpec = spring(
                                                    dampingRatio = 0.82f,
                                                    stiffness = 420f
                                                ),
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
                        Box(
                            modifier = Modifier
                                .width(38.dp)
                                .height(4.5.dp)
                                .clip(RoundedCornerShape(50))
                                .background(palette.dragHandle)
                        )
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
                                        RideTrackColors.colorForRide(it.id, palette.isDark)
                                    },
                                    viewportFocusedRide = viewportFocusedRide,
                                    viewportFocusedColor = viewportFocusedRide?.let {
                                        RideTrackColors.colorForRide(it.id, palette.isDark)
                                    },
                                    heroKm = animatedHeroKm,
                                    heroAlt = animatedHeroAlt,
                                    onClearSelectedRide = {
                                        scrubLocation = null
                                        externalScrubSample = null
                                        isChartScrubbing = false
                                        vm.selectRide(null)
                                        fitTrigger++
                                    },
                                    onSelectViewportRide = { id ->
                                        focusTarget = null
                                        scrubLocation = null
                                        externalScrubSample = null
                                        isChartScrubbing = false
                                        vm.selectRide(id)
                                        detent = SheetDetent.HALF
                                        fitTrigger++
                                    },
                                    onExpandHalf = { detent = SheetDetent.HALF },
                                    onManualStart = {
                                        permSnapshot = PermissionCompatHelper.inspect(context)
                                        if (!permSnapshot.canTrackPassively) {
                                            permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                                        } else {
                                            PassiveTrackingService.startListening(context, forceStartRide = true)
                                        }
                                    },
                                    onPauseRide = { PassiveTrackingService.pauseCurrentRide(context) },
                                    onResumeRide = { PassiveTrackingService.resumeCurrentRide(context) },
                                    onFinishRide = { PassiveTrackingService.finishCurrentRide(context) }
                                )
                            }

                            showSelectedDetail && selectedRide != null -> {
                                SelectedRideDetailContent(
                                    ride = selectedRide,
                                    profile = selectedProfile,
                                    photos = filteredPhotos,
                                    musicSegments = selectedRideMusic,
                                    externalScrubSample = externalScrubSample,
                                    onBackToOverview = {
                                        scrubLocation = null
                                        externalScrubSample = null
                                        isChartScrubbing = false
                                        focusTarget = null
                                        vm.selectRide(null)
                                        fitTrigger++
                                    },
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
                                    onExportGpx = { vm.exportGpx(selectedRide.id) },
                                    onMergePrevious = { vm.mergeWithPreviousRide(selectedRide.id) },
                                    onDelete = { vm.deleteRide(selectedRide.id) }
                                )
                            }

                            else -> {
                                OverviewSheetContent(
                                    runtime = runtime,
                                    rides = rides,
                                    groupedPoints = groupedPoints,
                                    allPhotos = allPhotos,
                                    groupedMusic = groupedMusic,
                                    viewportFocusedRideId = viewportFocusedRideId,
                                    panSettleScrollTick = panSettleScrollTick,
                                    heroKm = animatedHeroKm,
                                    heroAlt = animatedHeroAlt,
                                    activeTab = activeTab,
                                    onSelectTab = { activeTab = it },
                                    onSelectRide = { id ->
                                        focusTarget = null
                                        scrubLocation = null
                                        externalScrubSample = null
                                        isChartScrubbing = false
                                        vm.selectRide(id)
                                        detent = SheetDetent.HALF
                                        fitTrigger++
                                    },
                                    onManualStart = {
                                        permSnapshot = PermissionCompatHelper.inspect(context)
                                        if (!permSnapshot.canTrackPassively) {
                                            permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                                        } else {
                                            PassiveTrackingService.startListening(context, forceStartRide = true)
                                        }
                                    },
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
                                    onOpenGalleryAt = { idx ->
                                        openLightbox(allPhotos, idx)
                                    },
                                    onPhotoLoadError = { vm.onPhotoLoadError(it) },
                                    onRescanAllPhotos = { vm.rescanPhotosForAllRides() },
                                    onRescanPhotos = { vm.rescanPhotosForRide(it) },
                                    onRenameRide = { renameTarget = it },
                                    onExportGpx = { vm.exportGpx(it) },
                                    onMergePrevious = { vm.mergeWithPreviousRide(it) },
                                    onDeleteRide = { vm.deleteRide(it) }
                                )
                            }
                        }
                    }
                }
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
            onSaveConfig = { vm.updateMapConfig(it) },
            onDismiss = { showSettings = false }
        )
    }

    // Unified MotoTrace Rename Modal Dialog
    renameTarget?.let { target ->
        var text by remember(target) { mutableStateOf(target.title) }
        MotoModalDialog(
            title = "重命名行程",
            confirmLabel = "保存",
            onConfirm = {
                vm.renameRide(target, text)
                renameTarget = null
            },
            onDismiss = { renameTarget = null }
        ) {
            MotoTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = "输入行程名称",
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ExpandableStatusCapsule(
    runtime: TrackingRuntimeState,
    permSnapshot: PermissionSnapshot,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onRequestPermissions: () -> Unit,
    onToggleAutoStandby: () -> Unit,
    onManualStart: () -> Unit,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onFinishRide: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = MotoTheme.palette
    val pulseTransition = rememberInfiniteTransition(label = "statusIslandPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.38f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "islandDotAlpha"
    )

    val needsPerms = !permSnapshot.canTrackPassively || !permSnapshot.canScanGalleryWithGps
    val nowMs = System.currentTimeMillis()
    val recentRejection = (nowMs - runtime.lastRejectedAtMs) in 0..75_000L
    val kmStr = String.format(Locale.US, "%.1f", runtime.liveDistanceMeters / 1000.0)

    val (dotColor, shouldPulse, headline, detailLine) = when {
        needsPerms && !runtime.isServiceRunning ->
            QuadStatus(
                color = palette.accent,
                pulse = true,
                title = if (permSnapshot.hasCoarseOnly) "请开启精确定位" else "开启定位以自动记录",
                subtitle = "授权精确定位与照片位置读取后，骑车出发即可自动生成轨迹与沿途相册"
            )

        runtime.phase == RideStateMachine.Phase.RECORDING -> {
            val baseSub = if (runtime.isSelectedHeadsetConnected) {
                "头盔耳机已连接 · 途中拍照将自动标记在路线对应弯道"
            } else {
                "途中拍照将自动标记在路线对应弯道"
            }
            val songSub = runtime.currentPlayingSong?.takeIf { it.isNotBlank() }?.let { "\n♪ 正在听：$it" } ?: ""
            QuadStatus(
                color = palette.accent,
                pulse = true,
                title = "正在记录 · $kmStr 公里",
                subtitle = "$baseSub$songSub"
            )
        }

        runtime.phase == RideStateMachine.Phase.PAUSED ->
            QuadStatus(
                color = Color(0xFFD97706),
                pulse = false,
                title = "已暂停 · $kmStr 公里",
                subtitle = "继续骑行将自动恢复记录，也可立即结束保存"
            )

        runtime.phase == RideStateMachine.Phase.CANDIDATE ->
            QuadStatus(
                color = Color(0xFFD97706),
                pulse = true,
                title = "正在确认骑行…",
                subtitle = "已移动 ${runtime.candidateMeters.toInt()} 米，确认出发后将自动补齐起点"
            )

        !runtime.isServiceRunning ->
            QuadStatus(
                color = palette.textMuted,
                pulse = false,
                title = "自动记录已暂停",
                subtitle = "开启后骑车出发自动记录轨迹，日常待机几乎不耗电"
            )

        recentRejection -> {
            val filteredMsg = when (runtime.lastRejectedTransport) {
                DetectedTransport.HIGH_SPEED_RAIL -> "已自动忽略高铁出行"
                DetectedTransport.CAR_OR_BUS, DetectedTransport.HANDHELD_PASSENGER -> "已自动忽略乘车出行"
                else -> stringResource(R.string.hud_standby_passive_title)
            }
            QuadStatus(
                color = palette.statusReady,
                pulse = false,
                title = filteredMsg,
                subtitle = stringResource(
                    if (runtime.isBluetoothExclusiveMode) R.string.hud_standby_bt_waiting_sub
                    else R.string.hud_standby_passive_sub
                )
            )
        }

        else -> {
            val (shortLabel, subLabel) = when {
                runtime.isSelectedHeadsetConnected -> {
                    val devName = runtime.connectedHeadsetName
                        ?: stringResource(R.string.hud_standby_bt_default_name)
                    stringResource(R.string.hud_standby_bt_ready_title) to
                        stringResource(R.string.hud_standby_bt_ready_sub, devName)
                }

                runtime.isBluetoothExclusiveMode -> {
                    stringResource(R.string.hud_standby_bt_waiting_title) to
                        stringResource(
                            if (runtime.hasConfiguredHeadsets) R.string.hud_standby_bt_waiting_sub
                            else R.string.hud_standby_bt_unset_sub
                        )
                }

                else -> {
                    stringResource(R.string.hud_standby_passive_title) to
                        stringResource(R.string.hud_standby_passive_sub)
                }
            }
            QuadStatus(
                color = palette.statusReady,
                pulse = false,
                title = shortLabel,
                subtitle = subLabel
            )
        }
    }

    Surface(
        shape = RoundedCornerShape(if (expanded) 22.dp else 50.dp),
        color = palette.hudGlass,
        shadowElevation = 10.dp,
        modifier = modifier
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            .tactileClickable(
                pressedScale = 0.97f,
                haptic = HapticKind.TICK,
                onClick = onToggleExpand
            )
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = 14.dp,
                vertical = if (expanded) 12.dp else 9.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .alpha(if (shouldPulse) pulseAlpha else 1f)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = headline,
                    style = TabularStyle,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = palette.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }

            if (expanded) {
                Text(
                    text = detailLine,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (needsPerms) {
                        IslandActionPill(
                            label = "立即授权",
                            bg = palette.accent,
                            fg = Color.White,
                            haptic = HapticKind.CONFIRM,
                            onClick = onRequestPermissions
                        )
                    }

                    when (runtime.phase) {
                        RideStateMachine.Phase.RECORDING -> {
                            IslandActionPill(
                                label = "暂停记录",
                                bg = palette.pillSurface,
                                fg = palette.textPrimary,
                                haptic = HapticKind.CLICK,
                                onClick = onPauseRide
                            )
                            IslandActionPill(
                                label = "结束并保存",
                                bg = palette.accent,
                                fg = Color.White,
                                haptic = HapticKind.CONFIRM,
                                onClick = onFinishRide
                            )
                        }

                        RideStateMachine.Phase.PAUSED -> {
                            IslandActionPill(
                                label = "继续记录",
                                bg = palette.actionPrimaryBg,
                                fg = palette.actionPrimaryFg,
                                haptic = HapticKind.CONFIRM,
                                onClick = onResumeRide
                            )
                            IslandActionPill(
                                label = "结束并保存",
                                bg = palette.accent,
                                fg = Color.White,
                                haptic = HapticKind.CONFIRM,
                                onClick = onFinishRide
                            )
                        }

                        else -> {
                            IslandActionPill(
                                label = "+ 立即开始",
                                bg = palette.actionPrimaryBg,
                                fg = palette.actionPrimaryFg,
                                haptic = HapticKind.CONFIRM,
                                onClick = onManualStart
                            )
                            IslandActionPill(
                                label = if (runtime.isServiceRunning) "暂停自动记录" else "开启自动记录",
                                bg = palette.pillSurface,
                                fg = palette.textPrimary,
                                haptic = HapticKind.CLICK,
                                onClick = onToggleAutoStandby
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class QuadStatus(
    val color: Color,
    val pulse: Boolean,
    val title: String,
    val subtitle: String
)

@Composable
private fun IslandActionPill(
    label: String,
    bg: Color,
    fg: Color,
    haptic: HapticKind,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .tactileClickable(haptic = haptic, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg
        )
    }
}

@Composable
private fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val palette = MotoTheme.palette
    Box(
        modifier = Modifier
            .size(38.dp)
            .shadow(8.dp, CircleShape)
            .clip(CircleShape)
            .background(palette.hudGlass)
            .tactileClickable(haptic = HapticKind.CLICK, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = palette.textPrimary,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun PeekSummaryContent(
    runtime: TrackingRuntimeState,
    ridesCount: Int,
    selectedRide: RideEntity?,
    selectedRideColor: Color?,
    viewportFocusedRide: RideEntity?,
    viewportFocusedColor: Color?,
    heroKm: Float,
    heroAlt: Float,
    onClearSelectedRide: () -> Unit,
    onSelectViewportRide: (Long) -> Unit,
    onExpandHalf: () -> Unit,
    onManualStart: () -> Unit,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onFinishRide: () -> Unit
) {
    val palette = MotoTheme.palette
    val isRecordingOrPaused = runtime.phase == RideStateMachine.Phase.RECORDING ||
        runtime.phase == RideStateMachine.Phase.PAUSED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
                .tactileClickable(pressedScale = 0.98f, haptic = HapticKind.TICK, onClick = onExpandHalf),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (selectedRide != null && !isRecordingOrPaused) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(selectedRideColor ?: palette.accent)
                    )
                    Text(
                        text = selectedRide.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.pillSurface)
                            .tactileClickable(haptic = HapticKind.TICK, onClick = onClearSelectedRide)
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    ) {
                        Text("全部", fontSize = 11.sp, color = palette.textSecondary)
                    }
                }
                Text(
                    text = "${String.format(Locale.US, "%.1f", heroKm)} 公里 · 最高海拔 ${heroAlt.toInt()} 米 · 滑动地图同步海拔",
                    style = TabularStyle,
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = String.format(Locale.US, "%.1f", heroKm),
                        style = TabularStyle,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "公里",
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                if (!isRecordingOrPaused && viewportFocusedRide != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.cardSurface)
                            .tactileClickable(
                                haptic = HapticKind.CLICK,
                                onClick = { onSelectViewportRide(viewportFocusedRide.id) }
                            )
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(viewportFocusedColor ?: palette.accent)
                        )
                        Text(
                            text = "视野轨迹：${viewportFocusedRide.title} ›",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Text(
                        text = if (isRecordingOrPaused) {
                            "正在记录当前骑行 · 最高海拔 ${heroAlt.toInt()} 米"
                        } else {
                            "累计 $ridesCount 段行程 · 最高海拔 ${heroAlt.toInt()} 米"
                        },
                        style = TabularStyle,
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                }
            }
        }

        ActiveRideActionButtons(
            phase = runtime.phase,
            onManualStart = onManualStart,
            onPauseRide = onPauseRide,
            onResumeRide = onResumeRide,
            onFinishRide = onFinishRide
        )
    }
}

@Composable
private fun ActiveRideActionButtons(
    phase: RideStateMachine.Phase,
    onManualStart: () -> Unit,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onFinishRide: () -> Unit
) {
    val palette = MotoTheme.palette
    when (phase) {
        RideStateMachine.Phase.RECORDING -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.pillSurface)
                        .tactileClickable(haptic = HapticKind.CLICK, onClick = onPauseRide),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Pause,
                        contentDescription = "暂停记录",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(50))
                        .background(palette.accent)
                        .tactileClickable(haptic = HapticKind.CONFIRM, onClick = onFinishRide)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "结束保存",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }

        RideStateMachine.Phase.PAUSED -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(50))
                        .background(palette.actionPrimaryBg)
                        .tactileClickable(haptic = HapticKind.CONFIRM, onClick = onResumeRide)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "继续",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.actionPrimaryFg
                    )
                }
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(50))
                        .background(palette.accent)
                        .tactileClickable(haptic = HapticKind.CONFIRM, onClick = onFinishRide)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "结束保存",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }

        else -> {
            Box(
                modifier = Modifier
                    .height(42.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.actionPrimaryBg)
                    .tactileClickable(haptic = HapticKind.CONFIRM, onClick = onManualStart)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = palette.actionPrimaryFg,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = "开始记录",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.actionPrimaryFg
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewSheetContent(
    runtime: TrackingRuntimeState,
    rides: List<RideEntity>,
    groupedPoints: Map<Long, List<TrackPointEntity>>,
    allPhotos: List<RidePhotoEntity>,
    groupedMusic: Map<Long, List<RideMusicSegmentEntity>>,
    viewportFocusedRideId: Long?,
    panSettleScrollTick: Int,
    heroKm: Float,
    heroAlt: Float,
    activeTab: Int,
    onSelectTab: (Int) -> Unit,
    onSelectRide: (Long) -> Unit,
    onManualStart: () -> Unit,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onFinishRide: () -> Unit,
    onOpenRidePhotos: (List<RidePhotoEntity>, Long) -> Unit,
    onOpenGalleryAt: (Int) -> Unit,
    onPhotoLoadError: (RidePhotoEntity) -> Unit,
    onRescanAllPhotos: () -> Unit,
    onRescanPhotos: (Long) -> Unit,
    onRenameRide: (RideEntity) -> Unit,
    onExportGpx: (Long) -> Unit,
    onMergePrevious: (Long) -> Unit,
    onDeleteRide: (Long) -> Unit
) {
    val palette = MotoTheme.palette
    val rideListState = rememberLazyListState()
    val isRecordingOrPaused = runtime.phase == RideStateMachine.Phase.RECORDING ||
        runtime.phase == RideStateMachine.Phase.PAUSED

    LaunchedEffect(panSettleScrollTick) {
        if (panSettleScrollTick > 0 && activeTab == 0 && viewportFocusedRideId != null) {
            val targetIdx = rides.indexOfFirst { it.id == viewportFocusedRideId }
            if (targetIdx >= 0) {
                runCatching {
                    rideListState.animateScrollToItem(targetIdx)
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Mileage & Primary Action Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = String.format(Locale.US, "%.1f", heroKm),
                        style = TabularStyle,
                        fontSize = 31.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "公里",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
                Text(
                    text = if (isRecordingOrPaused) {
                        "正在记录本次行程 · 最高海拔 ${heroAlt.toInt()} 米"
                    } else {
                        "共 ${rides.size} 段行程 · 最高海拔 ${heroAlt.toInt()} 米"
                    },
                    style = TabularStyle,
                    fontSize = 12.5.sp,
                    color = palette.textSecondary
                )
            }

            ActiveRideActionButtons(
                phase = runtime.phase,
                onManualStart = onManualStart,
                onPauseRide = onPauseRide,
                onResumeRide = onResumeRide,
                onFinishRide = onFinishRide
            )
        }

        // Sliding Pill Segmented Switcher (最近行程 | 途经相册)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(50))
                .background(palette.cardSurface)
                .padding(4.dp)
        ) {
            val segWidth = maxWidth / 2
            val pillOffset by animateDpAsState(
                targetValue = segWidth * activeTab,
                animationSpec = spring(
                    dampingRatio = 0.80f,
                    stiffness = Spring.StiffnessMedium
                ),
                label = "overviewSegSlide"
            )

            Box(
                modifier = Modifier
                    .offset(x = pillOffset)
                    .width(segWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(palette.cardElevated)
            )

            Row(modifier = Modifier.fillMaxSize()) {
                val tabs = listOf(
                    "最近行程 (${rides.size})",
                    "途经相册 (${allPhotos.size})"
                )
                tabs.forEachIndexed { idx, label ->
                    val selected = activeTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .tactileClickable(
                                pressedScale = 0.97f,
                                haptic = HapticKind.TICK
                            ) { onSelectTab(idx) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = TabularStyle,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) palette.textPrimary else palette.textSecondary
                        )
                    }
                }
            }
        }

        // Content List / Grid
        if (activeTab == 0) {
            if (rides.isEmpty()) {
                EmptyStateBox(
                    icon = Icons.Rounded.Route,
                    title = "还没有行程记录",
                    subtitle = "骑车出发即自动生成轨迹，途中拍下的照片也会自动归档到对应弯道"
                )
            } else {
                LazyColumn(
                    state = rideListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(rides, key = { it.id }) { ride ->
                        val ridePhotos = remember(allPhotos, ride.id) {
                            allPhotos.filter { it.rideId == ride.id }
                        }
                        val ridePts = groupedPoints[ride.id].orEmpty()
                        val rideMusicCount = groupedMusic[ride.id]?.size ?: 0
                        val rideColor = RideTrackColors.colorForRide(ride.id, palette.isDark)
                        TripOverviewCard(
                            ride = ride,
                            points = ridePts,
                            photos = ridePhotos,
                            musicCount = rideMusicCount,
                            rideColor = rideColor,
                            isViewportFocused = (viewportFocusedRideId == ride.id),
                            onSelect = { onSelectRide(ride.id) },
                            onOpenPhotos = { onOpenRidePhotos(ridePhotos, ride.id) },
                            onPhotoLoadError = onPhotoLoadError,
                            onRescanPhotos = { onRescanPhotos(ride.id) },
                            onRename = { onRenameRide(ride) },
                            onExportGpx = { onExportGpx(ride.id) },
                            onMergePrevious = { onMergePrevious(ride.id) },
                            onDelete = { onDeleteRide(ride.id) }
                        )
                    }
                }
            }
        } else {
            if (allPhotos.isEmpty()) {
                EmptyStateBox(
                    icon = Icons.Rounded.PhotoLibrary,
                    title = "暂未关联途经照片",
                    subtitle = "骑行途中用手机相机拍照，可自动匹配时间与定位钉在路线对应位置",
                    actionLabel = if (rides.isNotEmpty()) "一键扫描关联全部行程照片" else null,
                    onAction = if (rides.isNotEmpty()) onRescanAllPhotos else null
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(allPhotos, key = { _, p -> p.id }) { idx, photo ->
                        GalleryPhotoTile(
                            photo = photo,
                            onPhotoLoadError = onPhotoLoadError,
                            onClick = { onOpenGalleryAt(idx) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedRideDetailContent(
    ride: RideEntity,
    profile: List<ElevationSample>,
    photos: List<RidePhotoEntity>,
    musicSegments: List<RideMusicSegmentEntity>,
    externalScrubSample: ElevationSample?,
    onBackToOverview: () -> Unit,
    onScrubSampleChange: (sample: ElevationSample?, fromChart: Boolean) -> Unit,
    onLocateMusicSegment: (RideMusicSegmentEntity) -> Unit,
    onOpenPhotoAt: (Int) -> Unit,
    onPhotoLoadError: (RidePhotoEntity) -> Unit,
    onRescanPhotos: () -> Unit,
    onRename: () -> Unit,
    onExportGpx: () -> Unit,
    onMergePrevious: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = MotoTheme.palette
    val haptics = rememberMotoHaptics()
    var menuExpanded by remember { mutableStateOf(false) }
    var activeScrubTsMs by remember(ride.id) { mutableLongStateOf(0L) }

    LaunchedEffect(externalScrubSample) {
        if (externalScrubSample != null) {
            activeScrubTsMs = externalScrubSample.timestampMs
        }
    }

    val activeMatchedSong = remember(activeScrubTsMs, musicSegments) {
        if (activeScrubTsMs > 0L) RideSoundtrackMatcher.findAtTimestamp(musicSegments, activeScrubTsMs)
        else null
    }

    val rideColor = RideTrackColors.colorForRide(ride.id, palette.isDark)
    val durationLabel = remember(ride.startTimeMs, ride.endTimeMs) {
        formatHumanDuration(ride.endTimeMs - ride.startTimeMs)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Back + GPX Export / Unified Overflow Menu Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(palette.cardSurface)
                        .tactileClickable(haptic = HapticKind.TICK, onClick = onBackToOverview)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "全部行程",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.cardSurface)
                            .tactileClickable(haptic = HapticKind.CONFIRM, onClick = onExportGpx)
                            .padding(horizontal = 13.dp, vertical = 7.dp)
                    ) {
                        Text("导出 GPX", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                    }

                    Box {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(palette.cardSurface)
                                .tactileClickable(haptic = HapticKind.CLICK) { menuExpanded = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreHoriz,
                                contentDescription = "更多操作",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        RideOverflowMenu(
                            expanded = menuExpanded,
                            onDismiss = { menuExpanded = false },
                            onRescanPhotos = onRescanPhotos,
                            onRename = onRename,
                            onExportGpx = onExportGpx,
                            onMergePrevious = onMergePrevious,
                            onDelete = {
                                haptics.heavy()
                                onDelete()
                            }
                        )
                    }
                }
            }
        }

        // 2. Trip Title + Distance & Metadata
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = ride.title,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val altText = if (ride.maxAltitudeM > 1.0) " · 最高海拔 ${ride.maxAltitudeM.toInt()} 米" else ""
                    Text(
                        text = "${cardDateFmt.format(Instant.ofEpochMilli(ride.startTimeMs))} · 用时 $durationLabel$altText",
                        style = TabularStyle,
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format(Locale.US, "%.1f km", ride.distanceMeters / 1000.0),
                        style = TabularStyle,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        color = rideColor
                    )
                }
            }
        }

        // 3. Two-Way Linked Elevation Profile (Scrubbing Chart <-> Panning Map + Soundtrack Sync)
        item {
            ElevationProfileCard(
                profile = profile,
                maxAltitudeM = ride.maxAltitudeM,
                routeColor = rideColor,
                musicSegments = musicSegments,
                externalSample = externalScrubSample,
                onScrubSample = { sample, fromChart ->
                    activeScrubTsMs = sample?.timestampMs ?: 0L
                    onScrubSampleChange(sample, fromChart)
                }
            )
        }

        // 3b. Sparse In-Ride Soundtrack Accordion (100% invisible when 0 songs recorded)
        if (musicSegments.isNotEmpty()) {
            item {
                RideSoundtrackAccordion(
                    musicSegments = musicSegments,
                    activeSegmentId = activeMatchedSong?.id,
                    routeColor = rideColor,
                    onLocateSegment = onLocateMusicSegment
                )
            }
        }

        // 4. Road-Photo Strip
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "沿途拍摄 (${photos.size})",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "扫描相册更新",
                        fontSize = 12.sp,
                        color = palette.accent,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .tactileClickable(haptic = HapticKind.CLICK, onClick = onRescanPhotos)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }

                if (photos.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.cardSurface)
                            .tactileClickable(pressedScale = 0.98f, haptic = HapticKind.CLICK, onClick = onRescanPhotos)
                            .padding(vertical = 20.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "暂未发现该时间段内的照片 · 点击重新扫描相册",
                            fontSize = 12.5.sp,
                            color = palette.textSecondary
                        )
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(photos, key = { _, p -> p.id }) { idx, ph ->
                            Box(
                                modifier = Modifier
                                    .width(104.dp)
                                    .height(80.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.cardSurface)
                                    .tactileClickable(
                                        pressedScale = 0.95f,
                                        haptic = HapticKind.CLICK
                                    ) { onOpenPhotoAt(idx) }
                            ) {
                                AsyncImage(
                                    model = ph.contentUri,
                                    contentDescription = ph.displayName,
                                    contentScale = ContentScale.Crop,
                                    onError = { onPhotoLoadError(ph) },
                                    modifier = Modifier.fillMaxSize()
                                )
                                ph.altitudeM?.let { alt ->
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(5.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(0xAD141416))
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "${alt.toInt()}m",
                                            style = TabularStyle,
                                            fontSize = 10.sp,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ElevationProfileCard(
    profile: List<ElevationSample>,
    maxAltitudeM: Double,
    routeColor: Color,
    musicSegments: List<RideMusicSegmentEntity>,
    externalSample: ElevationSample?,
    onScrubSample: (sample: ElevationSample?, fromChart: Boolean) -> Unit
) {
    val palette = MotoTheme.palette
    val haptics = rememberMotoHaptics()
    var chartSample by remember(profile) { mutableStateOf<ElevationSample?>(null) }

    LaunchedEffect(externalSample) {
        if (externalSample != null) {
            chartSample = externalSample
        }
    }

    val activeSample = externalSample ?: chartSample
    val activeSong = remember(activeSample, musicSegments) {
        activeSample?.let { RideSoundtrackMatcher.findAtTimestamp(musicSegments, it.timestampMs) }
    }

    DisposableEffect(profile) {
        onDispose { onScrubSample(null, false) }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = palette.cardSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (profile.size < 2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("海拔记录", fontSize = 13.sp, color = palette.textSecondary)
                Text(
                    text = if (maxAltitudeM > 1.0) "最高海拔 ${maxAltitudeM.toInt()} 米" else "轨迹点较少，暂无曲线",
                    style = TabularStyle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary
                )
            }
        } else {
            val minAlt = remember(profile) { profile.minOf { it.altitudeM } }
            val maxAlt = remember(profile) { profile.maxOf { it.altitudeM } }
            val altSpan = (maxAlt - minAlt).coerceAtLeast(20.0)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val sample = activeSample
                    if (sample != null) {
                        Text(
                            text = String.format(Locale.US, "距起点 %.1f km", sample.distanceKm),
                            style = TabularStyle,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = routeColor
                        )
                        Text(
                            text = "海拔 ${sample.altitudeM.toInt()} 米",
                            style = TabularStyle,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                    } else {
                        Text(
                            text = "海拔起伏 · 滑动曲线或拖动地图同步弯道",
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                        Text(
                            text = "${minAlt.toInt()}m – ${maxAlt.toInt()}m",
                            style = TabularStyle,
                            fontSize = 12.sp,
                            color = palette.textMuted
                        )
                    }
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(94.dp)
                        .pointerInput(profile) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                var lastTickBucket = -1

                                fun updateFromX(xPx: Float) {
                                    val prog = (xPx / size.width.toFloat().coerceAtLeast(1f))
                                        .coerceIn(0f, 1f)
                                    val bucket = (prog * 24f).toInt()
                                    if (bucket != lastTickBucket) {
                                        lastTickBucket = bucket
                                        haptics.tick()
                                    }
                                    val interpolated = ElevationProfileInterpolator.interpolateAt(profile, prog)
                                    chartSample = interpolated
                                    onScrubSample(interpolated, true)
                                }

                                updateFromX(down.position.x)

                                do {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                    if (change != null && change.pressed) {
                                        if (change.positionChange() != Offset.Zero) {
                                            change.consume()
                                        }
                                        updateFromX(change.position.x)
                                    }
                                } while (event.changes.any { it.pressed })

                                onScrubSample(chartSample, false)
                            }
                        }
                ) {
                    val w = size.width
                    val h = size.height
                    val topPad = 10f
                    val botPad = 8f
                    val usableH = (h - topPad - botPad).coerceAtLeast(10f)

                    fun mapPoint(s: ElevationSample): Offset {
                        val x = s.progress * w
                        val normY = ((s.altitudeM - minAlt) / altSpan).toFloat().coerceIn(0f, 1f)
                        val y = topPad + usableH * (1f - normY)
                        return Offset(x, y)
                    }

                    // Subtle baseline & mid-line
                    drawLine(
                        color = palette.divider,
                        start = Offset(0f, topPad + usableH * 0.5f),
                        end = Offset(w, topPad + usableH * 0.5f),
                        strokeWidth = 1.dp.toPx()
                    )
                    drawLine(
                        color = palette.divider,
                        start = Offset(0f, topPad + usableH),
                        end = Offset(w, topPad + usableH),
                        strokeWidth = 1.dp.toPx()
                    )

                    val pts = profile.map(::mapPoint)
                    val strokePath = Path().apply {
                        moveTo(pts.first().x, pts.first().y)
                        for (i in 1 until pts.size) {
                            val prev = pts[i - 1]
                            val cur = pts[i]
                            val midX = (prev.x + cur.x) * 0.5f
                            cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
                        }
                    }

                    val fillPath = Path().apply {
                        addPath(strokePath)
                        lineTo(pts.last().x, h)
                        lineTo(pts.first().x, h)
                        close()
                    }

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                routeColor.copy(alpha = 0.28f),
                                routeColor.copy(alpha = 0.02f)
                            ),
                            startY = 0f,
                            endY = h
                        )
                    )

                    drawPath(
                        path = strokePath,
                        color = routeColor,
                        style = Stroke(
                            width = 2.6.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )

                    activeSample?.let { sel ->
                        val cursor = mapPoint(sel)
                        drawLine(
                            color = palette.textPrimary.copy(alpha = 0.35f),
                            start = Offset(cursor.x, 2f),
                            end = Offset(cursor.x, h - 2f),
                            strokeWidth = 1.2.dp.toPx()
                        )
                        drawCircle(
                            color = routeColor.copy(alpha = 0.28f),
                            radius = 9.dp.toPx(),
                            center = cursor
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 5.5.dp.toPx(),
                            center = cursor
                        )
                        drawCircle(
                            color = routeColor,
                            radius = 3.8.dp.toPx(),
                            center = cursor
                        )
                    }
                }

                // Sparse Soundtrack Sync Strip: 0px when silent ride; constant-height zero-jitter row when music exists
                if (musicSegments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = if (activeSong != null) routeColor else palette.textMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        val stripText = when {
                            activeSample == null ->
                                "沿途记录 ${musicSegments.size} 段旋律 · 滑动曲线还原当时在听"
                            activeSong != null -> {
                                val loopTag = if (activeSong.playCount > 1) " (循环 ${activeSong.playCount} 次)" else ""
                                "当时在听：${activeSong.displayLabel}$loopTag"
                            }
                            else -> "该路段未播放音乐"
                        }
                        Text(
                            text = stripText,
                            fontSize = 11.5.sp,
                            fontWeight = if (activeSong != null) FontWeight.Medium else FontWeight.Normal,
                            color = if (activeSong != null) palette.textPrimary else palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RideSoundtrackAccordion(
    musicSegments: List<RideMusicSegmentEntity>,
    activeSegmentId: Long?,
    routeColor: Color,
    onLocateSegment: (RideMusicSegmentEntity) -> Unit
) {
    if (musicSegments.isEmpty()) return
    val palette = MotoTheme.palette
    var expanded by remember { mutableStateOf(false) }

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "soundtrackChevron"
    )

    val previewSummary = remember(musicSegments) {
        musicSegments.map { it.title }.distinct().joinToString(" · ")
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.cardSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 1. Compact Single-Line Summary Trigger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .tactileClickable(
                        pressedScale = 0.99f,
                        haptic = HapticKind.TICK,
                        onClick = { expanded = !expanded }
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(routeColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = routeColor,
                        modifier = Modifier.size(17.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "沿途歌单 (${musicSegments.size})",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = previewSummary,
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起歌单" else "展开歌单",
                    tint = palette.textSecondary,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                )
            }

            // 2. Bounded Expandable Song List (Tap any track -> Fly map & snap elevation to start bend)
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(tween(150)),
                exit = shrinkVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeOut(tween(120))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = palette.divider)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 236.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        musicSegments.forEach { seg ->
                            val isActive = activeSegmentId != null && activeSegmentId == seg.id
                            val rowBg by animateColorAsState(
                                targetValue = if (isActive) routeColor.copy(alpha = 0.12f) else Color.Transparent,
                                animationSpec = tween(160),
                                label = "songRowBg"
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(rowBg)
                                    .tactileClickable(
                                        pressedScale = 0.98f,
                                        haptic = HapticKind.CLICK,
                                        onClick = { onLocateSegment(seg) }
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = clockTimeFmt.format(Instant.ofEpochMilli(seg.startedAtMs)),
                                    style = TabularStyle,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isActive) routeColor else palette.textMuted,
                                    modifier = Modifier.width(36.dp)
                                )

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = seg.title,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (seg.playCount > 1) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(50))
                                                    .background(routeColor.copy(alpha = 0.14f))
                                                    .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                            ) {
                                                Text(
                                                    text = "循环 ${seg.playCount} 次",
                                                    style = TabularStyle,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = routeColor
                                                )
                                            }
                                        }
                                    }

                                    val altStr = seg.startAltitudeM?.let { "海拔 ${it.toInt()}m" }
                                    val subParts = listOfNotNull(
                                        seg.artist.takeIf { it.isNotBlank() },
                                        altStr
                                    )
                                    if (subParts.isNotEmpty()) {
                                        Text(
                                            text = subParts.joinToString(" · "),
                                            style = TabularStyle,
                                            fontSize = 11.5.sp,
                                            color = palette.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Icon(
                                    imageVector = Icons.Rounded.MyLocation,
                                    contentDescription = "定位播放路段",
                                    tint = if (isActive) routeColor else palette.textMuted,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TripOverviewCard(
    ride: RideEntity,
    points: List<TrackPointEntity>,
    photos: List<RidePhotoEntity>,
    musicCount: Int,
    rideColor: Color,
    isViewportFocused: Boolean,
    onSelect: () -> Unit,
    onOpenPhotos: () -> Unit,
    onPhotoLoadError: (RidePhotoEntity) -> Unit,
    onRescanPhotos: () -> Unit,
    onRename: () -> Unit,
    onExportGpx: () -> Unit,
    onMergePrevious: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = MotoTheme.palette
    val haptics = rememberMotoHaptics()
    var menuExpanded by remember { mutableStateOf(false) }
    val durLabel = remember(ride.startTimeMs, ride.endTimeMs) {
        formatHumanDuration(ride.endTimeMs - ride.startTimeMs)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isViewportFocused) palette.cardElevated else palette.cardSurface,
        border = if (isViewportFocused) BorderStroke(1.5.dp, rideColor.copy(alpha = 0.85f)) else null,
        modifier = Modifier
            .fillMaxWidth()
            .tactileClickable(pressedScale = 0.98f, haptic = HapticKind.CLICK, onClick = onSelect)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RouteSilhouetteBadge(
                    points = points,
                    routeColor = rideColor
                )

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = ride.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val altPart = if (ride.maxAltitudeM > 1.0) " · 海拔 ${ride.maxAltitudeM.toInt()}m" else ""
                    val musicPart = if (musicCount > 0) " · ♪ $musicCount" else ""
                    Text(
                        text = "${shortDateFmt.format(Instant.ofEpochMilli(ride.startTimeMs))} · $durLabel$altPart$musicPart",
                        style = TabularStyle,
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (photos.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .tactileClickable(haptic = HapticKind.CLICK, onClick = onOpenPhotos)
                            .padding(2.dp),
                        horizontalArrangement = Arrangement.spacedBy((-7).dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        photos.take(2).forEach { ph ->
                            AsyncImage(
                                model = ph.contentUri,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onError = { onPhotoLoadError(ph) },
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .border(1.5.dp, palette.cardSurface, RoundedCornerShape(7.dp))
                            )
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format(Locale.US, "%.1f km", ride.distanceMeters / 1000.0),
                        style = TabularStyle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isViewportFocused) rideColor else palette.textPrimary
                    )
                    if (ride.status != RideStatus.FINISHED) {
                        Text(
                            text = if (ride.status == RideStatus.RECORDING) "记录中" else "已暂停",
                            fontSize = 11.sp,
                            color = palette.accent,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Box {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .tactileClickable(haptic = HapticKind.CLICK) { menuExpanded = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = "行程操作",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    RideOverflowMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        onRescanPhotos = onRescanPhotos,
                        onRename = onRename,
                        onExportGpx = onExportGpx,
                        onMergePrevious = onMergePrevious,
                        onDelete = {
                            haptics.heavy()
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RouteSilhouetteBadge(
    points: List<TrackPointEntity>,
    routeColor: Color
) {
    val palette = MotoTheme.palette
    val normalized = remember(points) {
        if (points.size < 2) emptyList()
        else {
            val step = (points.size / 24).coerceAtLeast(1)
            val sampled = points.filterIndexed { idx, _ -> idx % step == 0 || idx == points.lastIndex }
            val minLat = sampled.minOf { it.lat }
            val maxLat = sampled.maxOf { it.lat }
            val minLon = sampled.minOf { it.lon }
            val maxLon = sampled.maxOf { it.lon }
            val span = maxOf(maxLat - minLat, maxLon - minLon).coerceAtLeast(1e-5)
            sampled.map { pt ->
                val nx = ((pt.lon - minLon) / span).toFloat().coerceIn(0f, 1f)
                val ny = (1.0 - (pt.lat - minLat) / span).toFloat().coerceIn(0f, 1f)
                nx to ny
            }
        }
    }

    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.sheetSurface),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(26.dp)) {
            if (normalized.size < 2) {
                val p = Path().apply {
                    moveTo(size.width * 0.15f, size.height * 0.8f)
                    cubicTo(
                        size.width * 0.35f, size.height * 0.25f,
                        size.width * 0.65f, size.height * 0.75f,
                        size.width * 0.85f, size.height * 0.2f
                    )
                }
                drawPath(
                    path = p,
                    color = routeColor,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                )
            } else {
                val path = Path()
                normalized.forEachIndexed { idx, (nx, ny) ->
                    val x = nx * size.width
                    val y = ny * size.height
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = routeColor,
                    style = Stroke(
                        width = 2.3.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}

@Composable
private fun GalleryPhotoTile(
    photo: RidePhotoEntity,
    onPhotoLoadError: (RidePhotoEntity) -> Unit,
    onClick: () -> Unit
) {
    val palette = MotoTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(126.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.cardSurface)
            .tactileClickable(pressedScale = 0.96f, haptic = HapticKind.CLICK, onClick = onClick)
    ) {
        AsyncImage(
            model = photo.contentUri,
            contentDescription = photo.displayName,
            contentScale = ContentScale.Crop,
            onError = { onPhotoLoadError(photo) },
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xB30E0E10))
                    )
                )
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = shortDateFmt.format(Instant.ofEpochMilli(photo.takenAtMs)),
                style = TabularStyle,
                fontSize = 11.sp,
                color = Color(0xFFF2F2F0)
            )
            photo.altitudeM?.let { alt ->
                Text(
                    text = "${alt.toInt()}m",
                    style = TabularStyle,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFFF2F2F0)
                )
            }
        }
    }
}

@Composable
private fun RideOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onRescanPhotos: () -> Unit,
    onRename: () -> Unit,
    onExportGpx: () -> Unit,
    onMergePrevious: () -> Unit,
    onDelete: () -> Unit
) {
    MotoPopupMenu(
        expanded = expanded,
        onDismiss = onDismiss,
        entries = listOf(
            MotoMenuEntry(
                label = "扫描沿途照片",
                icon = Icons.Rounded.PhotoLibrary,
                onClick = onRescanPhotos
            ),
            MotoMenuEntry(
                label = "重命名行程",
                icon = Icons.Rounded.Edit,
                onClick = onRename
            ),
            MotoMenuEntry(
                label = "导出 GPX 轨迹",
                icon = Icons.Rounded.Share,
                onClick = onExportGpx
            ),
            MotoMenuEntry(
                label = "合并至上一段行程",
                icon = Icons.AutoMirrored.Rounded.CallMerge,
                onClick = onMergePrevious
            ),
            MotoMenuEntry(
                label = "删除该行程",
                icon = Icons.Rounded.DeleteOutline,
                isDestructive = true,
                showDividerAbove = true,
                onClick = onDelete
            )
        )
    )
}

@Composable
private fun EmptyStateBox(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val palette = MotoTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary
            )
            Text(
                text = subtitle,
                fontSize = 12.5.sp,
                color = palette.textSecondary,
                lineHeight = 18.sp
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(palette.actionPrimaryBg)
                        .tactileClickable(haptic = HapticKind.CONFIRM, onClick = onAction)
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = actionLabel,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.actionPrimaryFg
                    )
                }
            }
        }
    }
}

private fun formatHumanDuration(durationMs: Long): String {
    val totalMin = (durationMs.coerceAtLeast(0L) / 60_000L).toInt()
    return when {
        totalMin >= 60 -> {
            val h = totalMin / 60
            val m = totalMin % 60
            if (m > 0) "${h}小时${m}分" else "${h}小时"
        }
        totalMin > 0 -> "${totalMin}分钟"
        else -> "不足1分钟"
    }
}
