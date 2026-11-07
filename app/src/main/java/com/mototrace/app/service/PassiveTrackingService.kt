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
import com.mototrace.app.data.db.MotoTraceDao
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideStatus
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.DetectedTransport
import com.mototrace.app.domain.MotoHardwareSensorMonitor
import com.mototrace.app.domain.RawFix
import com.mototrace.app.domain.RideContextSignals
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.domain.StateMachineAction
import com.mototrace.app.util.CoordTransform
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
    val activeRideStartMs: Long? = null,
    val liveDistanceMeters: Double = 0.0,
    val liveMaxAltM: Double = 0.0,
    val candidateMeters: Double = 0.0,
    val motoConfidence: Float = 0f,
    val isSelectedHeadsetConnected: Boolean = false,
    val connectedHeadsetName: String? = null,
    val isNavKeepAliveActive: Boolean = false,
    val lastRejectedTransport: DetectedTransport = DetectedTransport.UNKNOWN,
    val lastRejectedAtMs: Long = 0L,
    val lastSpeedKmh: Float = 0f,
    val lastFixLat: Double? = null,
    val lastFixLon: Double? = null,
    val lastFixTimeMs: Long? = null
)

class PassiveTrackingService : Service() {

    companion object {
        const val ACTION_START_LISTENING = "com.mototrace.app.action.START_LISTENING"
        const val ACTION_FORCE_START_RIDE = "com.mototrace.app.action.FORCE_START_RIDE"
        const val ACTION_FINISH_RIDE = "com.mototrace.app.action.FINISH_RIDE"
        const val ACTION_STOP_SERVICE = "com.mototrace.app.action.STOP_SERVICE"

        private const val CHANNEL_ID = "mototrace_passive_channel"
        private const val NOTIFICATION_ID = 3180
        private const val KILL_RECOVERY_WINDOW_MS = 2 * 3600_000L
        private const val WATCHDOG_INTERVAL_MS = 60_000L
        private const val SEED_LOCATION_MAX_AGE_MS = 5 * 60_000L
        private const val PASSIVE_MIN_INTERVAL_MS = 1_500L
        private const val PASSIVE_MIN_DISTANCE_M = 3f
        private const val ACTIVE_BOOST_INTERVAL_MS = 2_500L
        private const val ACTIVE_BOOST_DISTANCE_M = 5f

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
    private lateinit var sensorMonitor: MotoHardwareSensorMonitor
    private var isListenerRegistered = false
    private var registeredWithBoost = false
    private var watchdogJob: Job? = null
    private var activeRideId: Long? = null
    private var activeRideStartMs: Long = 0L
    private var lastMovementTimeMs: Long = 0L
    private var lastCandidateFixMs: Long = 0L

    private val titleFormatter = DateTimeFormatter.ofPattern("MM.dd HH:mm")
        .withZone(ZoneId.systemDefault())

    private val passiveListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleIncomingLocation(location)
        }

        @Deprecated("Required on older Android API 26-28 ROMs")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        sensorMonitor = MotoHardwareSensorMonitor(this)

        val app = application as? MotoTraceApp
        val store = app?.mapConfigStore
        val btHelper = app?.bluetoothHelper

        if (store != null) {
            serviceScope.launch(Dispatchers.Main) {
                store.config.collect { cfg ->
                    btHelper?.refreshActiveState()
                    if (isListenerRegistered && cfg.activeGpsBoost != registeredWithBoost) {
                        runCatching { locationManager?.removeUpdates(passiveListener) }
                        isListenerRegistered = false
                        ensureLocationUpdatesRegistered()
                    }
                    syncContextFieldsToRuntime(System.currentTimeMillis(), allowFgsQuery = false)
                }
            }
        }

