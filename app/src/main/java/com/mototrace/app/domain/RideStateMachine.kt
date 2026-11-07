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

data class RideDetectionConfig(
    val maxAccuracyMeters: Float = 35f,
    val railStrictAccuracyMeters: Float = 28f,
    val maxPlausibleJumpSpeedMps: Double = 115.0,
    val startSpeedThresholdMps: Float = 4.5f,
    val motoConfirmSpeedMps: Float = 7.8f,
    val maxMotoSpeedMps: Float = 38.9f,
    val railAbortSustainedSpeedMps: Float = 40.3f,
    val railAbortImmediateSpeedMps: Float = 45.8f,
    val minMotoConfirmFixes: Int = 3,
    val startDisplacementMeters: Double = 550.0,
    val navAssistedDisplacementMeters: Double = 380.0,
    val headsetFastDisplacementMeters: Double = 200.0,
    val candidateExpireMs: Long = 8 * 60_000L,
    val candidateStaleWatchdogMs: Long = 3 * 60_000L,
    val activeImuVerifyWindowMs: Long = 8 * 60_000L,
    val pauseTriggerDurationMs: Long = 3 * 60_000L,
    val stationarySpeedMps: Float = 1.2f,
    val stationaryRadiusMeters: Double = 25.0,
    val resumeSpeedThresholdMps: Float = 4.0f,
    val resumeDisplacementMeters: Double = 60.0,
    val autoFinishDurationMs: Long = 40 * 60_000L,
    val headsetOffFinishDurationMs: Long = 8 * 60_000L,
    val headsetOffAnchorGraceMs: Long = 90_000L,
    val minPointSpacingMeters: Double = 8.0,
    val minFusedMotoConfidence: Float = 0.62f
)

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
 * Multi-Source Confidence Fusion State Machine (Single Source of Truth via [RideDetectionConfig]).
 */
