package com.mototrace.app

import com.mototrace.app.data.AppThemeMode
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideStatus
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.ui.ChiptuneSynthesizer
import com.mototrace.app.ui.MonochromeGamePalette
import com.mototrace.app.ui.MonochromeGameStyle
import com.mototrace.app.ui.PixelEasterEggSpec
import com.mototrace.app.ui.PixelEasterEggTapTracker
import com.mototrace.app.ui.PixelTapResult
import com.mototrace.app.ui.RideTrackColors
import com.mototrace.app.ui.RouteReplayBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PixelEasterEggTest {

    @Test
    fun `tap tracker requires 5 consecutive taps while already in pixel mode and resets on timeout or mode switch`() {
        val tracker = PixelEasterEggTapTracker(requiredTaps = 5, maxIntervalMs = 1_200L)

        // Switching from LIGHT -> PIXEL does not count as tap 1
        assertEquals(
            PixelTapResult.None,
            tracker.onThemeOptionTapped(
                tappedMode = AppThemeMode.PIXEL,
                currentMode = AppThemeMode.LIGHT,
                isReplayRunning = false,
                nowElapsedMs = 1_000L
            )
        )
        assertEquals(0, tracker.consecutiveTaps)

        // Taps 1..4 while already in PIXEL mode return ascending combo steps
        for (step in 1..4) {
            assertEquals(
                PixelTapResult.ComboStep(step),
                tracker.onThemeOptionTapped(
                    tappedMode = AppThemeMode.PIXEL,
                    currentMode = AppThemeMode.PIXEL,
                    isReplayRunning = false,
                    nowElapsedMs = 1_000L + step * 300L
                )
            )
        }

        // 5th consecutive tap triggers the Easter egg and resets the counter
        assertEquals(
            PixelTapResult.Triggered,
            tracker.onThemeOptionTapped(
                tappedMode = AppThemeMode.PIXEL,
                currentMode = AppThemeMode.PIXEL,
                isReplayRunning = false,
                nowElapsedMs = 2_500L
            )
        )
        assertEquals(0, tracker.consecutiveTaps)

        // While replay is active, extra taps are ignored cleanly
        assertEquals(
            PixelTapResult.None,
            tracker.onThemeOptionTapped(
                tappedMode = AppThemeMode.PIXEL,
                currentMode = AppThemeMode.PIXEL,
                isReplayRunning = true,
                nowElapsedMs = 2_700L
            )
        )

        // Timeout gap > 1200ms restarts from step 1 instead of accumulating stale taps
        assertEquals(
            PixelTapResult.ComboStep(1),
            tracker.onThemeOptionTapped(
                tappedMode = AppThemeMode.PIXEL,
                currentMode = AppThemeMode.PIXEL,
                isReplayRunning = false,
                nowElapsedMs = 5_000L
            )
        )
        assertEquals(
            PixelTapResult.ComboStep(2),
            tracker.onThemeOptionTapped(
                tappedMode = AppThemeMode.PIXEL,
                currentMode = AppThemeMode.PIXEL,
                isReplayRunning = false,
                nowElapsedMs = 5_400L
            )
        )
        assertEquals(
            PixelTapResult.ComboStep(1),
            tracker.onThemeOptionTapped(
                tappedMode = AppThemeMode.PIXEL,
                currentMode = AppThemeMode.PIXEL,
                isReplayRunning = false,
                nowElapsedMs = 7_000L
            )
        )

        // Tapping another theme resets combo progress immediately
        assertEquals(
            PixelTapResult.None,
            tracker.onThemeOptionTapped(
                tappedMode = AppThemeMode.DARK,
                currentMode = AppThemeMode.PIXEL,
                isReplayRunning = false,
                nowElapsedMs = 7_200L
            )
        )
        assertEquals(0, tracker.consecutiveTaps)
    }

    @Test
    fun `route growth plan prioritizes selected or focused ride and grows monotonically from start to goal`() {
        val ride1 = RideEntity(
            id = 10L,
            title = "环湖骑行",
            status = RideStatus.FINISHED,
            startTimeMs = 1_000L,
            endTimeMs = 9_000L,
            distanceMeters = 5_000.0,
            maxAltitudeM = 420.0,
            maxSpeedMps = 18f,
            pointCount = 3,
            photoCount = 0
        )
        val ride2 = ride1.copy(id = 20L, title = "山脊线", startTimeMs = 20_000L)

        val pts1 = listOf(
            TrackPointEntity(rideId = 10L, timestampMs = 1_000L, lat = 25.60, lon = 100.20, altitudeM = 1980.0, speedMps = 10f, accuracyM = 4f),
            TrackPointEntity(rideId = 10L, timestampMs = 5_000L, lat = 25.63, lon = 100.22, altitudeM = 2120.0, speedMps = 12f, accuracyM = 4f),
            TrackPointEntity(rideId = 10L, timestampMs = 9_000L, lat = 25.66, lon = 100.25, altitudeM = 2050.0, speedMps = 11f, accuracyM = 4f)
        )
        val pts2 = listOf(
            TrackPointEntity(rideId = 20L, timestampMs = 20_000L, lat = 30.10, lon = 120.10, altitudeM = 80.0, speedMps = 9f, accuracyM = 4f),
            TrackPointEntity(rideId = 20L, timestampMs = 25_000L, lat = 30.15, lon = 120.18, altitudeM = 360.0, speedMps = 14f, accuracyM = 4f)
        )
        val grouped = mapOf(10L to pts1, 20L to pts2)
        val rides = listOf(ride2, ride1) // ordered newest-first like DAO

        // 1. Selected ride wins over newest ride
        val selectedPlan = RouteReplayBuilder.buildPlan(
            rides = rides,
            groupedPoints = grouped,
            selectedRideId = 10L,
            viewportFocusedRideId = 20L,
            fallbackCenterWgs84 = 0.0 to 120.0,
            demoCircuitTitle = "DEMO"
        )
        assertEquals(10L, selectedPlan.rideId)
        assertEquals("环湖骑行", selectedPlan.title)

        // 2. When nothing selected, falls back to viewportFocusedRideId, then newest ride
        val overviewPlan = RouteReplayBuilder.buildPlan(
            rides = rides,
            groupedPoints = grouped,
            selectedRideId = null,
            viewportFocusedRideId = null,
            fallbackCenterWgs84 = 0.0 to 120.0,
            demoCircuitTitle = "DEMO"
        )
        assertEquals(20L, overviewPlan.rideId)

        // 3. Monotonic growth from 0% -> 100% with valid >=2-point LineString at every step
        val f0 = selectedPlan.frameAt(0f)
        assertEquals(0f, f0.currentDistanceKm, 1e-4f)
        assertFalse(f0.isGoalReached)
        assertTrue(f0.grownCoordsWgs84.size >= 2)
        assertEquals(pts1.first().lat to pts1.first().lon, f0.headCoordWgs84)

        var prevKm = f0.currentDistanceKm
        var prevAlt = f0.currentMaxAltitudeM
        for (step in 1..9) {
            val f = selectedPlan.frameAt(step / 10f)
            assertTrue(f.grownCoordsWgs84.size >= 2)
            assertEquals(f.headCoordWgs84, f.grownCoordsWgs84.last())
            assertTrue(f.currentDistanceKm > prevKm)
            assertTrue(f.currentMaxAltitudeM >= prevAlt)
            assertFalse(f.isGoalReached)
            prevKm = f.currentDistanceKm
            prevAlt = f.currentMaxAltitudeM
        }

        val fEnd = selectedPlan.frameAt(1f)
        assertTrue(fEnd.isGoalReached)
        assertEquals(pts1.last().lat to pts1.last().lon, fEnd.headCoordWgs84)
        assertEquals((selectedPlan.totalMeters / 1000.0).toFloat(), fEnd.currentDistanceKm, 1e-3f)
        assertEquals(2120f, fEnd.currentMaxAltitudeM, 1e-2f)

        // 4. Empty install fallback produces a valid ephemeral circuit around viewport center
        val emptyPlan = RouteReplayBuilder.buildPlan(
            rides = emptyList(),
            groupedPoints = emptyMap(),
            selectedRideId = null,
            viewportFocusedRideId = null,
            fallbackCenterWgs84 = 31.23 to 121.47,
            demoCircuitTitle = "像素示范赛道"
        )
        assertEquals(PixelEasterEggSpec.DEMO_FALLBACK_RIDE_ID, emptyPlan.rideId)
        assertTrue(emptyPlan.totalMeters > 1_000.0)
        assertTrue(emptyPlan.frameAt(0.5f).grownCoordsWgs84.size >= 2)
    }

    @Test
    fun `monochrome handheld palette and 8-bit chiptune synthesizer stay strictly monochrome and click-free`() {
        assertTrue(MonochromeGameStyle.isPixel)
        assertTrue(MonochromeGameStyle.isMonochromeGame)

        // Verify zero chromatic saturation across core handheld UI tokens
        listOf(
            MonochromeGamePalette.bgCanvas,
            MonochromeGamePalette.cardSurface,
            MonochromeGamePalette.textPrimary,
            MonochromeGamePalette.accent,
            RideTrackColors.colorForRide(42L, isDark = false, isPixel = true, isMonochromeGame = true)
        ).forEach { color ->
            val maxSpread = maxOf(
                abs(color.red - color.green),
                abs(color.green - color.blue),
                abs(color.red - color.blue)
            )
            assertTrue("Expected monochrome shade without chromatic tint, got $color", maxSpread < 0.04f)
        }

        // Verify tap blips and full Easter egg chiptune track produce non-silent, non-clipping, zero-endpoint PCM
        for (step in 1..4) {
            val blip = ChiptuneSynthesizer.synthesizeTapBlip(step)
            assertTrue(blip.size > 500)
            assertEquals(0.toShort(), blip.first())
            assertEquals(0.toShort(), blip.last())
            assertTrue(blip.any { abs(it.toInt()) > 1_500 })
        }

        val track = ChiptuneSynthesizer.synthesizeEasterEggTrack(
            bootMs = 500,
            growthMs = 3_360,
            fanfareMs = 720
        )
        val expectedSamples = ((500 + 3_360 + 720) * ChiptuneSynthesizer.SAMPLE_RATE) / 1000
        assertTrue(abs(track.size - expectedSamples) <= 4)
        assertEquals(0.toShort(), track.first())
        assertEquals(0.toShort(), track.last())

        val peak = track.maxOf { abs(it.toInt()) }
        assertTrue("Track should have audible 8-bit signal", peak > 4_000)
        assertTrue("Track must stay below digital clipping ceiling", peak < 24_000)
    }
}
