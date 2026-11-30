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
    val isNavigationActive: Boolean = false
) {
    companion object {
        val NONE = RideContextSignals()
    }
}

data class RideDetectionConfig(
    val maxAccuracyMeters: Float = 32f,
    val derivedSpeedMaxAccuracyMeters: Float = 18f,
    val maxPlausibleJumpSpeedMps: Double = 55.0,
    val startSpeedThresholdMps: Float = 4.5f,
    val motoConfirmSpeedMps: Float = 7.8f,
    val maxStartSpeedMps: Float = 38.9f,
    val minMotoConfirmFixes: Int = 3,
    val navConfirmDisplacementMeters: Double = 420.0,
    val navMinConfirmFixes: Int = 4,
    val navMinConfirmDurationMs: Long = 30_000L,
    val headsetFastDisplacementMeters: Double = 220.0,
    val headsetMinConfirmFixes: Int = 4,
    val headsetMinMovingFixes: Int = 3,
    val headsetMinConfirmDurationMs: Long = 30_000L,
    val minNetToPathRatio: Double = 0.45,
    val candidateExpireMs: Long = 8 * 60_000L,
    val candidateStaleWatchdogMs: Long = 3 * 60_000L,
    val pauseTriggerDurationMs: Long = 3 * 60_000L,
    val stationarySpeedMps: Float = 1.2f,
    val stationaryRadiusMeters: Double = 25.0,
    val resumeSpeedThresholdMps: Float = 4.0f,
    val resumeDisplacementMeters: Double = 60.0,
    val manualPauseResumeDisplacementMeters: Double = 150.0,
    val autoFinishDurationMs: Long = 40 * 60_000L,
    val headsetOffFinishDurationMs: Long = 8 * 60_000L,
    val headsetOffAnchorGraceMs: Long = 90_000L,
    val minPointSpacingMeters: Double = 8.0
)

sealed interface StateMachineAction {
    data object Ignore : StateMachineAction
    data class BufferingCandidate(
        val bufferedCount: Int,
        val displacementMeters: Double,
        val speedHits: Int,
        val requiredHits: Int
    ) : StateMachineAction
    data class StartRideWithBackfill(val initialPoints: List<RawFix>) : StateMachineAction
    data class AppendPoint(val fix: RawFix, val deltaMeters: Double) : StateMachineAction
    data class EnterPaused(val pausedAtMs: Long) : StateMachineAction
    data class ResumeAndAppend(val fix: RawFix, val deltaMeters: Double) : StateMachineAction
    data class AutoFinishRide(val finishedAtMs: Long) : StateMachineAction
}

/**
 * Deterministic Context-Gated GPS Ride Lifecycle State Machine:
 * - Auto-triggering requires an explicit user context gate: either a selected Bluetooth helmet
 *   headset is connected, or (when exclusive Bluetooth mode is off) active map navigation is running.
 * - Connecting a headset or opening navigation never starts a ride while stationary; sustained
 *   forward displacement is verified in [Phase.CANDIDATE] and backfilled to the true origin.
 * - Active rides are never retroactively deleted mid-session.
 */
class RideStateMachine(
    val config: RideDetectionConfig = RideDetectionConfig()
) {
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

    @Synchronized
    fun resumeExistingSession(lastPoint: RawFix?, currentlyPaused: Boolean) {
        candidateBuffer.clear()
        lastAcceptedFix = lastPoint
        stationaryAnchorFix = lastPoint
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
        isManuallyStarted = true
        isManuallyPaused = false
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
        isManuallyStarted = false
        isManuallyPaused = false
        phase = Phase.IDLE
    }

    fun isAutoTriggerAllowed(ctx: RideContextSignals): Boolean {
        return if (ctx.isBluetoothExclusiveMode) {
            ctx.isSelectedHeadsetConnected
        } else {
            ctx.isSelectedHeadsetConnected || ctx.isNavigationActive
        }
    }

    fun resolveIdleFinishTimeoutMs(anchorTimestampMs: Long, ctx: RideContextSignals): Long {
        val headsetTurnedOff = ctx.lastHeadsetDisconnectedAtMs > 0L &&
            !ctx.isSelectedHeadsetConnected &&
            ctx.lastHeadsetDisconnectedAtMs >= (anchorTimestampMs - config.headsetOffAnchorGraceMs)
        return if (headsetTurnedOff) config.headsetOffFinishDurationMs else config.autoFinishDurationMs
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
        val canAutoTrigger = isAutoTriggerAllowed(contextSignals)

        return when (phase) {
            Phase.IDLE -> {
                if (!canAutoTrigger) {
                    return StateMachineAction.Ignore
                }
                if (fix.speedMps in config.startSpeedThresholdMps..config.maxStartSpeedMps) {
                    phase = Phase.CANDIDATE
                    isManuallyStarted = false
                    candidateBuffer.clear()
                    candidateBuffer.add(fix)
                    val hits = if (headsetActive) {
                        1
                    } else if (fix.speedMps >= config.motoConfirmSpeedMps) {
                        1
                    } else {
                        0
                    }
                    val reqHits = if (headsetActive) config.headsetMinMovingFixes else config.minMotoConfirmFixes
                    StateMachineAction.BufferingCandidate(1, 0.0, hits, reqHits)
                } else {
                    StateMachineAction.Ignore
                }
            }

            Phase.CANDIDATE -> {
                if (!canAutoTrigger || candidateBuffer.isEmpty()) {
                    resetToIdle()
                    return StateMachineAction.Ignore
                }
                val lastCand = candidateBuffer.last()
                if (fix.timestampMs - lastCand.timestampMs > config.candidateExpireMs ||
                    fix.speedMps > config.maxStartSpeedMps
                ) {
                    resetToIdle()
                    return StateMachineAction.Ignore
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
                    it.speedMps in config.motoConfirmSpeedMps..config.maxStartSpeedMps
                }
                val movingHits = candidateBuffer.count {
                    it.speedMps in config.startSpeedThresholdMps..config.maxStartSpeedMps
                }

                val readyToStart = if (headsetActive) {
                    netDisplacement >= config.headsetFastDisplacementMeters &&
                        candidateBuffer.size >= config.headsetMinConfirmFixes &&
                        movingHits >= config.headsetMinMovingFixes &&
                        elapsedMs >= config.headsetMinConfirmDurationMs &&
                        straightnessOk
                } else {
                    netDisplacement >= config.navConfirmDisplacementMeters &&
                        candidateBuffer.size >= config.navMinConfirmFixes &&
                        motoHits >= config.minMotoConfirmFixes &&
                        elapsedMs >= config.navMinConfirmDurationMs &&
                        straightnessOk
                }

                if (readyToStart) {
                    val backfilled = candidateBuffer.toList()
                    candidateBuffer.clear()
                    phase = Phase.RECORDING
                    isManuallyStarted = false
                    lastAcceptedFix = backfilled.last()
                    stationaryAnchorFix = lastAcceptedFix
                    StateMachineAction.StartRideWithBackfill(backfilled)
                } else if (elapsedMs > config.candidateExpireMs) {
                    resetToIdle()
                    StateMachineAction.Ignore
                } else {
                    StateMachineAction.BufferingCandidate(
                        bufferedCount = candidateBuffer.size,
                        displacementMeters = netDisplacement,
                        speedHits = if (headsetActive) movingHits else motoHits,
                        requiredHits = if (headsetActive) {
                            config.headsetMinMovingFixes
                        } else {
                            config.minMotoConfirmFixes
                        }
                    )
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

                val allowAutoResume = !btExclusive || headsetActive || isManuallyStarted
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
}
