package com.mototrace.app.domain

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

enum class DetectedTransport {
    UNKNOWN,
    LOW_SPEED,          // Walking / Commuter Bicycle (pedaling cadence or < 28 km/h)
    CAR_OR_BUS,         // 4-wheel flat cornering + damped suspension
    HANDHELD_PASSENGER, // Passenger scrolling phone in hand inside smooth cabin
    HIGH_SPEED_RAIL,    // Train / Subway (> 140 km/h or ultra-low rail vibration)
    MOTORCYCLE          // Two-wheel banked lean + >6.4Hz road/engine vibration
}

data class MotoWindowSample(
    val timestampMs: Long,
    val speedMps: Float,
    val hfVibRms: Float,          // > 6.4 Hz mechanical vibration RMS (m/s^2)
    val cadenceBandRms: Float = 0.25f, // 0.5 - 2.5 Hz pedaling/stepping rhythm RMS (m/s^2, SHL TMD feature)
    val yawMeanRad: Float,        // Yaw angular velocity around gravity (rad/s)
    val tiltRmsRad: Float,        // Roll/pitch angular velocity perpendicular to gravity (rad/s)
    val gravityDriftDeg: Float,   // Slow gravity orientation shift over 2s window
    val screenInteractive: Boolean,
    val hasGyro: Boolean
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
 * Multi-band 6-axis IMU Transport Mode Evaluator (informed by SHL / US-TransportationMode TMD features):
 * 1. Separates >6.4 Hz mechanical vibration (fork/engine road harmonics) from 0.5-2.5 Hz human pedaling cadence.
 * 2. Separates 2-wheel banked lean turns (Roll-Yaw coupled) from 4-wheel flat car turns (Yaw without Roll).
 * 3. Filters screen-on handheld wrist drift inside car/train cabins.
 */
object MotoDynamicsEvaluator {

    fun evaluate(
        windows: List<MotoWindowSample>,
        hasSensorHardware: Boolean
    ): MotoSensorVerdict {
        if (!hasSensorHardware) return MotoSensorVerdict.UNAVAILABLE

        val moving = windows.filter { it.speedMps >= 5.0f }
        if (moving.size < 3) {
            return MotoSensorVerdict(
                hasSensorHardware = true,
                evaluatedWindows = moving.size,
                motoConfidence = 0.35f,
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
            val isHandheld = w.screenInteractive && w.gravityDriftDeg > 14f && w.hfVibRms < 0.46f
            if (isHandheld) {
                handheldWindows++
                continue
            }

            // SHL Bicycle Pedaling Cadence Signature: strong 0.8-2.0 Hz leg bounce with weak >6.4 Hz engine/fork harmonics
            val isPedaling = w.speedMps < 9.5f &&
                w.cadenceBandRms >= 1.15f &&
                (w.hfVibRms / w.cadenceBandRms.coerceAtLeast(0.1f)) < 0.48f
            if (isPedaling) {
                pedalingWindows++
                continue
            }

            if (w.hasGyro && w.yawMeanRad >= 0.10f) {
                val tiltToYaw = w.tiltRmsRad / w.yawMeanRad.coerceAtLeast(0.01f)
                if (w.tiltRmsRad < 0.065f && tiltToYaw < 0.40f) {
                    flatCarTurns++
                }
            }

            if (w.hasGyro && w.yawMeanRad >= 0.075f) {
                val tiltToYaw = w.tiltRmsRad / w.yawMeanRad.coerceAtLeast(0.01f)
                if (w.tiltRmsRad in 0.085f..1.50f && tiltToYaw >= 0.48f && w.hfVibRms >= 0.35f) {
                    bankedMotoTurns++
                }
            }

            val hasTwoWheelBalance = !w.hasGyro || w.tiltRmsRad >= 0.042f
            if (w.speedMps in 7.0f..38.5f && w.hfVibRms >= 0.52f && hasTwoWheelBalance) {
                motoCruiseWindows++
            }
        }

        val total = moving.size
        val medianVib = median(moving.map { it.hfVibRms })
        val avgSpeedKmh = (moving.map { it.speedMps }.average() * 3.6).toFloat()
        val handheldRatio = handheldWindows.toFloat() / total
        val pedalingRatio = pedalingWindows.toFloat() / total
        val motoCruiseRatio = motoCruiseWindows.toFloat() / total

        if (pedalingRatio >= 0.50f) {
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

        if ((avgSpeedKmh >= 135f) || (avgSpeedKmh >= 75f && medianVib < 0.24f && bankedMotoTurns == 0)) {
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

        if (handheldRatio >= 0.55f && bankedMotoTurns == 0) {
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

        if ((flatCarTurns >= 2 && flatCarTurns > bankedMotoTurns * 2) ||
            (total >= 5 && medianVib < 0.36f && bankedMotoTurns == 0)
        ) {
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

        var score = 0.20f
        score += (motoCruiseRatio * 0.52f)
        score += (bankedMotoTurns.coerceAtMost(3) * 0.22f)
        if (medianVib >= 0.65f) score += 0.15f else if (medianVib >= 0.42f) score += 0.06f
        score -= (flatCarTurns * 0.25f)
        score -= (handheldRatio * 0.35f)
        score -= (pedalingRatio * 0.45f)
        val clamped = score.coerceIn(0f, 1f)

        val transport = when {
            clamped >= 0.62f && total >= 4 -> DetectedTransport.MOTORCYCLE
            clamped <= 0.22f && total >= 5 -> DetectedTransport.CAR_OR_BUS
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
    private var gz = 9.81f
    private var fpx = 0f
    private var fpy = 0f
    private var fpz = 9.81f
    private var lastAccelNs = 0L

    private var windowStartMs = 0L
    private var startGx = 0f
    private var startGy = 0f
    private var startGz = 9.81f
    private var accelCount = 0
    private var hfSqSum = 0.0
    private var cadenceSqSum = 0.0
    private var gyroCount = 0
    private var yawSum = 0.0
    private var tiltSqSum = 0.0

    private val recentWindows = ArrayDeque<MotoWindowSample>(40)

    @Synchronized
    fun setSamplingActive(active: Boolean) {
        if (active == isActive) return
        val sm = sensorManager ?: return
        if (active && accelSensor != null) {
            resetWindowAccumulators()
            recentWindows.clear()
            filterInitialized = false
            lastAccelNs = 0L
            sm.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_GAME)
            gyroSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            isActive = true
        } else {
            runCatching { sm.unregisterListener(this) }
            isActive = false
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
        while (recentWindows.isNotEmpty() && nowMs - recentWindows.first().timestampMs > 75_000L) {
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

                val alphaGrav = dtSec / (0.35f + dtSec)
                gx += alphaGrav * (ax - gx)
                gy += alphaGrav * (ay - gy)
                gz += alphaGrav * (az - gz)

                val alphaFast = dtSec / (0.025f + dtSec)
                fpx += alphaFast * (ax - fpx)
                fpy += alphaFast * (ay - fpy)
                fpz += alphaFast * (az - fpz)

                // > 6.4 Hz mechanical vibration energy (engine + road texture)
                val hfx = ax - fpx
                val hfy = ay - fpy
                val hfz = az - fpz
                hfSqSum += (hfx * hfx + hfy * hfy + hfz * hfz).toDouble()

                // 0.45 - 6.4 Hz band energy (captures ~1.2 Hz bicycle pedaling / walking cadence)
                val cdx = fpx - gx
                val cdy = fpy - gy
                val cdz = fpz - gz
                cadenceSqSum += (cdx * cdx + cdy * cdy + cdz * cdz).toDouble()

                accelCount++
                if (nowMs - windowStartMs >= 2000L) {
                    finalizeWindow(nowMs)
                }
            }

            Sensor.TYPE_GYROSCOPE -> {
                if (!filterInitialized) return
                val wx = event.values[0]
                val wy = event.values[1]
                val wz = event.values[2]

                val gNorm = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1f)
                val ux = gx / gNorm
                val uy = gy / gNorm
                val uz = gz / gNorm

                val dot = wx * ux + wy * uy + wz * uz
                val yaw = abs(dot)
                val tx = wx - dot * ux
                val ty = wy - dot * uy
                val tz = wz - dot * uz

                yawSum += yaw.toDouble()
                tiltSqSum += (tx * tx + ty * ty + tz * tz).toDouble()
                gyroCount++
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun finalizeWindow(nowMs: Long) {
        if (accelCount >= 18) {
            val hfRms = sqrt(hfSqSum / accelCount).toFloat()
            val cadRms = sqrt(cadenceSqSum / accelCount).toFloat()
            val yawMean = if (gyroCount > 0) (yawSum / gyroCount).toFloat() else 0f
            val tiltRms = if (gyroCount > 0) sqrt(tiltSqSum / gyroCount).toFloat() else 0f

            val n0 = sqrt(startGx * startGx + startGy * startGy + startGz * startGz).coerceAtLeast(1f)
            val n1 = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1f)
            val cosAng = ((startGx * gx + startGy * gy + startGz * gz) / (n0 * n1)).coerceIn(-1f, 1f)
            val driftDeg = Math.toDegrees(acos(cosAng.toDouble())).toFloat()
            val interactive = runCatching { powerManager?.isInteractive == true }.getOrDefault(false)

            if (recentWindows.size >= 40) recentWindows.removeFirst()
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
                    hasGyro = gyroSensor != null
                )
            )
        }
        resetWindowAccumulators()
        windowStartMs = nowMs
        startGx = gx; startGy = gy; startGz = gz
    }

    private fun resetWindowAccumulators() {
        accelCount = 0
        hfSqSum = 0.0
        cadenceSqSum = 0.0
        gyroCount = 0
        yawSum = 0.0
        tiltSqSum = 0.0
    }
}
