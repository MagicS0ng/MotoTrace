package com.mototrace.app

import android.bluetooth.BluetoothClass
import com.mototrace.app.compat.BluetoothHeadsetHelper
import com.mototrace.app.compat.BtProtocolProfile
import com.mototrace.app.compat.DiagnosticLogManager
import com.mototrace.app.compat.LiveNotificationHelper
import com.mototrace.app.data.db.RideMusicSegmentEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.ElevationProfileInterpolator
import com.mototrace.app.domain.MediaPresenceState
import com.mototrace.app.domain.NowPlayingTrack
import com.mototrace.app.domain.PhotoGeoMatcher
import com.mototrace.app.domain.RawFix
import com.mototrace.app.domain.RideContextSignals
import com.mototrace.app.domain.RideSoundtrackMatcher
import com.mototrace.app.domain.RideSoundtrackSession
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.domain.ScannedMediaPhoto
import com.mototrace.app.domain.SoundtrackStore
import com.mototrace.app.domain.StateMachineAction
import com.mototrace.app.service.TrackingRuntimeState
import com.mototrace.app.ui.RideTrackColors
import com.mototrace.app.util.CoordTransform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MotoTraceDomainTest {

    @Test
    fun `commuter bicycle riding 3km at 18 to 22 kmh is NOT mistaken for motorcycle even with navigation active`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L
        val navCtx = RideContextSignals(
            isBluetoothExclusiveMode = false,
            isNavigationActive = true
        )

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
                ),
                contextSignals = navCtx
            )
            assertFalse(action is StateMachineAction.StartRideWithBackfill)
        }
        assertNotEquals(RideStateMachine.Phase.RECORDING, sm.phase)
    }

    @Test
    fun `navigation trigger gate blocks unassisted background fixes and starts with origin backfill when map navigation is active`() {
        val baseTs = 1_700_000_000_000L

        // 1. Exclusive Bluetooth OFF, but map navigation is NOT running -> background location fixes never trigger
        val smNoGate = RideStateMachine()
        val unassistedCtx = RideContextSignals(
            isBluetoothExclusiveMode = false,
            isNavigationActive = false
        )
        for (i in 0 until 8) {
            val action = smNoGate.onLocationFix(
                RawFix(baseTs + i * 12_000L, 30.0000 + i * 0.0016, 120.0000, 60.0, 14.0f, 6f),
                contextSignals = unassistedCtx
            )
            assertEquals(StateMachineAction.Ignore, action)
            assertEquals(RideStateMachine.Phase.IDLE, smNoGate.phase)
        }

        // 2. Exclusive Bluetooth OFF + map navigation active -> confirms after >= 420m & >= 30s and backfills true origin
        val smNav = RideStateMachine()
        val navActiveCtx = RideContextSignals(
            isBluetoothExclusiveMode = false,
            isNavigationActive = true
        )
        smNav.onLocationFix(RawFix(baseTs, 30.0000, 120.0000, 100.0, 5.0f, 6f), contextSignals = navActiveCtx)
        smNav.onLocationFix(RawFix(baseTs + 15_000L, 30.0015, 120.0000, 102.0, 12.5f, 6f), contextSignals = navActiveCtx)
        smNav.onLocationFix(RawFix(baseTs + 30_000L, 30.0030, 120.0000, 105.0, 12.5f, 6f), contextSignals = navActiveCtx)
        val trigger = smNav.onLocationFix(
            RawFix(baseTs + 45_000L, 30.0046, 120.0000, 108.0, 12.5f, 6f), // > 500m net displacement
            contextSignals = navActiveCtx
        )

        assertTrue(trigger is StateMachineAction.StartRideWithBackfill)
        val backfilled = (trigger as StateMachineAction.StartRideWithBackfill).initialPoints
        assertEquals(4, backfilled.size)
        assertEquals(30.0000, backfilled.first().lat, 1e-6)
        assertEquals(RideStateMachine.Phase.RECORDING, smNav.phase)
    }

    @Test
    fun `high speed rail speed is blocked before start while confirmed rides never self-delete on highway overtakes`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L
        val btConnected = RideContextSignals(
            isBluetoothExclusiveMode = true,
            hasSelectedHeadsetConfigured = true,
            isSelectedHeadsetConnected = true,
            connectedHeadsetName = "Galaxy Buds3 Pro"
        )

        // 1. Connecting earbuds aboard cruising high-speed rail (198 km/h = 55 m/s) stays IDLE
        val hsrDirect = sm.onLocationFix(
            RawFix(baseTs, 31.0000, 121.0000, 15.0, 55.0f, 10f),
            contextSignals = btConnected
        )
        assertEquals(StateMachineAction.Ignore, hsrDirect)
        assertEquals(RideStateMachine.Phase.IDLE, sm.phase)

        // 2. Once a genuine ride is confirmed in RECORDING, a fast highway overtake (42 m/s ~ 151 km/h) appends normally and NEVER deletes the ride
        sm.onLocationFix(RawFix(baseTs + 10_000L, 30.0000, 120.0000, 50.0, 8.0f, 6f), contextSignals = btConnected)
        sm.onLocationFix(RawFix(baseTs + 22_000L, 30.0008, 120.0000, 50.0, 12.0f, 6f), contextSignals = btConnected)
        sm.onLocationFix(RawFix(baseTs + 34_000L, 30.0016, 120.0000, 50.0, 14.0f, 6f), contextSignals = btConnected)
        val started = sm.onLocationFix(
            RawFix(baseTs + 46_000L, 30.0025, 120.0000, 50.0, 16.0f, 6f),
            contextSignals = btConnected
        )
        assertTrue(started is StateMachineAction.StartRideWithBackfill)
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        val fastFix = sm.onLocationFix(
            RawFix(baseTs + 60_000L, 30.0070, 120.0000, 50.0, 42.0f, 8f),
            contextSignals = btConnected
        )
        assertTrue(fastFix is StateMachineAction.AppendPoint)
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
    fun `selected helmet bluetooth fast-tracks slow congested motorcycle ride after sustained movement and finishes 8 min after power off`() {
        val sm = RideStateMachine()
        val t0 = 1_700_000_000_000L
        val btConnected = RideContextSignals(
            isBluetoothExclusiveMode = true,
            hasSelectedHeadsetConfigured = true,
            isSelectedHeadsetConnected = true,
            connectedHeadsetName = "VIMOTO V9S"
        )

        // Congested urban traffic at only 19 km/h (5.3 m/s):
        // Early 1..3 fixes buffer without prematurely starting, then 4th fix (>= 30s & >= 220m) confirms and backfills origin!
        val f1 = sm.onLocationFix(RawFix(t0, 30.0000, 120.0000, 50.0, 5.3f, 6f), contextSignals = btConnected)
        assertTrue(f1 is StateMachineAction.BufferingCandidate)
        val f2 = sm.onLocationFix(RawFix(t0 + 12_000L, 30.0008, 120.0000, 50.0, 5.3f, 6f), contextSignals = btConnected)
        assertTrue(f2 is StateMachineAction.BufferingCandidate)
        val f3 = sm.onLocationFix(RawFix(t0 + 24_000L, 30.0016, 120.0000, 50.0, 5.3f, 6f), contextSignals = btConnected)
        assertTrue(f3 is StateMachineAction.BufferingCandidate)
        assertNotEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        val startAction = sm.onLocationFix(
            RawFix(t0 + 36_000L, 30.0024, 120.0000, 50.0, 5.3f, 6f), // ~267m net displacement over 36s & 4 fixes
            contextSignals = btConnected
        )
        assertTrue(startAction is StateMachineAction.StartRideWithBackfill)
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        // Park bike at tPark and power off helmet headset 20s later
        val tPark = t0 + 60_000L
        sm.onLocationFix(RawFix(tPark, 30.0030, 120.0000, 50.0, 5.3f, 6f), contextSignals = btConnected)

        val btPoweredOff = RideContextSignals(
            isBluetoothExclusiveMode = true,
            hasSelectedHeadsetConfigured = true,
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
    fun `exclusive bluetooth mode blocks all passive detections when headset is not connected`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        val btExclusiveDisconnected = RideContextSignals(
            isBluetoothExclusiveMode = true,
            hasSelectedHeadsetConfigured = true,
            isSelectedHeadsetConnected = false,
            isNavigationActive = true
        )

        for (i in 0 until 8) {
            val action = sm.onLocationFix(
                RawFix(baseTs + i * 12_000L, 30.0000 + i * 0.0016, 120.0000, 60.0, 13.5f, 5f),
                contextSignals = btExclusiveDisconnected
            )
            assertEquals(StateMachineAction.Ignore, action)
            assertEquals(RideStateMachine.Phase.IDLE, sm.phase)
        }
    }

    @Test
    fun `connecting bluetooth headset never immediately starts ride on stationary or coarse location jump`() {
        val sm = RideStateMachine()
        val t0 = 1_700_000_000_000L
        val btConnected = RideContextSignals(
            isBluetoothExclusiveMode = true,
            hasSelectedHeadsetConfigured = true,
            isSelectedHeadsetConnected = true,
            connectedHeadsetName = "Cardo Packtalk"
        )

        // 1. Stationary fix upon turning on headset indoors / beside parked bike
        val a1 = sm.onLocationFix(
            RawFix(t0, 30.0000, 120.0000, 50.0, 0f, 15f, hasHardwareSpeed = false),
            contextSignals = btConnected
        )
        assertEquals(StateMachineAction.Ignore, a1)
        assertEquals(RideStateMachine.Phase.IDLE, sm.phase)

        // 2. Coarse cell/Wi-Fi -> GNSS snap of 320m with accuracy 24m and no hardware Doppler speed
        val a2 = sm.onLocationFix(
            RawFix(t0 + 6_000L, 30.0029, 120.0000, 50.0, 0f, 24f, hasHardwareSpeed = false),
            contextSignals = btConnected
        )
        assertEquals(StateMachineAction.Ignore, a2)
        assertEquals(RideStateMachine.Phase.IDLE, sm.phase)

        // 3. Even 2 genuine moving fixes 260m apart within 15s stay in CANDIDATE and do NOT prematurely start
        sm.onLocationFix(
            RawFix(t0 + 20_000L, 30.0030, 120.0000, 50.0, 8.5f, 6f, hasHardwareSpeed = true),
            contextSignals = btConnected
        )
        val a4 = sm.onLocationFix(
            RawFix(t0 + 35_000L, 30.0054, 120.0000, 50.0, 8.5f, 6f, hasHardwareSpeed = true),
            contextSignals = btConnected
        )
        assertTrue(a4 is StateMachineAction.BufferingCandidate)
        assertEquals(RideStateMachine.Phase.CANDIDATE, sm.phase)
    }

    @Test
    fun `Live notification spec promotes ONLY confirmed rides and never promotes idle bluetooth standby`() {
        // 1. Quiet idle without helmet -> does NOT promote
        val idleState = TrackingRuntimeState(
            isServiceRunning = true,
            phase = RideStateMachine.Phase.IDLE
        )
        val idleSpec = LiveNotificationHelper.buildSpec(idleState)
        assertFalse(idleSpec.shouldPromote)
        assertNull(idleSpec.chipText)

        // 2. Bluetooth headset connected in IDLE or CANDIDATE -> MUST NOT promote live riding capsule!
        val btStandbySpec = LiveNotificationHelper.buildSpec(
            idleState.copy(isBluetoothExclusiveMode = true, isSelectedHeadsetConnected = true)
        )
        assertFalse(btStandbySpec.shouldPromote)
        assertNull(btStandbySpec.chipText)

        val candSpec = LiveNotificationHelper.buildSpec(
            idleState.copy(phase = RideStateMachine.Phase.CANDIDATE, isSelectedHeadsetConnected = true, candidateMeters = 120.0)
        )
        assertFalse(candSpec.shouldPromote)

        // 3. Active recording -> promotes Terracotta capsule + ProgressStyle stage + live chronometer + <=7 char chip
        val recState = TrackingRuntimeState(
            isServiceRunning = true,
            phase = RideStateMachine.Phase.RECORDING,
            activeRideId = 42L,
            activeRideStartMs = 1_700_000_000_000L,
            liveDistanceMeters = 38_420.0,
            liveMaxAltM = 2150.0
        )
        val recSpec = LiveNotificationHelper.buildSpec(recState)
        assertTrue(recSpec.shouldPromote)
        assertTrue(recSpec.showChronometer)
        assertEquals("38.4km", recSpec.chipText)
        assertTrue((recSpec.chipText ?: "").length <= 7)
        assertTrue(recSpec.progressPermille in 45..965)
        assertEquals(LiveNotificationHelper.COLOR_TERRACOTTA, recSpec.chipBgArgb)

        // 4. Paused ride -> stays promoted with amber accent and chronometer stopped
        val pausedSpec = LiveNotificationHelper.buildSpec(recState.copy(phase = RideStateMachine.Phase.PAUSED))
        assertTrue(pausedSpec.shouldPromote)
        assertFalse(pausedSpec.showChronometer)
        assertEquals(LiveNotificationHelper.COLOR_PAUSED_AMBER, pausedSpec.chipBgArgb)
        assertTrue((pausedSpec.chipText ?: "").length <= 7)

        // Long multi-hundred-km tour chip stays <= 7 chars
        assertTrue(LiveNotificationHelper.formatCompactKmChip(356_800.0).length <= 7)
        assertEquals("356km", LiveNotificationHelper.formatCompactKmChip(356_800.0))
    }

    @Test
    fun `manual pause from live notification resists pedestrian drift and resumes cleanly on manual action or road speed`() {
        val sm = RideStateMachine()
        val t0 = 1_700_000_000_000L
        sm.forceManualStart(RawFix(t0, 30.0000, 120.0000, 80.0, 10f, 5f))
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        assertTrue(sm.forceManualPause(t0 + 10_000L))
        assertEquals(RideStateMachine.Phase.PAUSED, sm.phase)

        // Walking 75m at a highway rest area (1.3 m/s) does NOT falsely unpause a manual pause
        val walkFix = sm.onLocationFix(RawFix(t0 + 40_000L, 30.00068, 120.0000, 80.0, 1.3f, 5f))
        assertTrue(walkFix is StateMachineAction.Ignore)
        assertEquals(RideStateMachine.Phase.PAUSED, sm.phase)

        // Manual resume from live notification restores RECORDING immediately
        assertTrue(sm.forceManualResume(t0 + 50_000L))
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)
    }

    @Test
    fun `elevation profile interpolator smoothly maps progress and projects panned map center onto closest bend`() {
        val pts = listOf(
            TrackPointEntity(1, 9L, 1_000L, 30.0000, 102.0000, 1500.0, 12f, 5f),
            TrackPointEntity(2, 9L, 20_000L, 30.0100, 102.0100, 2000.0, 12f, 5f),
            TrackPointEntity(3, 9L, 40_000L, 30.0200, 102.0200, 2500.0, 12f, 5f)
        )
        val profile = ElevationProfileInterpolator.buildProfile(pts)
        assertEquals(3, profile.size)

        val mid = ElevationProfileInterpolator.interpolateAt(profile, 0.5f)!!
        assertEquals(2000.0, mid.altitudeM, 15.0)
        assertEquals(30.0100, mid.lat, 1e-3)
        assertEquals(102.0100, mid.lon, 1e-3)

        // Panning map center slightly off the road near the 75% bend snaps cleanly onto the route
        val projected = ElevationProfileInterpolator.nearestSampleToLocation(
            profile = profile,
            targetLat = 30.0155,
            targetLon = 102.0145
        )!!
        assertTrue(projected.progress in 0.70f..0.80f)
        assertEquals(2250.0, projected.altitudeM, 35.0)

        // Overview viewport closest-ride lookup identifies nearby route and ignores distant empty ocean
        val grouped = mapOf(
            9L to pts,
            10L to listOf(
                TrackPointEntity(4, 10L, 1_000L, 19.2000, 109.5000, 120.0, 15f, 5f),
                TrackPointEntity(5, 10L, 20_000L, 19.5000, 109.8000, 180.0, 15f, 5f)
            )
        )
        assertEquals(10L, ElevationProfileInterpolator.findClosestRideId(grouped, 19.35, 109.65))
        assertEquals(null, ElevationProfileInterpolator.findClosestRideId(grouped, 5.0, 130.0, maxDistanceMeters = 50_000.0))
    }

    @Test
    fun `gcj02ToWgs84 round-trips mainland coordinates with sub-meter precision`() {
        val origLat = 29.6525
        val origLon = 91.1721 // Lhasa
        val (gLat, gLon) = CoordTransform.wgs84ToGcj02(origLat, origLon)
        val (backLat, backLon) = CoordTransform.gcj02ToWgs84(gLat, gLon)
        val errorM = CoordTransform.haversineMeters(origLat, origLon, backLat, backLon)
        assertTrue("Expected sub-meter inverse GCJ-02 error, got $errorM m", errorM < 0.5)
    }

    @Test
    fun `multi-color expedition palette separates consecutive multi-day segments cleanly`() {
        val d1 = RideTrackColors.colorForRide(1L, isDark = true)
        val d2 = RideTrackColors.colorForRide(2L, isDark = true)
        val d3 = RideTrackColors.colorForRide(3L, isDark = true)
        assertNotEquals(d1, d2)
        assertNotEquals(d2, d3)

        val d11 = RideTrackColors.colorForRide(11L, isDark = true)
        val d12 = RideTrackColors.colorForRide(12L, isDark = true)
        assertNotEquals(d11, d12)
    }

    private class FakeSoundtrackStore : SoundtrackStore {
        private var nextId = 1L
        val segments = mutableListOf<RideMusicSegmentEntity>()

        override suspend fun insertSegment(segment: RideMusicSegmentEntity): Long {
            val id = nextId++
            segments += segment.copy(id = id)
            return id
        }

        override suspend fun updateSegment(segment: RideMusicSegmentEntity) {
            val idx = segments.indexOfFirst { it.id == segment.id }
            if (idx >= 0) {
                segments[idx] = segment
            }
        }
    }

    @Test
    fun `ride soundtrack discards sub-20s skips, consolidates single-track loops, and separates A-B-A segments`() = runBlocking {
        val store = FakeSoundtrackStore()
        val session = RideSoundtrackSession()
        val t0 = 1_700_000_000_000L

        session.bindToActiveRide(
            rideId = 88L,
            initialPoints = listOf(RawFix(t0, 29.5000, 101.8000, 3120.0, 14f, 5f)),
            store = store
        )

        // 1. Rider skips two songs quickly at t0..t0+14s -> neither reaches 20s, so 0 rows in DB
        val skip1 = NowPlayingTrack(title = "前奏跳过曲1", artist = "歌手甲", isPlaying = true, durationMs = 210_000L, positionMs = 1_000L)
        val skip2 = NowPlayingTrack(title = "前奏跳过曲2", artist = "歌手乙", isPlaying = true, durationMs = 195_000L, positionMs = 500L)
        session.onPlaybackOrTick(t0, skip1, isTrackingPhaseActive = true, store = store)
        session.onPlaybackOrTick(t0 + 8_000L, skip2, isTrackingPhaseActive = true, store = store)

        // 2. Song A starts at bend 1 (t0 + 14s) and plays for > 20s, then loops twice consecutively!
        session.updateLocationAnchor(RawFix(t0 + 14_000L, 29.5120, 101.8150, 3260.0, 15f, 5f))
        val songAStart = NowPlayingTrack(title = "蓝莲花", artist = "许巍", isPlaying = true, durationMs = 270_000L, positionMs = 2_000L)
        session.onPlaybackOrTick(t0 + 14_000L, songAStart, isTrackingPhaseActive = true, store = store)
        assertEquals(0, store.segments.size) // skip1 (8s) and skip2 (6s) both discarded!

        session.onPlaybackOrTick(
            t0 + 36_000L,
            songAStart.copy(positionMs = 24_000L),
            isTrackingPhaseActive = true,
            store = store
        )
        assertEquals(1, store.segments.size)
        assertEquals("蓝莲花", store.segments[0].title)
        assertEquals(1, store.segments[0].playCount)
        assertEquals(29.5120, store.segments[0].startLat, 1e-6)
        assertEquals(3260.0, store.segments[0].startAltitudeM ?: 0.0, 1e-3)

        // Advance Song A near the end (4:15 = 255_000ms), then single-track loop rewinds to 0:03!
        session.onPlaybackOrTick(
            t0 + 90_000L,
            songAStart.copy(positionMs = 255_000L),
            isTrackingPhaseActive = true,
            store = store
        )
        session.onPlaybackOrTick(
            t0 + 110_000L,
            songAStart.copy(positionMs = 3_000L),
            isTrackingPhaseActive = true,
            store = store
        )
        assertEquals(1, store.segments.size)
        assertEquals(2, store.segments[0].playCount)

        // 3. Switch to Song B at pass summit -> creates segment #2
        session.updateLocationAnchor(RawFix(t0 + 130_000L, 29.5500, 101.8600, 4290.0, 12f, 5f))
        val songB = NowPlayingTrack(title = "平凡之路", artist = "朴树", isPlaying = true, durationMs = 300_000L, positionMs = 1_000L)
        session.onPlaybackOrTick(t0 + 130_000L, songB, isTrackingPhaseActive = true, store = store)
        session.onPlaybackOrTick(t0 + 155_000L, songB.copy(positionMs = 26_000L), isTrackingPhaseActive = true, store = store)
        assertEquals(2, store.segments.size)

        // 4. Later descend to valley and play Song A again -> creates distinct segment #3 (A -> B -> A)
        session.updateLocationAnchor(RawFix(t0 + 180_000L, 29.5900, 101.9000, 2850.0, 16f, 5f))
        session.onPlaybackOrTick(t0 + 180_000L, songAStart.copy(positionMs = 0L), isTrackingPhaseActive = true, store = store)
        session.onPlaybackOrTick(t0 + 205_000L, songAStart.copy(positionMs = 25_000L), isTrackingPhaseActive = true, store = store)
        session.sealAndReset(t0 + 210_000L, store)

        assertEquals(3, store.segments.size)
        assertEquals("蓝莲花", store.segments[0].title)
        assertEquals(2, store.segments[0].playCount)
        assertEquals("平凡之路", store.segments[1].title)
        assertEquals("蓝莲花", store.segments[2].title)
        assertEquals(1, store.segments[2].playCount)
        assertEquals(2850.0, store.segments[2].startAltitudeM ?: 0.0, 1e-3)
    }

    @Test
    fun `candidate departure song buffers cleanly and backfills origin coordinates when ride confirms`() = runBlocking {
        val store = FakeSoundtrackStore()
        val session = RideSoundtrackSession()
        val t0 = 1_700_000_000_000L

        // Rider starts playing music in CANDIDATE phase before ride ID exists in Room
        val departSong = NowPlayingTrack(
            title = "Hotel California",
            artist = "Eagles",
            isPlaying = true,
            durationMs = 390_000L,
            positionMs = 5_000L
        )
        session.onPlaybackOrTick(t0, departSong, isTrackingPhaseActive = true, store = store)
        session.onPlaybackOrTick(t0 + 25_000L, departSong.copy(positionMs = 30_000L), isTrackingPhaseActive = true, store = store)
        assertEquals(0, store.segments.size) // Still buffered until ride confirms!

        // Ride confirms at t0 + 40s with backfilled GNSS points starting at t0 + 2s
        val backfillPts = listOf(
            RawFix(t0 + 2_000L, 25.6065, 100.2676, 1980.0, 8f, 6f),
            RawFix(t0 + 40_000L, 25.6120, 100.2710, 1995.0, 14f, 5f)
        )
        session.bindToActiveRide(rideId = 101L, initialPoints = backfillPts, store = store)
        assertEquals(1, store.segments.size)
        assertEquals(101L, store.segments[0].rideId)
        assertEquals(25.6065, store.segments[0].startLat, 1e-6)
        assertEquals(1980.0, store.segments[0].startAltitudeM ?: 0.0, 1e-3)
    }

    @Test
    fun `elevation timestamp interpolation and photo soundtrack matcher resolve exact bend melody`() {
        val pts = listOf(
            TrackPointEntity(1, 5L, 1_000_000L, 30.0000, 102.0000, 2000.0, 12f, 5f),
            TrackPointEntity(2, 5L, 1_060_000L, 30.0100, 102.0100, 2200.0, 12f, 5f),
            TrackPointEntity(3, 5L, 1_120_000L, 30.0200, 102.0200, 2400.0, 12f, 5f)
        )
        val profile = ElevationProfileInterpolator.buildProfile(pts)
        val midSample = ElevationProfileInterpolator.interpolateAt(profile, 0.5f)!!
        assertTrue(midSample.timestampMs in 1_055_000L..1_065_000L)

        val segs = listOf(
            RideMusicSegmentEntity(
                id = 1L,
                rideId = 5L,
                title = "曾经的你",
                artist = "许巍",
                startedAtMs = 1_045_000L,
                endedAtMs = 1_080_000L,
                startLat = 30.0080,
                startLon = 102.0080,
                startAltitudeM = 2150.0,
                playCount = 1
            )
        )

        val scrubbedSong = RideSoundtrackMatcher.findAtTimestamp(segs, midSample.timestampMs)
        assertEquals("曾经的你 - 许巍", scrubbedSong?.displayLabel)
        assertNull(RideSoundtrackMatcher.findAtTimestamp(segs, 1_115_000L))

        // Rider pulls over at 1_080_000L, pauses helmet music, and snaps a photo 22s later -> still matches!
        val roadsidePhotoSong = RideSoundtrackMatcher.findForPhoto(segs, 1_102_000L)
        assertEquals("曾经的你", roadsidePhotoSong?.title)
        assertNull(RideSoundtrackMatcher.findForPhoto(segs, 1_150_000L))
    }

    @Test
    fun `diagnostic log manager masks bluetooth MACs formats sizes and rotates segments cleanly`() {
        assertEquals("AA:BB:**:**:**:FF", DiagnosticLogManager.maskDeviceKey("AA:BB:CC:DD:EE:FF"))
        assertEquals("name:vimoto v9s", DiagnosticLogManager.maskDeviceKey("name:vimoto v9s"))
        assertEquals("-", DiagnosticLogManager.maskDeviceKey(null))

        assertEquals("0 KB", DiagnosticLogManager.formatSizeLabel(0L))
        assertEquals("1 KB", DiagnosticLogManager.formatSizeLabel(512L))
        assertEquals("24 KB", DiagnosticLogManager.formatSizeLabel(24L * 1024L))
        assertEquals("1.5 MB", DiagnosticLogManager.formatSizeLabel(1536L * 1024L))

        val tmpDir = kotlin.io.path.createTempDirectory("mototrace_diag_test").toFile()
        try {
            val chunk = "X".repeat(256 * 1024) // 256 KB line
            DiagnosticLogManager.appendLineInternal(tmpDir, chunk)
            DiagnosticLogManager.appendLineInternal(tmpDir, chunk)
            DiagnosticLogManager.appendLineInternal(tmpDir, chunk) // reaches 768 KB cap
            DiagnosticLogManager.appendLineInternal(tmpDir, "FRESH_AFTER_ROTATE")

            val prev = java.io.File(tmpDir, "diag_prev.log")
            val curr = java.io.File(tmpDir, "diag_current.log")
            assertTrue(prev.exists())
            assertTrue(curr.exists())
            assertTrue(curr.readText().contains("FRESH_AFTER_ROTATE"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `gallery photo sync prunes deleted or trashed photos while preserving stable IDs, permission-restricted items, and ride music`() {
        val p1 = RidePhotoEntity(
            id = 11L,
            rideId = 5L,
            mediaStoreId = 1001L,
            contentUri = "content://media/external/images/media/1001",
            displayName = "BEND_1.JPG",
            takenAtMs = 1_055_000L,
            lat = 30.0080,
            lon = 102.0080,
            altitudeM = 2150.0,
            isInterpolated = false
        )
        val p2Deleted = RidePhotoEntity(
            id = 12L,
            rideId = 5L,
            mediaStoreId = 1002L,
            contentUri = "content://media/external/images/media/1002",
            displayName = "BEND_2_DELETED.JPG",
            takenAtMs = 1_070_000L,
            lat = 30.0095,
            lon = 102.0095,
            altitudeM = 2180.0,
            isInterpolated = false
        )
        val p3UnselectedPartialPerm = RidePhotoEntity(
            id = 13L,
            rideId = 5L,
            mediaStoreId = 1003L,
            contentUri = "content://media/external/images/media/1003",
            displayName = "BEND_3_PARTIAL_PERM.JPG",
            takenAtMs = 1_090_000L,
            lat = 30.0140,
            lon = 102.0140,
            altitudeM = 2280.0,
            isInterpolated = true
        )
        val p4Fresh = RidePhotoEntity(
            id = 0L,
            rideId = 5L,
            mediaStoreId = 1004L,
            contentUri = "content://media/external/images/media/1004",
            displayName = "BEND_4_NEW.JPG",
            takenAtMs = 1_110_000L,
            lat = 30.0180,
            lon = 102.0180,
            altitudeM = 2360.0,
            isInterpolated = false
        )

        // 1. Rescan diff: p1 unchanged (skips redundant DB write), p2 deleted in system album -> pruned,
        //    p3 unselected/permission-restricted -> preserved, p4 newly snapped -> inserted!
        val rescanDiff = PhotoGeoMatcher.computeSyncDiff(
            existingPhotos = listOf(p1, p2Deleted, p3UnselectedPartialPerm),
            matchedFromScan = listOf(p1.copy(id = 0L), p4Fresh),
            presenceByMediaId = mapOf(
                1001L to MediaPresenceState.PRESENT,
                1002L to MediaPresenceState.DELETED_OR_TRASHED,
                1003L to MediaPresenceState.UNKNOWN_NO_PERMISSION
            )
        )
        assertEquals(listOf(p2Deleted), rescanDiff.toDelete)
        assertEquals(listOf(p4Fresh), rescanDiff.toUpsert)

        // 2. If p1 EXIF altitude gets updated on rescan, its existing Room primary key (id = 11L) is preserved
        val updatedAltDiff = PhotoGeoMatcher.computeSyncDiff(
            existingPhotos = listOf(p1),
            matchedFromScan = listOf(p1.copy(id = 0L, altitudeM = 2162.0)),
            presenceByMediaId = mapOf(1001L to MediaPresenceState.PRESENT)
        )
        assertEquals(1, updatedAltDiff.toUpsert.size)
        assertEquals(11L, updatedAltDiff.toUpsert.first().id)
        assertEquals(2162.0, updatedAltDiff.toUpsert.first().altitudeM ?: 0.0, 1e-3)

        // 3. Full gallery permission revoked (all UNKNOWN_NO_PERMISSION) -> zero deletions!
        val revokedPermDiff = PhotoGeoMatcher.computeSyncDiff(
            existingPhotos = listOf(p1, p2Deleted, p3UnselectedPartialPerm),
            matchedFromScan = null,
            presenceByMediaId = mapOf(
                1001L to MediaPresenceState.UNKNOWN_NO_PERMISSION,
                1002L to MediaPresenceState.UNKNOWN_NO_PERMISSION,
                1003L to MediaPresenceState.UNKNOWN_NO_PERMISSION
            )
        )
        assertTrue(revokedPermDiff.toDelete.isEmpty())
        assertTrue(revokedPermDiff.toUpsert.isEmpty())

        // 4. Deleting all photos on a ride leaves track elevation profile & soundtrack matching 100% intact
        val songSeg = RideMusicSegmentEntity(
            id = 1L,
            rideId = 5L,
            title = "蓝莲花",
            artist = "许巍",
            startedAtMs = 1_050_000L,
            endedAtMs = 1_085_000L,
            startLat = 30.0080,
            startLon = 102.0080,
            startAltitudeM = 2150.0,
            playCount = 1
        )
        assertEquals("蓝莲花", RideSoundtrackMatcher.findAtTimestamp(listOf(songSeg), p2Deleted.takenAtMs)?.title)
    }
}
