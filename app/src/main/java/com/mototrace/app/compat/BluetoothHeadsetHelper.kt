package com.mototrace.app.compat

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.mototrace.app.data.MapConfigStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SelectableBtDevice(
    val key: String,
    val displayName: String,
    val isLikelyHeadset: Boolean,
    val isCurrentlyConnected: Boolean
)

data class HeadsetRuntimeState(
    val isSelectedHeadsetConnected: Boolean = false,
    val connectedDeviceName: String? = null,
    val lastSelectedDisconnectedAtMs: Long = 0L
)

/**
 * User-configurable Bluetooth headset detector:
 * - Lists system paired/connected devices so the user can choose their helmet intercom/headset.
 * - Evaluates hardware BluetoothClass + device name heuristics to warn when a selected device
 *   may not be a Bluetooth headset ("这台设备可能不是您的蓝牙耳机，是否确认").
 * - Uses zero-polling AudioManager.registerAudioDeviceCallback() for 0% standby battery drain.
 */
class BluetoothHeadsetHelper(
    private val context: Context,
    private val configStore: MapConfigStore
) {
    companion object {
        private val HEADSET_NAME_HINTS = listOf(
            "vimoto", "维迈通", "cardo", "packtalk", "freecom", "spirit",
            "sena", "塞纳", "asmax", "lexin", "艾骑", "ejeas", "fodsports",
            "freedconn", "v9s", "v8s", "v10x", "helmet", "头盔", "intercom",
            "buds", "airpods", "headset", "headphone", "earphone", "neckband",
            "耳机", "耳麦", "xm4", "xm5", "bose"
        )

        private val NON_HEADSET_EN_REGEX = Regex(
            "(?<![a-z])(car|auto|bmw|audi|benz|mercedes|vw|volkswagen|byd|tesla|geely|changan|toyota|honda|ford|mazda|watch|band|garmin|tv|mouse|keyboard|gamepad|soundbar|speaker)(?![a-z])"
        )

        private val NON_HEADSET_CN_HINTS = listOf(
            "车载", "车机", "手环", "手表", "电视", "投影", "鼠标", "键盘", "手柄", "音箱", "音响", "小爱", "天猫精灵"
        )

        fun normalizeKey(name: String): String = name.trim().lowercase()

        fun hasBluetoothConnectPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        fun checkLikelyHeadsetByNameAndClass(
            name: String,
            btClass: BluetoothClass?
        ): Boolean {
            val lower = name.trim().lowercase()
            if (NON_HEADSET_CN_HINTS.any { lower.contains(it) } || NON_HEADSET_EN_REGEX.containsMatchIn(lower)) {
                return false
            }
            if (HEADSET_NAME_HINTS.any { lower.contains(it) }) {
                return true
            }
            if (btClass != null) {
                val devCls = btClass.deviceClass
                if (devCls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
                    devCls == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER ||
                    devCls == BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO ||
                    devCls == BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER
                ) {
                    return false
                }
                if (devCls == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
                    devCls == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE ||
                    devCls == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES
                ) {
                    return true
                }
                if (btClass.majorDeviceClass != BluetoothClass.Device.Major.AUDIO_VIDEO) {
                    return false
                }
            }
            return false
        }
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var registered = false

    private val _state = MutableStateFlow(HeadsetRuntimeState())
    val state: StateFlow<HeadsetRuntimeState> = _state.asStateFlow()

    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshActiveState()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshActiveState()
        }
    }

    fun start() {
        if (!registered) {
            audioManager?.registerAudioDeviceCallback(audioCallback, Handler(Looper.getMainLooper()))
            registered = true
        }
        refreshActiveState()
    }

    fun refreshActiveState() {
        val cfg = configStore.config.value
        if (!cfg.enableBluetoothAssist || cfg.selectedHeadsetKeys.isEmpty()) {
            _state.value = HeadsetRuntimeState()
            return
        }

        val activeBtNames = getActiveBluetoothAudioNames()
        val matchedName = activeBtNames.firstOrNull { name ->
            normalizeKey(name) in cfg.selectedHeadsetKeys
        }

        val prev = _state.value
        val nowConnected = matchedName != null
        val disconnectedAt = if (prev.isSelectedHeadsetConnected && !nowConnected) {
            System.currentTimeMillis()
        } else {
            prev.lastSelectedDisconnectedAtMs
        }

        _state.value = HeadsetRuntimeState(
            isSelectedHeadsetConnected = nowConnected,
            connectedDeviceName = matchedName,
            lastSelectedDisconnectedAtMs = disconnectedAt
        )
    }

    private fun getActiveBluetoothAudioNames(): List<String> {
        return audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
            ?.mapNotNull { it.productName?.toString()?.trim() }
            ?.filter { it.isNotBlank() && !it.equals(Build.MODEL, ignoreCase = true) }
            ?.distinct()
            .orEmpty()
    }

    @SuppressLint("MissingPermission")
    fun listSystemBluetoothDevices(): List<SelectableBtDevice> {
        val activeSet = getActiveBluetoothAudioNames().associateBy { normalizeKey(it) }
        val result = linkedMapOf<String, SelectableBtDevice>()

        // 1. Currently connected Bluetooth audio routes (available even before BLUETOOTH_CONNECT!)
        for ((key, name) in activeSet) {
            result[key] = SelectableBtDevice(
                key = key,
                displayName = name,
                isLikelyHeadset = checkLikelyHeadsetByNameAndClass(name, null),
                isCurrentlyConnected = true
            )
        }

        // 2. All system paired (bonded) Bluetooth devices
        if (hasBluetoothConnectPermission(appContext)) {
            runCatching {
                val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val bonded: Set<BluetoothDevice> = bm?.adapter?.bondedDevices.orEmpty()
                for (dev in bonded) {
                    val hwName = dev.name?.trim().orEmpty()
                    val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        dev.alias?.trim()?.takeIf { it.isNotBlank() } ?: hwName
                    } else {
                        hwName
                    }
                    if (display.isBlank()) continue
                    val key = normalizeKey(display)
                    val combinedHintName = if (hwName.isNotBlank() && hwName != display) "$display $hwName" else display
                    val likely = checkLikelyHeadsetByNameAndClass(combinedHintName, dev.bluetoothClass)
                    result[key] = SelectableBtDevice(
                        key = key,
                        displayName = display,
                        isLikelyHeadset = likely,
                        isCurrentlyConnected = activeSet.containsKey(key)
                    )
                }
            }
        }

        // Sort: currently connected first, then likely headsets, then alphabetical
        return result.values.sortedWith(
            compareByDescending<SelectableBtDevice> { it.isCurrentlyConnected }
                .thenByDescending { it.isLikelyHeadset }
                .thenBy { it.displayName.lowercase() }
        )
    }
}
