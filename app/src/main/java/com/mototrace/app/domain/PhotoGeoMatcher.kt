package com.mototrace.app.domain

import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.util.CoordTransform

data class ScannedMediaPhoto(
    val mediaStoreId: Long,
    val contentUri: String,
    val displayName: String,
    val takenAtMs: Long,
    val exifLat: Double?,
    val exifLon: Double?,
    val exifAltitudeM: Double?
)

enum class MediaPresenceState {
    /** Confirmed alive and readable in system gallery (not trashed, file exists). */
    PRESENT,

    /** Confirmed deleted by user, moved to system Trash (IS_TRASHED=1), or underlying file missing. */
    DELETED_OR_TRASHED,

    /** Cannot determine because gallery permission was revoked/restricted or provider unavailable. */
    UNKNOWN_NO_PERMISSION
}

data class PhotoSyncDiff(
    val toUpsert: List<RidePhotoEntity>,
    val toDelete: List<RidePhotoEntity>
)

/**
 * Uses EXIF coordinates when available; otherwise estimates a photo's position from track timestamps.
 */
object PhotoGeoMatcher {

    /**
     * Allows detours within 65 km of a recorded point when associating EXIF-tagged photos.
     */
    private const val MAX_EXIF_CORRIDOR_METERS = 65_000.0
    private const val MAX_INTERPOLATION_SPAN_MS = 36 * 3600_000L

    fun matchPhotosToTrack(
        rideId: Long,
        scannedPhotos: List<ScannedMediaPhoto>,
        trackPoints: List<TrackPointEntity>
    ): List<RidePhotoEntity> {
        val trackSpanMs = if (trackPoints.size >= 2) {
            trackPoints.last().timestampMs - trackPoints.first().timestampMs
        } else {
            0L
        }

        return scannedPhotos.mapNotNull { photo ->
            val hasValidExif = photo.exifLat != null && photo.exifLon != null &&
                !(photo.exifLat == 0.0 && photo.exifLon == 0.0)

            if (hasValidExif) {
                val pLat = photo.exifLat!!
                val pLon = photo.exifLon!!
                if (trackPoints.size >= 2) {
                    val withinCorridor = trackPoints.any { pt ->
                        CoordTransform.haversineMeters(pLat, pLon, pt.lat, pt.lon) <= MAX_EXIF_CORRIDOR_METERS
                    }
                    if (!withinCorridor) return@mapNotNull null
                }
                RidePhotoEntity(
                    rideId = rideId,
                    mediaStoreId = photo.mediaStoreId,
                    contentUri = photo.contentUri,
                    displayName = photo.displayName,
                    takenAtMs = photo.takenAtMs,
                    lat = pLat,
                    lon = pLon,
                    altitudeM = photo.exifAltitudeM,
                    isInterpolated = false
                )
            } else {
                if (trackSpanMs > MAX_INTERPOLATION_SPAN_MS) return@mapNotNull null
                val interp = interpolateByTimestamp(photo.takenAtMs, trackPoints) ?: return@mapNotNull null
                RidePhotoEntity(
                    rideId = rideId,
                    mediaStoreId = photo.mediaStoreId,
                    contentUri = photo.contentUri,
                    displayName = photo.displayName,
                    takenAtMs = photo.takenAtMs,
                    lat = interp.first,
                    lon = interp.second,
                    altitudeM = interp.third,
                    isInterpolated = true
                )
            }
        }
    }

    fun interpolateByTimestamp(
        targetMs: Long,
        sortedPoints: List<TrackPointEntity>
    ): Triple<Double, Double, Double?>? {
        if (sortedPoints.isEmpty()) return null
        if (sortedPoints.size == 1 || targetMs <= sortedPoints.first().timestampMs) {
            val f = sortedPoints.first()
            return Triple(f.lat, f.lon, f.altitudeM)
        }
        if (targetMs >= sortedPoints.last().timestampMs) {
            val l = sortedPoints.last()
            return Triple(l.lat, l.lon, l.altitudeM)
        }

        // Binary search for bounding points
        var low = 0
        var high = sortedPoints.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val midTs = sortedPoints[mid].timestampMs
            when {
                midTs < targetMs -> low = mid + 1
                midTs > targetMs -> high = mid - 1
                else -> {
                    val exact = sortedPoints[mid]
                    return Triple(exact.lat, exact.lon, exact.altitudeM)
                }
            }
        }

        val p0 = sortedPoints[high.coerceAtLeast(0)]
        val p1 = sortedPoints[low.coerceAtMost(sortedPoints.lastIndex)]
        val span = (p1.timestampMs - p0.timestampMs).toDouble()
        val ratio = if (span > 0.0) ((targetMs - p0.timestampMs) / span).coerceIn(0.0, 1.0) else 0.0

        val lat = p0.lat + (p1.lat - p0.lat) * ratio
        val lon = p0.lon + (p1.lon - p0.lon) * ratio
        val alt = if (p0.altitudeM != null && p1.altitudeM != null) {
            p0.altitudeM + (p1.altitudeM - p0.altitudeM) * ratio
        } else {
            p0.altitudeM ?: p1.altitudeM
        }
        return Triple(lat, lon, alt)
    }

    /**
     * Reconciles indexed DB photos against live MediaStore presence states:
     * - Removes ONLY photos confirmed [MediaPresenceState.DELETED_OR_TRASHED].
     * - Preserves photos marked [MediaPresenceState.UNKNOWN_NO_PERMISSION] (e.g. revoked gallery permission
     *   or non-selected items under Android 14+ partial photo access) and [MediaPresenceState.PRESENT]
     *   (including merged multi-day ride photos outside a 36h interpolation window).
     * - Preserves existing primary key `id` on unchanged/updated rows to avoid spurious Room ID churn.
     */
    fun computeSyncDiff(
        existingPhotos: List<RidePhotoEntity>,
        matchedFromScan: List<RidePhotoEntity>?,
        presenceByMediaId: Map<Long, MediaPresenceState>
    ): PhotoSyncDiff {
        val toDelete = existingPhotos.filter { existing ->
            presenceByMediaId[existing.mediaStoreId] == MediaPresenceState.DELETED_OR_TRASHED
        }

        if (matchedFromScan == null) {
            return PhotoSyncDiff(toUpsert = emptyList(), toDelete = toDelete)
        }

        val existingByKey = existingPhotos.associateBy { it.rideId to it.mediaStoreId }
        val toUpsert = matchedFromScan
            .filter { candidate ->
                presenceByMediaId[candidate.mediaStoreId] != MediaPresenceState.DELETED_OR_TRASHED
            }
            .map { candidate ->
                val prev = existingByKey[candidate.rideId to candidate.mediaStoreId]
                if (prev != null) candidate.copy(id = prev.id) else candidate
            }
            .filter { merged ->
                val prev = existingByKey[merged.rideId to merged.mediaStoreId]
                prev == null || prev != merged
            }

        return PhotoSyncDiff(toUpsert = toUpsert, toDelete = toDelete)
    }
}
