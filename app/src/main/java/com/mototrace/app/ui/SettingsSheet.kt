package com.mototrace.app.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mototrace.app.compat.RomKeepAliveHelper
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
    var presetId by remember(currentConfig) { mutableStateOf(currentConfig.presetId) }
    var customUrl by remember(currentConfig) { mutableStateOf(currentConfig.customUrlTemplate) }
    var useGcj02 by remember(currentConfig) { mutableStateOf(currentConfig.useGcj02Offset) }
    var activeBoost by remember(currentConfig) { mutableStateOf(currentConfig.activeGpsBoost) }

    val hasGyro = remember {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
    }
    val romGuide = remember { RomKeepAliveHelper.detectRomGuide() }
    val ignoringBattery = RomKeepAliveHelper.isIgnoringBatteryOptimizations(context)

    fun persistNow(
        newPreset: String = presetId,
        newCustom: String = customUrl,
        newGcj: Boolean = useGcj02,
        newBoost: Boolean = activeBoost
    ) {
        onSaveConfig(
            MapTileConfig(
                presetId = newPreset,
                customUrlTemplate = newCustom,
                useGcj02Offset = newGcj,
                activeGpsBoost = newBoost
            )
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0C111C),
        contentColor = Color(0xFFF8FAFC),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Color(0xFF334155)) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text("偏好设置", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

            // Section 1: Map Style Grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("底图风格", fontSize = 12.sp, color = Color(0xFF94A3B8), fontWeight = FontWeight.Medium)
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
                                selectedContainerColor = Color(0x26F59E0B),
                                selectedLabelColor = Color(0xFFF59E0B),
                                containerColor = Color(0xFF141C2B),
                                labelColor = Color(0xFFCBD5E1)
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = Color(0x1AFFFFFF),
                                selectedBorderColor = Color(0x80F59E0B)
                            )
                        )
                    }
                }

                if (presetId == BuiltinMapPreset.CUSTOM_BYOK.id) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF141C2B),
                        border = BorderStroke(1.dp, Color(0x14FFFFFF))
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

            // Section 2: Sensor Fusion & Active GPS Fallback
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF141C2B),
                border = BorderStroke(1.dp, Color(0x14FFFFFF))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sensors,
                                contentDescription = null,
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text("6轴姿态摩托特征识别", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    if (hasGyro) "压弯倾角 + 车架震动频谱已启用（自动过滤汽车与高铁）"
                                    else "仅加速度频谱模式（设备无陀螺仪）",
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0x14FFFFFF))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("独立 GPS 补盲", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "不打开高德/百度导航跑熟路时，独立唤醒低功耗定位",
                                fontSize = 11.5.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                        Switch(
                            checked = activeBoost,
                            onCheckedChange = {
                                activeBoost = it
                                persistNow(newBoost = it)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF0B0F19),
                                checkedTrackColor = Color(0xFFF59E0B)
                            )
                        )
                    }
                }
            }

            // Section 3: Background Keep-Alive
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF141C2B),
                border = BorderStroke(1.dp, Color(0x14FFFFFF))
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
                            color = Color(0xFF94A3B8)
                        )
                    }

                    if (ignoringBattery) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = Color(0xFF10B981),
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
}
