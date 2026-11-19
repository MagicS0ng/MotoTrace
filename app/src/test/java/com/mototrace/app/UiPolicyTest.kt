package com.mototrace.app

import com.mototrace.app.compat.StorageMaintenanceHelper
import com.mototrace.app.data.AppThemeMode
import com.mototrace.app.data.BuiltinMapPreset
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.ui.MapViewportPolicy
import com.mototrace.app.ui.StatusCapsuleAction
import com.mototrace.app.ui.UiFormatters
import com.mototrace.app.ui.labelRes
import com.mototrace.app.ui.resolveStatusCapsuleActions
import com.mototrace.app.ui.shortTitleRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class UiPolicyTest {

    @Test
    fun `status capsule shows single grant action when core tracking permission is missing and idle`() {
        val actions = resolveStatusCapsuleActions(
            phase = RideStateMachine.Phase.IDLE,
            canTrackPassively = false,
            canScanGalleryWithGps = false
        )
        assertEquals(listOf(StatusCapsuleAction.GRANT_ALL_PERMS), actions)
    }

    @Test
    fun `status capsule exposes photo permission supplement without duplicating core buttons`() {
        val standbyMissingPhoto = resolveStatusCapsuleActions(
            phase = RideStateMachine.Phase.IDLE,
            canTrackPassively = true,
            canScanGalleryWithGps = false
        )
        assertEquals(
            listOf(
                StatusCapsuleAction.MANUAL_START,
                StatusCapsuleAction.TOGGLE_AUTO_STANDBY,
                StatusCapsuleAction.GRANT_PHOTO_PERM
            ),
            standbyMissingPhoto
        )

        val standbyReady = resolveStatusCapsuleActions(
            phase = RideStateMachine.Phase.IDLE,
            canTrackPassively = true,
            canScanGalleryWithGps = true
        )
        assertEquals(
            listOf(StatusCapsuleAction.MANUAL_START, StatusCapsuleAction.TOGGLE_AUTO_STANDBY),
            standbyReady
        )

        val recording = resolveStatusCapsuleActions(
            phase = RideStateMachine.Phase.RECORDING,
            canTrackPassively = true,
            canScanGalleryWithGps = true
        )
        assertEquals(
            listOf(StatusCapsuleAction.PAUSE_RIDE, StatusCapsuleAction.FINISH_RIDE),
            recording
        )

        val paused = resolveStatusCapsuleActions(
            phase = RideStateMachine.Phase.PAUSED,
            canTrackPassively = true,
            canScanGalleryWithGps = true
        )
        assertEquals(
            listOf(StatusCapsuleAction.RESUME_RIDE, StatusCapsuleAction.FINISH_RIDE),
            paused
        )
    }

    @Test
    fun `fallback viewport center derives meridian from timezone offset without hardcoded city`() {
        assertEquals(0.0 to 0.0, MapViewportPolicy.resolveFallbackCenter(0))
        assertEquals(0.0 to 120.0, MapViewportPolicy.resolveFallbackCenter(8 * 3_600_000))
        assertEquals(0.0 to -75.0, MapViewportPolicy.resolveFallbackCenter(-5 * 3_600_000))
        assertEquals(0.0 to 180.0, MapViewportPolicy.resolveFallbackCenter(14 * 3_600_000))
        assertEquals(0.0 to -180.0, MapViewportPolicy.resolveFallbackCenter(-14 * 3_600_000))
    }

    @Test
    fun `vector map label priority follows active device locale`() {
        assertEquals(
            listOf("name:zh", "name:zh-Hans", "name"),
            MapViewportPolicy.preferredVectorLabelKeys(Locale.SIMPLIFIED_CHINESE)
        )
        assertEquals(
            listOf("name:zh-Hant", "name:zh", "name"),
            MapViewportPolicy.preferredVectorLabelKeys(Locale.TRADITIONAL_CHINESE)
        )
        assertEquals(
            listOf("name:en", "name:latin", "name"),
            MapViewportPolicy.preferredVectorLabelKeys(Locale.US)
        )
        assertEquals(
            listOf("name:ja", "name:latin", "name"),
            MapViewportPolicy.preferredVectorLabelKeys(Locale.JAPAN)
        )
    }

    @Test
    fun `theme mode and map preset resource mappings are distinct and complete`() {
        val themeResIds = AppThemeMode.entries.map { it.labelRes }
        assertEquals(AppThemeMode.entries.size, themeResIds.toSet().size)
        themeResIds.forEach { assertNotEquals(0, it) }

        val presetResIds = BuiltinMapPreset.entries.map { it.shortTitleRes }
        assertEquals(BuiltinMapPreset.entries.size, presetResIds.toSet().size)
        presetResIds.forEach { assertNotEquals(0, it) }
    }

    @Test
    fun `ui formatters clamp negative distances and format UTC timestamps deterministically`() {
        assertEquals("0.0", UiFormatters.formatKmValue(-3.2f))
        assertEquals("12.4", UiFormatters.formatMetersAsKm(12_360.0))
        assertEquals("1970.01.01 00:00", UiFormatters.formatTimestamp("yyyy.MM.dd HH:mm", 0L, ZoneOffset.UTC))
    }

    @Test
    fun `map cache size label aligns with clearable threshold constant`() {
        assertEquals("0.0 MB", StorageMaintenanceHelper.formatSizeLabel(StorageMaintenanceHelper.MIN_CLEARABLE_CACHE_BYTES - 1))
        assertEquals("0.1 MB", StorageMaintenanceHelper.formatSizeLabel(StorageMaintenanceHelper.MIN_CLEARABLE_CACHE_BYTES))
    }
}
