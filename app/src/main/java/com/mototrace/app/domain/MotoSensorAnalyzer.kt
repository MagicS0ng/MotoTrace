package com.mototrace.app.domain

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import com.mototrace.app.compat.DiagnosticLogManager
import java.util.Locale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.sqrt

enum class DetectedTransport {
    UNKNOWN,
    LOW_SPEED,          // Walking / Commuter Bicycle (pedaling cadence or < 28 km/h)
    CAR_OR_BUS,         // 4-wheel flat cornering + lateral centripetal force without body roll
    HANDHELD_PASSENGER, // Passenger holding/tapping/scrolling phone inside vehicle cabin
    HIGH_SPEED_RAIL,    // Train / Subway (> 135 km/h or ultra-low rail vibration)
    MOTORCYCLE          // Two-wheel banked lean + sustained >6.4Hz road/engine harmonics
}

data class MotoDynamicsConfig(
    val minMovingSpeedMps: Float = 5.0f,
    val minEvaluatedWindows: Int = 4,
    val handheldDriftMinDeg: Float = 5.5f,
    val handheldMaxContinuousVibRms: Float = 0.72f,
    val touchImpulseMinCrestFactor: Float = 3.35f,
    val touchImpulseMaxVibRms: Float = 1.25f,
    val handheldStraightMaxYawRad: Float = 0.045f,
    val handheldStraightMinTiltRad: Float = 0.11f,
    val pedalingMaxSpeedMps: Float = 9.5f,
    val pedalingMinCadenceRms: Float = 1.15f,
    val pedalingMaxHfToCadenceRatio: Float = 0.48f,
    val carTurnMinYawRad: Float = 0.085f,
    val carFlatMaxTiltRad: Float = 0.082f,
    val carFlatMaxTiltToYaw: Float = 0.48f,
    val carCentripetalMinForceShiftDeg: Float = 5.0f,
    val carCentripetalMaxGyroRollDeg: Float = 3.8f,
    val motoTurnMinYawRad: Float = 0.080f,
    val motoTurnMinTiltRad: Float = 0.085f,
    val motoTurnMaxTiltRad: Float = 1.45f,
    val motoTurnMinTiltToYaw: Float = 0.50f,
    val motoTurnMinVibRms: Float = 0.48f,
    val motoCruiseMinSpeedMps: Float = 7.0f,
    val motoCruiseMaxSpeedMps: Float = 38.5f,
    val motoCruiseMinVibRms: Float = 0.65f,
    val motoCruiseMinTiltRad: Float = 0.045f,
    val carSmoothCabinMaxMedianVibRms: Float = 0.44f,
    val railMinSpeedKmh: Float = 135f,
    val railSmoothMinSpeedKmh: Float = 75f,
    val railSmoothMaxMedianVibRms: Float = 0.24f,
    val minMotoVerdictConfidence: Float = 0.64f,
    val maxCarVerdictConfidence: Float = 0.24f
)

data class MotoWindowSample(
    val timestampMs: Long,
    val speedMps: Float,
    val hfVibRms: Float,                  // > 6.4 Hz mechanical vibration RMS (m/s^2)
    val cadenceBandRms: Float = 0.25f,    // 0.45 - 6.4 Hz pedaling/stepping rhythm RMS (m/s^2)
    val yawMeanRad: Float,                // Yaw angular velocity around gravity (rad/s)
    val tiltRmsRad: Float,                // Roll/pitch angular velocity perpendicular to gravity (rad/s)
    val gravityDriftDeg: Float,           // Apparent specific-force direction shift over 2s window (deg)
    val screenInteractive: Boolean,
    val hasGyro: Boolean,
    val hfCrestFactor: Float = 2.0f,      // Peak-to-RMS ratio of >6.4Hz band (touch taps >= 3.35 vs steady engine ~2.0)
    val gyroVerticalShiftDeg: Float = 0f, // True gyro-propagated vertical tilt over 2s window (deg)
    val lateralForceToGyroDeg: Float = 0f // Separation angle between apparent specific force and gyro vertical (deg)
)

