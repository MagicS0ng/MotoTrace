package com.mototrace.app.domain

import com.mototrace.app.util.CoordTransform

data class RawFix(
    val timestampMs: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double?,
    val speedMps: Float,
    val accuracyM: Float
)

sealed interface StateMachineAction {
    data object Ignore : StateMachineAction
    data class BufferingCandidate(val bufferedCount: Int, val displacementMeters: Double) : StateMachineAction
    data class StartRideWithBackfill(val initialPoints: List<RawFix>) : StateMachineAction
    data class AppendPoint(val fix: RawFix, val deltaMeters: Double) : StateMachineAction
    data class EnterPaused(val pausedAtMs: Long) : StateMachineAction
    data class ResumeAndAppend(val fix: RawFix, val deltaMeters: Double) : StateMachineAction
    data class AutoFinishRide(val finishedAtMs: Long) : StateMachineAction
}

/**
 * Pure, deterministic state machine for automatic ride creation, update, pause, and finish:
 * 1. Filters noisy fixes (accuracy > 35m or teleport jumps > 85 m/s).
 * 2. Prevents walking/errand false starts: buffers candidate fixes once speed >= 5.5 m/s (~20 km/h)
 *    and promotes to a formal Ride (backfilling buffered origin points!) once displacement >= 500m.
 * 3. Enters PAUSED when stationary (< 1.2 m/s within 25m) for >= 3 min (gas station / meal break).
 * 4. Auto-finishes when stationary in PAUSED for >= autoFinishTimeoutMs (default 40 min).
 */
