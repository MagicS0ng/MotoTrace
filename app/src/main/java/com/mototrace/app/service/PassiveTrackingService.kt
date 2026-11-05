package com.mototrace.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.mototrace.app.MainActivity
import com.mototrace.app.MotoTraceApp
import com.mototrace.app.R
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.data.MediaStorePhotoScanner
import com.mototrace.app.data.db.AppDatabase
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideStatus
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.RawFix
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.domain.StateMachineAction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class TrackingRuntimeState(
    val isServiceRunning: Boolean = false,
    val phase: RideStateMachine.Phase = RideStateMachine.Phase.IDLE,
    val activeRideId: Long? = null,
    val liveDistanceMeters: Double = 0.0,
    val liveMaxAltM: Double = 0.0,
    val candidateMeters: Double = 0.0,
    val candidateMotoHits: Int = 0,
    val requiredMotoHits: Int = 3,
    val lastSpeedKmh: Float = 0f,
    val lastFixLat: Double? = null,
    val lastFixLon: Double? = null,
    val lastFixTimeMs: Long? = null
)

/**
 * Zero-GMS Foreground Service powered by native AOSP LocationManager.PASSIVE_PROVIDER:
 * - Piggybacks onto Baidu Maps / AMap navigation GPS stream with ~0% extra battery drain.
 * - Includes START_STICKY kill-recovery (< 2h unfinished ride auto-reattachment).
 * - Includes 60s watchdog timer so rides still auto-finish cleanly 40 minutes after parking
 *   even when the user closes their navigation app and passive GPS fixes cease.
 */
class PassiveTrackingService : Service() {

