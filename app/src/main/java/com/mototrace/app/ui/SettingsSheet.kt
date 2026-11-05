package com.mototrace.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

@OptIn(ExperimentalMaterial3Api::class)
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

    val romGuide = remember { RomKeepAliveHelper.detectRomGuide() }
    val ignoringBattery = RomKeepAliveHelper.isIgnoringBatteryOptimizations(context)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F172A),
        contentColor = Color(0xFFF8FAFC)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("⚙️ 地图图源 (BYOK) 与系统保活设置", fontSize = 18.sp, fontWeight = FontWeight.Bold)

            // 1. Map Tile Presets & BYOK
            Text("地图瓦片源（零成本开源方案）", fontWeight = FontWeight.SemiBold, color = Color(0xFF38BDF8))
            BuiltinMapPreset.entries.forEach { preset ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    RadioButton(
                        selected = presetId == preset.id,
                        onClick = {
                            presetId = preset.id
                            if (preset != BuiltinMapPreset.CUSTOM_BYOK) {
                                useGcj02 = preset.defaultGcj02
                            }
                        }
                    )
                    Text(preset.label, fontSize = 14.sp)
                }
            }

            if (presetId == BuiltinMapPreset.CUSTOM_BYOK.id) {
                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text("自定义 {z}/{x}/{y} 瓦片 URL 或个人 Key 地址") },
                    placeholder = { Text("https://.../tile?x={x}&y={y}&z={z}&tk=YOUR_FREE_KEY") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                    maxLines = 3
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启用 GCJ-02 火星坐标纠偏", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                        Text(
                            "国内高德/腾讯瓦片请开启；天地图/OSM/MapTiler 请关闭",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    Switch(checked = useGcj02, onCheckedChange = { useGcj02 = it })
                }
            }

            HorizontalDivider(color = Color(0xFF1E293B))

            // 2. Optional Active GPS Boost
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("无导航时低频 GPS 补盲", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(
                        "默认关闭（100% 顺风车旁听百度/高德导航，0 额外耗电）。若不打开导航软件跑熟路时可开启。",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
                Switch(checked = activeBoost, onCheckedChange = { activeBoost = it })
            }

            HorizontalDivider(color = Color(0xFF1E293B))

            // 3. Custom ROM Keep-Alive Guide
            Text("🛡️ 定制系统防杀后台 (${romGuide.romName})", fontWeight = FontWeight.SemiBold, color = Color(0xFFF59E0B))
            Text(romGuide.tip, fontSize = 12.5.sp, color = Color(0xFFCBD5E1))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { RomKeepAliveHelper.requestIgnoreBatteryOptimizations(context) },
                    enabled = !ignoringBattery
                ) {
                    Text(if (ignoringBattery) "✅ 已加入电池白名单" else "⚡ 一键申请无限制电量")
                }
                OutlinedButton(onClick = { RomKeepAliveHelper.openAppSettings(context) }) {
                    Text("打开系统应用详情")
                }
            }

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = {
                    onSaveConfig(
                        MapTileConfig(
                            presetId = presetId,
                            customUrlTemplate = customUrl,
                            useGcj02Offset = useGcj02,
                            activeGpsBoost = activeBoost
                        )
                    )
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("保存设置")
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
