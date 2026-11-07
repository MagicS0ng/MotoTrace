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

data class RideContextSignals(
    val isSelectedHeadsetConnected: Boolean = false,
    val connectedHeadsetName: String? = null,
    val lastHeadsetDisconnectedAtMs: Long = 0L,
    val isNavKeepAliveActive: Boolean = false,
    val isConfirmedMapAppRunning: Boolean = false
) {
    companion object {
        val NONE = RideContextSignals()
    }
}

sealed interface StateMachineAction {
    data object Ignore : StateMachineAction
    data class RejectedNonMoto(val detected: DetectedTransport, val speedKmh: Float) : StateMachineAction
    data class BufferingCandidate(
        val bufferedCount: Int,
        val displacementMeters: Double,
        val motoSpeedHits: Int,
        val requiredMotoHits: Int,
        val motoConfidence: Float
    ) : StateMachineAction
    data class StartRideWithBackfill(val initialPoints: List<RawFix>) : StateMachineAction
    data class AppendPoint(val fix: RawFix, val deltaMeters: Double) : StateMachineAction
    data class EnterPaused(val pausedAtMs: Long) : StateMachineAction
    data class ResumeAndAppend(val fix: RawFix, val deltaMeters: Double) : StateMachineAction
    data class AutoFinishRide(val finishedAtMs: Long) : StateMachineAction
    data class AbortFalsePositiveRide(val detected: DetectedTransport) : StateMachineAction
}

/**
 * Multi-Source Confidence Fusion State Machine:
 * Fuses user-configurable signals:
 * 1. Selected Bluetooth Headset connection (boosts slow-speed motorcycle accuracy & enables 8-min disconnect finish).
 * 2. Notification-free Navigation Keep-Alive (navigation voice stream / 1Hz GNSS lock / Map FGS).
 * 3. 6-Axis IMU Dynamics (banked lean coupling + >6.4Hz road harmonics + SHL pedaling cadence filter).
 * 4. GNSS Kinematics (origin backfill + High-Speed Rail >140 km/h ceiling & retroactive station abort).
 */