data class MotoSensorVerdict(
    val hasSensorHardware: Boolean,
    val evaluatedWindows: Int,
    val motoConfidence: Float,
    val transport: DetectedTransport,
    val medianHfVibration: Float,
    val bankedMotoTurns: Int,
    val flatCarTurns: Int
) {
    companion object {
        val UNAVAILABLE = MotoSensorVerdict(
            hasSensorHardware = false,
            evaluatedWindows = 0,
            motoConfidence = 0.5f,
            transport = DetectedTransport.UNKNOWN,
            medianHfVibration = 0f,
            bankedMotoTurns = 0,
            flatCarTurns = 0
        )
    }
}

/**
 * Multi-band 6-axis Rigid-Body IMU Transport Mode Evaluator:
 * 1. Separates >6.4 Hz continuous mechanical harmonics from sharp touch-screen impulses (crest factor)
 *    and 0.5-2.5 Hz human pedaling cadence.
 * 2. Separates 2-wheel coordinated banked turns (gyro body roll balances centripetal force) from
 *    4-wheel flat car turns (specific force swings laterally without body roll, or yaw without roll).
 * 3. Uses ratio/dominance checks rather than single-window zero vetoes so isolated bumps inside
 *    ride-hailing cars never bypass passenger/car rejection.
 */
object MotoDynamicsEvaluator {

