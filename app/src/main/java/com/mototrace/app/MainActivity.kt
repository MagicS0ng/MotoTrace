package com.mototrace.app

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.domain.DetectedTransport
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.service.PassiveTrackingService
import com.mototrace.app.service.TrackingRuntimeState
import com.mototrace.app.ui.MainViewModel
import com.mototrace.app.ui.MotoMapView
import com.mototrace.app.ui.PhotoLightboxDialog
import com.mototrace.app.ui.SettingsSheet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val ObsidianColorScheme = darkColorScheme(
    primary = Color(0xFFF59E0B),
    onPrimary = Color(0xFF0A0E17),
    secondary = Color(0xFF38BDF8),
    surface = Color(0xFF0C111D),
    background = Color(0xFF080C14),
    onSurface = Color(0xFFF8FAFC),
    onBackground = Color(0xFFF8FAFC)
)

private val cardDateFmt = DateTimeFormatter.ofPattern("MM.dd HH:mm")
    .withZone(ZoneId.systemDefault())

private val TabularStyle = TextStyle(fontFeatureSettings = "tnum")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            MaterialTheme(colorScheme = ObsidianColorScheme) {
                MotoTraceSpatialScreen()
            }
        }
    }
}

@Composable
private fun MotoTraceSpatialScreen(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val runtime by vm.runtimeState.collectAsStateWithLifecycle()
    val tileConfig by vm.tileConfig.collectAsStateWithLifecycle()
    val rides by vm.rides.collectAsStateWithLifecycle()
    val allPoints by vm.allTrackPoints.collectAsStateWithLifecycle()
    val allPhotos by vm.allPhotos.collectAsStateWithLifecycle()
    val selectedRideId by vm.selectedRideId.collectAsStateWithLifecycle()

    var permSnapshot by remember { mutableStateOf(PermissionCompatHelper.inspect(context)) }
    var showPhotosOnMap by remember { mutableStateOf(true) }
    var sheetExpanded by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var lightboxPhotos by remember { mutableStateOf<List<RidePhotoEntity>?>(null) }
    var renameTarget by remember { mutableStateOf<RideEntity?>(null) }
    var focusTarget by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var fitTrigger by remember { mutableIntStateOf(1) }

    LaunchedEffect(Unit) {
        vm.toastMessage.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permSnapshot = PermissionCompatHelper.inspect(context)
        if (permSnapshot.canTrackPassively) {
            PassiveTrackingService.startListening(context, forceStartRide = false)
        }
    }

    val selectedRide = remember(rides, selectedRideId) {
        rides.firstOrNull { it.id == selectedRideId }
    }

    val filteredPointsByRide = remember(allPoints, selectedRideId) {
        val grouped = allPoints.groupBy { it.rideId }
        if (selectedRideId == null) grouped.values.toList()
        else listOfNotNull(grouped[selectedRideId])
    }

    val filteredPhotos = remember(allPhotos, selectedRideId) {
        if (selectedRideId == null) allPhotos
        else allPhotos.filter { it.rideId == selectedRideId }
    }

    val liveLocation = remember(runtime.lastFixLat, runtime.lastFixLon) {
        val lat = runtime.lastFixLat
        val lon = runtime.lastFixLon
        if (lat != null && lon != null) lat to lon else null
    }

    // Telemetry metrics adapt cleanly between Global Overview vs Selected Expedition vs Active Live Ride
    val heroKm = when {
        runtime.phase == RideStateMachine.Phase.RECORDING || runtime.phase == RideStateMachine.Phase.PAUSED ->
            runtime.liveDistanceMeters / 1000.0
        selectedRide != null -> selectedRide.distanceMeters / 1000.0
        else -> rides.sumOf { it.distanceMeters } / 1000.0
    }

    val heroMaxAlt = when {
        runtime.phase == RideStateMachine.Phase.RECORDING || runtime.phase == RideStateMachine.Phase.PAUSED ->
            runtime.liveMaxAltM
        selectedRide != null -> selectedRide.maxAltitudeM
        else -> rides.maxOfOrNull { it.maxAltitudeM } ?: 0.0
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF080C14))
    ) {
        // 1. 100% Full-Bleed Edge-to-Edge Interactive Map Canvas
        MotoMapView(
            trackSegments = filteredPointsByRide,
            photos = filteredPhotos,
            liveLocation = liveLocation,
            showPhotos = showPhotosOnMap,
            tileConfig = tileConfig,
            focusTarget = focusTarget,
            fitTrigger = fitTrigger,
            onClusterClick = { items -> lightboxPhotos = items },
            modifier = Modifier.fillMaxSize()
        )

        // Subtle top atmospheric scrim so status bar & HUD float cleanly over any map style
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0x99060911), Color.Transparent)
                    )
                )
        )

        // 2. Top Minimalist Floating HUD
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiveStatusCapsule(runtime = runtime)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassCircleIconButton(
                        icon = Icons.Rounded.Layers,
                        contentDescription = "切换底图",
                        onClick = {
                            val next = tileConfig.nextQuickStyle()
                            vm.updateMapConfig(next)
                            Toast.makeText(context, "底图：${next.activePreset.shortTitle}", Toast.LENGTH_SHORT).show()
                        }
                    )
                    GlassCircleIconButton(
                        icon = Icons.Rounded.Tune,
                        contentDescription = "设置",
                        onClick = { showSettings = true }
                    )
                }
            }

            // Sleek one-line permission capsule (disappears permanently once granted)
            if (!permSnapshot.canTrackPassively || !permSnapshot.canScanGalleryWithGps) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xE60D1320),
                    border = BorderStroke(1.dp, Color(0x4DF59E0B))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (permSnapshot.hasCoarseOnly) "请升级为精确位置以对齐道路"
                            else "需开启精确定位与原图位置读取",
                            fontSize = 12.sp,
                            color = Color(0xFFFDE68A),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            onClick = {
                                permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                            },
                            shape = RoundedCornerShape(50),
                            color = Color(0xFFF59E0B)
                        ) {
                            Text(
                                text = "授权",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF0A0E17),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }

        // 3. Bottom Spatial Stack: Floating Map Controls + Interactive Collapsible Dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
        ) {
            // Right-aligned floating map tool pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xD90B101C),
                    border = BorderStroke(1.dp, Color(0x1FFFFFFF)),
                    shadowElevation = 8.dp
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(
                            onClick = {
                                focusTarget = null
                                fitTrigger++
                            },
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CenterFocusStrong,
                                contentDescription = "重置视野",
                                tint = Color(0xFFE2E8F0),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.width(22.dp),
                            color = Color(0x1FFFFFFF)
                        )
                        IconButton(
                            onClick = { showPhotosOnMap = !showPhotosOnMap },
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoCamera,
                                contentDescription = "照片气泡",
                                tint = if (showPhotosOnMap) Color(0xFFF59E0B) else Color(0xFF64748B),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }

            // Collapsible Obsidian Telemetry Dock
            ObsidianBottomDock(
                expanded = sheetExpanded,
                onToggleExpanded = { sheetExpanded = !sheetExpanded },
                runtime = runtime,
                rides = rides,
                allPhotos = allPhotos,
                filteredPhotoCount = filteredPhotos.size,
                selectedRide = selectedRide,
                heroKm = heroKm,
                heroMaxAlt = heroMaxAlt,
                onSelectRide = { id ->
                    focusTarget = null
                    vm.selectRide(id)
                    fitTrigger++
                },
                onOpenHeroPhotos = {
                    if (filteredPhotos.isNotEmpty()) {
                        lightboxPhotos = filteredPhotos
                    } else if (selectedRide != null) {
                        vm.rescanPhotosForRide(selectedRide.id)
                    }
                },
                onTogglePassiveStandby = {
                    permSnapshot = PermissionCompatHelper.inspect(context)
                    if (runtime.isServiceRunning) {
                        PassiveTrackingService.stopService(context)
                    } else if (!permSnapshot.canTrackPassively) {
                        permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                    } else {
                        PassiveTrackingService.startListening(context, forceStartRide = false)
                    }
                },
                onManualStart = {
                    permSnapshot = PermissionCompatHelper.inspect(context)
                    if (!permSnapshot.canTrackPassively) {
                        permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                    } else {
                        PassiveTrackingService.startListening(context, forceStartRide = true)
                    }
                },
                onFinishRide = { PassiveTrackingService.finishCurrentRide(context) },
                onOpenRidePhotos = { ridePhotos, rideId ->
                    if (ridePhotos.isNotEmpty()) lightboxPhotos = ridePhotos
                    else vm.rescanPhotosForRide(rideId)
                },
                onRescanPhotos = { vm.rescanPhotosForRide(it) },
                onRenameRide = { renameTarget = it },
                onExportGpx = { vm.exportGpx(it) },
                onExportBlogJson = { vm.exportBlogJson(it) },
                onMergePrevious = { vm.mergeWithPreviousRide(it) },
                onDeleteRide = { vm.deleteRide(it) }
            )
        }
    }

    // Fullscreen Photo Lightbox
    lightboxPhotos?.let { list ->
        PhotoLightboxDialog(
            photos = list,
            onLocateOnMap = { photo ->
                lightboxPhotos = null
                sheetExpanded = false
                focusTarget = photo.lat to photo.lon
                fitTrigger++
            },
            onDismiss = { lightboxPhotos = null }
        )
    }

    // Clean Preferences Sheet
    if (showSettings) {
        SettingsSheet(
            currentConfig = tileConfig,
            onSaveConfig = { vm.updateMapConfig(it) },
            onDismiss = { showSettings = false }
        )
    }

    // Minimalist Rename Dialog
    renameTarget?.let { target ->
        var text by remember(target) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = Color(0xFF111827),
            title = { Text("重命名路书", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.renameRide(target, text)
                    renameTarget = null
                }) { Text("保存", color = Color(0xFFF59E0B)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("取消", color = Color(0xFF94A3B8))
                }
            }
        )
    }
}

