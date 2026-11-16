package com.mototrace.app.domain

import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.util.CoordTransform
import kotlin.math.cos

data class ElevationSample(
    val progress: Float,
    val distanceKm: Double,
    val altitudeM: Double,
    val lat: Double,
    val lon: Double,
    val timestampMs: Long = 0L
)

object ElevationProfileInterpolator {

    fun buildProfile(
        points: List<TrackPointEntity>,
        maxSamples: Int = 72
    ): List<ElevationSample> {
        if (points.size < 2) return emptyList()

        val n = points.size
        val cumMeters = DoubleArray(n)
        for (i in 1 until n) {
            cumMeters[i] = cumMeters[i - 1] + CoordTransform.haversineMeters(
                points[i - 1].lat,
                points[i - 1].lon,
                points[i].lat,
                points[i].lon
            )
        }
        val totalMeters = cumMeters.last()

        // Forward/backward fill missing GNSS altitudes so curves never spike to 0m on brief dropouts
        val resolvedAlt = DoubleArray(n)
        var lastKnownAlt: Double? = points.firstOrNull { it.altitudeM != null }?.altitudeM
        for (i in 0 until n) {
            val a = points[i].altitudeM
            if (a != null) {
                lastKnownAlt = a
                resolvedAlt[i] = a
            } else {
                resolvedAlt[i] = lastKnownAlt ?: 0.0
            }
        }

        val stepCount = minOf(n, maxSamples.coerceAtLeast(2))
        return (0 until stepCount).map { s ->
            val frac = s.toFloat() / (stepCount - 1).toFloat()
            val rawIdx = ((n - 1) * frac).toInt().coerceIn(0, n - 1)
            val pt = points[rawIdx]
            val prog = if (totalMeters > 1.0) {
                (cumMeters[rawIdx] / totalMeters).toFloat().coerceIn(0f, 1f)
            } else {
                frac
            }
            ElevationSample(
                progress = prog,
                distanceKm = cumMeters[rawIdx] / 1000.0,
                altitudeM = resolvedAlt[rawIdx],
                lat = pt.lat,
                lon = pt.lon,
                timestampMs = pt.timestampMs
            )
        }
    }

    fun interpolateAt(
        profile: List<ElevationSample>,
        rawProgress: Float
    ): ElevationSample? {
        if (profile.isEmpty()) return null
        val p = rawProgress.coerceIn(0f, 1f)
        if (profile.size == 1 || p <= profile.first().progress) return profile.first().copy(progress = p)
        if (p >= profile.last().progress) return profile.last().copy(progress = p)

        var hi = 1
        while (hi < profile.lastIndex && profile[hi].progress < p) {
            hi++
        }
        val a = profile[hi - 1]
        val b = profile[hi]
        val span = (b.progress - a.progress).coerceAtLeast(1e-5f)
        val t = ((p - a.progress) / span).coerceIn(0f, 1f).toDouble()

        return ElevationSample(
            progress = p,
            distanceKm = a.distanceKm + (b.distanceKm - a.distanceKm) * t,
            altitudeM = a.altitudeM + (b.altitudeM - a.altitudeM) * t,
            lat = a.lat + (b.lat - a.lat) * t,
            lon = a.lon + (b.lon - a.lon) * t,
            timestampMs = (a.timestampMs + ((b.timestampMs - a.timestampMs) * t).toLong())
        )
    }

    /**
     * Projects a WGS-84 coordinate (e.g. map camera center while panning) onto the closest
     * segment of the elevation profile for smooth real-time map <-> chart synchronization.
     */
    fun nearestSampleToLocation(
        profile: List<ElevationSample>,
        targetLat: Double,
        targetLon: Double
    ): ElevationSample? {
        if (profile.isEmpty()) return null
        if (profile.size == 1) return profile.first()

        val cosLat = cos(Math.toRadians(targetLat)).coerceAtLeast(0.15)
        var bestDistSq = Double.MAX_VALUE
        var bestSample: ElevationSample = profile.first()

        for (i in 0 until profile.lastIndex) {
            val a = profile[i]
            val b = profile[i + 1]
            val ax = (a.lon - targetLon) * cosLat
            val ay = a.lat - targetLat
            val bx = (b.lon - targetLon) * cosLat
            val by = b.lat - targetLat
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq > 1e-12) {
                (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val px = ax + dx * t
            val py = ay + dy * t
            val dSq = px * px + py * py
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                val prog = (a.progress + (b.progress - a.progress) * t.toFloat()).coerceIn(0f, 1f)
                bestSample = ElevationSample(
                    progress = prog,
                    distanceKm = a.distanceKm + (b.distanceKm - a.distanceKm) * t,
                    altitudeM = a.altitudeM + (b.altitudeM - a.altitudeM) * t,
                    lat = a.lat + (b.lat - a.lat) * t,
                    lon = a.lon + (b.lon - a.lon) * t,
                    timestampMs = (a.timestampMs + ((b.timestampMs - a.timestampMs) * t).toLong())
                )
            }
        }
        return bestSample
    }

    /**
     * Finds the ride whose track passes closest to the current map viewport center (within maxMeters).
     */
    fun findClosestRideId(
        groupedPoints: Map<Long, List<TrackPointEntity>>,
        targetLat: Double,
        targetLon: Double,
        maxDistanceMeters: Double = 180_000.0
    ): Long? {
        var bestRideId: Long? = null
        var bestMeters = maxDistanceMeters

        for ((rideId, pts) in groupedPoints) {
            if (pts.isEmpty()) continue
            val step = (pts.size / 48).coerceAtLeast(1)
            var i = 0
            while (i < pts.size) {
                val p = pts[i]
                val d = CoordTransform.haversineMeters(targetLat, targetLon, p.lat, p.lon)
                if (d < bestMeters) {
                    bestMeters = d
                    bestRideId = rideId
                }
                i += step
            }
            val last = pts.last()
            val dLast = CoordTransform.haversineMeters(targetLat, targetLon, last.lat, last.lon)
            if (dLast < bestMeters) {
                bestMeters = dLast
                bestRideId = rideId
            }
        }
        return bestRideId
    }
}
