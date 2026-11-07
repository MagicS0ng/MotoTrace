package com.mototrace.app

import android.bluetooth.BluetoothClass
import com.mototrace.app.compat.BluetoothHeadsetHelper
import com.mototrace.app.compat.BtProtocolProfile
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.DetectedTransport
import com.mototrace.app.domain.MotoDynamicsEvaluator
import com.mototrace.app.domain.MotoWindowSample
import com.mototrace.app.domain.PhotoGeoMatcher
import com.mototrace.app.domain.RawFix
import com.mototrace.app.domain.RideContextSignals
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.domain.ScannedMediaPhoto
import com.mototrace.app.domain.StateMachineAction
import com.mototrace.app.util.CoordTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MotoTraceDomainTest {

    @Test
    fun `commuter bicycle riding 3km at 18 to 22 kmh is NOT mistaken for motorcycle`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        for (i in 0 until 40) {
            val speed = if (i == 12) 8.0f else 5.5f
            val action = sm.onLocationFix(
                RawFix(
                    timestampMs = baseTs + i * 15_000L,
                    lat = 30.0000 + i * 0.00075,
                    lon = 120.0000,
                    altitudeM = 50.0,
                    speedMps = speed,
                    accuracyM = 6f
                )
            )
            assertFalse(action is StateMachineAction.StartRideWithBackfill)
        }
        assertNotEquals(RideStateMachine.Phase.RECORDING, sm.phase)
    }

    @Test
    fun `car driving at 50 to 80 kmh with flat turns and damped cabin is rejected`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        // Simulate 8 windows (16s) inside a car: low >6Hz vibration (0.22 m/s^2) + 2 flat 90-deg turns (yaw 0.22 rad/s, tilt 0.02 rad/s)
        val carWindows = (0 until 8).map { idx ->
            val turning = idx == 2 || idx == 5
            MotoWindowSample(
                timestampMs = baseTs + idx * 2_000L,
                speedMps = 16.5f, // ~60 km/h
                hfVibRms = 0.22f,
                yawMeanRad = if (turning) 0.22f else 0.02f,
                tiltRmsRad = 0.022f,
                gravityDriftDeg = 1.5f,
                screenInteractive = false,
                hasGyro = true
            )
        }
        val carVerdict = MotoDynamicsEvaluator.evaluate(carWindows, hasSensorHardware = true)
        assertEquals(DetectedTransport.CAR_OR_BUS, carVerdict.transport)

        // Feed GNSS fixes at 60 km/h across 1 km with car IMU verdict -> must reject, never start!
        var rejectedAsCar = false
        for (i in 0 until 8) {
            val action = sm.onLocationFix(
                RawFix(baseTs + i * 10_000L, 30.0000 + i * 0.0015, 120.0000, 40.0, 16.5f, 6f),
                sensorVerdict = carVerdict
            )
            assertFalse(action is StateMachineAction.StartRideWithBackfill)
            if (action is StateMachineAction.RejectedNonMoto && action.detected == DetectedTransport.CAR_OR_BUS) {
                rejectedAsCar = true
            }
        }
        assertTrue("Expected car commute to be actively rejected", rejectedAsCar)
    }

    @Test
    fun `passenger scrolling phone in taxi or bus is rejected`() {
        val baseTs = 1_700_000_000_000L
        val passengerWindows = (0 until 7).map { idx ->
            MotoWindowSample(
                timestampMs = baseTs + idx * 2_000L,
                speedMps = 14.0f, // ~50 km/h
                hfVibRms = 0.25f, // soft seat + human hand absorbs >6Hz vibration
                yawMeanRad = 0.05f,
                tiltRmsRad = 0.35f, // wrist tilting phone
                gravityDriftDeg = 22.0f, // phone orientation shifting in hand
                screenInteractive = true,
                hasGyro = true
            )
        }
        val verdict = MotoDynamicsEvaluator.evaluate(passengerWindows, hasSensorHardware = true)
        assertEquals(DetectedTransport.HANDHELD_PASSENGER, verdict.transport)
    }

    @Test
    fun `high speed rail is blocked on cruise AND retroactively aborted if started during station departure`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        // Case A: Direct high-speed rail fix (230 km/h = 63.9 m/s) -> immediate rejection
        val hsrDirect = sm.onLocationFix(
            RawFix(baseTs, 31.0000, 121.0000, 15.0, 63.9f, 12f)
        )
        assertTrue(hsrDirect is StateMachineAction.RejectedNonMoto)
        assertEquals(DetectedTransport.HIGH_SPEED_RAIL, (hsrDirect as StateMachineAction.RejectedNonMoto).detected)

        // Case B: Suppose an auto-started session somehow entered RECORDING near station (e.g. 60 -> 110 km/h),
        // and then the train accelerates past 145 km/h (45 m/s = 162 km/h) -> must emit AbortFalsePositiveRide!
        val smStation = RideStateMachine()
        smStation.onLocationFix(RawFix(baseTs, 31.0000, 121.0000, 15.0, 15f, 8f))
        smStation.onLocationFix(RawFix(baseTs + 15_000L, 31.0020, 121.0000, 15.0, 22f, 8f))
        smStation.onLocationFix(RawFix(baseTs + 30_000L, 31.0045, 121.0000, 15.0, 28f, 8f))
        val started = smStation.onLocationFix(RawFix(baseTs + 45_000L, 31.0075, 121.0000, 15.0, 32f, 8f))
        assertTrue(started is StateMachineAction.StartRideWithBackfill)

        // Train accelerates to 172 km/h (47.8 m/s) -> immediately retroactively aborts false ride!
        val abortAction = smStation.onLocationFix(
            RawFix(baseTs + 65_000L, 31.0150, 121.0000, 15.0, 47.8f, 10f)
        )
        assertTrue(abortAction is StateMachineAction.AbortFalsePositiveRide)
        assertEquals(
            DetectedTransport.HIGH_SPEED_RAIL,
            (abortAction as StateMachineAction.AbortFalsePositiveRide).detected
        )
        assertEquals(RideStateMachine.Phase.IDLE, smStation.phase)
    }

    @Test
    fun `real motorcycle with banked lean turns and road vibration auto-starts and backfills origin`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        // Simulate 6 windows (12s) of real motorcycle dynamics: fork/engine >6Hz vibration (0.95 m/s^2)
        // + 2 coordinated banked turns (yaw 0.16 rad/s coupled with lean roll 0.14 rad/s)
        val motoWindows = (0 until 6).map { idx ->
            val cornering = idx == 1 || idx == 4
            MotoWindowSample(
                timestampMs = baseTs + idx * 2_000L,
                speedMps = 12.5f, // ~45 km/h
                hfVibRms = 0.95f,
                yawMeanRad = if (cornering) 0.16f else 0.03f,
                tiltRmsRad = if (cornering) 0.14f else 0.07f,
                gravityDriftDeg = 3.0f,
                screenInteractive = true, // mounted on handlebar with navigation screen on!
                hasGyro = true
            )
        }
        val motoVerdict = MotoDynamicsEvaluator.evaluate(motoWindows, hasSensorHardware = true)
        assertEquals(DetectedTransport.MOTORCYCLE, motoVerdict.transport)
        assertTrue(motoVerdict.motoConfidence >= 0.62f)

        // Leave residential gate slowly at 5.0 m/s (~18 km/h), then ride > 550m at 12.5 m/s (~45 km/h)
        sm.onLocationFix(RawFix(baseTs, 30.0000, 120.0000, 100.0, 5.0f, 6f), motoVerdict)
        sm.onLocationFix(RawFix(baseTs + 15_000L, 30.0018, 120.0000, 102.0, 12.5f, 6f), motoVerdict)
        sm.onLocationFix(RawFix(baseTs + 30_000L, 30.0036, 120.0000, 105.0, 12.5f, 6f), motoVerdict)
        val trigger = sm.onLocationFix(RawFix(baseTs + 45_000L, 30.0056, 120.0000, 108.0, 12.5f, 6f), motoVerdict)

        assertTrue(trigger is StateMachineAction.StartRideWithBackfill)
        val backfilled = (trigger as StateMachineAction.StartRideWithBackfill).initialPoints
        assertEquals(4, backfilled.size)
        assertEquals(30.0000, backfilled.first().lat, 1e-6)
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)
    }

    @Test
    fun `pause after 3 min stationary, resume on ride, and auto-finish after 40 min idle`() {
        val sm = RideStateMachine()
        val t0 = 1_700_000_000_000L

        sm.forceManualStart(RawFix(t0, 31.0000, 121.0000, 20.0, 10f, 5f))
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        val t1 = t0 + 20_000L
        val move1 = sm.onLocationFix(RawFix(t1, 31.0020, 121.0000, 20.0, 10f, 5f))
        assertTrue(move1 is StateMachineAction.AppendPoint)

        val pauseFix = sm.onLocationFix(RawFix(t1 + 185_000L, 31.00202, 121.00001, 20.0, 0.0f, 6f))
        assertTrue(pauseFix is StateMachineAction.EnterPaused)
        assertEquals(RideStateMachine.Phase.PAUSED, sm.phase)

        val tResume = t1 + 300_000L
        val resumeFix = sm.onLocationFix(RawFix(tResume, 31.0035, 121.0000, 21.0, 9.5f, 6f))
        assertTrue(resumeFix is StateMachineAction.ResumeAndAppend)
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        sm.onLocationFix(RawFix(tResume + 4 * 60_000L, 31.00351, 121.00001, 21.0, 0f, 6f))
        assertEquals(RideStateMachine.Phase.PAUSED, sm.phase)

        val finishAction = sm.onLocationFix(RawFix(tResume + 41 * 60_000L, 31.00352, 121.00002, 21.0, 0f, 6f))
        assertTrue(finishAction is StateMachineAction.AutoFinishRide)
        assertEquals(RideStateMachine.Phase.IDLE, sm.phase)
    }

    @Test
    fun `photo matcher uses EXIF GPS when available and interpolates along track when missing`() {
        val track = listOf(
            TrackPointEntity(1, rideId = 7L, timestampMs = 1_000L, lat = 29.0000, lon = 99.0000, altitudeM = 3000.0, speedMps = 10f, accuracyM = 5f),
            TrackPointEntity(2, rideId = 7L, timestampMs = 11_000L, lat = 29.0100, lon = 99.0200, altitudeM = 3100.0, speedMps = 10f, accuracyM = 5f)
        )

        val photos = listOf(
            ScannedMediaPhoto(
                mediaStoreId = 101L,
                contentUri = "content://media/external/images/media/101",
                displayName = "IMG_EXIF.JPG",
                takenAtMs = 4_000L,
                exifLat = 29.1234,
                exifLon = 99.5678,
                exifAltitudeM = 3055.0
            ),
            ScannedMediaPhoto(
                mediaStoreId = 102L,
                contentUri = "content://media/external/images/media/102",
                displayName = "IMG_NO_GPS.JPG",
                takenAtMs = 6_000L,
                exifLat = null,
                exifLon = null,
                exifAltitudeM = null
            )
        )

        val matched = PhotoGeoMatcher.matchPhotosToTrack(7L, photos, track)
        assertEquals(2, matched.size)
        assertFalse(matched[0].isInterpolated)
        assertTrue(matched[1].isInterpolated)
        assertEquals(29.0050, matched[1].lat, 1e-6)
        assertEquals(99.0100, matched[1].lon, 1e-6)
        assertEquals(3050.0, matched[1].altitudeM ?: 0.0, 1e-3)
    }

    @Test
    fun `wgs84ToGcj02 offsets mainland China coordinates and preserves overseas coordinates`() {
        val (gcjLat, gcjLon) = CoordTransform.wgs84ToGcj02(30.6586, 104.0648)
        val offsetMeters = CoordTransform.haversineMeters(30.6586, 104.0648, gcjLat, gcjLon)
        assertTrue(offsetMeters in 100.0..1000.0)

        val (tokyoLat, tokyoLon) = CoordTransform.wgs84ToGcj02(35.6762, 139.6503)
        assertEquals(35.6762, tokyoLat, 1e-9)
        assertEquals(139.6503, tokyoLon, 1e-9)
    }

    @Test
    fun `bluetooth SIG protocol classifier distinguishes headsets from car audio wearables and speakers without name hardcoding`() {
        // 1. Standard Bluetooth SIG Wearable Headset / Headphones / Handsfree CoD -> true regardless of alias
        assertTrue(
            BluetoothHeadsetHelper.isLikelyHeadsetByProtocol(
                BtProtocolProfile(
                    majorDeviceClass = BluetoothClass.Device.Major.AUDIO_VIDEO,
                    deviceClass = BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET
                )
            )
        )
        assertTrue(
            BluetoothHeadsetHelper.isLikelyHeadsetByProtocol(
                BtProtocolProfile(
                    majorDeviceClass = BluetoothClass.Device.Major.AUDIO_VIDEO,
                    deviceClass = BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES
                )
            )
        )

        // 2. Dual-mode UNCATEGORIZED earbuds exposing standard HFP (0x111E) + A2DP Sink (0x110B) SDP UUIDs -> true
        val hfp16 = BluetoothHeadsetHelper.extractBluetoothSig16BitUuid(
            UUID.fromString("0000111e-0000-1000-8000-00805f9b34fb")
        )
        val a2dp16 = BluetoothHeadsetHelper.extractBluetoothSig16BitUuid(
            UUID.fromString("0000110b-0000-1000-8000-00805f9b34fb")
        )
        assertEquals(BluetoothHeadsetHelper.UUID16_HFP, hfp16)
        assertEquals(BluetoothHeadsetHelper.UUID16_A2DP_SINK, a2dp16)
        assertTrue(
            BluetoothHeadsetHelper.isLikelyHeadsetByProtocol(
                BtProtocolProfile(
                    majorDeviceClass = BluetoothClass.Device.Major.UNCATEGORIZED,
                    serviceUuids16 = setOfNotNull(hfp16, a2dp16)
                )
            )
        )

        // 3. Car Stereo, Smartwatch, Loudspeaker, TV, and HID Peripheral -> false (triggers user confirmation dialog)
        assertFalse(
            BluetoothHeadsetHelper.isLikelyHeadsetByProtocol(
                BtProtocolProfile(
                    majorDeviceClass = BluetoothClass.Device.Major.AUDIO_VIDEO,
                    deviceClass = BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
                )
            )
        )
        assertFalse(
            BluetoothHeadsetHelper.isLikelyHeadsetByProtocol(
                BtProtocolProfile(
                    majorDeviceClass = BluetoothClass.Device.Major.WEARABLE,
                    deviceClass = BluetoothClass.Device.WEARABLE_WRIST_WATCH
                )
            )
        )
        assertFalse(
            BluetoothHeadsetHelper.isLikelyHeadsetByProtocol(
                BtProtocolProfile(
                    majorDeviceClass = BluetoothClass.Device.Major.AUDIO_VIDEO,
                    deviceClass = BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER
                )
            )
        )
        assertFalse(
            BluetoothHeadsetHelper.isLikelyHeadsetByProtocol(
                BtProtocolProfile(
                    majorDeviceClass = BluetoothClass.Device.Major.UNCATEGORIZED,
                    serviceUuids16 = setOf(BluetoothHeadsetHelper.UUID16_HID)
                )
            )
        )
    }

    @Test
    fun `selected helmet bluetooth fast-tracks slow congested motorcycle ride and finishes 8 min after power off`() {
        val sm = RideStateMachine()
        val t0 = 1_700_000_000_000L
        val btConnected = RideContextSignals(
            isSelectedHeadsetConnected = true,
            connectedHeadsetName = "VIMOTO V9S"
        )

        // Congested urban traffic at only 19 km/h (5.3 m/s) — without helmet BT a watch/phone cannot distinguish this from a bike!
        // With selected helmet BT connected, >= 200m displacement cleanly starts recording and backfills origin.
        sm.onLocationFix(RawFix(t0, 30.0000, 120.0000, 50.0, 5.3f, 6f), contextSignals = btConnected)
        sm.onLocationFix(RawFix(t0 + 20_000L, 30.0010, 120.0000, 50.0, 5.3f, 6f), contextSignals = btConnected)
        val startAction = sm.onLocationFix(
            RawFix(t0 + 40_000L, 30.0021, 120.0000, 50.0, 5.3f, 6f), // ~233m net displacement
            contextSignals = btConnected
        )
        assertTrue(startAction is StateMachineAction.StartRideWithBackfill)
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        // Park bike at tPark and power off helmet headset 20s later
        val tPark = t0 + 60_000L
        sm.onLocationFix(RawFix(tPark, 30.0030, 120.0000, 50.0, 5.3f, 6f), contextSignals = btConnected)

        val btPoweredOff = RideContextSignals(
            isSelectedHeadsetConnected = false,
            connectedHeadsetName = null,
            lastHeadsetDisconnectedAtMs = tPark + 20_000L
        )

        // Stationary for 3.5 min -> enters PAUSED
        val pauseAction = sm.onLocationFix(
            RawFix(tPark + 210_000L, 30.00301, 120.00001, 50.0, 0f, 6f),
            contextSignals = btPoweredOff
        )
        assertTrue(pauseAction is StateMachineAction.EnterPaused)
        assertEquals(RideStateMachine.Phase.PAUSED, sm.phase)

        // Stationary for 8.5 min with helmet powered off -> auto-finishes immediately without waiting 40 min!
        val earlyFinish = sm.onLocationFix(
            RawFix(tPark + 9 * 60_000L, 30.00302, 120.00002, 50.0, 0f, 6f),
            contextSignals = btPoweredOff
        )
        assertTrue(earlyFinish is StateMachineAction.AutoFinishRide)
        assertEquals(RideStateMachine.Phase.IDLE, sm.phase)
    }

    @Test
    fun `high speed rail is still blocked even when user wears selected bluetooth earbuds`() {
        val sm = RideStateMachine()
        val btConnected = RideContextSignals(
            isSelectedHeadsetConnected = true,
            connectedHeadsetName = "Galaxy Buds3 Pro"
        )
        val action = sm.onLocationFix(
            RawFix(1_700_000_000_000L, 31.0, 121.0, 15.0, 55.0f, 10f), // 198 km/h
            contextSignals = btConnected
        )
        assertTrue(action is StateMachineAction.RejectedNonMoto)
        assertEquals(DetectedTransport.HIGH_SPEED_RAIL, (action as StateMachineAction.RejectedNonMoto).detected)
    }

    @Test
    fun `SHL bicycle pedaling cadence signature is actively rejected as LOW_SPEED`() {
        val baseTs = 1_700_000_000_000L
        val bikeWindows = (0 until 6).map { idx ->
            MotoWindowSample(
                timestampMs = baseTs + idx * 2_000L,
                speedMps = 6.2f,          // ~22.3 km/h fast cycling
                hfVibRms = 0.34f,         // weak >6.4Hz engine harmonics
                cadenceBandRms = 1.55f,   // strong ~1.2Hz rhythmic leg pedaling bounce
                yawMeanRad = 0.04f,
                tiltRmsRad = 0.09f,
                gravityDriftDeg = 3.0f,
                screenInteractive = false,
                hasGyro = true
            )
        }
        val verdict = MotoDynamicsEvaluator.evaluate(bikeWindows, hasSensorHardware = true)
        assertEquals(DetectedTransport.LOW_SPEED, verdict.transport)
        assertTrue(verdict.motoConfidence <= 0.12f)
    }
}