class RideStateMachine(
    val config: RideDetectionConfig = RideDetectionConfig()
) {
    companion object {
        private const val KMH_PER_MPS = 3.6f
        private const val HEADSET_CONFIDENCE_BOOST = 0.45f
        private const val CONFIRMED_MAP_CONFIDENCE_BOOST = 0.14f
        private const val NAV_PULSE_CONFIDENCE_BOOST = 0.08f

        private const val COOLDOWN_LOW_SPEED_MS = 45_000L
        private const val COOLDOWN_PASSENGER_MS = 60_000L
        private const val COOLDOWN_CAR_MS = 75_000L
        private const val COOLDOWN_CAR_ABORT_MS = 120_000L
        private const val COOLDOWN_RAIL_CANDIDATE_MS = 180_000L
        private const val COOLDOWN_RAIL_ABORT_MS = 240_000L
    }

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

    fun resolveIdleFinishTimeoutMs(anchorTimestampMs: Long, ctx: RideContextSignals): Long {
        val headsetTurnedOff = ctx.lastHeadsetDisconnectedAtMs > 0L &&
            !ctx.isSelectedHeadsetConnected &&
            ctx.lastHeadsetDisconnectedAtMs >= (anchorTimestampMs - config.headsetOffAnchorGraceMs)
        return if (headsetTurnedOff) config.headsetOffFinishDurationMs else config.autoFinishDurationMs
    }

    fun onLocationFix(
        raw: RawFix,
        sensorVerdict: MotoSensorVerdict = MotoSensorVerdict.UNAVAILABLE,
        contextSignals: RideContextSignals = RideContextSignals.NONE
    ): StateMachineAction {
        if (raw.accuracyM > config.maxAccuracyMeters || raw.lat.isNaN() || raw.lon.isNaN()) {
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
            if (dtSec in 0.1..120.0 && (dist / dtSec) > config.maxPlausibleJumpSpeedMps) {
                return StateMachineAction.Ignore
            }
        }

        val fix = raw.copy(speedMps = effectiveSpeed)
        val headsetActive = contextSignals.isSelectedHeadsetConnected
        val navActive = contextSignals.isNavKeepAliveActive

        return when (phase) {
            Phase.IDLE -> {
                if (!headsetActive && fix.timestampMs < cooldownUntilMs) {
                    return StateMachineAction.RejectedNonMoto(lastRejectedType, fix.speedMps * KMH_PER_MPS)
                }
                if (fix.speedMps >= config.maxMotoSpeedMps) {
                    triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, COOLDOWN_CAR_ABORT_MS)
                    return StateMachineAction.RejectedNonMoto(DetectedTransport.HIGH_SPEED_RAIL, fix.speedMps * KMH_PER_MPS)
                }
                if (fix.speedMps >= config.startSpeedThresholdMps) {
                    phase = Phase.CANDIDATE
                    isManuallyStarted = false
                    candidateBuffer.clear()
                    candidateBuffer.add(fix)
                    val hits = if (fix.speedMps in config.motoConfirmSpeedMps..config.maxMotoSpeedMps) 1 else 0
                    val fusedConf = computeFusedConfidence(sensorVerdict, contextSignals)
                    StateMachineAction.BufferingCandidate(1, 0.0, hits, config.minMotoConfirmFixes, fusedConf)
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
                if (fix.timestampMs - lastCand.timestampMs > config.candidateExpireMs) {
                    resetToIdle()
                    return StateMachineAction.Ignore
                }

                if (fix.speedMps >= config.maxMotoSpeedMps && fix.accuracyM <= config.railStrictAccuracyMeters) {
                    triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, COOLDOWN_RAIL_CANDIDATE_MS)
                    return StateMachineAction.RejectedNonMoto(DetectedTransport.HIGH_SPEED_RAIL, fix.speedMps * KMH_PER_MPS)
                }

                if (sensorVerdict.hasSensorHardware) {
                    if (sensorVerdict.transport == DetectedTransport.HIGH_SPEED_RAIL && sensorVerdict.evaluatedWindows >= 4) {
                        triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, COOLDOWN_RAIL_CANDIDATE_MS)
                        return StateMachineAction.RejectedNonMoto(DetectedTransport.HIGH_SPEED_RAIL, fix.speedMps * KMH_PER_MPS)
                    }
                    if (!headsetActive) {
                        when {
                            sensorVerdict.transport == DetectedTransport.LOW_SPEED && sensorVerdict.evaluatedWindows >= 5 -> {
                                triggerRejectionCooldown(fix.timestampMs, DetectedTransport.LOW_SPEED, COOLDOWN_LOW_SPEED_MS)
                                return StateMachineAction.RejectedNonMoto(DetectedTransport.LOW_SPEED, fix.speedMps * KMH_PER_MPS)
                            }
                            sensorVerdict.transport == DetectedTransport.CAR_OR_BUS && sensorVerdict.evaluatedWindows >= 6 -> {
                                triggerRejectionCooldown(fix.timestampMs, DetectedTransport.CAR_OR_BUS, COOLDOWN_CAR_MS)
                                return StateMachineAction.RejectedNonMoto(DetectedTransport.CAR_OR_BUS, fix.speedMps * KMH_PER_MPS)
                            }
                            sensorVerdict.transport == DetectedTransport.HANDHELD_PASSENGER && sensorVerdict.evaluatedWindows >= 6 -> {
                                triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HANDHELD_PASSENGER, COOLDOWN_PASSENGER_MS)
                                return StateMachineAction.RejectedNonMoto(DetectedTransport.HANDHELD_PASSENGER, fix.speedMps * KMH_PER_MPS)
                            }
                        }
                    }
                }

                val stepDist = CoordTransform.haversineMeters(lastCand.lat, lastCand.lon, fix.lat, fix.lon)
                if (stepDist >= config.minPointSpacingMeters) {
                    candidateBuffer.add(fix)
                }

                while (candidateBuffer.size > 1 &&
                    fix.timestampMs - candidateBuffer.first().timestampMs > config.candidateExpireMs &&
                    candidateBuffer.first().speedMps < config.motoConfirmSpeedMps
                ) {
                    candidateBuffer.removeAt(0)
                }

                val origin = candidateBuffer.first()
                val netDisplacement = CoordTransform.haversineMeters(origin.lat, origin.lon, fix.lat, fix.lon)
                val motoHits = candidateBuffer.count { it.speedMps in config.motoConfirmSpeedMps..config.maxMotoSpeedMps }
                val fusedConfidence = computeFusedConfidence(sensorVerdict, contextSignals)

                val readyToStart = if (headsetActive) {
                    val obviousFourWheelCar = sensorVerdict.hasSensorHardware &&
                        sensorVerdict.flatCarTurns >= 3 &&
                        sensorVerdict.bankedMotoTurns == 0 &&
                        sensorVerdict.medianHfVibration < 0.30f
                    val notObviousTrainOrCar = !sensorVerdict.hasSensorHardware ||
                        (sensorVerdict.transport != DetectedTransport.HIGH_SPEED_RAIL &&
                            sensorVerdict.transport != DetectedTransport.HANDHELD_PASSENGER &&
                            !obviousFourWheelCar)
                    netDisplacement >= config.headsetFastDisplacementMeters &&
                        candidateBuffer.size >= 2 &&
                        notObviousTrainOrCar
                } else {
                    val reqDist = if (navActive) config.navAssistedDisplacementMeters else config.startDisplacementMeters
                    val imuPass = if (sensorVerdict.hasSensorHardware) {
                        fusedConfidence >= config.minFusedMotoConfidence &&
                            sensorVerdict.transport != DetectedTransport.CAR_OR_BUS &&
                            sensorVerdict.transport != DetectedTransport.HANDHELD_PASSENGER &&
                            sensorVerdict.transport != DetectedTransport.LOW_SPEED
                    } else {
                        true
                    }
                    netDisplacement >= reqDist && motoHits >= config.minMotoConfirmFixes && imuPass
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
                } else if (fix.timestampMs - origin.timestampMs > config.candidateExpireMs &&
                    netDisplacement < config.headsetFastDisplacementMeters
                ) {
                    resetToIdle()
                    StateMachineAction.Ignore
                } else {
                    StateMachineAction.BufferingCandidate(
                        bufferedCount = candidateBuffer.size,
                        displacementMeters = netDisplacement,
                        motoSpeedHits = motoHits,
                        requiredMotoHits = config.minMotoConfirmFixes,
                        motoConfidence = fusedConfidence
                    )
                }
            }

            Phase.RECORDING -> {
                if (!isManuallyStarted) {
                    if (fix.speedMps >= config.railAbortSustainedSpeedMps &&
                        fix.accuracyM <= config.railStrictAccuracyMeters
                    ) {
                        overSpeedRailHits++
                        if (overSpeedRailHits >= 3 || fix.speedMps >= config.railAbortImmediateSpeedMps) {
                            triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, COOLDOWN_RAIL_ABORT_MS)
                            return StateMachineAction.AbortFalsePositiveRide(DetectedTransport.HIGH_SPEED_RAIL)
                        }
                    } else if (fix.speedMps < config.maxMotoSpeedMps) {
                        overSpeedRailHits = (overSpeedRailHits - 1).coerceAtLeast(0)
                    }

                    val elapsedSinceStart = fix.timestampMs - rideStartedAtMs
                    if (elapsedSinceStart in 0..config.activeImuVerifyWindowMs && sensorVerdict.hasSensorHardware) {
                        if (sensorVerdict.evaluatedWindows >= 10 &&
                            sensorVerdict.transport == DetectedTransport.HIGH_SPEED_RAIL
                        ) {
                            triggerRejectionCooldown(fix.timestampMs, DetectedTransport.HIGH_SPEED_RAIL, COOLDOWN_RAIL_ABORT_MS)
                            return StateMachineAction.AbortFalsePositiveRide(DetectedTransport.HIGH_SPEED_RAIL)
                        }
                        if (!headsetActive &&
                            sensorVerdict.evaluatedWindows >= 12 &&
                            sensorVerdict.flatCarTurns >= 4 &&
                            sensorVerdict.bankedMotoTurns == 0 &&
                            sensorVerdict.medianHfVibration < 0.34f
                        ) {
                            triggerRejectionCooldown(fix.timestampMs, DetectedTransport.CAR_OR_BUS, COOLDOWN_CAR_ABORT_MS)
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
                if (fix.speedMps < config.stationarySpeedMps && distFromAnchor < config.stationaryRadiusMeters) {
                    if (fix.timestampMs - anchor.timestampMs >= config.pauseTriggerDurationMs) {
                        phase = Phase.PAUSED
                        return StateMachineAction.EnterPaused(fix.timestampMs)
                    }
                    return StateMachineAction.Ignore
                }

                stationaryAnchorFix = fix
                val delta = CoordTransform.haversineMeters(last.lat, last.lon, fix.lat, fix.lon)
                if (delta < config.minPointSpacingMeters) {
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

                if (fix.speedMps >= config.resumeSpeedThresholdMps || movedDist >= config.resumeDisplacementMeters) {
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
                    val timeout = resolveIdleFinishTimeoutMs(anchor.timestampMs, contextSignals)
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
        if (ctx.isSelectedHeadsetConnected) c += HEADSET_CONFIDENCE_BOOST
        if (ctx.isConfirmedMapAppRunning) c += CONFIRMED_MAP_CONFIDENCE_BOOST
        else if (ctx.isNavKeepAliveActive) c += NAV_PULSE_CONFIDENCE_BOOST
        return c.coerceIn(0f, 1f)
    }

    private fun triggerRejectionCooldown(nowMs: Long, type: DetectedTransport, durationMs: Long) {
        resetToIdle()
        lastRejectedType = type
        cooldownUntilMs = nowMs + durationMs
    }
}