class RideStateMachine(
    private val maxAccuracyMeters: Float = 35f,
    private val startSpeedThresholdMps: Float = 4.5f,          // ~16.2 km/h -> capture departure gate origin
    private val motoConfirmSpeedMps: Float = 7.8f,             // ~28.1 km/h -> standard moto speed lower bound
    private val maxMotoSpeedMps: Float = 38.9f,                // ~140.0 km/h -> upper ceiling vs High-Speed Rail
    private val minMotoConfirmFixes: Int = 3,                  // >= 3 distinct fixes in [28.1, 140] km/h
    private val startDisplacementMeters: Double = 550.0,       // Standard 550m displacement buffer
    private val headsetFastDisplacementMeters: Double = 200.0, // 200m fast-track when selected helmet BT connected!
    private val candidateExpireMs: Long = 8 * 60_000L,
    private val pauseTriggerDurationMs: Long = 3 * 60_000L,
    private val resumeSpeedThresholdMps: Float = 4.0f,
    private val autoFinishDurationMs: Long = 40 * 60_000L,
    private val headsetOffFinishDurationMs: Long = 8 * 60_000L, // 8 min finish after helmet BT powered off
    private val minPointSpacingMeters: Double = 8.0
) {
    enum class Phase { IDLE, CANDIDATE, RECORDING, PAUSED }

    var phase: Phase = Phase.IDLE
        private set

    var isManuallyStarted: Boolean = false
        private set

    private val candidateBuffer = mutableListOf<RawFix>()
    private var lastAcceptedFix: RawFix? = null
    private var stationaryAnchorFix: RawFix? = null
    private var rideStartedAtMs: Long = 0L
    private var overSpeedRailHits: Int = 0
    private var cooldownUntilMs: Long = 0L
    private var lastRejectedType: DetectedTransport = DetectedTransport.UNKNOWN

    fun resumeExistingSession(lastPoint: RawFix?, currentlyPaused: Boolean) {
        candidateBuffer.clear()
        lastAcceptedFix = lastPoint
        stationaryAnchorFix = lastPoint
        rideStartedAtMs = lastPoint?.timestampMs ?: 0L
        overSpeedRailHits = 0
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
        rideStartedAtMs = nowFix?.timestampMs ?: System.currentTimeMillis()
        overSpeedRailHits = 0
        isManuallyStarted = true
        cooldownUntilMs = 0L
        phase = Phase.RECORDING
        return seed
    }

    fun resetToIdle() {
        candidateBuffer.clear()
        lastAcceptedFix = null
        stationaryAnchorFix = null
        rideStartedAtMs = 0L
        overSpeedRailHits = 0
        isManuallyStarted = false
        phase = Phase.IDLE
    }

    fun onLocationFix(
        raw: RawFix,
        sensorVerdict: MotoSensorVerdict = MotoSensorVerdict.UNAVAILABLE,
        contextSignals: RideContextSignals = RideContextSignals.NONE
    ): StateMachineAction {
        if (raw.accuracyM > maxAccuracyMeters || raw.lat.isNaN() || raw.lon.isNaN()) {
            return StateMachineAction.Ignore
        }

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

        if (prev != null && raw.timestampMs > prev.timestampMs) {
            val dtSec = (raw.timestampMs - prev.timestampMs) / 1000.0
            val dist = CoordTransform.haversineMeters(prev.lat, prev.lon, raw.lat, raw.lon)
            if (dtSec in 0.1..120.0 && (dist / dtSec) > 115.0) {
                return StateMachineAction.Ignore
            }
        }

        val fix = raw.copy(speedMps = effectiveSpeed)
        val headsetActive = contextSignals.isSelectedHeadsetConnected
        val navActive = contextSignals.isNavKeepAliveActive

        return when (phase) {
            Phase.IDLE -> {
                if (!headsetActive && fix.timestampMs < cooldownUntilMs) {
                    return StateMachineAction.RejectedNonMoto(lastRejectedType, fix.speedMps * 3.6f)
                }
                if (fix.speedMps >= maxMotoSpeedMps) {
                    triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, 120_000L)
                    return StateMachineAction.RejectedNonMoto(DetectedTransport.HIGH_SPEED_RAIL, fix.speedMps * 3.6f)
                }
                if (fix.speedMps >= startSpeedThresholdMps) {
                    phase = Phase.CANDIDATE
                    isManuallyStarted = false
                    candidateBuffer.clear()
                    candidateBuffer.add(fix)
                    val hits = if (fix.speedMps in motoConfirmSpeedMps..maxMotoSpeedMps) 1 else 0
                    val fusedConf = computeFusedConfidence(sensorVerdict, contextSignals)
                    StateMachineAction.BufferingCandidate(1, 0.0, hits, minMotoConfirmFixes, fusedConf)
                } else {
                    StateMachineAction.Ignore
                }
            }

            Phase.CANDIDATE -> {
                if (candidateBuffer.isEmpty()) {
                    phase = Phase.IDLE
                    return StateMachineAction.Ignore
                }
                val lastCand = candidateBuffer.last()
                if (fix.timestampMs - lastCand.timestampMs > candidateExpireMs) {
                    resetToIdle()
                    return StateMachineAction.Ignore
                }

                // 1. High-Speed Rail ceiling (> 140 km/h) ALWAYS blocks even if wearing earbuds
                if (fix.speedMps >= maxMotoSpeedMps && fix.accuracyM <= 28f) {
                    triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, 180_000L)
                    return StateMachineAction.RejectedNonMoto(DetectedTransport.HIGH_SPEED_RAIL, fix.speedMps * 3.6f)
                }

                // 2. IMU rejection: High-Speed Rail ALWAYS blocks; Car/Pedaling/Passenger blocks when no helmet BT
                if (sensorVerdict.hasSensorHardware) {
                    if (sensorVerdict.transport == DetectedTransport.HIGH_SPEED_RAIL && sensorVerdict.evaluatedWindows >= 4) {
                        triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, 180_000L)
                        return StateMachineAction.RejectedNonMoto(DetectedTransport.HIGH_SPEED_RAIL, fix.speedMps * 3.6f)
                    }
                    if (!headsetActive) {
                        when {
                            sensorVerdict.transport == DetectedTransport.LOW_SPEED && sensorVerdict.evaluatedWindows >= 5 -> {
                                triggerRejectionCooldown(fix.timestampMs, DetectedTransport.LOW_SPEED, 45_000L)
                                return StateMachineAction.RejectedNonMoto(DetectedTransport.LOW_SPEED, fix.speedMps * 3.6f)
                            }
                            sensorVerdict.transport == DetectedTransport.CAR_OR_BUS && sensorVerdict.evaluatedWindows >= 6 -> {
                                triggerRejectionCooldown(fix.timestampMs, DetectedTransport.CAR_OR_BUS, 75_000L)
                                return StateMachineAction.RejectedNonMoto(DetectedTransport.CAR_OR_BUS, fix.speedMps * 3.6f)
                            }
                            sensorVerdict.transport == DetectedTransport.HANDHELD_PASSENGER && sensorVerdict.evaluatedWindows >= 6 -> {
                                triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HANDHELD_PASSENGER, 60_000L)
                                return StateMachineAction.RejectedNonMoto(DetectedTransport.HANDHELD_PASSENGER, fix.speedMps * 3.6f)
                            }
                        }
                    }
                }

                val stepDist = CoordTransform.haversineMeters(lastCand.lat, lastCand.lon, fix.lat, fix.lon)
                if (stepDist >= minPointSpacingMeters) {
                    candidateBuffer.add(fix)
                }

                while (candidateBuffer.size > 1 &&
                    fix.timestampMs - candidateBuffer.first().timestampMs > candidateExpireMs &&
                    candidateBuffer.first().speedMps < motoConfirmSpeedMps
                ) {
                    candidateBuffer.removeAt(0)
                }

                val origin = candidateBuffer.first()
                val netDisplacement = CoordTransform.haversineMeters(origin.lat, origin.lon, fix.lat, fix.lon)
                val motoHits = candidateBuffer.count { it.speedMps in motoConfirmSpeedMps..maxMotoSpeedMps }
                val fusedConfidence = computeFusedConfidence(sensorVerdict, contextSignals)

                val readyToStart = if (headsetActive) {
                    // User's selected helmet headset is connected -> captures even slow 17-25 km/h congested rides!
                    val obviousFourWheelCar = sensorVerdict.hasSensorHardware &&
                        sensorVerdict.flatCarTurns >= 3 &&
                        sensorVerdict.bankedMotoTurns == 0 &&
                        sensorVerdict.medianHfVibration < 0.30f
                    val notObviousTrainOrCar = !sensorVerdict.hasSensorHardware ||
                        (sensorVerdict.transport != DetectedTransport.HIGH_SPEED_RAIL &&
                            sensorVerdict.transport != DetectedTransport.HANDHELD_PASSENGER &&
                            !obviousFourWheelCar)
                    netDisplacement >= headsetFastDisplacementMeters &&
                        candidateBuffer.size >= 2 &&
                        notObviousTrainOrCar
                } else {
                    val reqDist = if (navActive) 380.0 else startDisplacementMeters
                    val imuPass = if (sensorVerdict.hasSensorHardware) {
                        fusedConfidence >= 0.62f &&
                            sensorVerdict.transport != DetectedTransport.CAR_OR_BUS &&
                            sensorVerdict.transport != DetectedTransport.HANDHELD_PASSENGER &&
                            sensorVerdict.transport != DetectedTransport.LOW_SPEED
                    } else {
                        true
                    }
                    netDisplacement >= reqDist && motoHits >= minMotoConfirmFixes && imuPass
                }

                if (readyToStart) {
                    val backfilled = candidateBuffer.toList()
                    candidateBuffer.clear()
                    phase = Phase.RECORDING
                    isManuallyStarted = false
                    rideStartedAtMs = backfilled.first().timestampMs
                    overSpeedRailHits = 0
                    lastAcceptedFix = backfilled.last()
                    stationaryAnchorFix = lastAcceptedFix
                    StateMachineAction.StartRideWithBackfill(backfilled)
                } else if (fix.timestampMs - origin.timestampMs > candidateExpireMs && netDisplacement < 150.0) {
                    resetToIdle()
                    StateMachineAction.Ignore
                } else {
                    StateMachineAction.BufferingCandidate(
                        bufferedCount = candidateBuffer.size,
                        displacementMeters = netDisplacement,
                        motoSpeedHits = motoHits,
                        requiredMotoHits = minMotoConfirmFixes,
                        motoConfidence = fusedConfidence
                    )
                }
            }

            Phase.RECORDING -> {
                if (!isManuallyStarted) {
                    if (fix.speedMps >= 40.3f && fix.accuracyM <= 28f) {
                        overSpeedRailHits++
                        if (overSpeedRailHits >= 3 || fix.speedMps >= 45.8f) {
                            triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, 240_000L)
                            return StateMachineAction.AbortFalsePositiveRide(DetectedTransport.HIGH_SPEED_RAIL)
                        }
                    } else if (fix.speedMps < 35f) {
                        overSpeedRailHits = (overSpeedRailHits - 1).coerceAtLeast(0)
                    }

                    val elapsedSinceStart = fix.timestampMs - rideStartedAtMs
                    if (elapsedSinceStart in 0..480_000L && sensorVerdict.hasSensorHardware) {
                        if (sensorVerdict.evaluatedWindows >= 10 &&
                            sensorVerdict.transport == DetectedTransport.HIGH_SPEED_RAIL
                        ) {
                            triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, 240_000L)
                            return StateMachineAction.AbortFalsePositiveRide(DetectedTransport.HIGH_SPEED_RAIL)
                        }
                        if (!headsetActive &&
                            sensorVerdict.evaluatedWindows >= 12 &&
                            sensorVerdict.flatCarTurns >= 4 &&
                            sensorVerdict.bankedMotoTurns == 0 &&
                            sensorVerdict.medianHfVibration < 0.34f
                        ) {
                            triggerRejectionCooldown(fix.timestampMs, DetectedTransport.CAR_OR_BUS, 120_000L)
                            return StateMachineAction.AbortFalsePositiveRide(DetectedTransport.CAR_OR_BUS)
                        }
                    }
                }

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
                } else if (anchor != null) {
                    val idleDuration = fix.timestampMs - anchor.timestampMs
                    val headsetTurnedOff = contextSignals.lastHeadsetDisconnectedAtMs > 0L &&
                        !contextSignals.isSelectedHeadsetConnected &&
                        contextSignals.lastHeadsetDisconnectedAtMs >= (anchor.timestampMs - 90_000L)
                    val timeout = if (headsetTurnedOff) headsetOffFinishDurationMs else autoFinishDurationMs
                    if (idleDuration >= timeout) {
                        resetToIdle()
                        StateMachineAction.AutoFinishRide(fix.timestampMs)
                    } else {
                        StateMachineAction.Ignore
                    }
                } else {
                    StateMachineAction.Ignore
                }
            }
        }
    }

    private fun computeFusedConfidence(
        verdict: MotoSensorVerdict,
        ctx: RideContextSignals
    ): Float {
        var c = verdict.motoConfidence
        if (ctx.isSelectedHeadsetConnected) c += 0.45f
        if (ctx.isConfirmedMapAppRunning) c += 0.14f
        else if (ctx.isNavKeepAliveActive) c += 0.08f
        return c.coerceIn(0f, 1f)
    }

    private fun triggerRejectionCooldown(nowMs: Long, type: DetectedTransport, durationMs: Long) {
        resetToIdle()
        lastRejectedType = type
        cooldownUntilMs = nowMs + durationMs
    }
}