        if (btHelper != null) {
            serviceScope.launch {
                btHelper.state.collect {
                    syncContextFieldsToRuntime(System.currentTimeMillis(), allowFgsQuery = false)
                    if (_runtimeState.value.isServiceRunning) {
                        updateNotification()
                    }
                }
            }
        }
    }

    private fun buildContextSignals(nowMs: Long, allowFgsQuery: Boolean): RideContextSignals {
        val app = application as? MotoTraceApp ?: return RideContextSignals.NONE
        val cfg = app.mapConfigStore.config.value

        val bt = if (cfg.enableBluetoothAssist) app.bluetoothHelper.state.value else null
        val nav = if (cfg.enableNavKeepAliveAssist) {
            app.navKeepAliveDetector.snapshot(nowMs, allowFgsQuery = allowFgsQuery)
        } else {
            null
        }

        return RideContextSignals(
            isSelectedHeadsetConnected = bt?.isSelectedHeadsetConnected == true,
            connectedHeadsetName = bt?.connectedDeviceName,
            lastHeadsetDisconnectedAtMs = bt?.lastSelectedDisconnectedAtMs ?: 0L,
            isNavKeepAliveActive = nav?.isNavigationLikelyActive == true,
            isConfirmedMapAppRunning = nav?.isConfirmedMapAppRunning == true
        )
    }

    private fun syncContextFieldsToRuntime(nowMs: Long, allowFgsQuery: Boolean): RideContextSignals {
        val ctx = buildContextSignals(nowMs, allowFgsQuery)
        _runtimeState.value = _runtimeState.value.copy(
            isSelectedHeadsetConnected = ctx.isSelectedHeadsetConnected,
            connectedHeadsetName = ctx.connectedHeadsetName,
            isNavKeepAliveActive = ctx.isNavKeepAliveActive
        )
        return ctx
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
                    syncSensorDutyCycle(System.currentTimeMillis())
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
        syncContextFieldsToRuntime(System.currentTimeMillis(), allowFgsQuery = false)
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
                    PASSIVE_MIN_INTERVAL_MS,
                    PASSIVE_MIN_DISTANCE_M,
                    passiveListener,
                    Looper.getMainLooper()
                )
            }
            val boost = (application as? MotoTraceApp)?.mapConfigStore?.config?.value?.activeGpsBoost == true
            if (boost && lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    ACTIVE_BOOST_INTERVAL_MS,
                    ACTIVE_BOOST_DISTANCE_M,
                    passiveListener,
                    Looper.getMainLooper()
                )
            }
            registeredWithBoost = boost
            isListenerRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun syncSensorDutyCycle(nowMs: Long) {
        val needImu = when (stateMachine.phase) {
            RideStateMachine.Phase.CANDIDATE -> true
            RideStateMachine.Phase.RECORDING ->
                !stateMachine.isManuallyStarted &&
                    (nowMs - activeRideStartMs) in 0..stateMachine.config.activeImuVerifyWindowMs
            else -> false
        }
        sensorMonitor.setSamplingActive(needImu)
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
                activeRideStartMs = unfinished.startTimeMs
                lastMovementTimeMs = unfinished.endTimeMs
                stateMachine.resumeExistingSession(
                    lastPoint = rawLast,
                    currentlyPaused = unfinished.status == RideStatus.PAUSED
                )
                syncSensorDutyCycle(now)
                _runtimeState.value = _runtimeState.value.copy(
                    phase = stateMachine.phase,
                    activeRideId = unfinished.id,
                    activeRideStartMs = unfinished.startTimeMs,
                    liveDistanceMeters = unfinished.distanceMeters,
                    liveMaxAltM = unfinished.maxAltitudeM,
                    lastFixLat = lastPt?.lat,
                    lastFixLon = lastPt?.lon,
                    lastFixTimeMs = lastPt?.timestampMs
                )
                updateNotification()
                return
            } else if (unfinished != null) {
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
            activeRideStartMs = now
            lastMovementTimeMs = now
            syncSensorDutyCycle(now)
            syncRuntimeFromDb(newId)
            updateNotification()
        }
    }

    @SuppressLint("MissingPermission")
    private fun getLastKnownSeedFix(nowMs: Long): RawFix? {
        if (!PermissionCompatHelper.inspect(this).hasFineLocation) return null
        val lm = locationManager ?: return null
        val maxSeedAcc = stateMachine.config.maxAccuracyMeters + 10f
        val loc = listOf(LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider ->
                runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            }
            .filter { (nowMs - it.time) in 0..SEED_LOCATION_MAX_AGE_MS && it.accuracy <= maxSeedAcc }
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
        val nowMs = if (location.time > 0L) location.time else System.currentTimeMillis()
        (application as? MotoTraceApp)?.navKeepAliveDetector?.onPassiveLocationReceived(location.provider, nowMs)

        val raw = RawFix(
            timestampMs = nowMs,
            lat = location.latitude,
            lon = location.longitude,
            altitudeM = if (location.hasAltitude() && location.altitude != 0.0) location.altitude else null,
            speedMps = if (location.hasSpeed()) location.speed else 0f,
            accuracyM = if (location.hasAccuracy()) location.accuracy else 20f
        )

        sensorMonitor.updateCurrentSpeed(raw.speedMps)
        val verdict = sensorMonitor.currentVerdict(nowMs)

        serviceScope.launch {
            val allowFgs = stateMachine.phase == RideStateMachine.Phase.CANDIDATE
            val ctxSignals = syncContextFieldsToRuntime(nowMs, allowFgsQuery = allowFgs)
            val dao = AppDatabase.get(this@PassiveTrackingService).dao()
            val action = stateMachine.onLocationFix(raw, verdict, ctxSignals)
            syncSensorDutyCycle(nowMs)

            when (action) {
                is StateMachineAction.Ignore -> {
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = stateMachine.phase,
                        lastSpeedKmh = raw.speedMps * 3.6f,
                        lastFixLat = raw.lat,
                        lastFixLon = raw.lon,
                        lastFixTimeMs = raw.timestampMs
                    )
                }

                is StateMachineAction.RejectedNonMoto -> {
                    sensorMonitor.clearHistory()
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = stateMachine.phase,
                        candidateMeters = 0.0,
                        motoConfidence = 0f,
                        lastRejectedTransport = action.detected,
                        lastRejectedAtMs = nowMs,
                        lastSpeedKmh = action.speedKmh,
                        lastFixLat = raw.lat,
                        lastFixLon = raw.lon,
                        lastFixTimeMs = raw.timestampMs
                    )
                    updateNotification()
                }

                is StateMachineAction.BufferingCandidate -> {
                    lastCandidateFixMs = nowMs
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = stateMachine.phase,
                        candidateMeters = action.displacementMeters,
                        motoConfidence = action.motoConfidence,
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
                    activeRideStartMs = startMs
                    lastMovementTimeMs = action.initialPoints.last().timestampMs
                    syncSensorDutyCycle(nowMs)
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
                    syncSensorDutyCycle(nowMs)
                    updateNotification()
                }

                is StateMachineAction.AbortFalsePositiveRide -> {
                    val rId = activeRideId
                    activeRideId = null
                    activeRideStartMs = 0L
                    sensorMonitor.clearHistory()
                    if (rId != null) {
                        dao.deleteRide(rId)
                    }
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = RideStateMachine.Phase.IDLE,
                        activeRideId = null,
                        activeRideStartMs = null,
                        liveDistanceMeters = 0.0,
                        liveMaxAltM = 0.0,
                        candidateMeters = 0.0,
                        motoConfidence = 0f,
                        lastRejectedTransport = action.detected,
                        lastRejectedAtMs = nowMs
                    )
                    syncSensorDutyCycle(nowMs)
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
                totalDist += CoordTransform.haversineMeters(
                    points[i - 1].lat, points[i - 1].lon, p.lat, p.lon
                )
            }
            p.altitudeM?.let { if (it > maxAlt) maxAlt = it }
            if (p.speedMps > maxSpd) maxSpd = p.speedMps
        }

        val endMs = points.lastOrNull()?.timestampMs ?: startMs
        val defaultTitle = getString(
            R.string.default_ride_title_fmt,
            titleFormatter.format(Instant.ofEpochMilli(startMs))
        )
        val rideId = dao.insertRide(
            RideEntity(
                title = defaultTitle,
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
        dao: MotoTraceDao,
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
        activeRideStartMs = 0L
        stateMachine.resetToIdle()
        _runtimeState.value = _runtimeState.value.copy(
            phase = RideStateMachine.Phase.IDLE,
            activeRideId = null,
            activeRideStartMs = null,
            liveDistanceMeters = 0.0,
            liveMaxAltM = 0.0,
            candidateMeters = 0.0,
            motoConfidence = 0f
        )
    }

    private suspend fun syncRuntimeFromDb(rideId: Long) {
        val dao = AppDatabase.get(this).dao()
        val ride = dao.getRideById(rideId) ?: return
        val lastPt = dao.getLatestPointForRide(rideId)
        _runtimeState.value = _runtimeState.value.copy(
            phase = stateMachine.phase,
            activeRideId = rideId,
            activeRideStartMs = ride.startTimeMs,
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
                delay(WATCHDOG_INTERVAL_MS)
                val now = System.currentTimeMillis()
                val ctx = syncContextFieldsToRuntime(now, allowFgsQuery = false)

                if (stateMachine.phase == RideStateMachine.Phase.CANDIDATE &&
                    lastCandidateFixMs > 0L &&
                    (now - lastCandidateFixMs) > stateMachine.config.candidateStaleWatchdogMs
                ) {
                    stateMachine.resetToIdle()
                    sensorMonitor.setSamplingActive(false)
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = RideStateMachine.Phase.IDLE,
                        candidateMeters = 0.0,
                        motoConfidence = 0f
                    )
                    updateNotification()
                } else {
                    syncSensorDutyCycle(now)
                }

                val rId = activeRideId
                if (rId != null && lastMovementTimeMs > 0L) {
                    val idleMs = now - lastMovementTimeMs
                    val finishTimeout = stateMachine.resolveIdleFinishTimeoutMs(lastMovementTimeMs, ctx)

                    if (idleMs >= finishTimeout) {
                        sealActiveRideIfNeeded()
                        syncSensorDutyCycle(now)
                        updateNotification()
                    } else {
                        val dao = AppDatabase.get(this@PassiveTrackingService).dao()
                        MediaStorePhotoScanner.scanAndSyncRidePhotos(this@PassiveTrackingService, dao, rId)
                    }
                }
            }
        }
    }

    private fun stopSelfCleanly() {
        watchdogJob?.cancel()
        sensorMonitor.setSamplingActive(false)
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
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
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
        val km = st.liveDistanceMeters / 1000.0
        val btTag = if (st.isSelectedHeadsetConnected) getString(R.string.notif_bt_connected_suffix) else ""

        val (title, text) = when (st.phase) {
            RideStateMachine.Phase.IDLE ->
                getString(R.string.notif_idle_title) to getString(R.string.notif_idle_text, btTag)
            RideStateMachine.Phase.CANDIDATE ->
                getString(R.string.notif_candidate_title) to getString(R.string.notif_candidate_text, st.candidateMeters.toInt(), btTag)
            RideStateMachine.Phase.RECORDING ->
                getString(R.string.notif_recording_title, km) to getString(R.string.notif_recording_text, btTag)
            RideStateMachine.Phase.PAUSED ->
                getString(R.string.notif_paused_title, km) to getString(R.string.notif_paused_text)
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
            builder.addAction(0, getString(R.string.notif_action_finish), finishPi)
        } else {
            val forceStartPi = PendingIntent.getService(
                this,
                2,
                Intent(this, PassiveTrackingService::class.java).setAction(ACTION_FORCE_START_RIDE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.notif_action_manual_start), forceStartPi)
        }

        val stopPi = PendingIntent.getService(
            this,
            3,
            Intent(this, PassiveTrackingService::class.java).setAction(ACTION_STOP_SERVICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(0, getString(R.string.notif_action_stop), stopPi)

        return builder.build()
    }

    override fun onDestroy() {
        sensorMonitor.setSamplingActive(false)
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
