package com.mototrace.app.domain

import android.provider.MediaStore
import com.mototrace.app.data.db.RideMusicSegmentEntity
import java.util.Locale
import kotlin.math.abs

data class NowPlayingTrack(
    val title: String,
    val artist: String = "",
    val album: String = "",
    val sourcePackage: String = "",
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val positionMs: Long = -1L
) {
    val cleanTitle: String = title.trim()
    val cleanArtist: String = artist.trim()
    val cleanAlbum: String = album.trim()

    val identityKey: String
        get() = "${cleanTitle.lowercase(Locale.ROOT)}|${cleanArtist.lowercase(Locale.ROOT)}"

    val displayLabel: String
        get() = if (cleanArtist.isNotBlank()) "$cleanTitle - $cleanArtist" else cleanTitle

    fun isValidMusicCandidate(): Boolean {
        if (!isPlaying || cleanTitle.isEmpty()) return false
        if (cleanTitle.equals(MediaStore.UNKNOWN_STRING, ignoreCase = true)) {
            return false
        }
        // Filter out short sound effects, voice prompts, or notification clips (< 20s) when duration is known
        if (durationMs in 1 until RideSoundtrackSession.MIN_QUALIFYING_PLAY_MS) {
            return false
        }
        return true
    }
}

interface SoundtrackStore {
    suspend fun insertSegment(segment: RideMusicSegmentEntity): Long
    suspend fun updateSegment(segment: RideMusicSegmentEntity)
}

/**
 * Pure domain state machine for capturing in-ride music soundtrack segments:
 * 1. Filters out quick track skips (< 20s actual playing time) so glove track-skipping never pollutes playlists.
 * 2. Buffers departure tracks during CANDIDATE phase and backfills coordinates once ride starts.
 * 3. Consolidates consecutive single-track loops and pause/resumes into a single segment with accurate playCount.
 * 4. Throttles ongoing endedAtMs DB writes to avoid unnecessary flash I/O on every GNSS tick.
 */
