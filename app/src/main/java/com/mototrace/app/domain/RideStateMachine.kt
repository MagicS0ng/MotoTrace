package com.mototrace.app.domain

import com.mototrace.app.util.CoordTransform

data class RawFix(
    val timestampMs: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double?,
    val speedMps: Float,
    val accuracyM: Float,
    val hasHardwareSpeed: Boolean = true
)

data class RideContextSignals(
    val isBluetoothExclusiveMode: Boolean = false,
    val hasSelectedHeadsetConfigured: Boolean = false,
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
    val maxAccuracyMeters: Float = 32f,
    val derivedSpeedMaxAccuracyMeters: Float = 18f,
    val railStrictAccuracyMeters: Float = 28f,
    val maxPlausibleJumpSpeedMps: Double = 55.0,
    val startSpeedThresholdMps: Float = 4.5f,
    val motoConfirmSpeedMps: Float = 7.8f,
    val maxMotoSpeedMps: Float = 38.9f,
    val railAbortSustainedSpeedMps: Float = 40.3f,
    val railAbortImmediateSpeedMps: Float = 45.8f,
    val minMotoConfirmFixes: Int = 3,
    val startDisplacementMeters: Double = 550.0,
    val navAssistedDisplacementMeters: Double = 420.0,
    val headsetFastDisplacementMeters: Double = 220.0,
    val headsetMinConfirmFixes: Int = 4,
    val headsetMinMovingFixes: Int = 3,
    val headsetMinConfirmDurationMs: Long = 30_000L,
    val minNetToPathRatio: Double = 0.45,
    val candidateExpireMs: Long = 8 * 60_000L,
    val candidateStaleWatchdogMs: Long = 3 * 60_000L,
    val activeImuVerifyWindowMs: Long = 8 * 60_000L,
    val periodicImuSamplePeriodMs: Long = 120_000L,
    val periodicImuSampleDurationMs: Long = 24_000L,
    val pauseTriggerDurationMs: Long = 3 * 60_000L,
    val stationarySpeedMps: Float = 1.2f,
    val stationaryRadiusMeters: Double = 25.0,
    val resumeSpeedThresholdMps: Float = 4.0f,
    val resumeDisplacementMeters: Double = 60.0,
    val manualPauseResumeDisplacementMeters: Double = 150.0,
    val autoFinishDurationMs: Long = 40 * 60_000L,
    val headsetOffFinishDurationMs: Long = 8 * 60_000L,
    val headsetOffAnchorGraceMs: Long = 90_000L,
    val minPointSpacingMeters: Double = 8.0,
    val minFusedMotoConfidence: Float = 0.64f,
    val headsetConfidenceBoost: Float = 0.35f,
    val confirmedMapConfidenceBoost: Float = 0.04f,
    val cooldownLowSpeedMs: Long = 60_000L,
    val cooldownPassengerMs: Long = 150_000L,
    val cooldownCarMs: Long = 180_000L,
    val cooldownCarAbortMs: Long = 240_000L,
    val cooldownRailCandidateMs: Long = 180_000L,
    val cooldownRailAbortMs: Long = 240_000L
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
 * Multi-Source Confidence Fusion State Machine (Single Source of Truth via [RideDetectionConfig]):
 * - When [RideContextSignals.isBluetoothExclusiveMode] is true, ALL non-Bluetooth passive triggers
 *   are strictly blocked unless the selected Bluetooth headset is actively connected; connecting
 *   a headset never starts a ride until sustained real-world movement is verified.
 * - When [RideContextSignals.isBluetoothExclusiveMode] is false, passive GNSS + 6-axis rigid-body
 *   IMU verification requires an explicit [DetectedTransport.MOTORCYCLE] verdict (never UNKNOWN).
 */
class RideStateMachine(
    val config: RideDetectionConfig = RideDetectionConfig()
) {
    companion object {
        private const val KMH_PER_MPS = 3.6f
    }

    enum class Phase { IDLE, CANDIDATE, RECORDING, PAUSED }

    var phase: Phase = Phase.IDLE
        private set

    var isManuallyStarted: Boolean = false
        private set

    var isManuallyPaused: Boolean = false
        private set

    private val candidateBuffer = mutableListOf<RawFix>()
    private var lastAcceptedFix: RawFix? = null
    private var stationaryAnchorFix: RawFix? = null
    private var rideStartedAtMs: Long = 0L
    private var overSpeedRailHits: Int = 0
    private var cooldownUntilMs: Long = 0L
    private var lastRejectedType: DetectedTransport = DetectedTransport.UNKNOWN

    @Synchronized
    fun resumeExistingSession(lastPoint: RawFix?, currentlyPaused: Boolean) {
        candidateBuffer.clear()
        lastAcceptedFix = lastPoint
        stationaryAnchorFix = lastPoint
        rideStartedAtMs = lastPoint?.timestampMs ?: 0L
        overSpeedRailHits = 0
        isManuallyPaused = false
        phase = if (currentlyPaused) Phase.PAUSED else Phase.RECORDING
    }

    @Synchronized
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
        isManuallyPaused = false
        cooldownUntilMs = 0L
        phase = Phase.RECORDING
        return seed
    }

    @Synchronized
    fun forceManualPause(nowMs: Long): Boolean {
        if (phase != Phase.RECORDING) return false
        phase = Phase.PAUSED
        isManuallyPaused = true
        stationaryAnchorFix = (lastAcceptedFix ?: RawFix(nowMs, 0.0, 0.0, null, 0f, 10f))
            .copy(timestampMs = nowMs)
        return true
    }

    @Synchronized
    fun forceManualResume(nowMs: Long): Boolean {
        if (phase != Phase.PAUSED) return false
        phase = Phase.RECORDING
        isManuallyPaused = false
        stationaryAnchorFix = lastAcceptedFix?.copy(timestampMs = nowMs)
        return true
    }

    @Synchronized
    fun resetToIdle() {
        candidateBuffer.clear()
        lastAcceptedFix = null
        stationaryAnchorFix = null
        rideStartedAtMs = 0L
        overSpeedRailHits = 0
        isManuallyStarted = false
        isManuallyPaused = false
        phase = Phase.IDLE
    }

    fun resolveIdleFinishTimeoutMs(anchorTimestampMs: Long, ctx: RideContextSignals): Long {
        val headsetTurnedOff = ctx.lastHeadsetDisconnectedAtMs > 0L &&
            !ctx.isSelectedHeadsetConnected &&
            ctx.lastHeadsetDisconnectedAtMs >= (anchorTimestampMs - config.headsetOffAnchorGraceMs)
        return if (headsetTurnedOff) config.headsetOffFinishDurationMs else config.autoFinishDurationMs
    }

    fun shouldSampleImuAt(nowMs: Long, ctx: RideContextSignals): Boolean {
        return when (phase) {
            Phase.CANDIDATE -> !ctx.isBluetoothExclusiveMode || ctx.isSelectedHeadsetConnected
            Phase.RECORDING -> {
                if (isManuallyStarted) return false
                val elapsed = (nowMs - rideStartedAtMs).coerceAtLeast(0L)
                if (elapsed <= config.activeImuVerifyWindowMs) {
                    true
                } else if (!ctx.isBluetoothExclusiveMode) {
                    // Periodic 24s duty-cycled verification every 2 min on passive rides
                    (elapsed % config.periodicImuSamplePeriodMs) < config.periodicImuSampleDurationMs
                } else {
                    false
                }
            }
            else -> false
        }
    }

    fun computeEffectiveSpeedMps(raw: RawFix): Float {
        if (raw.speedMps > 0.2f) return raw.speedMps
        if (raw.hasHardwareSpeed) return raw.speedMps.coerceAtLeast(0f)
        val prev = lastAcceptedFix ?: candidateBuffer.lastOrNull() ?: return 0f
        if (raw.timestampMs <= prev.timestampMs) return 0f
        if (raw.accuracyM > config.derivedSpeedMaxAccuracyMeters ||
            prev.accuracyM > config.derivedSpeedMaxAccuracyMeters
        ) {
            return 0f
        }
        val dtSec = (raw.timestampMs - prev.timestampMs) / 1000.0
        if (dtSec !in 2.0..45.0) return 0f
        val dist = CoordTransform.haversineMeters(prev.lat, prev.lon, raw.lat, raw.lon)
        val derived = dist / dtSec
        return if (derived <= config.maxPlausibleJumpSpeedMps) derived.toFloat() else 0f
    }

    @Synchronized
    fun onLocationFix(
        raw: RawFix,
        sensorVerdict: MotoSensorVerdict = MotoSensorVerdict.UNAVAILABLE,
        contextSignals: RideContextSignals = RideContextSignals.NONE
    ): StateMachineAction {
        if (raw.accuracyM > config.maxAccuracyMeters || raw.lat.isNaN() || raw.lon.isNaN()) {
            return StateMachineAction.Ignore
        }

        val prev = lastAcceptedFix ?: candidateBuffer.lastOrNull()
        if (prev != null && raw.timestampMs > prev.timestampMs) {
            val dtSec = (raw.timestampMs - prev.timestampMs) / 1000.0
            val dist = CoordTransform.haversineMeters(prev.lat, prev.lon, raw.lat, raw.lon)
            if (dtSec in 0.1..120.0 && (dist / dtSec) > config.maxPlausibleJumpSpeedMps) {
                return StateMachineAction.Ignore
            }
        }

        val effectiveSpeed = computeEffectiveSpeedMps(raw)
        val fix = raw.copy(speedMps = effectiveSpeed)
        val btExclusive = contextSignals.isBluetoothExclusiveMode
        val headsetActive = contextSignals.isSelectedHeadsetConnected
        val navActive = !btExclusive && contextSignals.isNavKeepAliveActive

        return when (phase) {
            Phase.IDLE -> {
                // Exclusive Bluetooth gating: when Bluetooth assist is ON, ALL passive detections
                // are strictly disabled until the selected Bluetooth headset is actively connected.
                if (btExclusive && !headsetActive) {
                    return StateMachineAction.Ignore
                }

                if (fix.timestampMs < cooldownUntilMs) {
                    return StateMachineAction.RejectedNonMoto(lastRejectedType, fix.speedMps * KMH_PER_MPS)
                }

                if (fix.speedMps >= config.maxMotoSpeedMps) {
                    triggerRejectionCooldown(
                        fix.timestampMs,
                        DetectedTransport.HIGH_SPEED_RAIL,
                        config.cooldownRailCandidateMs
                    )
                    return StateMachineAction.RejectedNonMoto(
                        DetectedTransport.HIGH_SPEED_RAIL,
                        fix.speedMps * KMH_PER_MPS
                    )
                }

                if (fix.speedMps >= config.startSpeedThresholdMps) {
                    phase = Phase.CANDIDATE
                    isManuallyStarted = false
                    candidateBuffer.clear()
                    candidateBuffer.add(fix)
                    val hits = if (fix.speedMps in config.motoConfirmSpeedMps..config.maxMotoSpeedMps) 1 else 0
                    val reqHits = if (headsetActive) config.headsetMinMovingFixes else config.minMotoConfirmFixes
                    val fusedConf = computeFusedConfidence(sensorVerdict, contextSignals)
                    StateMachineAction.BufferingCandidate(1, 0.0, hits, reqHits, fusedConf)
                } else {
                    StateMachineAction.Ignore
                }
            }

            Phase.CANDIDATE -> {
                if (btExclusive && !headsetActive) {
                    resetToIdle()
                    return StateMachineAction.Ignore
                }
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
                    triggerRejectionCooldown(
                        fix.timestampMs,
                        DetectedTransport.HIGH_SPEED_RAIL,
                        config.cooldownRailCandidateMs
                    )
                    return StateMachineAction.RejectedNonMoto(
                        DetectedTransport.HIGH_SPEED_RAIL,
                        fix.speedMps * KMH_PER_MPS
                    )
                }

                if (sensorVerdict.hasSensorHardware) {
                    when {
                        sensorVerdict.transport == DetectedTransport.HIGH_SPEED_RAIL &&
                            sensorVerdict.evaluatedWindows >= 4 -> {
                            triggerRejectionCooldown(
                                fix.timestampMs,
                                DetectedTransport.HIGH_SPEED_RAIL,
                                config.cooldownRailCandidateMs
                            )
                            return StateMachineAction.RejectedNonMoto(
                                DetectedTransport.HIGH_SPEED_RAIL,
                                fix.speedMps * KMH_PER_MPS
                            )
                        }

                        !headsetActive &&
                            sensorVerdict.transport == DetectedTransport.LOW_SPEED &&
                            sensorVerdict.evaluatedWindows >= 5 -> {
                            triggerRejectionCooldown(
                                fix.timestampMs,
                                DetectedTransport.LOW_SPEED,
                                config.cooldownLowSpeedMs
                            )
                            return StateMachineAction.RejectedNonMoto(
                                DetectedTransport.LOW_SPEED,
                                fix.speedMps * KMH_PER_MPS
                            )
                        }

                        sensorVerdict.transport == DetectedTransport.HANDHELD_PASSENGER &&
                            sensorVerdict.evaluatedWindows >= 6 -> {
                            triggerRejectionCooldown(
                                fix.timestampMs,
                                DetectedTransport.HANDHELD_PASSENGER,
                                config.cooldownPassengerMs
                            )
                            return StateMachineAction.RejectedNonMoto(
                                DetectedTransport.HANDHELD_PASSENGER,
                                fix.speedMps * KMH_PER_MPS
                            )
                        }

                        sensorVerdict.transport == DetectedTransport.CAR_OR_BUS &&
                            sensorVerdict.evaluatedWindows >= (if (headsetActive) 8 else 6) &&
                            (!headsetActive || sensorVerdict.flatCarTurns >= 2) -> {
                            triggerRejectionCooldown(
                                fix.timestampMs,
                                DetectedTransport.CAR_OR_BUS,
                                config.cooldownCarMs
                            )
                            return StateMachineAction.RejectedNonMoto(
                                DetectedTransport.CAR_OR_BUS,
                                fix.speedMps * KMH_PER_MPS
                            )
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
                val pathDistance = computePathLengthMeters(candidateBuffer)
                val elapsedMs = (fix.timestampMs - origin.timestampMs).coerceAtLeast(0L)
                val straightnessOk = pathDistance < 1.0 ||
                    (netDisplacement / pathDistance) >= config.minNetToPathRatio
                val motoHits = candidateBuffer.count {
                    it.speedMps in config.motoConfirmSpeedMps..config.maxMotoSpeedMps
                }
                val movingHits = candidateBuffer.count {
                    it.speedMps in config.startSpeedThresholdMps..config.maxMotoSpeedMps
                }
                val fusedConfidence = computeFusedConfidence(sensorVerdict, contextSignals)

                val readyToStart = if (headsetActive) {
                    val notRejectedByImu = !sensorVerdict.hasSensorHardware || (
                        sensorVerdict.transport != DetectedTransport.HIGH_SPEED_RAIL &&
                            sensorVerdict.transport != DetectedTransport.HANDHELD_PASSENGER &&
                            sensorVerdict.transport != DetectedTransport.CAR_OR_BUS
                        )
                    netDisplacement >= config.headsetFastDisplacementMeters &&
                        candidateBuffer.size >= config.headsetMinConfirmFixes &&
                        movingHits >= config.headsetMinMovingFixes &&
                        elapsedMs >= config.headsetMinConfirmDurationMs &&
                        straightnessOk &&
                        notRejectedByImu
                } else {
                    val reqDist = if (navActive) {
                        config.navAssistedDisplacementMeters
                    } else {
                        config.startDisplacementMeters
                    }
                    // Strict requirement: when IMU hardware is present in passive mode, it MUST
                    // positively classify MOTORCYCLE (UNKNOWN + map boost can never sneak through).
                    val imuPass = if (sensorVerdict.hasSensorHardware) {
                        sensorVerdict.transport == DetectedTransport.MOTORCYCLE &&
                            fusedConfidence >= config.minFusedMotoConfidence
                    } else {
                        true
                    }
                    netDisplacement >= reqDist &&
                        motoHits >= config.minMotoConfirmFixes &&
                        straightnessOk &&
                        imuPass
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
                } else if (elapsedMs > config.candidateExpireMs &&
                    netDisplacement < config.headsetFastDisplacementMeters
                ) {
                    resetToIdle()
                    StateMachineAction.Ignore
                } else {
                    StateMachineAction.BufferingCandidate(
                        bufferedCount = candidateBuffer.size,
                        displacementMeters = netDisplacement,
                        motoSpeedHits = if (headsetActive) movingHits else motoHits,
                        requiredMotoHits = if (headsetActive) {
                            config.headsetMinMovingFixes
                        } else {
                            config.minMotoConfirmFixes
                        },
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
                            triggerRejectionCooldown(
                                fix.timestampMs,
                                DetectedTransport.HIGH_SPEED_RAIL,
                                config.cooldownRailAbortMs
                            )
                            return StateMachineAction.AbortFalsePositiveRide(DetectedTransport.HIGH_SPEED_RAIL)
                        }
                    } else if (fix.speedMps < config.maxMotoSpeedMps) {
                        overSpeedRailHits = (overSpeedRailHits - 1).coerceAtLeast(0)
                    }

                    if (sensorVerdict.hasSensorHardware) {
                        if (sensorVerdict.evaluatedWindows >= 10 &&
                            sensorVerdict.transport == DetectedTransport.HIGH_SPEED_RAIL
                        ) {
                            triggerRejectionCooldown(
                                fix.timestampMs,
                                DetectedTransport.HIGH_SPEED_RAIL,
                                config.cooldownRailAbortMs
                            )
                            return StateMachineAction.AbortFalsePositiveRide(DetectedTransport.HIGH_SPEED_RAIL)
                        }
                        val carConfirmedPostStart = sensorVerdict.evaluatedWindows >= 10 &&
                            sensorVerdict.transport == DetectedTransport.CAR_OR_BUS &&
                            sensorVerdict.flatCarTurns >= 3 &&
                            sensorVerdict.flatCarTurns > sensorVerdict.bankedMotoTurns * 2
                        if (carConfirmedPostStart && (!headsetActive || sensorVerdict.flatCarTurns >= 4)) {
                            triggerRejectionCooldown(
                                fix.timestampMs,
                                DetectedTransport.CAR_OR_BUS,
                                config.cooldownCarAbortMs
                            )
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
                val movedDist = if (anchor != null && anchor.lat != 0.0) {
                    CoordTransform.haversineMeters(anchor.lat, anchor.lon, fix.lat, fix.lon)
                } else {
                    0.0
                }

                val reqResumeSpeed = if (isManuallyPaused) {
                    config.motoConfirmSpeedMps
                } else {
                    config.resumeSpeedThresholdMps
                }
                val reqResumeDist = if (isManuallyPaused) {
                    config.manualPauseResumeDisplacementMeters
                } else {
                    config.resumeDisplacementMeters
                }

                val allowAutoResume = !btExclusive || headsetActive || activeSessionWasManual()
                if (allowAutoResume && (fix.speedMps >= reqResumeSpeed || movedDist >= reqResumeDist)) {
                    phase = Phase.RECORDING
                    isManuallyPaused = false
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

    private fun activeSessionWasManual(): Boolean = isManuallyStarted

    private fun computePathLengthMeters(points: List<RawFix>): Double {
        if (points.size < 2) return 0.0
        var sum = 0.0
        for (i in 1 until points.size) {
            sum += CoordTransform.haversineMeters(
                points[i - 1].lat, points[i - 1].lon,
                points[i].lat, points[i].lon
            )
        }
        return sum
    }

    private fun computeFusedConfidence(
        verdict: MotoSensorVerdict,
        ctx: RideContextSignals
    ): Float {
        var c = verdict.motoConfidence
        if (ctx.isSelectedHeadsetConnected) c += config.headsetConfidenceBoost
        if (!ctx.isBluetoothExclusiveMode && ctx.isConfirmedMapAppRunning) {
            c += config.confirmedMapConfidenceBoost
        }
        return c.coerceIn(0f, 1f)
    }

    private fun triggerRejectionCooldown(nowMs: Long, type: DetectedTransport, durationMs: Long) {
        resetToIdle()
        lastRejectedType = type
        cooldownUntilMs = nowMs + durationMs
    }
}