    companion object {
        const val ACTION_START_LISTENING = "com.mototrace.app.action.START_LISTENING"
        const val ACTION_FORCE_START_RIDE = "com.mototrace.app.action.FORCE_START_RIDE"
        const val ACTION_FINISH_RIDE = "com.mototrace.app.action.FINISH_RIDE"
        const val ACTION_STOP_SERVICE = "com.mototrace.app.action.STOP_SERVICE"

        private const val CHANNEL_ID = "mototrace_passive_channel"
        private const val NOTIFICATION_ID = 3180
        private const val KILL_RECOVERY_WINDOW_MS = 2 * 3600_000L
        private const val IDLE_AUTO_FINISH_MS = 40 * 60_000L

        private val _runtimeState = MutableStateFlow(TrackingRuntimeState())
        val runtimeState: StateFlow<TrackingRuntimeState> = _runtimeState.asStateFlow()

        fun startListening(context: Context, forceStartRide: Boolean = false) {
            val intent = Intent(context, PassiveTrackingService::class.java).apply {
                action = if (forceStartRide) ACTION_FORCE_START_RIDE else ACTION_START_LISTENING
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun finishCurrentRide(context: Context) {
            val intent = Intent(context, PassiveTrackingService::class.java).apply {
                action = ACTION_FINISH_RIDE
            }
            context.startService(intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context, PassiveTrackingService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMachine = RideStateMachine()
    private var locationManager: LocationManager? = null
    private var isListenerRegistered = false
    private var registeredWithBoost = false
    private var configWatchJob: Job? = null
    private var watchdogJob: Job? = null
    private var activeRideId: Long? = null
    private var lastMovementTimeMs: Long = 0L

    private val titleFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        .withZone(ZoneId.systemDefault())

    private val passiveListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleIncomingLocation(location)
        }

        @Deprecated("Required on older Android API 26-28 ROMs to prevent AbstractMethodError")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val store = (application as? MotoTraceApp)?.mapConfigStore
        if (store != null) {
            configWatchJob = serviceScope.launch(Dispatchers.Main) {
                store.config.collect { cfg ->
                    if (isListenerRegistered && cfg.activeGpsBoost != registeredWithBoost) {
                        runCatching { locationManager?.removeUpdates(passiveListener) }
                        isListenerRegistered = false
                        ensureLocationUpdatesRegistered()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                serviceScope.launch {
                    sealActiveRideIfNeeded()
                    stopSelfCleanly()
                }
                return START_NOT_STICKY
            }
            ACTION_FINISH_RIDE -> {
                serviceScope.launch {
                    sealActiveRideIfNeeded()
                    updateNotification()
                }
                return START_STICKY
            }
            ACTION_FORCE_START_RIDE -> {
                promoteToForeground()
                ensureLocationUpdatesRegistered()
                startWatchdogIfNeeded()
                serviceScope.launch {
                    recoverOrForceStart(forceStart = true)
                }
                return START_STICKY
            }
            else -> {
                promoteToForeground()
                ensureLocationUpdatesRegistered()
                startWatchdogIfNeeded()
                serviceScope.launch {
                    recoverOrForceStart(forceStart = false)
                }
                return START_STICKY
            }
        }
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        _runtimeState.value = _runtimeState.value.copy(isServiceRunning = true)
    }

    @SuppressLint("MissingPermission")
    private fun ensureLocationUpdatesRegistered() {
        val perms = PermissionCompatHelper.inspect(this)
        if (!perms.hasFineLocation) return
        val lm = locationManager ?: return
        if (isListenerRegistered) return

        try {
            if (lm.allProviders.contains(LocationManager.PASSIVE_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.PASSIVE_PROVIDER,
                    1500L,
                    3f,
                    passiveListener,
                    Looper.getMainLooper()
                )
            }
            val boost = (application as? MotoTraceApp)?.mapConfigStore?.config?.value?.activeGpsBoost == true
            if (boost && lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    2500L,
                    5f,
                    passiveListener,
                    Looper.getMainLooper()
                )
            }
            registeredWithBoost = boost
            isListenerRegistered = true
        } catch (_: Exception) {
            // Guard against restricted custom ROMs
        }
    }

    private suspend fun recoverOrForceStart(forceStart: Boolean) {
        val dao = AppDatabase.get(this).dao()
        if (activeRideId == null) {
            val unfinished = dao.findLatestUnfinishedRide()
            val now = System.currentTimeMillis()
            if (unfinished != null && (now - unfinished.endTimeMs) <= KILL_RECOVERY_WINDOW_MS) {
                val lastPt = dao.getLatestPointForRide(unfinished.id)
                val rawLast = lastPt?.let {
                    RawFix(it.timestampMs, it.lat, it.lon, it.altitudeM, it.speedMps, it.accuracyM)
                }
                activeRideId = unfinished.id
                lastMovementTimeMs = unfinished.endTimeMs
                stateMachine.resumeExistingSession(
                    lastPoint = rawLast,
                    currentlyPaused = unfinished.status == RideStatus.PAUSED
                )
                _runtimeState.value = _runtimeState.value.copy(
                    phase = stateMachine.phase,
                    activeRideId = unfinished.id,
                    liveDistanceMeters = unfinished.distanceMeters,
                    liveMaxAltM = unfinished.maxAltitudeM,
                    lastFixLat = lastPt?.lat,
                    lastFixLon = lastPt?.lon,
                    lastFixTimeMs = lastPt?.timestampMs
                )
                updateNotification()
                return
            } else if (unfinished != null) {
                // Stale unfinished ride (> 2h old) -> seal it cleanly first
                activeRideId = unfinished.id
                sealActiveRideIfNeeded()
            }
        }

        if (forceStart && activeRideId == null) {
            val now = System.currentTimeMillis()
            val lastKnown = getLastKnownSeedFix(now)
            val seeds = stateMachine.forceManualStart(lastKnown)
            val newId = createNewRideInDb(now, seeds)
            activeRideId = newId
            lastMovementTimeMs = now
            syncRuntimeFromDb(newId)
            updateNotification()
        }
    }

    @SuppressLint("MissingPermission")
    private fun getLastKnownSeedFix(nowMs: Long): RawFix? {
        if (!PermissionCompatHelper.inspect(this).hasFineLocation) return null
        val lm = locationManager ?: return null
        val loc = listOf(LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider ->
                runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            }
            .filter { (nowMs - it.time) in 0..300_000L && it.accuracy <= 45f }
            .maxByOrNull { it.time } ?: return null

        return RawFix(
            timestampMs = nowMs,
            lat = loc.latitude,
            lon = loc.longitude,
            altitudeM = if (loc.hasAltitude()) loc.altitude else null,
            speedMps = if (loc.hasSpeed()) loc.speed else 0f,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else 15f
        )
    }

    private fun handleIncomingLocation(location: Location) {
        val raw = RawFix(
            timestampMs = if (location.time > 0L) location.time else System.currentTimeMillis(),
            lat = location.latitude,
            lon = location.longitude,
            altitudeM = if (location.hasAltitude() && location.altitude != 0.0) location.altitude else null,
            speedMps = if (location.hasSpeed()) location.speed else 0f,
            accuracyM = if (location.hasAccuracy()) location.accuracy else 20f
        )

        serviceScope.launch {
            val dao = AppDatabase.get(this@PassiveTrackingService).dao()
            when (val action = stateMachine.onLocationFix(raw)) {
                is StateMachineAction.Ignore -> {
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = stateMachine.phase,
                        lastSpeedKmh = raw.speedMps * 3.6f,
                        lastFixLat = raw.lat,
                        lastFixLon = raw.lon,
                        lastFixTimeMs = raw.timestampMs
                    )
                }

                is StateMachineAction.BufferingCandidate -> {
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = stateMachine.phase,
                        candidateMeters = action.displacementMeters,
                        candidateMotoHits = action.motoSpeedHits,
                        requiredMotoHits = action.requiredMotoHits,
                        lastSpeedKmh = raw.speedMps * 3.6f,
                        lastFixLat = raw.lat,
                        lastFixLon = raw.lon,
                        lastFixTimeMs = raw.timestampMs
                    )
                    updateNotification()
                }

                is StateMachineAction.StartRideWithBackfill -> {
                    val startMs = action.initialPoints.first().timestampMs
                    val newId = createNewRideInDb(startMs, action.initialPoints)
                    activeRideId = newId
                    lastMovementTimeMs = action.initialPoints.last().timestampMs
                    syncRuntimeFromDb(newId)
                    updateNotification()
                }

                is StateMachineAction.AppendPoint -> {
                    val rId = activeRideId ?: return@launch
                    appendPointToDb(dao, rId, action.fix, action.deltaMeters, RideStatus.RECORDING)
                    lastMovementTimeMs = action.fix.timestampMs
                    syncRuntimeFromDb(rId)
                    updateNotification()
                }

                is StateMachineAction.EnterPaused -> {
                    val rId = activeRideId ?: return@launch
                    dao.getRideById(rId)?.let { ride ->
                        dao.updateRide(ride.copy(status = RideStatus.PAUSED, endTimeMs = action.pausedAtMs))
                    }
                    syncRuntimeFromDb(rId)
                    updateNotification()
                }

                is StateMachineAction.ResumeAndAppend -> {
                    val rId = activeRideId ?: return@launch
                    appendPointToDb(dao, rId, action.fix, action.deltaMeters, RideStatus.RECORDING)
                    lastMovementTimeMs = action.fix.timestampMs
                    syncRuntimeFromDb(rId)
                    updateNotification()
                }

                is StateMachineAction.AutoFinishRide -> {
                    sealActiveRideIfNeeded()
                    updateNotification()
                }
            }
        }
    }

    private suspend fun createNewRideInDb(startMs: Long, points: List<RawFix>): Long {
        val dao = AppDatabase.get(this).dao()
        var totalDist = 0.0
        var maxAlt = 0.0
        var maxSpd = 0f
        for (i in points.indices) {
            val p = points[i]
            if (i > 0) {
                totalDist += com.mototrace.app.util.CoordTransform.haversineMeters(
                    points[i - 1].lat, points[i - 1].lon, p.lat, p.lon
                )
            }
            p.altitudeM?.let { if (it > maxAlt) maxAlt = it }
            if (p.speedMps > maxSpd) maxSpd = p.speedMps
        }

        val endMs = points.lastOrNull()?.timestampMs ?: startMs
        val rideId = dao.insertRide(
            RideEntity(
                title = "摩旅骑行 · ${titleFormatter.format(Instant.ofEpochMilli(startMs))}",
                status = RideStatus.RECORDING,
                startTimeMs = startMs,
                endTimeMs = endMs,
                distanceMeters = totalDist,
                maxAltitudeM = maxAlt,
                maxSpeedMps = maxSpd,
                pointCount = points.size,
                photoCount = 0
            )
        )
        if (points.isNotEmpty()) {
            dao.insertTrackPoints(
                points.map {
                    TrackPointEntity(
                        rideId = rideId,
                        timestampMs = it.timestampMs,
                        lat = it.lat,
                        lon = it.lon,
                        altitudeM = it.altitudeM,
                        speedMps = it.speedMps,
                        accuracyM = it.accuracyM
                    )
                }
            )
        }
        return rideId
    }

    private suspend fun appendPointToDb(
        dao: com.mototrace.app.data.db.MotoTraceDao,
        rideId: Long,
        fix: RawFix,
        deltaMeters: Double,
        status: String
    ) {
        dao.insertTrackPoint(
            TrackPointEntity(
                rideId = rideId,
                timestampMs = fix.timestampMs,
                lat = fix.lat,
                lon = fix.lon,
                altitudeM = fix.altitudeM,
                speedMps = fix.speedMps,
                accuracyM = fix.accuracyM
            )
        )
        val ride = dao.getRideById(rideId) ?: return
        dao.updateRide(
            ride.copy(
                status = status,
                endTimeMs = maxOf(ride.endTimeMs, fix.timestampMs),
                distanceMeters = ride.distanceMeters + deltaMeters,
                maxAltitudeM = maxOf(ride.maxAltitudeM, fix.altitudeM ?: 0.0),
                maxSpeedMps = maxOf(ride.maxSpeedMps, fix.speedMps),
                pointCount = ride.pointCount + 1
            )
        )
    }

    private suspend fun sealActiveRideIfNeeded() {
        val rId = activeRideId ?: return
        val dao = AppDatabase.get(this).dao()
        val ride = dao.getRideById(rId)
        if (ride != null) {
            dao.updateRide(ride.copy(status = RideStatus.FINISHED))
            MediaStorePhotoScanner.scanAndSyncRidePhotos(this, dao, rId)
        }
        activeRideId = null
        stateMachine.resetToIdle()
        _runtimeState.value = _runtimeState.value.copy(
            phase = RideStateMachine.Phase.IDLE,
            activeRideId = null,
            liveDistanceMeters = 0.0,
            liveMaxAltM = 0.0,
            candidateMeters = 0.0
        )
    }

    private suspend fun syncRuntimeFromDb(rideId: Long) {
        val dao = AppDatabase.get(this).dao()
        val ride = dao.getRideById(rideId) ?: return
        val lastPt = dao.getLatestPointForRide(rideId)
        _runtimeState.value = _runtimeState.value.copy(
            phase = stateMachine.phase,
            activeRideId = rideId,
            liveDistanceMeters = ride.distanceMeters,
            liveMaxAltM = ride.maxAltitudeM,
            candidateMeters = 0.0,
            lastFixLat = lastPt?.lat,
            lastFixLon = lastPt?.lon,
            lastFixTimeMs = lastPt?.timestampMs
        )
    }

    private fun startWatchdogIfNeeded() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = serviceScope.launch {
            while (isActive) {
                delay(60_000L)
                val rId = activeRideId
                if (rId != null && lastMovementTimeMs > 0L) {
                    val idleMs = System.currentTimeMillis() - lastMovementTimeMs
                    if (idleMs >= IDLE_AUTO_FINISH_MS) {
                        sealActiveRideIfNeeded()
                        updateNotification()
                    } else {
                        // Periodically sync any newly snapped camera photos during the ride too!
                        val dao = AppDatabase.get(this@PassiveTrackingService).dao()
                        MediaStorePhotoScanner.scanAndSyncRidePhotos(this@PassiveTrackingService, dao, rId)
                    }
                }
            }
        }
    }

    private fun stopSelfCleanly() {
        watchdogJob?.cancel()
        if (isListenerRegistered) {
            runCatching { locationManager?.removeUpdates(passiveListener) }
            isListenerRegistered = false
        }
        _runtimeState.value = TrackingRuntimeState(isServiceRunning = false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "摩旅顺风车轨迹旁听",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "零额外GPS耗电静默旁听百度/高德导航定位流并自动关联沿途照片"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val st = _runtimeState.value
        val kmStr = String.format("%.1f km", st.liveDistanceMeters / 1000.0)
        val altStr = if (st.liveMaxAltM > 0) " · 最高 ${st.liveMaxAltM.toInt()}m" else ""

        val (title, text) = when (st.phase) {
            RideStateMachine.Phase.IDLE -> "🏍️ MotoTrace 顺风车待机中" to "零耗电监听导航 · 识别摩托速度 (>28km/h) 且满 500m 自动建档"
            RideStateMachine.Phase.CANDIDATE -> "🏍️ 正在识别出行方式..." to "位移 ${st.candidateMeters.toInt()}/500m · 摩托速度特征 ${st.candidateMotoHits}/${st.requiredMotoHits} (过滤单车/步行)"
            RideStateMachine.Phase.RECORDING -> "🟢 正在记录摩旅轨迹 ($kmStr)" to "随手拍原图将自动钉在路线上$altStr"
            RideStateMachine.Phase.PAUSED -> "⏸️ 驻车休整中 ($kmStr)" to "继续骑行自动恢复 · 满40分钟自动封存"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_moto)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (st.activeRideId != null) {
            val finishPi = PendingIntent.getService(
                this,
                1,
                Intent(this, PassiveTrackingService::class.java).setAction(ACTION_FINISH_RIDE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "结束封存", finishPi)
        } else {
            val forceStartPi = PendingIntent.getService(
                this,
                2,
                Intent(this, PassiveTrackingService::class.java).setAction(ACTION_FORCE_START_RIDE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "立即开录", forceStartPi)
        }

        val stopPi = PendingIntent.getService(
            this,
            3,
            Intent(this, PassiveTrackingService::class.java).setAction(ACTION_STOP_SERVICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(0, "关闭监听", stopPi)

        return builder.build()
    }

    override fun onDestroy() {
        if (isListenerRegistered) {
            runCatching { locationManager?.removeUpdates(passiveListener) }
            isListenerRegistered = false
        }
        watchdogJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
