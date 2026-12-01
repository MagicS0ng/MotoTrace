package com.mototrace.app.ui

import android.Manifest
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.mototrace.app.data.DistanceUnitMode
import com.mototrace.app.data.DistanceUnitSystem
import com.mototrace.app.data.MapTileConfig
import com.mototrace.app.domain.RideSoundtrackSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SettingsDeviceStatus(
    val hasBtPerm: Boolean,
    val pairedDevices: List<SelectableBtDevice>,
    val hasUsagePerm: Boolean,
    val hasMediaPerm: Boolean,
    val ignoringBattery: Boolean,
    val hasNotifRuntimePerm: Boolean,
    val areNotifsEnabled: Boolean,
    val canPostLive: Boolean
)

private fun inspectSettingsDeviceStatus(context: Context, app: MotoTraceApp): SettingsDeviceStatus =
    SettingsDeviceStatus(
        hasBtPerm = BluetoothHeadsetHelper.hasBluetoothConnectPermission(context),
        pairedDevices = app.bluetoothHelper.listSystemBluetoothDevices(),
        hasUsagePerm = NavigationKeepAliveDetector.hasUsageStatsPermission(context),
        hasMediaPerm = MediaPlaybackMonitor.hasMediaSessionPermission(context),
        ignoringBattery = RomKeepAliveHelper.isIgnoringBatteryOptimizations(context),
        hasNotifRuntimePerm = PermissionCompatHelper.inspect(context).hasNotifications,
        areNotifsEnabled = LiveNotificationHelper.areAppNotificationsEnabled(context),
        canPostLive = LiveNotificationHelper.canPostPromotedLiveUpdates(context)
    )

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(
    currentConfig: MapTileConfig,
    ridesCount: Int = 0,
    onSaveConfig: (MapTileConfig) -> Unit,
    onOpenBatchExport: () -> Unit = {},
    onDismiss: () -> Unit,
    isEasterEggRunning: Boolean = false,
    onPixelComboStep: (Int) -> Unit = {},
    onTriggerPixelEasterEgg: () -> Unit = {}
) {
    val context = LocalContext.current
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val haptics = rememberMotoHaptics()
    val app = remember { context.applicationContext as MotoTraceApp }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val pixelTapTracker = remember { PixelEasterEggTapTracker() }

    // Keep only the text field draft local to avoid cursor jumps during IME composition;
    // all toggle/selection settings read directly from currentConfig as the single source of truth.
    var customUrlDraft by remember(currentConfig.customUrlTemplate) {
        mutableStateOf(currentConfig.customUrlTemplate)
    }
    var deviceStatus by remember { mutableStateOf(inspectSettingsDeviceStatus(context, app)) }
    var btDropdownExpanded by remember { mutableStateOf(false) }
    var suspectDevicePendingConfirm by remember { mutableStateOf<SelectableBtDevice?>(null) }
    var mapCacheBytes by remember { mutableLongStateOf(0L) }
    var isClearingCache by remember { mutableStateOf(false) }
    var diagLogBytes by remember { mutableLongStateOf(0L) }
    var isExportingLogs by remember { mutableStateOf(false) }

    fun updateConfig(transform: MapTileConfig.() -> MapTileConfig) {
        onSaveConfig(currentConfig.transform())
    }

    fun applyToggleDevice(dev: SelectableBtDevice) {
        updateConfig {
            val updated = if (dev.key in selectedHeadsetKeys) {
                selectedHeadsetKeys - dev.key
            } else {
                selectedHeadsetKeys + dev.key
            }
            copy(selectedHeadsetKeys = updated)
        }
    }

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
                deviceStatus = inspectSettingsDeviceStatus(context, app)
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
        val refreshed = inspectSettingsDeviceStatus(context, app)
        deviceStatus = refreshed
        if (!granted || !refreshed.canPostLive) {
            LiveNotificationHelper.openLiveUpdateSettings(context)
        }
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val refreshed = inspectSettingsDeviceStatus(context, app)
        deviceStatus = refreshed
        if (granted && currentConfig.selectedHeadsetKeys.isEmpty() && refreshed.pairedDevices.isNotEmpty()) {
            btDropdownExpanded = true
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.sheetSurface,
        contentColor = palette.textPrimary,
        shape = if (style.isPixel) {
            PixelSteppedShape(step = 3.dp, topOnly = true)
        } else {
            RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        },
        dragHandle = {
            if (style.isPixel) {
                Row(
                    modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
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
                        .padding(top = 12.dp, bottom = 6.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(palette.dragHandle)
                )
            }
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
                    text = stringResource(R.string.settings_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
                MotoPillButton(
                    label = stringResource(R.string.common_done),
                    verticalPadding = 6.dp,
                    haptic = HapticKind.TICK,
                    onClick = onDismiss
                )
            }

            // 1. Appearance Mode Selector (System / Light / Dark / Pixel)
            SettingsSectionCard(
                title = stringResource(R.string.settings_section_theme),
                contentSpacing = 10.dp
            ) {
                val modes = AppThemeMode.entries
                val activeIdx = modes.indexOf(currentConfig.themeMode).coerceAtLeast(0)
                MotoSegmentedControl(
                    labels = modes.map { stringResource(it.labelRes) },
                    selectedIndex = activeIdx,
                    onSelect = { idx ->
                        val tappedMode = modes[idx]
                        val tapResult = pixelTapTracker.onThemeOptionTapped(
                            tappedMode = tappedMode,
                            currentMode = currentConfig.themeMode,
                            isReplayRunning = isEasterEggRunning,
                            nowElapsedMs = android.os.SystemClock.elapsedRealtime()
                        )
                        if (tappedMode != currentConfig.themeMode) {
                            updateConfig { copy(themeMode = tappedMode) }
                        }
                        when (tapResult) {
                            PixelTapResult.None -> Unit
                            is PixelTapResult.ComboStep -> onPixelComboStep(tapResult.count)
                            PixelTapResult.Triggered -> {
                                haptics.confirm()
                                onTriggerPixelEasterEgg()
                            }
                        }
                    },
                    containerColor = palette.sheetSurface,
                    indicatorColor = palette.cardElevated
                )
            }

            // 1b. Distance & Elevation Unit Selector (Auto by Locale / Metric / Imperial)
            SettingsSectionCard(
                title = stringResource(R.string.settings_section_units),
                contentSpacing = 8.dp
            ) {
                val unitModes = DistanceUnitMode.entries
                val activeUnitIdx = unitModes.indexOf(currentConfig.unitMode).coerceAtLeast(0)
                val deviceLocale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
                val autoResolved = remember(deviceLocale) { DistanceUnitSystem.fromLocale(deviceLocale) }

                MotoSegmentedControl(
                    labels = unitModes.map { stringResource(it.labelRes) },
                    selectedIndex = activeUnitIdx,
                    onSelect = { idx ->
                        val picked = unitModes[idx]
                        if (picked != currentConfig.unitMode) {
                            updateConfig { copy(unitMode = picked) }
                        }
                    },
                    containerColor = palette.sheetSurface,
                    indicatorColor = palette.cardElevated
                )

                if (currentConfig.unitMode == DistanceUnitMode.AUTO) {
                    Text(
                        text = stringResource(
                            if (autoResolved == DistanceUnitSystem.IMPERIAL) {
                                R.string.settings_units_auto_hint_imperial
                            } else {
                                R.string.settings_units_auto_hint_metric
                            }
                        ),
                        fontSize = 11.5.sp,
                        color = palette.textMuted
                    )
                }
            }

            // 2. Visual Base-Map Swatches
            SettingsSectionCard(
                title = stringResource(R.string.settings_section_map_style),
                contentSpacing = 12.dp
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BuiltinMapPreset.quickStyles.forEach { preset ->
                        MapSwatchCard(
                            preset = preset,
                            selected = currentConfig.presetId == preset.id,
                            onClick = {
                                updateConfig {
                                    copy(presetId = preset.id, useGcj02Offset = preset.defaultGcj02)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BuiltinMapPreset.additionalStyles.forEach { preset ->
                        val selected = currentConfig.presetId == preset.id
                        val chipModifier = if (style.isPixel) {
                            Modifier
                                .padding(end = 2.dp, bottom = 2.dp)
                                .pixelSurface(
                                    fillColor = if (selected) palette.accentSoft else palette.sheetSurface,
                                    borderColor = if (selected) palette.accent else style.inkBorder,
                                    shadowColor = if (selected) palette.accent.copy(alpha = 0.35f) else style.hardShadow,
                                    pixelUnit = 1.5.dp,
                                    shadowOffset = 2.dp
                                )
                        } else {
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) palette.accentSoft else palette.sheetSurface)
                                .then(
                                    if (selected) Modifier.border(1.dp, palette.accent, RoundedCornerShape(50))
                                    else Modifier
                                )
                        }
                        Box(
                            modifier = chipModifier
                                .tactileClickable(haptic = HapticKind.CLICK) {
                                    updateConfig {
                                        if (preset != BuiltinMapPreset.CUSTOM_BYOK) {
                                            copy(presetId = preset.id, useGcj02Offset = preset.defaultGcj02)
                                        } else {
                                            copy(presetId = preset.id)
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = stringResource(preset.shortTitleRes),
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) palette.accent else palette.textSecondary
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = currentConfig.presetId == BuiltinMapPreset.CUSTOM_BYOK.id) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.sheetSurface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MotoTextField(
                            value = customUrlDraft,
                            onValueChange = {
                                customUrlDraft = it
                                updateConfig { copy(customUrlTemplate = it) }
                            },
                            label = stringResource(R.string.settings_custom_url_label),
                            placeholder = stringResource(R.string.settings_custom_url_placeholder),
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
                            Text(
                                text = stringResource(R.string.settings_custom_gcj02),
                                fontSize = 13.sp,
                                color = palette.textPrimary
                            )
                            MotoSwitch(
                                checked = currentConfig.useGcj02Offset,
                                onCheckedChange = { enabled ->
                                    updateConfig { copy(useGcj02Offset = enabled) }
                                }
                            )
                        }
                    }
                }
            }

            // 2b. Ride Archive & Batch Export
            SettingsSectionCard(
                title = stringResource(R.string.settings_section_data_export),
                contentSpacing = 12.dp
            ) {
                SettingsActionRow(
                    title = stringResource(R.string.settings_export_title),
                    subtitle = if (ridesCount > 0) {
                        stringResource(R.string.settings_export_sub_fmt, ridesCount)
                    } else {
                        stringResource(R.string.settings_export_empty_sub)
                    }
                ) {
                    MotoPillButton(
                        label = stringResource(R.string.settings_export_action),
                        leadingIcon = Icons.Rounded.FileDownload,
                        leadingIconSize = 14.dp,
                        containerColor = if (ridesCount > 0) palette.actionPrimaryBg else palette.sheetSurface,
                        contentColor = if (ridesCount > 0) palette.actionPrimaryFg else palette.textMuted,
                        fontWeight = if (ridesCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                        haptic = HapticKind.CONFIRM,
                        onClick = {
                            if (ridesCount > 0) {
                                onDismiss()
                                onOpenBatchExport()
                            }
                        }
                    )
                }
            }

            // 3. Auto-Record Preferences
            SettingsSectionCard(
                title = stringResource(R.string.settings_section_auto_record),
                contentSpacing = 14.dp
            ) {
                val btAssist = currentConfig.enableBluetoothAssist
                val selectedHeadsetKeys = currentConfig.selectedHeadsetKeys

                SettingsToggleRow(
                    title = stringResource(R.string.settings_bt_exclusive_title),
                    subtitle = stringResource(
                        if (btAssist) R.string.settings_bt_exclusive_sub_on
                        else R.string.settings_bt_exclusive_sub_off
                    ),
                    checked = btAssist,
                    onCheckedChange = { enabled ->
                        if (!enabled) {
                            btDropdownExpanded = false
                        } else if (deviceStatus.hasBtPerm &&
                            deviceStatus.pairedDevices.isNotEmpty() &&
                            selectedHeadsetKeys.isEmpty()
                        ) {
                            btDropdownExpanded = true
                        }
                        updateConfig { copy(enableBluetoothAssist = enabled) }
                    }
                )

                AnimatedVisibility(visible = btAssist) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            !deviceStatus.hasBtPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                                SettingsHintBanner(
                                    message = stringResource(R.string.settings_bt_perm_hint),
                                    actionLabel = stringResource(R.string.settings_bt_read_devices),
                                    actionIcon = Icons.Rounded.Bluetooth,
                                    bordered = true,
                                    onAction = { btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }
                                )
                            }

                            deviceStatus.pairedDevices.isEmpty() -> {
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
                                        imageVector = if (selectedHeadsetKeys.isNotEmpty()) {
                                            Icons.Rounded.Headset
                                        } else {
                                            Icons.Rounded.Bluetooth
                                        },
                                        contentDescription = null,
                                        tint = if (selectedHeadsetKeys.isNotEmpty()) palette.accent else palette.textMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (selectedHeadsetKeys.isNotEmpty()) {
                                            stringResource(R.string.settings_bt_saved_when_off, selectedHeadsetKeys.size)
                                        } else {
                                            stringResource(R.string.settings_bt_empty_paired)
                                        },
                                        fontSize = 12.sp,
                                        color = if (selectedHeadsetKeys.isNotEmpty()) palette.textSecondary else palette.textMuted
                                    )
                                }
                            }

                            else -> {
                                BtHeadsetDropdownSelector(
                                    pairedDevices = deviceStatus.pairedDevices,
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
                }

                // Navigation-assisted trigger row: hidden when exclusive Bluetooth mode is active
                AnimatedVisibility(
                    visible = !btAssist,
                    enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(140)) + shrinkVertically(tween(200))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        HorizontalDivider(color = palette.divider)

                        SettingsToggleRow(
                            title = stringResource(R.string.settings_nav_assist_title),
                            subtitle = stringResource(R.string.settings_nav_assist_sub),
                            checked = currentConfig.enableNavKeepAliveAssist,
                            onCheckedChange = { enabled ->
                                updateConfig { copy(enableNavKeepAliveAssist = enabled) }
                            }
                        )

                        if (currentConfig.enableNavKeepAliveAssist &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            !deviceStatus.hasUsagePerm
                        ) {
                            SettingsHintBanner(
                                message = stringResource(R.string.settings_nav_usage_hint),
                                actionLabel = stringResource(R.string.settings_action_authorize),
                                onAction = { NavigationKeepAliveDetector.openUsageAccessSettings(context) }
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.divider)

                val minQualifyingSec = (RideSoundtrackSession.MIN_QUALIFYING_PLAY_MS / 1000L).toInt()
                SettingsToggleRow(
                    title = stringResource(R.string.settings_music_memory_title),
                    subtitle = stringResource(R.string.settings_music_memory_sub_fmt, minQualifyingSec),
                    checked = currentConfig.enableMusicMemory,
                    onCheckedChange = { enabled ->
                        updateConfig { copy(enableMusicMemory = enabled) }
                    }
                )

                if (currentConfig.enableMusicMemory && !deviceStatus.hasMediaPerm) {
                    SettingsHintBanner(
                        message = stringResource(R.string.settings_music_perm_hint),
                        actionLabel = stringResource(R.string.settings_action_authorize),
                        onAction = { MediaPlaybackMonitor.openMediaSessionPermissionSettings(context) }
                    )
                }
            }

            // 4. Background Reliability, Live Updates & Storage Maintenance Card
            SettingsSectionCard(contentSpacing = 13.dp) {
                SettingsActionRow(
                    title = stringResource(R.string.settings_live_notif_title),
                    subtitle = stringResource(
                        when {
                            !deviceStatus.areNotifsEnabled -> R.string.settings_live_notif_need_perm_sub
                            !deviceStatus.canPostLive -> R.string.settings_live_notif_need_promo_sub
                            else -> R.string.settings_live_notif_ready_sub
                        }
                    )
                ) {
                    if (deviceStatus.canPostLive) {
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
                        MotoPillButton(
                            label = stringResource(R.string.settings_action_enable),
                            onClick = {
                                if (!deviceStatus.hasNotifRuntimePerm &&
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                                ) {
                                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    LiveNotificationHelper.openLiveUpdateSettings(context)
                                }
                            }
                        )
                    }
                }

                if (deviceStatus.canPostLive && LiveNotificationHelper.isLiveUpdateSupportedByPlatform()) {
                    SettingsHintBanner(
                        message = stringResource(R.string.settings_live_capsule_dev_hint),
                        actionLabel = stringResource(R.string.settings_action_open_dev_options),
                        messageFontSize = 11.5.sp,
                        onAction = { LiveNotificationHelper.openDeveloperOptions(context) }
                    )
                }

                HorizontalDivider(color = palette.divider)

                SettingsActionRow(
                    title = stringResource(R.string.settings_battery_title),
                    subtitle = stringResource(
                        if (deviceStatus.ignoringBattery) R.string.settings_battery_sub_on
                        else R.string.settings_battery_sub_off
                    )
                ) {
                    if (deviceStatus.ignoringBattery) {
                        Text(
                            text = stringResource(R.string.settings_status_enabled),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.statusReady
                        )
                    } else {
                        MotoPillButton(
                            label = stringResource(R.string.settings_action_enable),
                            onClick = { RomKeepAliveHelper.requestIgnoreBatteryOptimizations(context) }
                        )
                    }
                }

                HorizontalDivider(color = palette.divider)

                val maxCacheLabel = remember {
                    StorageMaintenanceHelper.formatSizeLabel(StorageMaintenanceHelper.MAX_AMBIENT_MAP_CACHE_BYTES)
                }
                SettingsActionRow(
                    title = stringResource(
                        R.string.settings_map_cache_title_fmt,
                        StorageMaintenanceHelper.formatSizeLabel(mapCacheBytes)
                    ),
                    subtitle = stringResource(R.string.settings_map_cache_sub_fmt, maxCacheLabel)
                ) {
                    if (mapCacheBytes >= StorageMaintenanceHelper.MIN_CLEARABLE_CACHE_BYTES && !isClearingCache) {
                        MotoPillButton(
                            label = stringResource(R.string.settings_map_cache_clear),
                            onClick = {
                                isClearingCache = true
                                StorageMaintenanceHelper.clearMapTileCache(context) {
                                    isClearingCache = false
                                }
                            }
                        )
                    } else {
                        Text(
                            text = stringResource(
                                if (isClearingCache) R.string.settings_map_cache_clearing
                                else R.string.settings_map_cache_clean
                            ),
                            fontSize = 12.5.sp,
                            color = palette.textMuted
                        )
                    }
                }

                HorizontalDivider(color = palette.divider)

                SettingsActionRow(
                    title = stringResource(
                        R.string.settings_diag_log_title_fmt,
                        DiagnosticLogManager.formatSizeLabel(diagLogBytes)
                    ),
                    subtitle = stringResource(R.string.settings_diag_log_sub)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (diagLogBytes > 0L && !isExportingLogs) {
                            MotoPillButton(
                                label = stringResource(R.string.settings_diag_action_clear),
                                containerColor = palette.sheetSurface,
                                contentColor = palette.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Normal,
                                horizontalPadding = 11.dp,
                                haptic = HapticKind.TICK,
                                onClick = {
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
                            )
                        }

                        MotoPillButton(
                            label = stringResource(
                                if (isExportingLogs) R.string.settings_diag_action_exporting
                                else R.string.settings_diag_action_export
                            ),
                            onClick = {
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
                        )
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
private fun SettingsSectionCard(
    title: String? = null,
    contentSpacing: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val body: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(contentSpacing)
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    fontSize = 12.5.sp,
                    fontWeight = if (style.isPixel) FontWeight.SemiBold else FontWeight.Medium,
                    color = palette.textSecondary
                )
            }
            content()
        }
    }
    if (style.isPixel) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 2.dp, bottom = 2.dp)
                .pixelSurface(
                    fillColor = palette.cardSurface,
                    borderColor = style.inkBorder,
                    shadowColor = style.hardShadow,
                    bevelColor = style.bevelHighlight,
                    pixelUnit = style.pixelUnit,
                    shadowOffset = 2.dp
                )
        ) {
            body()
        }
    } else {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.cardSurface
        ) {
            body()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    SettingsActionRow(title = title, subtitle = subtitle) {
        MotoSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit
) {
    val palette = MotoTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = palette.textSecondary
            )
        }
        trailing()
    }
}

@Composable
private fun SettingsHintBanner(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    actionIcon: ImageVector? = null,
    bordered: Boolean = false,
    messageFontSize: androidx.compose.ui.unit.TextUnit = 12.sp
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (style.isPixel) {
                    Modifier.pixelSurface(
                        fillColor = palette.sheetSurface,
                        borderColor = style.inkBorder,
                        pixelUnit = 1.5.dp
                    )
                } else {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.sheetSurface)
                        .then(if (bordered) Modifier.border(1.dp, palette.divider, RoundedCornerShape(12.dp)) else Modifier)
                }
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = message,
            fontSize = messageFontSize,
            color = palette.textSecondary,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        MotoPillButton(
            label = actionLabel,
            leadingIcon = actionIcon,
            leadingIconSize = 14.dp,
            fontSize = 12.sp,
            horizontalPadding = 12.dp,
            verticalPadding = 5.dp,
            onClick = onAction
        )
    }
}

@Composable
private fun BtConnectedBadge(
    label: String,
    dotSize: Dp = 6.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 11.5.sp
) {
    val palette = MotoTheme.palette
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(dotSize)
                .clip(CircleShape)
                .background(palette.statusReady)
        )
        Text(
            text = label,
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
            color = palette.statusReady
        )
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
    val style = MotoTheme.style
    val cardModifier = if (style.isPixel) {
        modifier
            .padding(end = 2.dp, bottom = 2.dp)
            .pixelSurface(
                fillColor = palette.sheetSurface,
                borderColor = if (selected) palette.accent else style.inkBorder,
                shadowColor = if (selected) palette.accent.copy(alpha = 0.35f) else style.hardShadow,
                bevelColor = style.bevelHighlight,
                pixelUnit = style.pixelUnit,
                shadowOffset = 2.dp
            )
            .tactileClickable(pressedScale = 0.96f, haptic = HapticKind.CLICK, onClick = onClick)
            .padding(7.dp)
    } else {
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(palette.sheetSurface)
            .then(
                if (selected) Modifier.border(2.dp, palette.accent, RoundedCornerShape(14.dp))
                else Modifier
            )
            .tactileClickable(pressedScale = 0.96f, haptic = HapticKind.CLICK, onClick = onClick)
            .padding(7.dp)
    }

    Column(
        modifier = cardModifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(if (style.isPixel) PixelSteppedShape(1.dp) else RoundedCornerShape(9.dp))
                .then(if (style.isPixel) Modifier.border(1.dp, style.inkBorder) else Modifier)
        ) {
            when (preset) {
                BuiltinMapPreset.CN_AUTO -> {
                    if (style.isPixel) {
                        drawRect(Color(0xFF4CDC48))
                        drawRect(Color(0xFF2088F8), size = size.copy(width = size.width * 0.44f))
                    } else {
                        drawRect(MotoMapColors.SwatchDark, size = size.copy(width = size.width * 0.5f))
                        drawRect(
                            MotoMapColors.SwatchLight,
                            topLeft = Offset(size.width * 0.5f, 0f),
                            size = size.copy(width = size.width * 0.5f)
                        )
                    }
                }
                BuiltinMapPreset.CN_DARK_TELEMETRY -> drawRect(MotoMapColors.SwatchDark)
                BuiltinMapPreset.CN_FAST_ROAD,
                BuiltinMapPreset.VECTOR_POSITRON,
                BuiltinMapPreset.CN_AMAP_ROAD,
                BuiltinMapPreset.CUSTOM_BYOK -> drawRect(MotoMapColors.SwatchLight)
                BuiltinMapPreset.CN_FAST_SAT -> drawRect(MotoMapColors.SwatchSatellite)
                BuiltinMapPreset.PIXEL_TERRAIN -> drawRect(MotoMapColors.SwatchPixelTerrain)
            }

            val routePath = Path().apply {
                if (style.isPixel) {
                    moveTo(size.width * 0.14f, size.height * 0.78f)
                    lineTo(size.width * 0.42f, size.height * 0.78f)
                    lineTo(size.width * 0.42f, size.height * 0.32f)
                    lineTo(size.width * 0.86f, size.height * 0.32f)
                } else {
                    moveTo(size.width * 0.14f, size.height * 0.78f)
                    quadraticTo(
                        size.width * 0.48f,
                        size.height * 0.22f,
                        size.width * 0.86f,
                        size.height * 0.28f
                    )
                }
            }
            drawPath(
                path = routePath,
                color = if (style.isPixel) PixelMotoPalette.accent else MotoMapColors.SwatchRoute,
                style = Stroke(
                    width = 6.5f,
                    cap = if (style.isPixel) StrokeCap.Square else StrokeCap.Round
                )
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = stringResource(preset.shortTitleRes),
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) palette.textPrimary else palette.textSecondary,
            maxLines = 1
        )
    }
}