@Composable
private fun LiveStatusCapsule(runtime: TrackingRuntimeState) {
    val pulseTransition = rememberInfiniteTransition(label = "statusPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotAlpha"
    )

    val nowMs = System.currentTimeMillis()
    val recentRejection = (nowMs - runtime.lastRejectedAtMs) in 0..90_000L

    val (dotColor, shouldPulse, statusText) = when {
        !runtime.isServiceRunning ->
            Triple(Color(0xFF64748B), false, "MotoTrace  ·  待机关闭")

        runtime.phase == RideStateMachine.Phase.RECORDING ->
            Triple(
                Color(0xFF10B981),
                true,
                "骑行记录  ${String.format("%.1f", runtime.liveDistanceMeters / 1000.0)} km"
            )

        runtime.phase == RideStateMachine.Phase.PAUSED ->
            Triple(
                Color(0xFFF59E0B),
                false,
                "驻车暂停  ${String.format("%.1f", runtime.liveDistanceMeters / 1000.0)} km"
            )

        runtime.phase == RideStateMachine.Phase.CANDIDATE ->
            Triple(
                Color(0xFFF59E0B),
                true,
                "姿态校验  ${runtime.lastSpeedKmh.toInt()} km/h"
            )

        recentRejection -> {
            val rejectLabel = when (runtime.lastRejectedTransport) {
                DetectedTransport.HIGH_SPEED_RAIL -> "已过滤轨道交通"
                DetectedTransport.CAR_OR_BUS, DetectedTransport.HANDHELD_PASSENGER -> "已过滤四轮乘车"
                else -> "无感监测中"
            }
            Triple(Color(0xFF38BDF8), false, rejectLabel)
        }

        else -> {
            val sub = if (runtime.isSelectedHeadsetConnected) "无感监测  ·  耳机已连" else "无感监测中"
            Triple(Color(0xFF38BDF8), true, sub)
        }
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = Color(0xD90B101C),
        border = BorderStroke(1.dp, Color(0x1FFFFFFF)),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .alpha(if (shouldPulse) pulseAlpha else 1f)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = statusText,
                style = TabularStyle,
                color = Color(0xFFF8FAFC),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun GlassCircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color(0xD90B101C),
        border = BorderStroke(1.dp, Color(0x1FFFFFFF)),
        shadowElevation = 6.dp,
        modifier = Modifier.size(40.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = Color(0xFFF1F5F9),
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun ObsidianBottomDock(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    runtime: TrackingRuntimeState,
    rides: List<RideEntity>,
    allPhotos: List<RidePhotoEntity>,
    filteredPhotoCount: Int,
    selectedRide: RideEntity?,
    heroKm: Double,
    heroMaxAlt: Double,
    onSelectRide: (Long?) -> Unit,
    onOpenHeroPhotos: () -> Unit,
    onTogglePassiveStandby: () -> Unit,
    onManualStart: () -> Unit,
    onFinishRide: () -> Unit,
    onOpenRidePhotos: (List<RidePhotoEntity>, Long) -> Unit,
    onRescanPhotos: (Long) -> Unit,
    onRenameRide: (RideEntity) -> Unit,
    onExportGpx: (Long) -> Unit,
    onExportBlogJson: (Long) -> Unit,
    onMergePrevious: (Long) -> Unit,
    onDeleteRide: (Long) -> Unit
) {
    val isRecordingOrPaused = runtime.phase == RideStateMachine.Phase.RECORDING ||
        runtime.phase == RideStateMachine.Phase.PAUSED

    Surface(
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        color = Color(0xF20B101B),
        border = BorderStroke(1.dp, Color(0x1AFFFFFF)),
        shadowElevation = 18.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(top = 10.dp, bottom = 14.dp)
        ) {
            // Drag / Tap Handle Area
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(expanded) {
                        var dragSum = 0f
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount -> dragSum += dragAmount },
                            onDragEnd = {
                                if (dragSum < -28f && !expanded) onToggleExpanded()
                                else if (dragSum > 28f && expanded) onToggleExpanded()
                            }
                        )
                    }
                    .clickable(onClick = onToggleExpanded),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF334155))
                )

                Spacer(Modifier.height(12.dp))

                // Scope Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = when {
                                isRecordingOrPaused -> "当前骑行"
                                selectedRide != null -> selectedRide.title
                                else -> "摩旅总览"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFF8FAFC),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (selectedRide != null && !isRecordingOrPaused) {
                            Surface(
                                onClick = { onSelectRide(null) },
                                shape = RoundedCornerShape(50),
                                color = Color(0x1FFFFFFF)
                            ) {
                                Text(
                                    text = "全部",
                                    fontSize = 11.sp,
                                    color = Color(0xFFCBD5E1),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "路书 ${rides.size}",
                            style = TabularStyle,
                            fontSize = 12.5.sp,
                            color = Color(0xFF94A3B8)
                        )
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                            contentDescription = null,
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 3-Column Precision Telemetry Readout
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TelemetryMetricCell(
                    value = String.format("%.1f", heroKm),
                    unit = "KM",
                    label = if (selectedRide != null || isRecordingOrPaused) "本段里程" else "累计里程",
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(30.dp)
                        .background(Color(0x1AFFFFFF))
                )
                TelemetryMetricCell(
                    value = heroMaxAlt.toInt().toString(),
                    unit = "M",
                    label = "最高海拔",
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 16.dp)
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(30.dp)
                        .background(Color(0x1AFFFFFF))
                )
                TelemetryMetricCell(
                    value = filteredPhotoCount.toString(),
                    unit = "张",
                    label = "沿途实拍",
                    accentValue = filteredPhotoCount > 0,
                    onClick = onOpenHeroPhotos,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 16.dp)
                )
            }

            Spacer(Modifier.height(16.dp))

            // Primary Action Control Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isRecordingOrPaused) {
                    Button(
                        onClick = onFinishRide,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFF59E0B),
                            contentColor = Color(0xFF0A0E17)
                        ),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.StopCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("结束骑行并归档", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                } else {
                    val activeStandby = runtime.isServiceRunning
                    Surface(
                        onClick = onTogglePassiveStandby,
                        shape = RoundedCornerShape(14.dp),
                        color = if (activeStandby) Color(0x1F38BDF8) else Color(0xFFF59E0B),
                        border = if (activeStandby) BorderStroke(1.dp, Color(0x5938BDF8)) else null,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        ) {
                            Icon(
                                imageVector = if (activeStandby) Icons.Rounded.Radar else Icons.Rounded.PowerSettingsNew,
                                contentDescription = null,
                                tint = if (activeStandby) Color(0xFF38BDF8) else Color(0xFF0A0E17),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (activeStandby) "无感监测已开启 · 点击关闭" else "开启无感骑行监测",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (activeStandby) Color(0xFFE0F2FE) else Color(0xFF0A0E17)
                            )
                        }
                    }

                    Surface(
                        onClick = onManualStart,
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF161F30),
                        border = BorderStroke(1.dp, Color(0x1FFFFFFF)),
                        modifier = Modifier.height(46.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color(0xFFF8FAFC),
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "手动开录",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFFF8FAFC)
                            )
                        }
                    }
                }
            }

            // Expandable Expedition List Drawer
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                ) {
                    HorizontalDivider(color = Color(0x17FFFFFF))
                    Spacer(Modifier.height(12.dp))

                    if (rides.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 12.dp)
                        ) {
                            item {
                                RouteFilterPill(
                                    label = "全部版图",
                                    selected = selectedRide == null,
                                    onClick = { onSelectRide(null) }
                                )
                            }
                            items(rides, key = { it.id }) { ride ->
                                RouteFilterPill(
                                    label = ride.title,
                                    selected = selectedRide?.id == ride.id,
                                    onClick = { onSelectRide(ride.id) }
                                )
                            }
                        }
                    }

                    if (rides.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Route,
                                    contentDescription = null,
                                    tint = Color(0xFF475569),
                                    modifier = Modifier.size(28.dp)
                                )
                                Text(
                                    text = "骑车出发即自动生成轨迹与沿途相册",
                                    fontSize = 13.sp,
                                    color = Color(0xFF64748B)
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 310.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(rides, key = { it.id }) { ride ->
                                val ridePhotos = remember(allPhotos, ride.id) {
                                    allPhotos.filter { it.rideId == ride.id }
                                }
                                ExpeditionRowCard(
                                    ride = ride,
                                    photos = ridePhotos,
                                    isSelected = selectedRide?.id == ride.id,
                                    onSelect = { onSelectRide(ride.id) },
                                    onOpenPhotos = { onOpenRidePhotos(ridePhotos, ride.id) },
                                    onRescanPhotos = { onRescanPhotos(ride.id) },
                                    onRename = { onRenameRide(ride) },
                                    onExportGpx = { onExportGpx(ride.id) },
                                    onExportBlogJson = { onExportBlogJson(ride.id) },
                                    onMergePrevious = { onMergePrevious(ride.id) },
                                    onDelete = { onDeleteRide(ride.id) }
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
private fun TelemetryMetricCell(
    value: String,
    unit: String,
    label: String,
    accentValue: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val clickableMod = if (onClick != null) modifier.clickable(onClick = onClick) else modifier
    Column(modifier = clickableMod) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = TabularStyle,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                color = if (accentValue) Color(0xFFF59E0B) else Color(0xFFF8FAFC)
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = unit,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFF64748B),
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
        Text(
            text = label,
            fontSize = 11.sp,
            color = Color(0xFF94A3B8)
        )
    }
}

@Composable
private fun RouteFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) Color(0x26F59E0B) else Color(0xFF141C2B),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) Color(0x80F59E0B) else Color(0x14FFFFFF)
        )
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Color(0xFFF59E0B) else Color(0xFFCBD5E1),
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun ExpeditionRowCard(
    ride: RideEntity,
    photos: List<RidePhotoEntity>,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onOpenPhotos: () -> Unit,
    onRescanPhotos: () -> Unit,
    onRename: () -> Unit,
    onExportGpx: () -> Unit,
    onExportBlogJson: () -> Unit,
    onMergePrevious: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val durationMin = ((ride.endTimeMs - ride.startTimeMs).coerceAtLeast(0L) / 60_000L).toInt()
    val durLabel = if (durationMin >= 60) "${durationMin / 60}h ${durationMin % 60}m" else "${durationMin}m"

    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) Color(0xFF162033) else Color(0xFF121927),
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) Color(0x73F59E0B) else Color(0x12FFFFFF)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = ride.title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFF8FAFC),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val altPart = if (ride.maxAltitudeM > 1.0) "  ·  ${ride.maxAltitudeM.toInt()}m" else ""
                Text(
                    text = "${cardDateFmt.format(Instant.ofEpochMilli(ride.startTimeMs))}  ·  $durLabel$altPart",
                    style = TabularStyle,
                    fontSize = 11.5.sp,
                    color = Color(0xFF94A3B8)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Overlapping mini photo stack if ride has pinned photos
                if (photos.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenPhotos)
                            .padding(2.dp),
                        horizontalArrangement = Arrangement.spacedBy((-8).dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        photos.take(3).forEach { ph ->
                            AsyncImage(
                                model = ph.contentUri,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(1.dp, Color(0xFF0B101B), RoundedCornerShape(6.dp))
                            )
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format("%.1f km", ride.distanceMeters / 1000.0),
                        style = TabularStyle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF59E0B)
                    )
                    if (ride.status != "FINISHED") {
                        Text(
                            text = if (ride.status == "RECORDING") "记录中" else "暂停",
                            fontSize = 10.5.sp,
                            color = Color(0xFF10B981)
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = "操作",
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = Color(0xFF161F30)
                    ) {
                        DropdownMenuItem(
                            text = { Text("扫描沿途照片", fontSize = 13.sp) },
                            onClick = { menuExpanded = false; onRescanPhotos() }
                        )
                        DropdownMenuItem(
                            text = { Text("重命名", fontSize = 13.sp) },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("导出 GPX 轨迹", fontSize = 13.sp) },
                            onClick = { menuExpanded = false; onExportGpx() }
                        )
                        DropdownMenuItem(
                            text = { Text("导出博客 JSON", fontSize = 13.sp) },
                            onClick = { menuExpanded = false; onExportBlogJson() }
                        )
                        DropdownMenuItem(
                            text = { Text("合并至上一段", fontSize = 13.sp) },
                            onClick = { menuExpanded = false; onMergePrevious() }
                        )
                        HorizontalDivider(color = Color(0x1AFFFFFF))
                        DropdownMenuItem(
                            text = { Text("删除记录", fontSize = 13.sp, color = Color(0xFFFB7185)) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                    }
                }
            }
        }
    }
}
