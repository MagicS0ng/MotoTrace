package com.mototrace.app

import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.PhotoGeoMatcher
import com.mototrace.app.domain.RawFix
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.domain.ScannedMediaPhoto
import com.mototrace.app.domain.StateMachineAction
import com.mototrace.app.util.CoordTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotoTraceDomainTest {

    @Test
    fun `short errand under 500m buffers candidate without starting a ride`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        // Move ~220m north (~0.002 deg latitude) at 8 m/s
        val a0 = sm.onLocationFix(RawFix(baseTs, 30.0000, 120.0000, 50.0, 8.0f, 8f))
        assertTrue(a0 is StateMachineAction.BufferingCandidate)
        assertEquals(RideStateMachine.Phase.CANDIDATE, sm.phase)

        val a1 = sm.onLocationFix(RawFix(baseTs + 15_000L, 30.0010, 120.0000, 51.0, 8.0f, 8f))
        assertTrue(a1 is StateMachineAction.BufferingCandidate)

        val a2 = sm.onLocationFix(RawFix(baseTs + 30_000L, 30.0020, 120.0000, 52.0, 8.0f, 8f))
        assertTrue(a2 is StateMachineAction.BufferingCandidate)
        assertEquals(RideStateMachine.Phase.CANDIDATE, sm.phase)
    }

    @Test
    fun `commuter bicycle riding 2km at 18 to 22 kmh is NOT mistaken for motorcycle`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        // Simulate 40 fixes (10 minutes, ~3.3 km) on a commuter bike at 5.5 m/s (~19.8 km/h),
        // even including a single brief downhill coast at 8.0 m/s (28.8 km/h) once!
        for (i in 0 until 40) {
            val speed = if (i == 12) 8.0f else 5.5f // only 1 spike >= 7.8 m/s (< required 3)
            val action = sm.onLocationFix(
                RawFix(
                    timestampMs = baseTs + i * 15_000L,
                    lat = 30.0000 + i * 0.00075, // ~83m per 15s
                    lon = 120.0000,
                    altitudeM = 50.0,
                    speedMps = speed,
                    accuracyM = 6f
                )
            )
            assertFalse("Bicycle commute must never trigger StartRideWithBackfill at step $i",
                action is StateMachineAction.StartRideWithBackfill)
        }
        assertNotEquals(RideStateMachine.Phase.RECORDING, sm.phase)
    }

    @Test
    fun `sustained ride over 500m auto-starts and backfills slow residential gate origin`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        // Leave residential gate slowly at 5.0 m/s (~18 km/h), then accelerate onto road at 11 m/s (~40 km/h)
        sm.onLocationFix(RawFix(baseTs, 30.0000, 120.0000, 100.0, 5.0f, 6f))
        sm.onLocationFix(RawFix(baseTs + 15_000L, 30.0015, 120.0000, 102.0, 11f, 6f))
        sm.onLocationFix(RawFix(baseTs + 30_000L, 30.0030, 120.0000, 105.0, 11f, 6f))
        val trigger = sm.onLocationFix(RawFix(baseTs + 45_000L, 30.0050, 120.0000, 108.0, 11f, 6f))

        assertTrue(trigger is StateMachineAction.StartRideWithBackfill)
        val backfilled = (trigger as StateMachineAction.StartRideWithBackfill).initialPoints
        assertEquals(4, backfilled.size)
        // Slow residential gate origin (30.0000) is preserved!
        assertEquals(30.0000, backfilled.first().lat, 1e-6)
        assertEquals(30.0050, backfilled.last().lat, 1e-6)
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)
    }

    @Test
    fun `noisy accuracy and impossible teleport spikes are rejected`() {
        val sm = RideStateMachine()
        val baseTs = 1_700_000_000_000L

        // Poor accuracy (> 35m) ignored
        val noisy = sm.onLocationFix(RawFix(baseTs, 30.0000, 120.0000, null, 12f, 65f))
        assertEquals(StateMachineAction.Ignore, noisy)
        assertEquals(RideStateMachine.Phase.IDLE, sm.phase)

        // Start valid candidate
        sm.onLocationFix(RawFix(baseTs + 5_000L, 30.0000, 120.0000, null, 12f, 8f))
        // Teleport 5 km in 2 seconds (~2500 m/s > 85 m/s) -> rejected
        val spike = sm.onLocationFix(RawFix(baseTs + 7_000L, 30.0450, 120.0000, null, 12f, 8f))
        assertEquals(StateMachineAction.Ignore, spike)
    }

    @Test
    fun `pause after 3 min stationary, resume on ride, and auto-finish after 40 min idle`() {
        val sm = RideStateMachine()
        val t0 = 1_700_000_000_000L

        // Force start at t0
        sm.forceManualStart(RawFix(t0, 31.0000, 121.0000, 20.0, 10f, 5f))
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        // Move to t1 (+20s)
        val t1 = t0 + 20_000L
        val move1 = sm.onLocationFix(RawFix(t1, 31.0020, 121.0000, 20.0, 10f, 5f))
        assertTrue(move1 is StateMachineAction.AppendPoint)

        // Stop at gas station for 3 minutes (+185s from t1)
        val pauseFix = sm.onLocationFix(RawFix(t1 + 185_000L, 31.00202, 121.00001, 20.0, 0.0f, 6f))
        assertTrue(pauseFix is StateMachineAction.EnterPaused)
        assertEquals(RideStateMachine.Phase.PAUSED, sm.phase)

        // Resume riding at +300s from t1
        val tResume = t1 + 300_000L
        val resumeFix = sm.onLocationFix(RawFix(tResume, 31.0035, 121.0000, 21.0, 9.5f, 6f))
        assertTrue(resumeFix is StateMachineAction.ResumeAndAppend)
        assertEquals(RideStateMachine.Phase.RECORDING, sm.phase)

        // Park bike at destination: first enters PAUSED after 3 min, then AutoFinishRide after 40 min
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
                takenAtMs = 6_000L, // Exactly halfway between 1_000L and 11_000L
                exifLat = null,
                exifLon = null,
                exifAltitudeM = null
            )
        )

        val matched = PhotoGeoMatcher.matchPhotosToTrack(7L, photos, track)
        assertEquals(2, matched.size)

        val pExif = matched[0]
        assertFalse(pExif.isInterpolated)
        assertEquals(29.1234, pExif.lat, 1e-6)
        assertEquals(99.5678, pExif.lon, 1e-6)

        val pInterp = matched[1]
        assertTrue(pInterp.isInterpolated)
        assertEquals(29.0050, pInterp.lat, 1e-6)
        assertEquals(99.0100, pInterp.lon, 1e-6)
        assertEquals(3050.0, pInterp.altitudeM ?: 0.0, 1e-3)
    }

    @Test
    fun `wgs84ToGcj02 offsets mainland China coordinates and preserves overseas coordinates`() {
        // Chengdu (inside China) -> shifted ~300-600m
        val (gcjLat, gcjLon) = CoordTransform.wgs84ToGcj02(30.6586, 104.0648)
        assertNotEquals(30.6586, gcjLat, 1e-5)
        assertNotEquals(104.0648, gcjLon, 1e-5)
        val offsetMeters = CoordTransform.haversineMeters(30.6586, 104.0648, gcjLat, gcjLon)
        assertTrue("Expected GCJ-02 shift between 100m and 1000m, got $offsetMeters", offsetMeters in 100.0..1000.0)

        // Tokyo (outside China bbox) -> untouched
        val (tokyoLat, tokyoLon) = CoordTransform.wgs84ToGcj02(35.6762, 139.6503)
        assertEquals(35.6762, tokyoLat, 1e-9)
        assertEquals(139.6503, tokyoLon, 1e-9)
    }
}