    fun evaluate(
        windows: List<MotoWindowSample>,
        hasSensorHardware: Boolean,
        config: MotoDynamicsConfig = MotoDynamicsConfig()
    ): MotoSensorVerdict {
        if (!hasSensorHardware) return MotoSensorVerdict.UNAVAILABLE

        val moving = windows.filter { it.speedMps >= config.minMovingSpeedMps }
        if (moving.size < config.minEvaluatedWindows) {
            return MotoSensorVerdict(
                hasSensorHardware = true,
                evaluatedWindows = moving.size,
                motoConfidence = 0.30f,
                transport = DetectedTransport.UNKNOWN,
                medianHfVibration = median(moving.map { it.hfVibRms }),
                bankedMotoTurns = 0,
                flatCarTurns = 0
            )
        }

        var bankedMotoTurns = 0
        var flatCarTurns = 0
        var handheldWindows = 0
        var pedalingWindows = 0
        var motoCruiseWindows = 0

        for (w in moving) {
            val isTouchImpulse = w.screenInteractive &&
                w.hfCrestFactor >= config.touchImpulseMinCrestFactor &&
                w.hfVibRms < config.touchImpulseMaxVibRms
            val isWristDrift = w.screenInteractive &&
                w.gravityDriftDeg >= config.handheldDriftMinDeg &&
                w.hfVibRms < config.handheldMaxContinuousVibRms &&
                w.yawMeanRad < config.motoTurnMinYawRad
            val isStraightHandFidget = w.screenInteractive &&
                w.yawMeanRad < config.handheldStraightMaxYawRad &&
                w.tiltRmsRad >= config.handheldStraightMinTiltRad &&
                w.hfVibRms < config.handheldMaxContinuousVibRms

            if (isTouchImpulse || isWristDrift || isStraightHandFidget) {
                handheldWindows++
                continue
            }

            // Bicycle Pedaling Cadence Signature: strong ~1.2 Hz leg bounce with weak >6.4 Hz harmonics
            val isPedaling = w.speedMps < config.pedalingMaxSpeedMps &&
                w.cadenceBandRms >= config.pedalingMinCadenceRms &&
                (w.hfVibRms / w.cadenceBandRms.coerceAtLeast(0.1f)) < config.pedalingMaxHfToCadenceRatio
            if (isPedaling) {
                pedalingWindows++
                continue
            }

            // 4-wheel flat cornering: either low roll/pitch gyro during yaw, OR apparent specific force
            // swings sideways from centripetal acceleration while gyro-integrated body roll stays flat.
            val isCentripetalFlatTurn = w.hasGyro &&
                w.yawMeanRad >= config.carTurnMinYawRad &&
                w.gravityDriftDeg >= config.carCentripetalMinForceShiftDeg &&
                w.gyroVerticalShiftDeg > 0f &&
                w.gyroVerticalShiftDeg < config.carCentripetalMaxGyroRollDeg &&
                w.gravityDriftDeg > w.gyroVerticalShiftDeg * 1.65f

            val isLowTiltFlatTurn = w.hasGyro &&
                w.yawMeanRad >= config.carTurnMinYawRad &&
                w.tiltRmsRad < config.carFlatMaxTiltRad &&
                (w.tiltRmsRad / w.yawMeanRad.coerceAtLeast(0.01f)) < config.carFlatMaxTiltToYaw

            if (isCentripetalFlatTurn || isLowTiltFlatTurn) {
                flatCarTurns++
                continue
            }

            if (w.hasGyro && w.yawMeanRad >= config.motoTurnMinYawRad) {
                val tiltToYaw = w.tiltRmsRad / w.yawMeanRad.coerceAtLeast(0.01f)
                val coordinatedRollOk = w.gyroVerticalShiftDeg == 0f ||
                    w.gyroVerticalShiftDeg >= w.gravityDriftDeg * 0.70f ||
                    w.lateralForceToGyroDeg >= 5.0f
                if (w.tiltRmsRad in config.motoTurnMinTiltRad..config.motoTurnMaxTiltRad &&
                    tiltToYaw >= config.motoTurnMinTiltToYaw &&
                    w.hfVibRms >= config.motoTurnMinVibRms &&
                    w.hfCrestFactor < config.touchImpulseMinCrestFactor &&
                    coordinatedRollOk
                ) {
                    bankedMotoTurns++
                }
            }

            val hasTwoWheelBalance = !w.hasGyro || w.tiltRmsRad >= config.motoCruiseMinTiltRad
            if (w.speedMps in config.motoCruiseMinSpeedMps..config.motoCruiseMaxSpeedMps &&
                w.hfVibRms >= config.motoCruiseMinVibRms &&
                w.hfCrestFactor < config.touchImpulseMinCrestFactor &&
                hasTwoWheelBalance
            ) {
                motoCruiseWindows++
            }
        }

        val total = moving.size
        val medianVib = median(moving.map { it.hfVibRms })
        val avgSpeedKmh = (moving.map { it.speedMps }.average() * 3.6).toFloat()
        val handheldRatio = handheldWindows.toFloat() / total
        val pedalingRatio = pedalingWindows.toFloat() / total
        val motoCruiseRatio = motoCruiseWindows.toFloat() / total

        if (pedalingRatio >= 0.45f) {
            return MotoSensorVerdict(
                hasSensorHardware = true,
                evaluatedWindows = total,
                motoConfidence = 0.08f,
                transport = DetectedTransport.LOW_SPEED,
                medianHfVibration = medianVib,
                bankedMotoTurns = bankedMotoTurns,
                flatCarTurns = flatCarTurns
            )
        }

        if ((avgSpeedKmh >= config.railMinSpeedKmh) ||
            (avgSpeedKmh >= config.railSmoothMinSpeedKmh &&
                medianVib < config.railSmoothMaxMedianVibRms &&
                bankedMotoTurns <= 1)
        ) {
            return MotoSensorVerdict(
                hasSensorHardware = true,
                evaluatedWindows = total,
                motoConfidence = 0.05f,
                transport = DetectedTransport.HIGH_SPEED_RAIL,
                medianHfVibration = medianVib,
                bankedMotoTurns = bankedMotoTurns,
                flatCarTurns = flatCarTurns
            )
        }

        if (handheldRatio >= 0.45f && handheldWindows > bankedMotoTurns * 2) {
            return MotoSensorVerdict(
                hasSensorHardware = true,
                evaluatedWindows = total,
                motoConfidence = 0.10f,
                transport = DetectedTransport.HANDHELD_PASSENGER,
                medianHfVibration = medianVib,
                bankedMotoTurns = bankedMotoTurns,
                flatCarTurns = flatCarTurns
            )
        }

        val carTurnsDominate = flatCarTurns >= 2 && flatCarTurns >= max(2, bankedMotoTurns * 2)
        val dampedCabinDominates = total >= 5 &&
            medianVib < config.carSmoothCabinMaxMedianVibRms &&
            motoCruiseRatio < 0.25f &&
            bankedMotoTurns <= 1 &&
            (bankedMotoTurns == 0 || flatCarTurns >= bankedMotoTurns)

        if (carTurnsDominate || dampedCabinDominates) {
            return MotoSensorVerdict(
                hasSensorHardware = true,
                evaluatedWindows = total,
                motoConfidence = 0.12f,
                transport = DetectedTransport.CAR_OR_BUS,
                medianHfVibration = medianVib,
                bankedMotoTurns = bankedMotoTurns,
                flatCarTurns = flatCarTurns
            )
        }

        var score = 0.16f
        score += (motoCruiseRatio * 0.54f)
        score += (bankedMotoTurns.coerceAtMost(3) * 0.18f)
        if (medianVib >= 0.78f) score += 0.14f else if (medianVib >= 0.58f) score += 0.05f
        score -= (flatCarTurns * 0.26f)
        score -= (handheldRatio * 0.42f)
        score -= (pedalingRatio * 0.48f)
        val clamped = score.coerceIn(0f, 1f)

        val transport = when {
            clamped >= config.minMotoVerdictConfidence && total >= 4 &&
                (motoCruiseWindows >= 2 || bankedMotoTurns >= 2) -> DetectedTransport.MOTORCYCLE
            clamped <= config.maxCarVerdictConfidence && total >= 5 -> DetectedTransport.CAR_OR_BUS
            else -> DetectedTransport.UNKNOWN
        }

        return MotoSensorVerdict(
            hasSensorHardware = true,
            evaluatedWindows = total,
            motoConfidence = clamped,
            transport = transport,
            medianHfVibration = medianVib,
            bankedMotoTurns = bankedMotoTurns,
            flatCarTurns = flatCarTurns
        )
    }