class RideSoundtrackSession(
    private val minQualifyingPlayMs: Long = MIN_QUALIFYING_PLAY_MS,
    private val persistIntervalMs: Long = END_TIME_PERSIST_INTERVAL_MS
) {
    companion object {
        const val MIN_QUALIFYING_PLAY_MS = 20_000L
        const val END_TIME_PERSIST_INTERVAL_MS = 15_000L
        private const val LOOP_PRIOR_POS_THRESHOLD_MS = 45_000L
        private const val LOOP_REWIND_DROP_MS = 30_000L
        private const val MAX_TICK_GAP_MS = 90_000L
    }

    private data class GeoAnchor(
        val lat: Double,
        val lon: Double,
        val altitudeM: Double?,
        val hasValidFix: Boolean
    )

    private class ActiveCandidate(
        var track: NowPlayingTrack,
        val startedAtMs: Long,
        var lastPlayingTickMs: Long?,
        var accumulatedPlayMs: Long,
        var anchor: GeoAnchor,
        var maxObservedPosMs: Long,
        var committedSegment: RideMusicSegmentEntity? = null,
        var lastPersistedAtMs: Long = 0L,
        var isMergedIntoPrevious: Boolean = false
    )

    private var activeRideId: Long? = null
    private var latestAnchor: GeoAnchor = GeoAnchor(0.0, 0.0, null, hasValidFix = false)
    private var current: ActiveCandidate? = null
    private var lastCommitted: RideMusicSegmentEntity? = null
    private val candidateBuffer = mutableListOf<RideMusicSegmentEntity>()
    private var lastObservedNowPlaying: NowPlayingTrack? = null

    val currentPlayingLabel: String?
        get() = lastObservedNowPlaying?.takeIf { it.isValidMusicCandidate() }?.displayLabel

    fun updateLocationAnchor(fix: RawFix) {
        val anchor = GeoAnchor(
            lat = fix.lat,
            lon = fix.lon,
            altitudeM = fix.altitudeM,
            hasValidFix = true
        )
        latestAnchor = anchor
        val cur = current
        if (cur != null && !cur.anchor.hasValidFix) {
            cur.anchor = anchor
            cur.committedSegment = cur.committedSegment?.copy(
                startLat = anchor.lat,
                startLon = anchor.lon,
                startAltitudeM = anchor.altitudeM
            )
        }
    }

    fun resumeExistingRide(rideId: Long, latestSegmentInDb: RideMusicSegmentEntity?) {
        activeRideId = rideId
        if (latestSegmentInDb != null) {
            lastCommitted = latestSegmentInDb
        }
    }

    suspend fun bindToActiveRide(
        rideId: Long,
        initialPoints: List<RawFix>,
        store: SoundtrackStore
    ) {
        activeRideId = rideId
        if (initialPoints.isNotEmpty()) {
            updateLocationAnchor(initialPoints.last())
        }

        // Backfill any songs that already played >= 20s during CANDIDATE buffer
        if (candidateBuffer.isNotEmpty()) {
            for (buffered in candidateBuffer) {
                val resolved = snapIfMissingCoords(buffered, initialPoints).copy(rideId = rideId)
                val id = store.insertSegment(resolved)
                val persisted = resolved.copy(id = id)
                lastCommitted = persisted
                if (current?.committedSegment === buffered) {
                    current?.committedSegment = persisted
                }
            }
            candidateBuffer.clear()
        }

        // Also snap pending (< 20s) candidate's start coordinates if it started before first fix
        val cur = current
        if (cur != null && !cur.anchor.hasValidFix && initialPoints.isNotEmpty()) {
            val nearest = initialPoints.minByOrNull { abs(it.timestampMs - cur.startedAtMs) } ?: initialPoints.first()
            cur.anchor = GeoAnchor(nearest.lat, nearest.lon, nearest.altitudeM, hasValidFix = true)
        }
    }

    suspend fun onPlaybackOrTick(
        nowMs: Long,
        nowPlaying: NowPlayingTrack?,
        isTrackingPhaseActive: Boolean,
        store: SoundtrackStore
    ) {
        lastObservedNowPlaying = if (isTrackingPhaseActive) nowPlaying else null
        if (!isTrackingPhaseActive) {
            pauseOrFlushCurrent(nowMs, store)
            return
        }

        val validPlaying = nowPlaying?.takeIf { it.isValidMusicCandidate() }
        if (validPlaying == null) {
            pauseOrFlushCurrent(nowMs, store)
            return
        }

        val cur = current
        if (cur == null || cur.track.identityKey != validPlaying.identityKey) {
            // Advance & flush previous track up to nowMs before switching to the new track
            pauseOrFlushCurrent(nowMs, store)

            val prevSameCommitted = lastCommitted?.takeIf {
                it.title.equals(validPlaying.cleanTitle, ignoreCase = true) &&
                    it.artist.equals(validPlaying.cleanArtist, ignoreCase = true)
            }

            current = ActiveCandidate(
                track = validPlaying,
                startedAtMs = nowMs,
                lastPlayingTickMs = nowMs,
                accumulatedPlayMs = 0L,
                anchor = latestAnchor,
                maxObservedPosMs = validPlaying.positionMs,
                committedSegment = null,
                lastPersistedAtMs = 0L,
                isMergedIntoPrevious = prevSameCommitted != null
            )
            return
        }

        // Same track continues playing (or resumed from pause)
        cur.track = validPlaying
        val prevTick = cur.lastPlayingTickMs
        if (prevTick != null && nowMs > prevTick) {
            val delta = (nowMs - prevTick).coerceAtMost(MAX_TICK_GAP_MS)
            cur.accumulatedPlayMs += delta
        }
        cur.lastPlayingTickMs = nowMs

        // Detect single-track loop rewind (e.g. 3:30 song jumped back to 0:02)
        var loopIncrement = 0
        if (validPlaying.positionMs >= 0L) {
            if (cur.maxObservedPosMs >= LOOP_PRIOR_POS_THRESHOLD_MS &&
                validPlaying.positionMs < cur.maxObservedPosMs - LOOP_REWIND_DROP_MS
            ) {
                loopIncrement = 1
                cur.maxObservedPosMs = validPlaying.positionMs
            } else if (validPlaying.positionMs > cur.maxObservedPosMs) {
                cur.maxObservedPosMs = validPlaying.positionMs
            }
        }

        if (cur.committedSegment == null) {
            if (cur.accumulatedPlayMs >= minQualifyingPlayMs) {
                qualifyCandidate(cur, nowMs, loopIncrement, store)
            }
        } else {
            val existing = cur.committedSegment!!
            val updated = existing.copy(
                endedAtMs = maxOf(existing.endedAtMs, nowMs),
                playCount = existing.playCount + loopIncrement,
                startLat = if (existing.startLat == 0.0 && existing.startLon == 0.0 && cur.anchor.hasValidFix) cur.anchor.lat else existing.startLat,
                startLon = if (existing.startLat == 0.0 && existing.startLon == 0.0 && cur.anchor.hasValidFix) cur.anchor.lon else existing.startLon,
                startAltitudeM = existing.startAltitudeM ?: cur.anchor.altitudeM
            )
            cur.committedSegment = updated
            if (lastCommitted?.id == updated.id && updated.id != 0L) {
                lastCommitted = updated
            }
            val shouldPersistNow = loopIncrement > 0 || (nowMs - cur.lastPersistedAtMs) >= persistIntervalMs
            if (shouldPersistNow) {
                persistSegmentUpdate(cur, updated, nowMs, store)
            }
        }
    }

    suspend fun sealAndReset(nowMs: Long, store: SoundtrackStore) {
        val cur = current
        if (cur != null) {
            if (cur.lastPlayingTickMs != null) {
                pauseOrFlushCurrent(nowMs, store)
            } else {
                cur.committedSegment?.let { seg ->
                    flushCommittedIfNeeded(cur, seg.endedAtMs, force = true, store = store)
                }
            }
        }
        reset()
    }

    fun reset() {
        activeRideId = null
        current = null
        lastCommitted = null
        candidateBuffer.clear()
        lastObservedNowPlaying = null
    }

    private suspend fun qualifyCandidate(
        cur: ActiveCandidate,
        nowMs: Long,
        extraLoops: Int,
        store: SoundtrackStore
    ) {
        val rideId = activeRideId
        val prev = lastCommitted
        if (
            prev != null &&
            prev.title.equals(cur.track.cleanTitle, ignoreCase = true) &&
            prev.artist.equals(cur.track.cleanArtist, ignoreCase = true)
        ) {
            // Resumed or re-looped the exact same song with no other qualified song in between
            val restartedFromBeginning = cur.track.positionMs in 0L..25_000L &&
                (nowMs - prev.endedAtMs) >= 15_000L
            val addCount = (if (restartedFromBeginning) 1 else 0) + extraLoops
            val merged = prev.copy(
                endedAtMs = maxOf(prev.endedAtMs, nowMs),
                playCount = prev.playCount + addCount
            )
            cur.committedSegment = merged
            cur.lastPersistedAtMs = nowMs
            lastCommitted = merged
            if (rideId != null && merged.id != 0L) {
                store.updateSegment(merged)
            } else {
                val idx = candidateBuffer.indexOfLast {
                    it.title.equals(merged.title, ignoreCase = true) &&
                        it.artist.equals(merged.artist, ignoreCase = true)
                }
                if (idx >= 0) candidateBuffer[idx] = merged
            }
            return
        }

        val fresh = RideMusicSegmentEntity(
            id = 0L,
            rideId = rideId ?: 0L,
            title = cur.track.cleanTitle,
            artist = cur.track.cleanArtist,
            album = cur.track.cleanAlbum,
            sourcePackage = cur.track.sourcePackage,
            startedAtMs = cur.startedAtMs,
            endedAtMs = nowMs,
            startLat = cur.anchor.lat,
            startLon = cur.anchor.lon,
            startAltitudeM = cur.anchor.altitudeM,
            playCount = 1 + extraLoops
        )

        if (rideId != null) {
            val newId = store.insertSegment(fresh)
            val saved = fresh.copy(id = newId)
            cur.committedSegment = saved
            cur.lastPersistedAtMs = nowMs
            lastCommitted = saved
        } else {
            candidateBuffer += fresh
            cur.committedSegment = fresh
            cur.lastPersistedAtMs = nowMs
            lastCommitted = fresh
        }
    }

    private suspend fun pauseOrFlushCurrent(nowMs: Long, store: SoundtrackStore) {
        val cur = current ?: return
        val prevTick = cur.lastPlayingTickMs
        if (prevTick != null) {
            val playedUntilMs = if (nowMs > prevTick) {
                val delta = (nowMs - prevTick).coerceAtMost(MAX_TICK_GAP_MS)
                cur.accumulatedPlayMs += delta
                prevTick + delta
            } else {
                prevTick
            }
            cur.lastPlayingTickMs = null
            if (cur.committedSegment == null && cur.accumulatedPlayMs >= minQualifyingPlayMs) {
                qualifyCandidate(cur, playedUntilMs, 0, store)
            } else {
                flushCommittedIfNeeded(cur, playedUntilMs, force = true, store = store)
            }
        }
    }

    private suspend fun flushCommittedIfNeeded(
        cur: ActiveCandidate?,
        playedUntilMs: Long,
        force: Boolean,
        store: SoundtrackStore
    ) {
        val existing = cur?.committedSegment ?: return
        val effectiveEnd = maxOf(existing.endedAtMs, playedUntilMs)
        val updated = existing.copy(endedAtMs = effectiveEnd)
        cur.committedSegment = updated
        if (lastCommitted?.id == updated.id && updated.id != 0L) {
            lastCommitted = updated
        }
        if (force || (playedUntilMs - cur.lastPersistedAtMs) >= persistIntervalMs) {
            persistSegmentUpdate(cur, updated, playedUntilMs, store)
        }
    }

    private suspend fun persistSegmentUpdate(
        cur: ActiveCandidate,
        updated: RideMusicSegmentEntity,
        nowMs: Long,
        store: SoundtrackStore
    ) {
        cur.lastPersistedAtMs = nowMs
        if (activeRideId != null && updated.id != 0L) {
            store.updateSegment(updated)
        } else {
            val idx = candidateBuffer.indexOfFirst { it.startedAtMs == updated.startedAtMs && it.title == updated.title }
            if (idx >= 0) {
                candidateBuffer[idx] = updated
            }
        }
    }

    private fun snapIfMissingCoords(
        seg: RideMusicSegmentEntity,
        points: List<RawFix>
    ): RideMusicSegmentEntity {
        if ((seg.startLat != 0.0 || seg.startLon != 0.0) || points.isEmpty()) return seg
        val nearest = points.minByOrNull { abs(it.timestampMs - seg.startedAtMs) } ?: points.first()
        return seg.copy(
            startLat = nearest.lat,
            startLon = nearest.lon,
            startAltitudeM = seg.startAltitudeM ?: nearest.altitudeM
        )
    }
}

