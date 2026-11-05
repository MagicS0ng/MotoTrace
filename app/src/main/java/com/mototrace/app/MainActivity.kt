package com.mototrace.app

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.service.PassiveTrackingService
import com.mototrace.app.ui.MainViewModel
import com.mototrace.app.ui.MotoMapView
import com.mototrace.app.ui.PhotoLightboxDialog
import com.mototrace.app.ui.SettingsSheet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val MotoDarkColorScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF0B1120),
    surface = Color(0xFF0F172A),
    background = Color(0xFF0B1120),
    onSurface = Color(0xFFF8FAFC),
    onBackground = Color(0xFFF8FAFC)
)

private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    .withZone(ZoneId.systemDefault())

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = MotoDarkColorScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MotoTraceMainScreen()
                }
            }
        }
    }
}

@Composable
private fun MotoTraceMainScreen(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val runtime by vm.runtimeState.collectAsStateWithLifecycle()
    val tileConfig by vm.tileConfig.collectAsStateWithLifecycle()
    val rides by vm.rides.collectAsStateWithLifecycle()
    val allPoints by vm.allTrackPoints.collectAsStateWithLifecycle()
    val allPhotos by vm.allPhotos.collectAsStateWithLifecycle()
    val selectedRideId by vm.selectedRideId.collectAsStateWithLifecycle()

    var permSnapshot by remember { mutableStateOf(PermissionCompatHelper.inspect(context)) }
    var showPhotosOnMap by remember { mutableStateOf(true) }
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

    val filteredPointsByRide = remember(allPoints, selectedRideId) {
        val grouped = allPoints.groupBy { it.rideId }
        if (selectedRideId == null) {
            grouped.values.toList()
        } else {
            listOfNotNull(grouped[selectedRideId])
        }
    }

    val filteredPhotos = remember(allPhotos, selectedRideId) {
        if (selectedRideId == null) allPhotos else allPhotos.filter { it.rideId == selectedRideId }
    }

    val totalKm = remember(rides) { rides.sumOf { it.distanceMeters } / 1000.0 }
    val maxAlt = remember(rides) { rides.maxOfOrNull { it.maxAltitudeM } ?: 0.0 }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Header + Settings Icon
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("🏍️ MotoTrace", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "顺风车被动轨迹 · 随手拍相册自动钉图",
                        fontSize = 12.5.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
                OutlinedButton(onClick = { showSettings = true }) {
                    Text("⚙️ 图源/保活", fontSize = 12.5.sp)
                }
            }
        }

        // 2. Permission Banner (if missing Fine Location or Media Location)
        if (!permSnapshot.canTrackPassively || !permSnapshot.canScanGalleryWithGps) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val tip = when {
                            permSnapshot.hasCoarseOnly -> "⚠️ 当前仅授予「大致位置」，请升级为「精确位置」才能对齐公路轨迹。"
                            permSnapshot.hasPartialMediaOnly -> "ℹ️ 当前为 Android 14+ 部分照片访问模式，建议授予全部照片访问以便骑行后自动挂图。"
                            else -> "需要授予「精确定位」与「相册原图位置读取」权限，以零耗电旁听导航并自动挂载沿途实拍。"
                        }
                        Text(tip, fontSize = 12.5.sp, color = Color(0xFFFDE68A))
                        Button(
                            onClick = {
                                permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                            }
                        ) {
                            Text("授权并开启顺风车监听")
                        }
                    }
                }
            }
        }

        // 3. Passive Tracking Cockpit Control Card
        item {
            PassiveControlCard(
                runtimeRunning = runtime.isServiceRunning,
                phase = runtime.phase,
                liveKm = runtime.liveDistanceMeters / 1000.0,
                candidateM = runtime.candidateMeters,
                candidateMotoHits = runtime.candidateMotoHits,
                requiredMotoHits = runtime.requiredMotoHits,
                lastSpeedKmh = runtime.lastSpeedKmh,
                onStartListening = {
                    permSnapshot = PermissionCompatHelper.inspect(context)
                    if (!permSnapshot.canTrackPassively) {
                        permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                    } else {
                        PassiveTrackingService.startListening(context, forceStartRide = false)
                    }
                },
                onForceStartRide = {
                    permSnapshot = PermissionCompatHelper.inspect(context)
                    if (!permSnapshot.canTrackPassively) {
                        permLauncher.launch(PermissionCompatHelper.requiredPermissionsForCurrentSdk())
                    } else {
                        PassiveTrackingService.startListening(context, forceStartRide = true)
                    }
                },
                onFinishRide = { PassiveTrackingService.finishCurrentRide(context) },
                onStopService = { PassiveTrackingService.stopService(context) }
            )
        }

        // 4. Summary Metrics Grid
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricBox(
                    value = String.format("%.1f", totalKm),
                    unit = "km",
                    label = "累计里程",
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    value = rides.size.toString(),
                    unit = "段",
                    label = "骑行路书",
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    value = maxAlt.toInt().toString(),
                    unit = "m",
                    label = "最高海拔",
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    value = allPhotos.size.toString(),
                    unit = "张",
                    label = "沿途实拍",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 5. Ride Filter Pills
        if (rides.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = selectedRideId == null,
                            onClick = {
                                focusTarget = null
                                vm.selectRide(null)
                                fitTrigger++
                            },
                            label = { Text("🗺️ 全部版图") }
                        )
                    }
                    items(rides, key = { it.id }) { ride ->
                        FilterChip(
                            selected = selectedRideId == ride.id,
                            onClick = {
                                focusTarget = null
                                vm.selectRide(ride.id)
                                fitTrigger++
                            },
                            label = { Text(ride.title) }
                        )
                    }
                }
            }
        }

        // 6. Interactive Map Box + Floating Controls
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0F172A))
            ) {
                MotoMapView(
                    trackSegments = filteredPointsByRide,
                    photos = filteredPhotos,
                    showPhotos = showPhotosOnMap,
                    tileConfig = tileConfig,
                    focusTarget = focusTarget,
                    fitTrigger = fitTrigger,
                    onClusterClick = { items -> lightboxPhotos = items },
                    modifier = Modifier.fillMaxSize()
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            focusTarget = null
                            fitTrigger++
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("重置视野", fontSize = 11.5.sp)
                    }
                    FilledTonalButton(
                        onClick = { showPhotosOnMap = !showPhotosOnMap },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            if (showPhotosOnMap) "📷 相册 (${filteredPhotos.size})" else "📷 已隐藏",
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        }

        // 7. Recorded Rides List
        item {
            Text("摩旅行程记录", fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }

        if (rides.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = "暂无骑行记录。点击上方「开启顺风车待机」，然后像平时一样打开高德或百度地图骑车导航，骑行满 500 米即自动建档，途中用系统相机拍的照片会自动钉在地图上！",
                        modifier = Modifier.padding(16.dp),
                        fontSize = 13.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
        } else {
            items(rides, key = { it.id }) { ride ->
                val ridePhotos = remember(allPhotos, ride.id) {
                    allPhotos.filter { it.rideId == ride.id }
                }
                RideCardItem(
                    ride = ride,
                    onSelect = {
                        focusTarget = null
                        vm.selectRide(ride.id)
                        fitTrigger++
                    },
                    onOpenPhotos = {
                        if (ridePhotos.isNotEmpty()) {
                            lightboxPhotos = ridePhotos
                        } else {
                            vm.rescanPhotosForRide(ride.id)
                        }
                    },
                    onRescanPhotos = { vm.rescanPhotosForRide(ride.id) },
                    onRename = { renameTarget = ride },
                    onExportGpx = { vm.exportGpx(ride.id) },
                    onExportBlogJson = { vm.exportBlogJson(ride.id) },
                    onMergePrevious = { vm.mergeWithPreviousRide(ride.id) },
                    onDelete = { vm.deleteRide(ride.id) }
                )
            }
        }
    }

    // Lightbox Modal
    lightboxPhotos?.let { list ->
        PhotoLightboxDialog(
            photos = list,
            onLocateOnMap = { photo ->
                lightboxPhotos = null
                focusTarget = photo.lat to photo.lon
                fitTrigger++
            },
            onDismiss = { lightboxPhotos = null }
        )
    }

    // Settings Sheet
    if (showSettings) {
        SettingsSheet(
            currentConfig = tileConfig,
            onSaveConfig = { vm.updateMapConfig(it) },
            onDismiss = { showSettings = false }
        )
    }

    // Rename Dialog
    renameTarget?.let { target ->
        var text by remember(target) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名摩旅行程") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.renameRide(target, text)
                    renameTarget = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun PassiveControlCard(
    runtimeRunning: Boolean,
    phase: RideStateMachine.Phase,
    liveKm: Double,
    candidateM: Double,
    candidateMotoHits: Int,
    requiredMotoHits: Int,
    lastSpeedKmh: Float,
    onStartListening: () -> Unit,
    onForceStartRide: () -> Unit,
    onFinishRide: () -> Unit,
    onStopService: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val spdLabel = if (lastSpeedKmh > 0.5f) " · 当前 ${lastSpeedKmh.toInt()} km/h" else ""
            val (badge, desc) = when {
                !runtimeRunning -> "⚪ 未启动监听" to "开启后零耗电旁听高德/百度导航定位，出发满 500m 且符合摩托速度特征自动记录"
                phase == RideStateMachine.Phase.IDLE -> "🔵 顺风车待机中$spdLabel" to "静默旁听定位流 · 需同时满足位移 >=500m 与摩托巡航特征 (>28km/h)，自动过滤步行与单车"
                phase == RideStateMachine.Phase.CANDIDATE -> "🟡 正在识别出行方式 (${candidateM.toInt()}/500m · 摩托特征 $candidateMotoHits/$requiredMotoHits)" to "已缓存出发起点$spdLabel · 通勤单车 (<28km/h) 将保持拦截不误建档"
                phase == RideStateMachine.Phase.RECORDING -> "🟢 正在记录骑行 (${String.format("%.2f", liveKm)} km)" to "随手用系统相机拍照将自动钉在当前路线上"
                else -> "⏸️ 驻车休整暂停 (${String.format("%.2f", liveKm)} km)" to "拧油门继续走自动恢复 · 连续静止满 40 分钟自动封存归档"
            }

            Text(badge, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color(0xFF38BDF8))
            Text(desc, fontSize = 12.sp, color = Color(0xFF94A3B8))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!runtimeRunning) {
                    Button(onClick = onStartListening) {
                        Text("开启顺风车待机")
                    }
                    OutlinedButton(onClick = onForceStartRide) {
                        Text("立即手动开录")
                    }
                } else {
                    if (phase == RideStateMachine.Phase.RECORDING || phase == RideStateMachine.Phase.PAUSED) {
                        Button(onClick = onFinishRide) {
                            Text("结束并封存成书")
                        }
                    } else {
                        OutlinedButton(onClick = onForceStartRide) {
                            Text("立即手动开录")
                        }
                    }
                    TextButton(onClick = onStopService) {
                        Text("关闭监听", color = Color(0xFF94A3B8))
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricBox(
    value: String,
    unit: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Spacer(Modifier.width(2.dp))
                Text(unit, fontSize = 11.sp, color = Color(0xFF94A3B8))
            }
            Text(label, fontSize = 11.sp, color = Color(0xFF64748B))
        }
    }
}

@Composable
private fun RideCardItem(
    ride: RideEntity,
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

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() },
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(ride.title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "📅 ${dateFmt.format(Instant.ofEpochMilli(ride.startTimeMs))} · ⛰️ 最高 ${ride.maxAltitudeM.toInt()} m",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SuggestionChip(
                        onClick = onOpenPhotos,
                        label = { Text("📷 ${ride.photoCount} 张实拍", fontSize = 11.5.sp) }
                    )
                    TextButton(onClick = { menuExpanded = true }) {
                        Text("更多操作 ▾", fontSize = 12.sp)
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("🔄 重新扫描时间窗相册") },
                            onClick = { menuExpanded = false; onRescanPhotos() }
                        )
                        DropdownMenuItem(
                            text = { Text("✏️ 重命名行程") },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("📤 导出标准 GPX 轨迹") },
                            onClick = { menuExpanded = false; onExportGpx() }
                        )
                        DropdownMenuItem(
                            text = { Text("🌐 导出静态博客 JSON") },
                            onClick = { menuExpanded = false; onExportBlogJson() }
                        )
                        DropdownMenuItem(
                            text = { Text("🔗 合并至上一段行程") },
                            onClick = { menuExpanded = false; onMergePrevious() }
                        )
                        DropdownMenuItem(
                            text = { Text("🗑️ 删除行程", color = Color(0xFFFB7185)) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    String.format("%.1f km", ride.distanceMeters / 1000.0),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp,
                    color = Color(0xFF38BDF8)
                )
                Text(
                    when (ride.status) {
                        "RECORDING" -> "🟢 记录中"
                        "PAUSED" -> "⏸️ 暂停中"
                        else -> "✅ 已归档"
                    },
                    fontSize = 11.sp,
                    color = Color(0xFF94A3B8)
                )
            }
        }
    }
}
