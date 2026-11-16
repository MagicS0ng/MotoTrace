package com.mototrace.app.ui

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mototrace.app.MotoTraceApp
import com.mototrace.app.R
import com.mototrace.app.compat.BluetoothHeadsetHelper
import com.mototrace.app.compat.DiagnosticLogManager
import com.mototrace.app.compat.LiveNotificationHelper
import com.mototrace.app.compat.MediaPlaybackMonitor
import com.mototrace.app.compat.NavigationKeepAliveDetector
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.compat.RomKeepAliveHelper
import com.mototrace.app.compat.SelectableBtDevice
import com.mototrace.app.compat.StorageMaintenanceHelper
import com.mototrace.app.data.AppThemeMode
import com.mototrace.app.data.BuiltinMapPreset
import com.mototrace.app.data.MapTileConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(
    currentConfig: MapTileConfig,
    onSaveConfig: (MapTileConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val palette = MotoTheme.palette
    val haptics = rememberMotoHaptics()
    val app = remember { context.applicationContext as MotoTraceApp }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var themeMode by remember(currentConfig) { mutableStateOf(currentConfig.themeMode) }
    var presetId by remember(currentConfig) { mutableStateOf(currentConfig.presetId) }
    var customUrl by remember(currentConfig) { mutableStateOf(currentConfig.customUrlTemplate) }
    var useGcj02 by remember(currentConfig) { mutableStateOf(currentConfig.useGcj02Offset) }
    var activeBoost by remember(currentConfig) { mutableStateOf(currentConfig.activeGpsBoost) }
    var btAssist by remember(currentConfig) { mutableStateOf(currentConfig.enableBluetoothAssist) }
    var selectedHeadsetKeys by remember(currentConfig) { mutableStateOf(currentConfig.selectedHeadsetKeys) }
    var navKeepAliveAssist by remember(currentConfig) { mutableStateOf(currentConfig.enableNavKeepAliveAssist) }
    var musicMemory by remember(currentConfig) { mutableStateOf(currentConfig.enableMusicMemory) }

    var hasBtPerm by remember { mutableStateOf(BluetoothHeadsetHelper.hasBluetoothConnectPermission(context)) }
    var pairedDevices by remember { mutableStateOf(app.bluetoothHelper.listSystemBluetoothDevices()) }
    var btDropdownExpanded by remember { mutableStateOf(false) }
    var suspectDevicePendingConfirm by remember { mutableStateOf<SelectableBtDevice?>(null) }
    var hasUsagePerm by remember { mutableStateOf(NavigationKeepAliveDetector.hasUsageStatsPermission(context)) }
    var hasMediaPerm by remember { mutableStateOf(MediaPlaybackMonitor.hasMediaSessionPermission(context)) }
    var ignoringBattery by remember { mutableStateOf(RomKeepAliveHelper.isIgnoringBatteryOptimizations(context)) }
    var hasNotifRuntimePerm by remember { mutableStateOf(PermissionCompatHelper.inspect(context).hasNotifications) }
    var areNotifsEnabled by remember { mutableStateOf(LiveNotificationHelper.areAppNotificationsEnabled(context)) }
    var canPostLive by remember { mutableStateOf(LiveNotificationHelper.canPostPromotedLiveUpdates(context)) }
    var mapCacheBytes by remember { mutableLongStateOf(0L) }
    var isClearingCache by remember { mutableStateOf(false) }
    var diagLogBytes by remember { mutableLongStateOf(0L) }
    var isExportingLogs by remember { mutableStateOf(false) }

    LaunchedEffect(isClearingCache) {
        if (!isClearingCache) {
            mapCacheBytes = withContext(Dispatchers.IO) {
                StorageMaintenanceHelper.computeMapCacheBytes(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        diagLogBytes = DiagnosticLogManager.computeLogBytes(context)
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasBtPerm = BluetoothHeadsetHelper.hasBluetoothConnectPermission(context)
                pairedDevices = app.bluetoothHelper.listSystemBluetoothDevices()
                hasUsagePerm = NavigationKeepAliveDetector.hasUsageStatsPermission(context)
                hasMediaPerm = MediaPlaybackMonitor.hasMediaSessionPermission(context)
                ignoringBattery = RomKeepAliveHelper.isIgnoringBatteryOptimizations(context)
                hasNotifRuntimePerm = PermissionCompatHelper.inspect(context).hasNotifications
                areNotifsEnabled = LiveNotificationHelper.areAppNotificationsEnabled(context)
                canPostLive = LiveNotificationHelper.canPostPromotedLiveUpdates(context)
                scope.launch {
                    diagLogBytes = DiagnosticLogManager.computeLogBytes(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifRuntimePerm = PermissionCompatHelper.inspect(context).hasNotifications
        areNotifsEnabled = LiveNotificationHelper.areAppNotificationsEnabled(context)
        canPostLive = LiveNotificationHelper.canPostPromotedLiveUpdates(context)
        if (!granted || !canPostLive) {
            LiveNotificationHelper.openLiveUpdateSettings(context)
        }
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasBtPerm = granted
        val refreshed = app.bluetoothHelper.listSystemBluetoothDevices()
        pairedDevices = refreshed
        if (granted && selectedHeadsetKeys.isEmpty() && refreshed.isNotEmpty()) {
            btDropdownExpanded = true
        }
    }

    fun persistNow(
        newTheme: AppThemeMode = themeMode,
        newPreset: String = presetId,
        newCustom: String = customUrl,
        newGcj: Boolean = useGcj02,
        newBoost: Boolean = activeBoost,
        newBtAssist: Boolean = btAssist,
        newHeadsetKeys: Set<String> = selectedHeadsetKeys,
        newNavAssist: Boolean = navKeepAliveAssist,
        newMusicMemory: Boolean = musicMemory
    ) {
        onSaveConfig(
            MapTileConfig(
                themeMode = newTheme,
                presetId = newPreset,
                customUrlTemplate = newCustom,
                useGcj02Offset = newGcj,
                activeGpsBoost = newBoost,
                enableBluetoothAssist = newBtAssist,
                selectedHeadsetKeys = newHeadsetKeys,
                enableNavKeepAliveAssist = newNavAssist,
                enableMusicMemory = newMusicMemory
            )
        )
    }

    fun applyToggleDevice(dev: SelectableBtDevice) {
        val updated = if (dev.key in selectedHeadsetKeys) {
            selectedHeadsetKeys - dev.key
        } else {
            selectedHeadsetKeys + dev.key
        }
        selectedHeadsetKeys = updated
        persistNow(newHeadsetKeys = updated)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.sheetSurface,
        contentColor = palette.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.dragHandle)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "设置",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(palette.pillSurface)
                        .tactileClickable(haptic = HapticKind.TICK, onClick = onDismiss)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("完成", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                }
            }

            // 1. Appearance Mode Selector (System / Light / Dark)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.cardSurface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("外观主题", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = palette.textSecondary)

                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .clip(RoundedCornerShape(50))
                            .background(palette.sheetSurface)
                            .padding(4.dp)
                    ) {
                        val segmentWidth = maxWidth / AppThemeMode.entries.size
                        val activeIdx = AppThemeMode.entries.indexOf(themeMode).coerceAtLeast(0)
                        val indicatorOffset by animateDpAsState(
                            targetValue = segmentWidth * activeIdx,
                            animationSpec = spring(
                                dampingRatio = 0.8f,
                                stiffness = Spring.StiffnessMedium
                            ),
                            label = "themePillSlide"
                        )

                        Box(
                            modifier = Modifier
                                .offset(x = indicatorOffset)
                                .width(segmentWidth)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(50))
                                .background(palette.cardElevated)
                        )

                        Row(modifier = Modifier.fillMaxSize()) {
                            AppThemeMode.entries.forEach { mode ->
                                val selected = themeMode == mode
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .tactileClickable(
                                            pressedScale = 0.97f,
                                            haptic = HapticKind.TICK
                                        ) {
                                            themeMode = mode
                                            persistNow(newTheme = mode)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = mode.label,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) palette.textPrimary else palette.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Visual Base-Map Swatches
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.cardSurface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("地图样式", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = palette.textSecondary)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BuiltinMapPreset.quickStyles.forEach { preset ->
                            val selected = presetId == preset.id
                            MapSwatchCard(
                                preset = preset,
                                selected = selected,
                                onClick = {
                                    presetId = preset.id
                                    useGcj02 = preset.defaultGcj02
                                    persistNow(newPreset = preset.id, newGcj = preset.defaultGcj02)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Secondary Vector / China Detail / Custom Tile Chips
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BuiltinMapPreset.additionalStyles.forEach { preset ->
                            val selected = presetId == preset.id
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (selected) palette.accentSoft else palette.sheetSurface)
                                    .then(
                                        if (selected) Modifier.border(1.dp, palette.accent, RoundedCornerShape(50))
                                        else Modifier
                                    )
                                    .tactileClickable(haptic = HapticKind.CLICK) {
                                        presetId = preset.id
                                        if (preset != BuiltinMapPreset.CUSTOM_BYOK) {
                                            useGcj02 = preset.defaultGcj02
                                            persistNow(newPreset = preset.id, newGcj = preset.defaultGcj02)
                                        } else {
                                            persistNow(newPreset = preset.id)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = preset.shortTitle,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) palette.accent else palette.textSecondary
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = presetId == BuiltinMapPreset.CUSTOM_BYOK.id) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.sheetSurface)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            MotoTextField(
                                value = customUrl,
                                onValueChange = {
                                    customUrl = it
                                    persistNow(newCustom = it)
                                },
                                label = "自定义矢量 style.json 或 {z}/{x}/{y} 瓦片地址",
                                placeholder = "https://.../style.json 或 .../tile/{z}/{x}/{y}.png",
                                singleLine = false,
                                maxLines = 2,
                                containerColor = palette.cardSurface,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("使用国内 GCJ-02 坐标校准", fontSize = 13.sp, color = palette.textPrimary)
                                MotoSwitch(
                                    checked = useGcj02,
                                    onCheckedChange = {
                                        useGcj02 = it
                                        persistNow(newGcj = it)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 3. Auto-Record Preferences (100% Plain Human Copywriting)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.cardSurface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("自动记录偏好", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = palette.textSecondary)

                    // Row A: Exclusive Bluetooth Headset Gating
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.settings_bt_exclusive_title),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = stringResource(
                                    if (btAssist) R.string.settings_bt_exclusive_sub_on
                                    else R.string.settings_bt_exclusive_sub_off
                                ),
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }
                        MotoSwitch(
                            checked = btAssist,
                            onCheckedChange = { enabled ->
                                btAssist = enabled
                                if (!enabled) {
                                    btDropdownExpanded = false
                                } else if (hasBtPerm && pairedDevices.isNotEmpty() && selectedHeadsetKeys.isEmpty()) {
                                    btDropdownExpanded = true
                                }
                                persistNow(newBtAssist = enabled)
                            }
                        )
                    }

                    AnimatedVisibility(visible = btAssist) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!hasBtPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(palette.sheetSurface)
                                        .border(1.dp, palette.divider, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "授权后可勾选已配对的头盔蓝牙耳机",
                                        fontSize = 12.sp,
                                        color = palette.textSecondary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(palette.pillSurface)
                                            .tactileClickable(haptic = HapticKind.CLICK) {
                                                btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(Icons.Rounded.Bluetooth, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.textPrimary)
                                            Text("读取设备", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                        }
                                    }
                                }
                            } else if (pairedDevices.isEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(palette.sheetSurface)
                                        .border(1.dp, palette.divider, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (selectedHeadsetKeys.isNotEmpty()) Icons.Rounded.Headset else Icons.Rounded.Bluetooth,
                                        contentDescription = null,
                                        tint = if (selectedHeadsetKeys.isNotEmpty()) palette.accent else palette.textMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (selectedHeadsetKeys.isNotEmpty()) {
                                            "已记住 ${selectedHeadsetKeys.size} 台头盔耳机（开启系统蓝牙后可修改）"
                                        } else {
                                            "暂未发现已配对蓝牙设备，请先开启蓝牙并配对头盔耳机"
                                        },
                                        fontSize = 12.sp,
                                        color = if (selectedHeadsetKeys.isNotEmpty()) palette.textSecondary else palette.textMuted
                                    )
                                }
                            } else {
                                BtHeadsetDropdownSelector(
                                    pairedDevices = pairedDevices,
                                    selectedKeys = selectedHeadsetKeys,
                                    expanded = btDropdownExpanded,
                                    onExpandedChange = { btDropdownExpanded = it },
                                    onDeviceClick = { dev, isSelected ->
                                        if (!isSelected && !dev.isLikelyHeadset) {
                                            haptics.heavy()
                                            suspectDevicePendingConfirm = dev
                                        } else {
                                            applyToggleDevice(dev)
                                        }
                                    }
                                )
                                if (selectedHeadsetKeys.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.settings_bt_select_empty_hint),
                                        fontSize = 11.5.sp,
                                        color = palette.accent,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Passive-only detection rows: closed when exclusive Bluetooth mode is active
                    AnimatedVisibility(
                        visible = !btAssist,
                        enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                        exit = fadeOut(tween(140)) + shrinkVertically(tween(200))
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            HorizontalDivider(color = palette.divider)

                            // Row B: Navigation Shared Positioning
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text("跟随导航软件省电定位", fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                    Text(
                                        "开启地图导航时自动共享定位，零额外耗电",
                                        fontSize = 12.sp,
                                        color = palette.textSecondary
                                    )
                                }
                                MotoSwitch(
                                    checked = navKeepAliveAssist,
                                    onCheckedChange = {
                                        navKeepAliveAssist = it
                                        persistNow(newNavAssist = it)
                                    }
                                )
                            }

                            if (navKeepAliveAssist && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasUsagePerm) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(palette.sheetSurface)
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "若导航习惯全程静音，可授权增强后台识别",
                                        fontSize = 12.sp,
                                        color = palette.textSecondary,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(palette.pillSurface)
                                            .tactileClickable(haptic = HapticKind.CLICK) {
                                                NavigationKeepAliveDetector.openUsageAccessSettings(context)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 5.dp)
                                    ) {
                                        Text("去授权", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                    }
                                }
                            }

                            HorizontalDivider(color = palette.divider)

                            // Row C: Standalone GPS
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text("未开导航时也记录轨迹", fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                    Text(
                                        "日常熟路骑行自动唤醒定位，会略微增加耗电",
                                        fontSize = 12.sp,
                                        color = palette.textSecondary
                                    )
                                }
                                MotoSwitch(
                                    checked = activeBoost,
                                    onCheckedChange = {
                                        activeBoost = it
                                        persistNow(newBoost = it)
                                    }
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = palette.divider)

                    // Row D: In-Ride Soundtrack Memory
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("记录骑行途中听的歌", fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                            Text(
                                "自动记下播放满 20 秒的曲目，回顾轨迹与照片时还原当时旋律",
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }
                        MotoSwitch(
                            checked = musicMemory,
                            onCheckedChange = {
                                musicMemory = it
                                persistNow(newMusicMemory = it)
                            }
                        )
                    }

                    if (musicMemory && !hasMediaPerm) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.sheetSurface)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "授权读取系统媒体状态后，自动识别骑行时播放的音乐",
                                fontSize = 12.sp,
                                color = palette.textSecondary,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.pillSurface)
                                    .tactileClickable(haptic = HapticKind.CLICK) {
                                        MediaPlaybackMonitor.openMediaSessionPermissionSettings(context)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Text("去授权", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                            }
                        }
                    }
                }
            }

            // 4. Background Reliability, Live Updates & Storage Maintenance Card
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.cardSurface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.settings_live_notif_title),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = stringResource(
                                    when {
                                        !areNotifsEnabled -> R.string.settings_live_notif_need_perm_sub
                                        !canPostLive -> R.string.settings_live_notif_need_promo_sub
                                        else -> R.string.settings_live_notif_ready_sub
                                    }
                                ),
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }

                        if (canPostLive) {
                            Text(
                                text = stringResource(R.string.settings_status_enabled),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.statusReady,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .tactileClickable(haptic = HapticKind.TICK) {
                                        LiveNotificationHelper.openLiveUpdateSettings(context)
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.pillSurface)
                                    .tactileClickable(haptic = HapticKind.CLICK) {
                                        if (!hasNotifRuntimePerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            LiveNotificationHelper.openLiveUpdateSettings(context)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_action_enable),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }

                    if (canPostLive && LiveNotificationHelper.isLiveUpdateSupportedByPlatform()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.sheetSurface)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.settings_live_capsule_dev_hint),
                                fontSize = 11.5.sp,
                                color = palette.textSecondary,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.pillSurface)
                                    .tactileClickable(haptic = HapticKind.CLICK) {
                                        LiveNotificationHelper.openDeveloperOptions(context)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_action_open_dev_options),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = palette.divider)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "锁屏与后台运行权限",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = if (ignoringBattery) "已加入系统省电白名单，锁屏不会中断记录"
                                else "建议开启，避免手机锁屏后中断轨迹记录",
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }

                        if (ignoringBattery) {
                            Text(
                                text = "已开启 ✓",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.statusReady
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.pillSurface)
                                    .tactileClickable(haptic = HapticKind.CLICK) {
                                        RomKeepAliveHelper.requestIgnoreBatteryOptimizations(context)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text("去开启", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                            }
                        }
                    }

                    HorizontalDivider(color = palette.divider)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "地图瓦片缓存 · ${StorageMaintenanceHelper.formatSizeLabel(mapCacheBytes)}",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "自动滚动上限 20 MB，清理不影响任何骑行轨迹与照片",
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }

                        if (mapCacheBytes >= 64L * 1024L && !isClearingCache) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.pillSurface)
                                    .tactileClickable(haptic = HapticKind.CLICK) {
                                        isClearingCache = true
                                        StorageMaintenanceHelper.clearMapTileCache(context) {
                                            isClearingCache = false
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text("清理", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                            }
                        } else {
                            Text(
                                text = if (isClearingCache) "清理中…" else "很干净",
                                fontSize = 12.5.sp,
                                color = palette.textMuted
                            )
                        }
                    }

                    HorizontalDivider(color = palette.divider)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(
                                    R.string.settings_diag_log_title_fmt,
                                    DiagnosticLogManager.formatSizeLabel(diagLogBytes)
                                ),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = stringResource(R.string.settings_diag_log_sub),
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (diagLogBytes > 0L && !isExportingLogs) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(palette.sheetSurface)
                                        .tactileClickable(haptic = HapticKind.TICK) {
                                            scope.launch {
                                                DiagnosticLogManager.clearLogs(context)
                                                diagLogBytes = DiagnosticLogManager.computeLogBytes(context)
                                                Toast.makeText(
                                                    context,
                                                    context.getString(R.string.toast_diag_log_cleared),
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                        .padding(horizontal = 11.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_diag_action_clear),
                                        fontSize = 12.sp,
                                        color = palette.textSecondary
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.pillSurface)
                                    .tactileClickable(haptic = HapticKind.CLICK) {
                                        if (!isExportingLogs) {
                                            isExportingLogs = true
                                            scope.launch {
                                                val ok = DiagnosticLogManager.exportAndShare(context)
                                                diagLogBytes = DiagnosticLogManager.computeLogBytes(context)
                                                isExportingLogs = false
                                                if (!ok) {
                                                    Toast.makeText(
                                                        context,
                                                        context.getString(R.string.toast_diag_export_failed),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        if (isExportingLogs) R.string.settings_diag_action_exporting
                                        else R.string.settings_diag_action_export
                                    ),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Non-Headset Confirmation Dialog
    suspectDevicePendingConfirm?.let { suspect ->
        MotoModalDialog(
            title = stringResource(R.string.bt_suspect_dialog_title),
            confirmLabel = stringResource(R.string.bt_suspect_dialog_confirm),
            dismissLabel = stringResource(R.string.common_cancel),
            onConfirm = {
                applyToggleDevice(suspect)
                suspectDevicePendingConfirm = null
            },
            onDismiss = { suspectDevicePendingConfirm = null }
        ) {
            Text(
                text = stringResource(R.string.bt_suspect_dialog_message, suspect.displayName),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = palette.textSecondary
            )
        }
    }
}

@Composable
private fun MapSwatchCard(
    preset: BuiltinMapPreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = MotoTheme.palette
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(palette.sheetSurface)
            .then(
                if (selected) Modifier.border(2.dp, palette.accent, RoundedCornerShape(14.dp))
                else Modifier
            )
            .tactileClickable(pressedScale = 0.96f, haptic = HapticKind.CLICK, onClick = onClick)
            .padding(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(9.dp))
        ) {
            when (preset) {
                BuiltinMapPreset.CN_AUTO -> {
                    drawRect(Color(0xFF17181B), size = size.copy(width = size.width * 0.5f))
                    drawRect(
                        Color(0xFFECEAE4),
                        topLeft = Offset(size.width * 0.5f, 0f),
                        size = size.copy(width = size.width * 0.5f)
                    )
                }
                BuiltinMapPreset.CN_DARK_TELEMETRY -> drawRect(Color(0xFF17181B))
                BuiltinMapPreset.CN_FAST_ROAD -> drawRect(Color(0xFFECEAE4))
                else -> drawRect(Color(0xFF1B2B21))
            }

            val routePath = Path().apply {
                moveTo(size.width * 0.14f, size.height * 0.78f)
                quadraticTo(
                    size.width * 0.48f,
                    size.height * 0.22f,
                    size.width * 0.86f,
                    size.height * 0.28f
                )
            }
            drawPath(
                path = routePath,
                color = Color(0xFFF26B3A),
                style = Stroke(width = 6.5f, cap = StrokeCap.Round)
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = preset.shortTitle,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) palette.textPrimary else palette.textSecondary,
            maxLines = 1
        )
    }
}

/**
 * Compact collapsible dropdown / accordion selector for paired Bluetooth helmet headsets.
 * Occupies a single 1-line bar when collapsed, and unfolds into a bounded-height scrollable tray
 * with audio headsets prioritized above non-headset peripherals.
 */
@Composable
private fun BtHeadsetDropdownSelector(
    pairedDevices: List<SelectableBtDevice>,
    selectedKeys: Set<String>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onDeviceClick: (SelectableBtDevice, Boolean) -> Unit
) {
    val palette = MotoTheme.palette
    val dropdownScrollState = rememberScrollState()
    var showOtherDevices by remember { mutableStateOf(false) }

    // Snapshot selected keys only when opening so rows stay stationary under the finger while toggling
    var snapshotSelectedOnOpen by remember { mutableStateOf(selectedKeys) }
    LaunchedEffect(expanded) {
        if (expanded) {
            snapshotSelectedOnOpen = selectedKeys
        } else {
            showOtherDevices = false
            dropdownScrollState.scrollTo(0)
        }
    }

    val selectedDevices = remember(pairedDevices, selectedKeys) {
        pairedDevices.filter { it.key in selectedKeys }
    }
    val anySelectedConnected = remember(selectedDevices) {
        selectedDevices.any { it.isCurrentlyConnected }
    }
    val hasSelection = selectedDevices.isNotEmpty() || selectedKeys.isNotEmpty()

    val orderedDevices = remember(pairedDevices, snapshotSelectedOnOpen) {
        pairedDevices.sortedWith(
            compareByDescending<SelectableBtDevice> { it.key in snapshotSelectedOnOpen }
                .thenByDescending { it.isCurrentlyConnected }
                .thenByDescending { it.isLikelyHeadset }
                .thenBy { it.displayName.lowercase() }
        )
    }

    val (primaryDevices, otherDevices) = remember(orderedDevices, snapshotSelectedOnOpen) {
        orderedDevices.partition { it.isLikelyHeadset || it.key in snapshotSelectedOnOpen }
    }
    val foldOtherDevices = primaryDevices.isNotEmpty() && otherDevices.size >= 2
    val visibleDevices = if (!foldOtherDevices || showOtherDevices) {
        orderedDevices
    } else {
        primaryDevices
    }

    val borderColor by animateColorAsState(
        targetValue = if (expanded) palette.accent.copy(alpha = 0.45f) else palette.divider,
        animationSpec = tween(durationMillis = 180),
        label = "btDropdownBorder"
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = 0.8f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "btDropdownChevron"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.sheetSurface)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
    ) {
        // Collapsed 1-line summary header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .tactileClickable(
                    pressedScale = 0.99f,
                    haptic = HapticKind.TICK,
                    onClick = { onExpandedChange(!expanded) }
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (hasSelection) Icons.Rounded.Headset else Icons.Rounded.Bluetooth,
                contentDescription = null,
                tint = when {
                    anySelectedConnected -> palette.statusReady
                    hasSelection -> palette.accent
                    else -> palette.textSecondary
                },
                modifier = Modifier.size(16.dp)
            )

            Spacer(Modifier.width(8.dp))

            val summaryText = when {
                selectedDevices.isNotEmpty() -> selectedDevices.joinToString("、") { it.displayName }
                selectedKeys.isNotEmpty() -> "已记住 ${selectedKeys.size} 台头盔设备"
                else -> "选择头盔蓝牙耳机"
            }
            Text(
                text = summaryText,
                fontSize = 13.sp,
                fontWeight = if (hasSelection) FontWeight.Medium else FontWeight.Normal,
                color = if (hasSelection) palette.textPrimary else palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Spacer(Modifier.width(8.dp))

            if (anySelectedConnected) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(palette.statusReady)
                    )
                    Text(
                        text = if (selectedDevices.size > 1) "已连接 · ${selectedDevices.size}台" else "已连接",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.statusReady
                    )
                }
                Spacer(Modifier.width(4.dp))
            } else if (selectedDevices.size > 1) {
                Text(
                    text = "已选 ${selectedDevices.size} 台",
                    fontSize = 11.5.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.width(4.dp))
            } else if (!hasSelection) {
                Text(
                    text = "共 ${pairedDevices.size} 台",
                    fontSize = 11.5.sp,
                    color = palette.textMuted
                )
                Spacer(Modifier.width(4.dp))
            }

            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (expanded) "收起设备列表" else "展开设备列表",
                tint = palette.textSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }

        // Unfolded bounded-height option tray
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            ) + fadeIn(animationSpec = tween(durationMillis = 150)),
            exit = shrinkVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            ) + fadeOut(animationSpec = tween(durationMillis = 120))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = palette.divider)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 224.dp)
                        .verticalScroll(dropdownScrollState)
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    visibleDevices.forEach { dev ->
                        val isSelected = dev.key in selectedKeys
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) palette.accentSoft else Color.Transparent)
                                .tactileClickable(
                                    pressedScale = 0.99f,
                                    haptic = HapticKind.CLICK
                                ) {
                                    onDeviceClick(dev, isSelected)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (dev.isLikelyHeadset) Icons.Rounded.Headset else Icons.Rounded.Bluetooth,
                                contentDescription = null,
                                tint = if (isSelected) palette.accent else palette.textMuted,
                                modifier = Modifier.size(15.dp)
                            )

                            Spacer(Modifier.width(8.dp))

                            Text(
                                text = dev.displayName,
                                fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            if (dev.isCurrentlyConnected) {
                                Spacer(Modifier.width(6.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.5.dp)
                                            .clip(CircleShape)
                                            .background(palette.statusReady)
                                    )
                                    Text(
                                        text = "已连接",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = palette.statusReady
                                    )
                                }
                            }

                            Spacer(Modifier.width(10.dp))

                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (isSelected) palette.accent else Color.Transparent)
                                    .then(
                                        if (!isSelected) {
                                            Modifier.border(
                                                1.5.dp,
                                                palette.textMuted.copy(alpha = 0.65f),
                                                RoundedCornerShape(5.dp)
                                            )
                                        } else {
                                            Modifier
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (foldOtherDevices && !showOtherDevices) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .tactileClickable(
                                    pressedScale = 0.99f,
                                    haptic = HapticKind.TICK
                                ) {
                                    showOtherDevices = true
                                }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "显示其他非耳机设备（${otherDevices.size} 台）",
                                fontSize = 11.5.sp,
                                color = palette.textMuted
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = palette.textMuted,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