object RideSoundtrackMatcher {

    /**
     * Matches the song playing at a given route timestamp (e.g. while scrubbing the elevation chart
     * or panning the map along a track).
     */
    fun findAtTimestamp(
        segments: List<RideMusicSegmentEntity>,
        timestampMs: Long,
        toleranceMs: Long = 8_000L
    ): RideMusicSegmentEntity? {
        if (segments.isEmpty() || timestampMs <= 0L) return null

        // Exact interval hit first
        segments.lastOrNull { timestampMs in it.startedAtMs..it.endedAtMs }?.let { return it }

        // Tolerance match for minor GNSS / playback timestamp skew
        var best: RideMusicSegmentEntity? = null
        var bestGap = toleranceMs + 1L
        for (seg in segments) {
            val gap = when {
                timestampMs < seg.startedAtMs -> seg.startedAtMs - timestampMs
                timestampMs > seg.endedAtMs -> timestampMs - seg.endedAtMs
                else -> 0L
            }
            if (gap <= toleranceMs && gap < bestGap) {
                bestGap = gap
                best = seg
            }
        }
        return best
    }

    /**
     * Matches the song playing when a roadside photo was snapped (with a slightly wider post-play
     * window because riders often pause intercom music right as they pull over to take a photo).
     */
    fun findForPhoto(
        segments: List<RideMusicSegmentEntity>,
        photoTakenAtMs: Long,
        preToleranceMs: Long = 10_000L,
        postToleranceMs: Long = 35_000L
    ): RideMusicSegmentEntity? {
        if (segments.isEmpty() || photoTakenAtMs <= 0L) return null

        segments.lastOrNull { photoTakenAtMs in it.startedAtMs..it.endedAtMs }?.let { return it }

        var best: RideMusicSegmentEntity? = null
        var bestGap = Long.MAX_VALUE
        for (seg in segments) {
            val gap = when {
                photoTakenAtMs < seg.startedAtMs -> {
                    val d = seg.startedAtMs - photoTakenAtMs
                    if (d <= preToleranceMs) d else Long.MAX_VALUE
                }
                photoTakenAtMs > seg.endedAtMs -> {
                    val d = photoTakenAtMs - seg.endedAtMs
                    if (d <= postToleranceMs) d else Long.MAX_VALUE
                }
                else -> 0L
            }
            if (gap < bestGap) {
                bestGap = gap
                best = seg
            }
        }
        return best
    }
}