    private fun median(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5f
    }
}

class MotoHardwareSensorMonitor(context: Context) : SensorEventListener {

    companion object {
        private const val HISTORY_RETENTION_MS = 90_000L
        private const val WINDOW_DURATION_MS = 2_000L
        private const val MAX_HISTORY_WINDOWS = 45
        private const val MIN_SAMPLES_PER_WINDOW = 18
        private const val STANDARD_GRAVITY = 9.81f
    }

    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private val accelSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    val hasSensorHardware: Boolean
        get() = accelSensor != null

    private var isActive = false
    private var latestSpeedMps = 0f

    private var filterInitialized = false
    private var gx = 0f
    private var gy = 0f
    private var gz = STANDARD_GRAVITY
    private var fpx = 0f
    private var fpy = 0f
    private var fpz = STANDARD_GRAVITY

    // Gyro-propagated true world vertical unit vector (immune to horizontal centripetal acceleration)
    private var ugx = 0f
    private var ugy = 0f
    private var ugz = 1f
    private var latestGyroNorm = 0f

    private var lastAccelNs = 0L
    private var lastGyroNs = 0L

    private var windowStartMs = 0L
    private var startGx = 0f
    private var startGy = 0f
    private var startGz = STANDARD_GRAVITY
    private var startUgx = 0f
    private var startUgy = 0f
    private var startUgz = 1f

    private var accelCount = 0
    private var hfSqSum = 0.0
    private var hfPeakSq = 0.0
    private var cadenceSqSum = 0.0
    private var gyroCount = 0
    private var yawSum = 0.0
    private var tiltSqSum = 0.0

    private val recentWindows = ArrayDeque<MotoWindowSample>(MAX_HISTORY_WINDOWS)
    private var loggedWindowSeq = 0
    private var lastLoggedTransport = DetectedTransport.UNKNOWN

