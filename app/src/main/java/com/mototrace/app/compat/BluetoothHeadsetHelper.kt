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
import java.util.Locale
import java.util.UUID

/**
 * Pure protocol metadata snapshot (Bluetooth SIG Baseband CoD + SDP Profile UUIDs + Android Audio Route).
 * Enables 100% deterministic, brand-agnostic classification and unit testing without string guessing.
 */
data class BtProtocolProfile(
    val majorDeviceClass: Int? = null,
    val deviceClass: Int? = null,
    val serviceUuids16: Set<Int> = emptySet(),
    val activeAudioRouteTypes: Set<Int> = emptySet()
)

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
 * Protocol-driven Bluetooth headset selector & zero-polling runtime monitor:
 * - Identifies devices by hardware MAC address (with API 26-27 audio route fallback) rather than fragile names.
 * - Classifies headset vs. non-headset (car stereo, smartwatch, speaker, TV, HID) strictly via
 *   Bluetooth SIG Class of Device (CoD), SDP Service Profile UUIDs, and Android AudioDeviceInfo types —
 *   zero hardcoded brand or device name dictionaries.
 */
class BluetoothHeadsetHelper(
    context: Context,
    private val configStore: MapConfigStore
) {
    companion object {
        private val BT_SIG_BASE_UUID: UUID = UUID.fromString("00000000-0000-1000-8000-00805f9b34fb")

        // Bluetooth SIG Assigned 16-bit Service Class / GATT UUIDs
        const val UUID16_HSP = 0x1108
        const val UUID16_A2DP_SINK = 0x110B
        const val UUID16_HFP = 0x111E
        const val UUID16_HID = 0x1124
        const val UUID16_HSP_HS = 0x1131
        const val UUID16_BLE_HID = 0x1812
        const val UUID16_LE_AUDIO_ASCS = 0x184E
        const val UUID16_LE_AUDIO_CAS = 0x1853
        const val UUID16_LE_AUDIO_TMAS = 0x1855

        private val VOICE_HEADSET_UUIDS = setOf(UUID16_HSP, UUID16_HSP_HS, UUID16_HFP)
        private val LE_AUDIO_HEADSET_UUIDS = setOf(UUID16_LE_AUDIO_ASCS, UUID16_LE_AUDIO_CAS, UUID16_LE_AUDIO_TMAS)
        private val HID_PERIPHERAL_UUIDS = setOf(UUID16_HID, UUID16_BLE_HID)

        private val HEADSET_COD_CLASSES = setOf(
            BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
            BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
        )

        private val NON_HEADSET_AUDIO_COD_CLASSES = setOf(
            BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_SET_TOP_BOX,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER,
            BluetoothClass.Device.AUDIO_VIDEO_VCR,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_CAMERA,
            BluetoothClass.Device.AUDIO_VIDEO_CAMCORDER,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_MONITOR,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_CONFERENCING
        )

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

        fun extractBluetoothSig16BitUuid(uuid: UUID): Int? {
            if (uuid.leastSignificantBits != BT_SIG_BASE_UUID.leastSignificantBits) return null
            val lower32Mask = 0x00000000FFFFFFFFL
            if ((uuid.mostSignificantBits and lower32Mask) != (BT_SIG_BASE_UUID.mostSignificantBits and lower32Mask)) {
                return null
            }
            val assigned = uuid.mostSignificantBits ushr 32
            return if (assigned in 0L..0xFFFFL) assigned.toInt() else null
        }

        /**
         * Evaluates whether a Bluetooth device is a wearable headset/intercom strictly from
         * Bluetooth SIG CoD, SDP service UUIDs, and Android Audio route types.
         */
        fun isLikelyHeadsetByProtocol(profile: BtProtocolProfile): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (AudioDeviceInfo.TYPE_BLE_SPEAKER in profile.activeAudioRouteTypes) return false
                if (AudioDeviceInfo.TYPE_BLE_HEADSET in profile.activeAudioRouteTypes) return true
            }

            val hasVoiceUuid = profile.serviceUuids16.any { it in VOICE_HEADSET_UUIDS }
            val hasHidUuid = profile.serviceUuids16.any { it in HID_PERIPHERAL_UUIDS }
            if (hasHidUuid && !hasVoiceUuid) {
                return false
            }

            val devCls = profile.deviceClass
            val majorCls = profile.majorDeviceClass

            if (devCls != null) {
                if (devCls in NON_HEADSET_AUDIO_COD_CLASSES) return false
                if (devCls in HEADSET_COD_CLASSES) return true
            }

            if (majorCls != null &&
                majorCls != BluetoothClass.Device.Major.AUDIO_VIDEO &&
                majorCls != BluetoothClass.Device.Major.UNCATEGORIZED
            ) {
                // Rejects Major.WEARABLE (watches/bands), PERIPHERAL (mice/keyboards), COMPUTER, PHONE, HEALTH, etc.
                return false
            }

            // Dual-mode / BLE audio earbuds sometimes report Major.UNCATEGORIZED in CoD while exposing SDP UUIDs
            val hasStereoSink = UUID16_A2DP_SINK in profile.serviceUuids16
            val hasLeAudio = profile.serviceUuids16.any { it in LE_AUDIO_HEADSET_UUIDS }
            if ((hasVoiceUuid && hasStereoSink) || hasLeAudio) {
                return true
            }

            // Fallback when BLUETOOTH_CONNECT is ungranted and only live AudioManager route is inspectable:
            // Bidirectional SCO voice channel indicates hands-free/headset rather than A2DP-only speaker/TV.
            if (devCls == null && AudioDeviceInfo.TYPE_BLUETOOTH_SCO in profile.activeAudioRouteTypes) {
                return true
            }

            return false
        }

        private fun normalizeMacKey(mac: String): String = mac.trim().uppercase(Locale.ROOT)
        private fun fallbackNameKey(name: String): String = "name:${name.trim().lowercase(Locale.ROOT)}"
    }

    private data class ActiveBtAudioEndpoint(
        val macKey: String?,
        val displayName: String,
        val routeTypes: Set<Int>
    )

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
        val selectedKeys = cfg.selectedHeadsetKeys
        val prev = _state.value
        if (!cfg.enableBluetoothAssist || selectedKeys.isEmpty()) {
            val cleared = HeadsetRuntimeState()
            if (prev != cleared) {
                DiagnosticLogManager.log(
                    "BT",
                    "Headset gate inactive (btExclusive=${cfg.enableBluetoothAssist}, selectedCount=${selectedKeys.size})"
                )
            }
            _state.value = cleared
            return
        }

        val activeEndpoints = queryActiveBluetoothAudioEndpoints()
        val bondedMacToName = queryBondedMacToDisplayName()

        val matchedEndpoint = activeEndpoints.firstOrNull { ep ->
            val directKeyMatch = (ep.macKey != null && ep.macKey in selectedKeys) ||
                fallbackNameKey(ep.displayName) in selectedKeys
            if (directKeyMatch) return@firstOrNull true

            // API 26-27 fallback when AudioDeviceInfo lacks MAC address: match via bonded MAC's current alias
            ep.macKey == null && selectedKeys.any { selKey ->
                bondedMacToName[selKey]?.equals(ep.displayName, ignoreCase = true) == true
            }
        }

        val nowConnected = matchedEndpoint != null
        val disconnectedAt = if (prev.isSelectedHeadsetConnected && !nowConnected) {
            System.currentTimeMillis()
        } else {
            prev.lastSelectedDisconnectedAtMs
        }

        val next = HeadsetRuntimeState(
            isSelectedHeadsetConnected = nowConnected,
            connectedDeviceName = matchedEndpoint?.displayName,
            lastSelectedDisconnectedAtMs = disconnectedAt
        )
        if (prev.isSelectedHeadsetConnected != next.isSelectedHeadsetConnected ||
            prev.connectedDeviceName != next.connectedDeviceName
        ) {
            val routeSummary = activeEndpoints.joinToString("; ") {
                "${it.displayName}(${DiagnosticLogManager.maskDeviceKey(it.macKey)},types=${it.routeTypes})"
            }.ifEmpty { "none" }
            DiagnosticLogManager.log(
                "BT",
                "Selected headset state -> connected=$nowConnected, device=${next.connectedDeviceName ?: "-"}, activeBtRoutes=[$routeSummary]"
            )
        }
        _state.value = next
    }

    fun describeDiagnosticSnapshot(): String {
        val activeEndpoints = queryActiveBluetoothAudioEndpoints()
        val routes = activeEndpoints.joinToString("; ") {
            "${it.displayName}(${DiagnosticLogManager.maskDeviceKey(it.macKey)},types=${it.routeTypes})"
        }.ifEmpty { "none" }
        val st = _state.value
        return "selectedConnected=${st.isSelectedHeadsetConnected}(${st.connectedDeviceName ?: "-"}), activeBtAudioRoutes=[$routes]"
    }

    private fun queryActiveBluetoothAudioEndpoints(): List<ActiveBtAudioEndpoint> {
        val outputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
            .filter { isBluetoothAudioType(it.type) }

        data class MutableEndpoint(
            var macKey: String?,
            var displayName: String,
            val types: MutableSet<Int> = mutableSetOf()
        )

        val grouped = linkedMapOf<String, MutableEndpoint>()
        for (info in outputs) {
            val rawAddr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { info.address?.trim() }.getOrNull()
            } else {
                null
            }
            val validMac = rawAddr?.takeIf { it.contains(':') && it != "00:00:00:00:00:00" }
                ?.let(::normalizeMacKey)
            val prodName = info.productName?.toString()?.trim().orEmpty()
            if (validMac == null && (prodName.isBlank() || prodName.equals(Build.MODEL, ignoreCase = true))) {
                continue
            }
            val groupKey = validMac ?: fallbackNameKey(prodName)
            val entry = grouped.getOrPut(groupKey) {
                MutableEndpoint(
                    macKey = validMac,
                    displayName = prodName.ifBlank { validMac ?: "" }
                )
            }
            if (entry.displayName.isBlank() && prodName.isNotBlank()) {
                entry.displayName = prodName
            }
            entry.types += info.type
        }

        return grouped.values.map {
            ActiveBtAudioEndpoint(
                macKey = it.macKey,
                displayName = it.displayName,
                routeTypes = it.types.toSet()
            )
        }
    }

    private fun isBluetoothAudioType(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
            return true
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
    }

    @SuppressLint("MissingPermission")
    private fun queryBondedMacToDisplayName(): Map<String, String> {
        if (!hasBluetoothConnectPermission(appContext)) return emptyMap()
        return runCatching {
            val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.bondedDevices.orEmpty().mapNotNull { dev ->
                val addr = dev.address?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val label = resolveDeviceDisplayName(dev)
                if (label.isBlank()) null else normalizeMacKey(addr) to label
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    @SuppressLint("MissingPermission")
    private fun resolveDeviceDisplayName(dev: BluetoothDevice): String {
        val hwName = dev.name?.trim().orEmpty()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            dev.alias?.trim()?.takeIf { it.isNotBlank() } ?: hwName
        } else {
            hwName
        }
    }

    @SuppressLint("MissingPermission")
    fun listSystemBluetoothDevices(): List<SelectableBtDevice> {
        val activeEndpoints = queryActiveBluetoothAudioEndpoints()
        val activeByMac = activeEndpoints.mapNotNull { ep -> ep.macKey?.let { it to ep } }.toMap()
        val activeByName = activeEndpoints.associateBy { it.displayName.lowercase(Locale.ROOT) }
        val result = linkedMapOf<String, SelectableBtDevice>()

        // 1. Bonded system Bluetooth devices (classified via CoD + SDP UUIDs + active audio route)
        if (hasBluetoothConnectPermission(appContext)) {
            runCatching {
                val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val bonded = bm?.adapter?.bondedDevices.orEmpty()
                for (dev in bonded) {
                    val mac = dev.address?.takeIf { it.isNotBlank() }?.let(::normalizeMacKey) ?: continue
                    val display = resolveDeviceDisplayName(dev).ifBlank { mac }
                    val matchedActive = activeByMac[mac] ?: activeByName[display.lowercase(Locale.ROOT)]

                    val btClass = runCatching { dev.bluetoothClass }.getOrNull()
                    val uuids16 = runCatching {
                        dev.uuids?.mapNotNull { extractBluetoothSig16BitUuid(it.uuid) }?.toSet().orEmpty()
                    }.getOrDefault(emptySet())

                    val profile = BtProtocolProfile(
                        majorDeviceClass = btClass?.majorDeviceClass,
                        deviceClass = btClass?.deviceClass,
                        serviceUuids16 = uuids16,
                        activeAudioRouteTypes = matchedActive?.routeTypes.orEmpty()
                    )

                    result[mac] = SelectableBtDevice(
                        key = mac,
                        displayName = display,
                        isLikelyHeadset = isLikelyHeadsetByProtocol(profile),
                        isCurrentlyConnected = matchedActive != null
                    )
                }
            }
        }

        // 2. Currently active Bluetooth audio routes not yet covered above (e.g. before BLUETOOTH_CONNECT grant)
        for (ep in activeEndpoints) {
            val key = ep.macKey ?: fallbackNameKey(ep.displayName)
            if (result.containsKey(key)) continue
            val profile = BtProtocolProfile(activeAudioRouteTypes = ep.routeTypes)
            result[key] = SelectableBtDevice(
                key = key,
                displayName = ep.displayName,
                isLikelyHeadset = isLikelyHeadsetByProtocol(profile),
                isCurrentlyConnected = true
            )
        }

        return result.values.sortedWith(
            compareByDescending<SelectableBtDevice> { it.isCurrentlyConnected }
                .thenByDescending { it.isLikelyHeadset }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
        )
    }
}
