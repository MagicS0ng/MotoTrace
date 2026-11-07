package com.mototrace.app.ui

import android.Manifest
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mototrace.app.MotoTraceApp
import com.mototrace.app.R
import com.mototrace.app.compat.BluetoothHeadsetHelper
import com.mototrace.app.compat.NavigationKeepAliveDetector
import com.mototrace.app.compat.RomKeepAliveHelper
import com.mototrace.app.compat.SelectableBtDevice
import com.mototrace.app.data.BuiltinMapPreset
import com.mototrace.app.data.MapTileConfig

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(
    currentConfig: MapTileConfig,
    onSaveConfig: (MapTileConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MotoTraceApp }
    val lifecycleOwner = LocalLifecycleOwner.current

    var presetId by remember(currentConfig) { mutableStateOf(currentConfig.presetId) }
    var customUrl by remember(currentConfig) { mutableStateOf(currentConfig.customUrlTemplate) }
    var useGcj02 by remember(currentConfig) { mutableStateOf(currentConfig.useGcj02Offset) }
    var activeBoost by remember(currentConfig) { mutableStateOf(currentConfig.activeGpsBoost) }
    var btAssist by remember(currentConfig) { mutableStateOf(currentConfig.enableBluetoothAssist) }
    var selectedHeadsetKeys by remember(currentConfig) { mutableStateOf(currentConfig.selectedHeadsetKeys) }
    var navKeepAliveAssist by remember(currentConfig) { mutableStateOf(currentConfig.enableNavKeepAliveAssist) }

    var hasBtPerm by remember { mutableStateOf(BluetoothHeadsetHelper.hasBluetoothConnectPermission(context)) }
    var pairedDevices by remember { mutableStateOf(app.bluetoothHelper.listSystemBluetoothDevices()) }
    var suspectDevicePendingConfirm by remember { mutableStateOf<SelectableBtDevice?>(null) }
    var hasUsagePerm by remember { mutableStateOf(NavigationKeepAliveDetector.hasUsageStatsPermission(context)) }
    var ignoringBattery by remember { mutableStateOf(RomKeepAliveHelper.isIgnoringBatteryOptimizations(context)) }

    // Refresh permissions & paired list smoothly when returning from system Settings
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasBtPerm = BluetoothHeadsetHelper.hasBluetoothConnectPermission(context)
                pairedDevices = app.bluetoothHelper.listSystemBluetoothDevices()
                hasUsagePerm = NavigationKeepAliveDetector.hasUsageStatsPermission(context)
                ignoringBattery = RomKeepAliveHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasBtPerm = granted
        pairedDevices = app.bluetoothHelper.listSystemBluetoothDevices()
    }

    val hasGyro = remember {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
    }
    val romGuide = remember { RomKeepAliveHelper.detectRomGuide() }

    fun persistNow(
        newPreset: String = presetId,
        newCustom: String = customUrl,
        newGcj: Boolean = useGcj02,
        newBoost: Boolean = activeBoost,
        newBtAssist: Boolean = btAssist,
        newHeadsetKeys: Set<String> = selectedHeadsetKeys,
        newNavAssist: Boolean = navKeepAliveAssist
    ) {
        onSaveConfig(
            MapTileConfig(
                presetId = newPreset,
                customUrlTemplate = newCustom,
                useGcj02Offset = newGcj,
                activeGpsBoost = newBoost,
                enableBluetoothAssist = newBtAssist,
                selectedHeadsetKeys = newHeadsetKeys,
                enableNavKeepAliveAssist = newNavAssist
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
        containerColor = MotoColors.SurfaceSheet,
        contentColor = MotoColors.TextPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MotoColors.DragHandle) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("偏好设置", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

            // 1. Map Style Grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("底图风格", fontSize = 12.sp, color = MotoColors.TextMuted, fontWeight = FontWeight.Medium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BuiltinMapPreset.entries.forEach { preset ->
                        val selected = presetId == preset.id
                        FilterChip(
                            selected = selected,
                            onClick = {
                                presetId = preset.id
                                if (preset != BuiltinMapPreset.CUSTOM_BYOK) {
                                    useGcj02 = preset.defaultGcj02
                                    persistNow(newPreset = preset.id, newGcj = preset.defaultGcj02)
                                } else {
                                    persistNow(newPreset = preset.id)
                                }
                            },
                            label = {
                                Text(
                                    preset.shortTitle,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MotoColors.AmberFill,
                                selectedLabelColor = MotoColors.AmberPrimary,
                                containerColor = MotoColors.SurfaceCard,
                                labelColor = MotoColors.TextSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = MotoColors.DividerSubtle,
                                selectedBorderColor = MotoColors.AmberBorder
                            )
                        )
                    }
                }

                if (presetId == BuiltinMapPreset.CUSTOM_BYOK.id) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MotoColors.SurfaceCard,
                        border = BorderStroke(1.dp, MotoColors.BorderSubtle)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = customUrl,
                                onValueChange = {
                                    customUrl = it
                                    persistNow(newCustom = it)
                                },
                                label = { Text("自定义 {z}/{x}/{y} 瓦片地址") },
                                placeholder = { Text("https://.../tile?x={x}&y={y}&z={z}") },
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 2
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("GCJ-02 国测局坐标偏移", fontSize = 13.5.sp)
                                Switch(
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

            // 2. Configurable Bluetooth Headset Assist
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MotoColors.SurfaceCard,
                border = BorderStroke(1.dp, MotoColors.BorderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Headset,
                                contentDescription = null,
                                tint = MotoColors.AmberPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text("蓝牙耳机辅助识别", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "检测到选定头盔蓝牙连接时，大幅提升低速骑行识别率",
                                    fontSize = 11.5.sp,
                                    color = MotoColors.TextMuted
                                )
                            }
                        }
                        Switch(
                            checked = btAssist,
                            onCheckedChange = {
                                btAssist = it
                                persistNow(newBtAssist = it)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MotoColors.OnAmberDark,
                                checkedTrackColor = MotoColors.AmberPrimary
                            )
                        )
                    }

                    if (btAssist) {
                        HorizontalDivider(color = MotoColors.BorderSubtle)

                        if (!hasBtPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "授权后可勾选历史配对的头盔蓝牙",
                                    fontSize = 12.sp,
                                    color = MotoColors.TextMuted,
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = { btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("读取设备", fontSize = 12.sp)
                                }
                            }
                        } else if (pairedDevices.isEmpty()) {
                            Text(
                                "暂无系统已配对蓝牙设备，请先在系统设置中配对头盔耳机",
                                fontSize = 12.sp,
                                color = MotoColors.TextDim
                            )
                        } else {
                            Text(
                                "选择你的头盔蓝牙设备（已选 ${selectedHeadsetKeys.size} 台）",
                                fontSize = 12.sp,
                                color = MotoColors.TextMuted
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                pairedDevices.forEach { dev ->
                                    val isSelected = dev.key in selectedHeadsetKeys
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isSelected) MotoColors.AmberFill else MotoColors.SurfaceCardSubtle,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isSelected) MotoColors.AmberBorder else MotoColors.BorderSubtle
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                if (!isSelected && !dev.isLikelyHeadset) {
                                                    suspectDevicePendingConfirm = dev
                                                } else {
                                                    applyToggleDevice(dev)
                                                }
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    dev.displayName,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (isSelected) MotoColors.AmberPrimary else MotoColors.TextSecondary
                                                )
                                                if (dev.isCurrentlyConnected) {
                                                    Text("当前已连接", fontSize = 11.sp, color = MotoColors.EmeraldSignal)
                                                }
                                            }
                                            Checkbox(
                                                checked = isSelected,
                                                onCheckedChange = null,
                                                colors = CheckboxDefaults.colors(
                                                    checkedColor = MotoColors.AmberPrimary,
                                                    checkmarkColor = MotoColors.OnAmberDark
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Configurable Map Navigation Keep-Alive Assist (Notification-Free!)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MotoColors.SurfaceCard,
                border = BorderStroke(1.dp, MotoColors.BorderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Navigation,
                                contentDescription = null,
                                tint = MotoColors.CyanTelemetry,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text("地图导航保活感知", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "捕获后台导航语音流与 1Hz 卫星保活脉冲（关闭通知栏亦有效）",
                                    fontSize = 11.5.sp,
                                    color = MotoColors.TextMuted
                                )
                            }
                        }
                        Switch(
                            checked = navKeepAliveAssist,
                            onCheckedChange = {
                                navKeepAliveAssist = it
                                persistNow(newNavAssist = it)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MotoColors.OnAmberDark,
                                checkedTrackColor = MotoColors.AmberPrimary
                            )
                        )
                    }

                    if (navKeepAliveAssist && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        HorizontalDivider(color = MotoColors.BorderSubtle)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text("内核前台服务动态识别（可选）", fontSize = 12.5.sp, color = MotoColors.TextSecondary)
                                Text(
                                    if (hasUsagePerm) "已授权自动识别本机已安装地图软件的后台导航服务"
                                    else "导航彻底静音时，可授权读取本机地图软件的后台保活状态",
                                    fontSize = 11.sp,
                                    color = MotoColors.TextMuted
                                )
                            }
                            if (hasUsagePerm) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MotoColors.EmeraldSignal,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                OutlinedButton(
                                    onClick = { NavigationKeepAliveDetector.openUsageAccessSettings(context) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("去授权", fontSize = 11.5.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 4. IMU Status & Active GPS Fallback
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MotoColors.SurfaceCard,
                border = BorderStroke(1.dp, MotoColors.BorderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sensors,
                            contentDescription = null,
                            tint = MotoColors.AmberPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text("6轴姿态 + 踏频滤波", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (hasGyro) "压弯倾角 / 震动频谱 / 单车踏频剔除已就绪"
                                else "仅加速度频谱模式（设备无陀螺仪）",
                                fontSize = 11.5.sp,
                                color = MotoColors.TextMuted
                            )
                        }
                    }

                    HorizontalDivider(color = MotoColors.BorderSubtle)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("独立 GPS 补盲", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "不开任何地图跑熟路时，独立唤醒低功耗定位",
                                fontSize = 11.5.sp,
                                color = MotoColors.TextMuted
                            )
                        }
                        Switch(
                            checked = activeBoost,
                            onCheckedChange = {
                                activeBoost = it
                                persistNow(newBoost = it)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MotoColors.OnAmberDark,
                                checkedTrackColor = MotoColors.AmberPrimary
                            )
                        )
                    }
                }
            }

            // 5. Background Keep-Alive
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MotoColors.SurfaceCard,
                border = BorderStroke(1.dp, MotoColors.BorderSubtle)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("后台无限制保活 (${romGuide.romName})", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            if (ignoringBattery) "已加入系统电池白名单，锁屏不中断"
                            else "建议开启以防止锁屏后系统冻结后台监听",
                            fontSize = 11.5.sp,
                            color = MotoColors.TextMuted
                        )
                    }

                    if (ignoringBattery) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MotoColors.EmeraldSignal,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        FilledTonalButton(
                            onClick = { RomKeepAliveHelper.requestIgnoreBatteryOptimizations(context) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("去开启", fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }
    }

    // Protocol-based Non-Headset Confirmation Dialog
    suspectDevicePendingConfirm?.let { suspect ->
        AlertDialog(
            onDismissRequest = { suspectDevicePendingConfirm = null },
            containerColor = MotoColors.SurfaceDialog,
            title = {
                Text(
                    stringResource(R.string.bt_suspect_dialog_title),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    stringResource(R.string.bt_suspect_dialog_message, suspect.displayName),
                    fontSize = 14.sp,
                    color = MotoColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        applyToggleDevice(suspect)
                        suspectDevicePendingConfirm = null
                    }
                ) {
                    Text(
                        stringResource(R.string.bt_suspect_dialog_confirm),
                        color = MotoColors.AmberPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { suspectDevicePendingConfirm = null }) {
                    Text(stringResource(R.string.common_cancel), color = MotoColors.TextMuted)
                }
            }
        )
    }
}