    @Synchronized
    fun setSamplingActive(active: Boolean) {
        if (active == isActive) return
        val sm = sensorManager ?: return
        if (active && accelSensor != null) {
            resetWindowAccumulators()
            filterInitialized = false
            lastAccelNs = 0L
            lastGyroNs = 0L
            latestGyroNorm = 0f
            sm.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_GAME)
            gyroSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            isActive = true
            DiagnosticLogManager.log(
                "IMU",
                "Sampling STARTED (accel=${accelSensor.name}, gyro=${gyroSensor?.name ?: "none"}, retainedWin=${recentWindows.size})"
            )
        } else {
            runCatching { sm.unregisterListener(this) }
            isActive = false
            DiagnosticLogManager.log("IMU", "Sampling STOPPED (retainedWin=${recentWindows.size})")
        }
    }

    @Synchronized
    fun updateCurrentSpeed(speedMps: Float) {
        latestSpeedMps = speedMps
    }

    @Synchronized
    fun clearHistory() {
        recentWindows.clear()
        resetWindowAccumulators()
    }

    @Synchronized
    fun currentVerdict(nowMs: Long = System.currentTimeMillis()): MotoSensorVerdict {
        if (!hasSensorHardware) return MotoSensorVerdict.UNAVAILABLE
        while (recentWindows.isNotEmpty() && nowMs - recentWindows.first().timestampMs > HISTORY_RETENTION_MS) {
            recentWindows.removeFirst()
        }
        return MotoDynamicsEvaluator.evaluate(recentWindows.toList(), hasSensorHardware = true)
    }

    @Synchronized
    override fun onSensorChanged(event: SensorEvent) {
        val nowMs = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]

                if (!filterInitialized) {
                    gx = ax; gy = ay; gz = az
                    fpx = ax; fpy = ay; fpz = az
                    startGx = ax; startGy = ay; startGz = az

                    val norm0 = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1f)
                    ugx = ax / norm0; ugy = ay / norm0; ugz = az / norm0
                    startUgx = ugx; startUgy = ugy; startUgz = ugz

                    windowStartMs = nowMs
                    lastAccelNs = event.timestamp
                    filterInitialized = true
                    return
                }

                val dtSec = if (lastAccelNs > 0L && event.timestamp > lastAccelNs) {
                    ((event.timestamp - lastAccelNs) * 1e-9f).coerceIn(0.002f, 0.25f)
                } else {
                    0.02f
                }
                lastAccelNs = event.timestamp

                val alphaGrav = dtSec / (0.38f + dtSec)
                gx += alphaGrav * (ax - gx)
                gy += alphaGrav * (ay - gy)
                gz += alphaGrav * (az - gz)

                // Gently slerp gyro vertical toward accelerometer only when linear acceleration & rotation are calm
                val aNorm = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(0.1f)
                val isCalmCruise = abs(aNorm - STANDARD_GRAVITY) < 0.85f && latestGyroNorm < 0.075f
                val tauComp = if (isCalmCruise) 6.0f else 45.0f
                val alphaComp = dtSec / (tauComp + dtSec)
                ugx += alphaComp * ((ax / aNorm) - ugx)
                ugy += alphaComp * ((ay / aNorm) - ugy)
                ugz += alphaComp * ((az / aNorm) - ugz)
                normalizeGyroVertical()

                val alphaFast = dtSec / (0.025f + dtSec)
                fpx += alphaFast * (ax - fpx)
                fpy += alphaFast * (ay - fpy)
                fpz += alphaFast * (az - fpz)

                // > 6.4 Hz mechanical vibration energy + peak crest factor
                val hfx = ax - fpx
                val hfy = ay - fpy
                val hfz = az - fpz
                val hfSq = (hfx * hfx + hfy * hfy + hfz * hfz).toDouble()
                hfSqSum += hfSq
                if (hfSq > hfPeakSq) hfPeakSq = hfSq

                // 0.42 - 6.4 Hz band energy (captures ~1.2 Hz bicycle pedaling / stepping cadence)
                val cdx = fpx - gx
                val cdy = fpy - gy
                val cdz = fpz - gz
                cadenceSqSum += (cdx * cdx + cdy * cdy + cdz * cdz).toDouble()

                accelCount++
                if (nowMs - windowStartMs >= WINDOW_DURATION_MS) {
                    finalizeWindow(nowMs)
                }
            }

            Sensor.TYPE_GYROSCOPE -> {
                if (!filterInitialized) return
                val wx = event.values[0]
                val wy = event.values[1]
                val wz = event.values[2]
                latestGyroNorm = sqrt(wx * wx + wy * wy + wz * wz)

                val dtGyroSec = if (lastGyroNs > 0L && event.timestamp > lastGyroNs) {
                    ((event.timestamp - lastGyroNs) * 1e-9f).coerceIn(0.001f, 0.15f)
                } else {
                    0.02f
                }
                lastGyroNs = event.timestamp

                // Rigid-body kinematics: d(u_g)/dt = -omega x u_g
                val cx = wy * ugz - wz * ugy
                val cy = wz * ugx - wx * ugz
                val cz = wx * ugy - wy * ugx
                ugx -= cx * dtGyroSec
                ugy -= cy * dtGyroSec
                ugz -= cz * dtGyroSec
                normalizeGyroVertical()

                // Project angular velocity onto true gyro-stabilized vertical (unpolluted by centripetal force!)
                val dot = wx * ugx + wy * ugy + wz * ugz
                val yaw = abs(dot)
                val tx = wx - dot * ugx
                val ty = wy - dot * ugy
                val tz = wz - dot * ugz

                yawSum += yaw.toDouble()
                tiltSqSum += (tx * tx + ty * ty + tz * tz).toDouble()
                gyroCount++
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun normalizeGyroVertical() {
        val norm = sqrt(ugx * ugx + ugy * ugy + ugz * ugz).coerceAtLeast(1e-4f)
        ugx /= norm
        ugy /= norm
        ugz /= norm
    }

    private fun angleBetweenDeg(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float
    ): Float {
        val na = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-4f)
        val nb = sqrt(bx * bx + by * by + bz * bz).coerceAtLeast(1e-4f)
        val cosAng = ((ax * bx + ay * by + az * bz) / (na * nb)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cosAng.toDouble())).toFloat()
    }

    private fun finalizeWindow(nowMs: Long) {
        if (accelCount >= MIN_SAMPLES_PER_WINDOW) {
            val hfRms = sqrt(hfSqSum / accelCount).toFloat()
            val hfPeak = sqrt(hfPeakSq).toFloat()
            val crest = if (hfRms > 0.03f) (hfPeak / hfRms).coerceIn(1f, 12f) else 1.5f
            val cadRms = sqrt(cadenceSqSum / accelCount).toFloat()
            val yawMean = if (gyroCount > 0) (yawSum / gyroCount).toFloat() else 0f
            val tiltRms = if (gyroCount > 0) sqrt(tiltSqSum / gyroCount).toFloat() else 0f

            val driftDeg = angleBetweenDeg(startGx, startGy, startGz, gx, gy, gz)
            val gyroShiftDeg = if (gyroCount > 0) {
                angleBetweenDeg(startUgx, startUgy, startUgz, ugx, ugy, ugz)
            } else {
                0f
            }
            val latSeparationDeg = if (gyroCount > 0) {
                angleBetweenDeg(gx, gy, gz, ugx, ugy, ugz)
            } else {
                0f
            }
            val interactive = runCatching { powerManager?.isInteractive == true }.getOrDefault(false)

            if (recentWindows.size >= MAX_HISTORY_WINDOWS) recentWindows.removeFirst()
            recentWindows.addLast(
                MotoWindowSample(
                    timestampMs = nowMs,
                    speedMps = latestSpeedMps,
                    hfVibRms = hfRms,
                    cadenceBandRms = cadRms,
                    yawMeanRad = yawMean,
                    tiltRmsRad = tiltRms,
                    gravityDriftDeg = driftDeg,
                    screenInteractive = interactive,
                    hasGyro = gyroSensor != null,
                    hfCrestFactor = crest,
                    gyroVerticalShiftDeg = gyroShiftDeg,
                    lateralForceToGyroDeg = latSeparationDeg
                )
            )
            loggedWindowSeq++
            while (recentWindows.isNotEmpty() && nowMs - recentWindows.first().timestampMs > HISTORY_RETENTION_MS) {
                recentWindows.removeFirst()
            }
            val verdict = MotoDynamicsEvaluator.evaluate(recentWindows.toList(), hasSensorHardware = true)
            if (verdict.transport != lastLoggedTransport || loggedWindowSeq % 3 == 0) {
                lastLoggedTransport = verdict.transport
                DiagnosticLogManager.log(
                    "IMU",
                    String.format(
                        Locale.US,
                        "win#%d spd=%.1fm/s hfVib=%.2f crest=%.2f cad=%.2f yaw=%.2f tilt=%.2f gDrift=%.1fdeg gyroShift=%.1fdeg latSep=%.1fdeg scrOn=%b -> %s(conf=%.2f, motoT=%d, carT=%d, n=%d)",
                        loggedWindowSeq,
                        latestSpeedMps,
                        hfRms,
                        crest,
                        cadRms,
                        yawMean,
                        tiltRms,
                        driftDeg,
                        gyroShiftDeg,
                        latSeparationDeg,
                        interactive,
                        verdict.transport,
                        verdict.motoConfidence,
                        verdict.bankedMotoTurns,
                        verdict.flatCarTurns,
                        verdict.evaluatedWindows
                    ),
                    nowMs
                )
            }
        }
        resetWindowAccumulators()
        windowStartMs = nowMs
        startGx = gx; startGy = gy; startGz = gz
        startUgx = ugx; startUgy = ugy; startUgz = ugz
    }

    private fun resetWindowAccumulators() {
        accelCount = 0
        hfSqSum = 0.0
        hfPeakSq = 0.0
        cadenceSqSum = 0.0
        gyroCount = 0
        yawSum = 0.0
        tiltSqSum = 0.0
    }
}