class RideStateMachine(
    private val maxAccuracyMeters: Float = 35f,
    private val startSpeedThresholdMps: Float = 5.5f,          // ~19.8 km/h
    private val startDisplacementMeters: Double = 500.0,       // 500m anti-false-trigger buffer
    private val candidateExpireMs: Long = 8 * 60_000L,         // Reset candidate if stalled > 8 min
    private val pauseTriggerDurationMs: Long = 3 * 60_000L,    // 3 min stationary -> PAUSED
    private val resumeSpeedThresholdMps: Float = 4.0f,         // ~14.4 km/h -> RESUME
    private val autoFinishDurationMs: Long = 40 * 60_000L,     // 40 min stationary -> FINISHED
    private val minPointSpacingMeters: Double = 8.0            // Avoid spiderweb clutter when slow
) {
    enum class Phase { IDLE, CANDIDATE, RECORDING, PAUSED }

    var phase: Phase = Phase.IDLE
        private set

    private val candidateBuffer = mutableListOf<RawFix>()
    private var lastAcceptedFix: RawFix? = null
    private var stationaryAnchorFix: RawFix? = null

    fun resumeExistingSession(lastPoint: RawFix?, currentlyPaused: Boolean) {
        candidateBuffer.clear()
        lastAcceptedFix = lastPoint
        stationaryAnchorFix = lastPoint
        phase = if (currentlyPaused) Phase.PAUSED else Phase.RECORDING
    }

    fun forceManualStart(nowFix: RawFix?): List<RawFix> {
        val seed = buildList {
            addAll(candidateBuffer)
            if (nowFix != null && (isEmpty() || last().timestampMs != nowFix.timestampMs)) {
                add(nowFix)
            }
        }
        candidateBuffer.clear()
        lastAcceptedFix = seed.lastOrNull()
        stationaryAnchorFix = lastAcceptedFix
        phase = Phase.RECORDING
        return seed
    }

    fun resetToIdle() {
        candidateBuffer.clear()
        lastAcceptedFix = null
        stationaryAnchorFix = null
        phase = Phase.IDLE
    }

    fun onLocationFix(raw: RawFix): StateMachineAction {
        if (raw.accuracyM > maxAccuracyMeters || raw.lat.isNaN() || raw.lon.isNaN()) {
            return StateMachineAction.Ignore
        }

        // Derive effective speed if provider omitted Doppler speed (0f)
        val prev = lastAcceptedFix ?: candidateBuffer.lastOrNull()
        val effectiveSpeed = if (raw.speedMps > 0.2f) {
            raw.speedMps
        } else if (prev != null && raw.timestampMs > prev.timestampMs) {
            val dtSec = (raw.timestampMs - prev.timestampMs) / 1000.0
            val dist = CoordTransform.haversineMeters(prev.lat, prev.lon, raw.lat, raw.lon)
            if (dtSec > 0.5) (dist / dtSec).toFloat() else 0f
        } else {
            0f
        }

        // Reject impossible GPS teleport spikes (> 85 m/s = 306 km/h)
        if (prev != null && raw.timestampMs > prev.timestampMs) {
            val dtSec = (raw.timestampMs - prev.timestampMs) / 1000.0
            val dist = CoordTransform.haversineMeters(prev.lat, prev.lon, raw.lat, raw.lon)
            if (dtSec in 0.1..120.0 && (dist / dtSec) > 85.0) {
                return StateMachineAction.Ignore
            }
        }

        val fix = raw.copy(speedMps = effectiveSpeed)

        return when (phase) {
            Phase.IDLE -> {
                if (fix.speedMps >= startSpeedThresholdMps) {
                    phase = Phase.CANDIDATE
                    candidateBuffer.clear()
                    candidateBuffer.add(fix)
                    StateMachineAction.BufferingCandidate(1, 0.0)
                } else {
                    StateMachineAction.Ignore
                }
            }

            Phase.CANDIDATE -> {
                val origin = candidateBuffer.firstOrNull()
                if (origin == null) {
                    phase = Phase.IDLE
                    return StateMachineAction.Ignore
                }
                val lastCand = candidateBuffer.last()
                if (fix.timestampMs - lastCand.timestampMs > candidateExpireMs) {
                    resetToIdle()
                    return StateMachineAction.Ignore
                }
                val stepDist = CoordTransform.haversineMeters(lastCand.lat, lastCand.lon, fix.lat, fix.lon)
                if (stepDist >= minPointSpacingMeters) {
                    candidateBuffer.add(fix)
                }
                val netDisplacement = CoordTransform.haversineMeters(origin.lat, origin.lon, fix.lat, fix.lon)
                if (netDisplacement >= startDisplacementMeters) {
                    val backfilled = candidateBuffer.toList()
                    candidateBuffer.clear()
                    phase = Phase.RECORDING
                    lastAcceptedFix = backfilled.last()
                    stationaryAnchorFix = lastAcceptedFix
                    StateMachineAction.StartRideWithBackfill(backfilled)
                } else if (fix.timestampMs - origin.timestampMs > candidateExpireMs && netDisplacement < 120.0) {
                    resetToIdle()
                    StateMachineAction.Ignore
                } else {
                    StateMachineAction.BufferingCandidate(candidateBuffer.size, netDisplacement)
                }
            }

            Phase.RECORDING -> {
                val last = lastAcceptedFix
                if (last == null) {
                    lastAcceptedFix = fix
                    stationaryAnchorFix = fix
                    return StateMachineAction.AppendPoint(fix, 0.0)
                }

                val anchor = stationaryAnchorFix ?: last
                val distFromAnchor = CoordTransform.haversineMeters(anchor.lat, anchor.lon, fix.lat, fix.lon)
                if (fix.speedMps < 1.2f && distFromAnchor < 25.0) {
                    if (fix.timestampMs - anchor.timestampMs >= pauseTriggerDurationMs) {
                        phase = Phase.PAUSED
                        return StateMachineAction.EnterPaused(fix.timestampMs)
                    }
                    return StateMachineAction.Ignore
                }

                // Actively moving
                stationaryAnchorFix = fix
                val delta = CoordTransform.haversineMeters(last.lat, last.lon, fix.lat, fix.lon)
                if (delta < minPointSpacingMeters) {
                    return StateMachineAction.Ignore
                }
                lastAcceptedFix = fix
                StateMachineAction.AppendPoint(fix, delta)
            }

            Phase.PAUSED -> {
                val anchor = stationaryAnchorFix ?: lastAcceptedFix
                val movedDist = if (anchor != null) {
                    CoordTransform.haversineMeters(anchor.lat, anchor.lon, fix.lat, fix.lon)
                } else {
                    0.0
                }

                if (fix.speedMps >= resumeSpeedThresholdMps || movedDist >= 60.0) {
                    phase = Phase.RECORDING
                    val prevFix = lastAcceptedFix
                    val delta = if (prevFix != null) {
                        CoordTransform.haversineMeters(prevFix.lat, prevFix.lon, fix.lat, fix.lon)
                    } else {
                        0.0
                    }
                    lastAcceptedFix = fix
                    stationaryAnchorFix = fix
                    StateMachineAction.ResumeAndAppend(fix, delta)
                } else if (anchor != null && fix.timestampMs - anchor.timestampMs >= autoFinishDurationMs) {
                    resetToIdle()
                    StateMachineAction.AutoFinishRide(fix.timestampMs)
                } else {
                    StateMachineAction.Ignore
                }
            }
        }
    }
}
