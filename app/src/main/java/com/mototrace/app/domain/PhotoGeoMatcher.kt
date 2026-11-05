package com.mototrace.app.domain

import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.TrackPointEntity

data class ScannedMediaPhoto(
    val mediaStoreId: Long,
    val contentUri: String,
    val displayName: String,
    val takenAtMs: Long,
    val exifLat: Double?,
    val exifLon: Double?,
    val exifAltitudeM: Double?
)

/**
 * Pins photos captured during a ride onto exact coordinates:
 * 1. Primary: Uses camera EXIF WGS-84 coordinates + altitude if present and non-zero.
 * 2. Fallback: Linearly interpolates (lat, lon, altitude) along the recorded track points
 *    by timestamp when camera cold-start or tunnel exit missed GPS lock!
 */
object PhotoGeoMatcher {

    fun matchPhotosToTrack(
        rideId: Long,
        scannedPhotos: List<ScannedMediaPhoto>,
        trackPoints: List<TrackPointEntity>
    ): List<RidePhotoEntity> {
        return scannedPhotos.mapNotNull { photo ->
            val hasValidExif = photo.exifLat != null && photo.exifLon != null &&
                !(photo.exifLat == 0.0 && photo.exifLon == 0.0)

            if (hasValidExif) {
                RidePhotoEntity(
                    rideId = rideId,
                    mediaStoreId = photo.mediaStoreId,
                    contentUri = photo.contentUri,
                    displayName = photo.displayName,
                    takenAtMs = photo.takenAtMs,
                    lat = photo.exifLat!!,
                    lon = photo.exifLon!!,
                    altitudeM = photo.exifAltitudeM,
                    isInterpolated = false
                )
            } else {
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
}