/**
 * Compact collapsible dropdown / accordion selector for paired Bluetooth helmet headsets.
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
    val style = MotoTheme.style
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
    val connectedCount = remember(selectedDevices) {
        selectedDevices.count { it.isCurrentlyConnected }
    }
    val anySelectedConnected = connectedCount > 0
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (style.isPixel) {
                    Modifier.pixelSurface(
                        fillColor = palette.sheetSurface,
                        borderColor = if (expanded) palette.accent else style.inkBorder,
                        pixelUnit = 1.5.dp
                    )
                } else {
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.sheetSurface)
                        .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                }
            )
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

            val listSep = stringResource(R.string.common_list_sep)
            val summaryText = when {
                selectedDevices.isNotEmpty() -> selectedDevices.joinToString(listSep) { it.displayName }
                selectedKeys.isNotEmpty() -> stringResource(R.string.settings_bt_saved_summary, selectedKeys.size)
                else -> stringResource(R.string.settings_bt_select_placeholder)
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
                BtConnectedBadge(
                    label = if (connectedCount > 1) {
                        stringResource(R.string.settings_bt_connected_multi, connectedCount)
                    } else {
                        stringResource(R.string.settings_bt_connected)
                    }
                )
                Spacer(Modifier.width(4.dp))
            } else if (selectedDevices.size > 1) {
                Text(
                    text = stringResource(R.string.settings_bt_selected_count, selectedDevices.size),
                    fontSize = 11.5.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.width(4.dp))
            } else if (!hasSelection) {
                Text(
                    text = stringResource(R.string.settings_bt_total_count, pairedDevices.size),
                    fontSize = 11.5.sp,
                    color = palette.textMuted
                )
                Spacer(Modifier.width(4.dp))
            }

            MotoExpandableChevron(
                expanded = expanded,
                contentDescription = stringResource(
                    if (expanded) R.string.cd_collapse_bt_list else R.string.cd_expand_bt_list
                ),
                size = 18.dp
            )
        }

        // Unfolded bounded-height option tray
        AnimatedVisibility(
            visible = expanded,
            enter = motoAccordionEnter(),
            exit = motoAccordionExit()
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
                                BtConnectedBadge(
                                    label = stringResource(R.string.settings_bt_connected),
                                    dotSize = 5.5.dp,
                                    fontSize = 11.sp
                                )
                            }

                            Spacer(Modifier.width(10.dp))

                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(if (style.isPixel) PixelSteppedShape(1.dp) else RoundedCornerShape(5.dp))
                                    .background(if (isSelected) palette.accent else Color.Transparent)
                                    .then(
                                        if (!isSelected) {
                                            Modifier.border(
                                                1.5.dp,
                                                if (style.isPixel) style.inkBorder else palette.textMuted.copy(alpha = 0.65f),
                                                if (style.isPixel) PixelSteppedShape(1.dp) else RoundedCornerShape(5.dp)
                                            )
                                        } else if (style.isPixel) {
                                            Modifier.border(1.5.dp, style.inkBorder, PixelSteppedShape(1.dp))
                                        } else {
                                            Modifier
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = if (style.isPixel) PixelIcons.Check else Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = palette.onAccent,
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
                                text = stringResource(R.string.settings_bt_show_other, otherDevices.size),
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
