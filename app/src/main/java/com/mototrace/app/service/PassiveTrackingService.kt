package com.mototrace.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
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
import androidx.core.app.ServiceCompat
import com.mototrace.app.MotoTraceApp
import com.mototrace.app.R
import com.mototrace.app.compat.DiagnosticLogManager
import com.mototrace.app.compat.LiveNotificationHelper
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.data.MediaStorePhotoScanner
import com.mototrace.app.data.db.AppDatabase
import com.mototrace.app.data.db.MotoTraceDao
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideMusicSegmentEntity
import com.mototrace.app.data.db.RideStatus
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.DetectedTransport
import com.mototrace.app.domain.MotoHardwareSensorMonitor
import com.mototrace.app.domain.RawFix
import com.mototrace.app.domain.RideContextSignals
import com.mototrace.app.domain.RideSoundtrackSession
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.domain.SoundtrackStore
import com.mototrace.app.domain.StateMachineAction
import com.mototrace.app.util.CoordTransform
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class TrackingRuntimeState(
    val isServiceRunning: Boolean = false,
    val phase: RideStateMachine.Phase = RideStateMachine.Phase.IDLE,
    val activeRideId: Long? = null,
    val activeRideStartMs: Long? = null,
    val liveDistanceMeters: Double = 0.0,
    val liveMaxAltM: Double = 0.0,
    val candidateMeters: Double = 0.0,
    val motoConfidence: Float = 0f,
    val isBluetoothExclusiveMode: Boolean = false,
    val hasConfiguredHeadsets: Boolean = false,
    val isSelectedHeadsetConnected: Boolean = false,
    val connectedHeadsetName: String? = null,
    val isNavKeepAliveActive: Boolean = false,
    val lastRejectedTransport: DetectedTransport = DetectedTransport.UNKNOWN,
    val lastRejectedAtMs: Long = 0L,
    val lastSpeedKmh: Float = 0f,
    val lastFixLat: Double? = null,
    val lastFixLon: Double? = null,
    val lastFixTimeMs: Long? = null,
    val currentPlayingSong: String? = null
)

class PassiveTrackingService : Service() {

    companion object {
        const val ACTION_START_LISTENING = "com.mototrace.app.action.START_LISTENING"
        const val ACTION_FORCE_START_RIDE = "com.mototrace.app.action.FORCE_START_RIDE"
        const val ACTION_PAUSE_RIDE = "com.mototrace.app.action.PAUSE_RIDE"
        const val ACTION_RESUME_RIDE = "com.mototrace.app.action.RESUME_RIDE"
        const val ACTION_FINISH_RIDE = "com.mototrace.app.action.FINISH_RIDE"
        const val ACTION_STOP_SERVICE = "com.mototrace.app.action.STOP_SERVICE"

        private const val STANDBY_NOTIFICATION_ID = 3180
        private const val LIVE_RIDE_NOTIFICATION_ID = 3181
        private const val KILL_RECOVERY_WINDOW_MS = 2 * 3600_000L
        private const val WATCHDOG_INTERVAL_MS = 60_000L
        private const val MEDIA_TICK_INTERVAL_MS = 10_000L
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

        fun pauseCurrentRide(context: Context) {
            val intent = Intent(context, PassiveTrackingService::class.java).apply {
                action = ACTION_PAUSE_RIDE
            }
            context.startService(intent)
        }

        fun resumeCurrentRide(context: Context) {
            val intent = Intent(context, PassiveTrackingService::class.java).apply {
                action = ACTION_RESUME_RIDE
            }
            context.startService(intent)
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

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val stateMachine = RideStateMachine()
    private val soundtrackSession = RideSoundtrackSession()
    private var locationManager: LocationManager? = null
    private lateinit var sensorMonitor: MotoHardwareSensorMonitor
    private var isListenerRegistered = false
    private var registeredWithBoost = false
    private var watchdogJob: Job? = null
    private var mediaTickJob: Job? = null
    private var activeRideId: Long? = null
    private var lastMovementTimeMs: Long = 0L
    private var lastCandidateFixMs: Long = 0L
    private var lastIgnoreLogMs: Long = 0L
    private var lastIgnoreReason: String = ""
    private var lastAppendLogMs: Long = 0L
    private var lastLoggedConfigSig: String = ""
    @Volatile
    private var currentForegroundNotifId: Int = STANDBY_NOTIFICATION_ID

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
        val mediaMonitor = app?.mediaPlaybackMonitor

        if (store != null) {
            serviceScope.launch(Dispatchers.Main) {
                store.config.collect { cfg ->
                    val sig = "btExcl=${cfg.enableBluetoothAssist},sel=${cfg.selectedHeadsetKeys.size},nav=${cfg.enableNavKeepAliveAssist},gpsBoost=${cfg.activeGpsBoost}"
                    if (sig != lastLoggedConfigSig) {
                        lastLoggedConfigSig = sig
                        DiagnosticLogManager.log("CFG", "Preferences applied: $sig")
                    }
                    btHelper?.refreshActiveState()
                    val now = System.currentTimeMillis()
                    val ctx = syncContextFieldsToRuntime(now, allowFgsQuery = false)
                    abortCandidateIfBlockedByExclusiveBt(ctx)
                    refreshLocationRegistrationIfNeeded()
                    syncSensorDutyCycle(now, ctx)
                    if (_runtimeState.value.isServiceRunning) {
                        updateNotification()
                    }
                }
            }
        }

        if (btHelper != null) {
            serviceScope.launch(Dispatchers.Main) {
                btHelper.state.collect {
                    val now = System.currentTimeMillis()
                    val ctx = syncContextFieldsToRuntime(now, allowFgsQuery = false)
                    abortCandidateIfBlockedByExclusiveBt(ctx)
                    refreshLocationRegistrationIfNeeded()
                    syncSensorDutyCycle(now, ctx)
                    if (_runtimeState.value.isServiceRunning) {
                        updateNotification()
                    }
                }
            }
        }

        if (mediaMonitor != null) {
            serviceScope.launch {
                mediaMonitor.nowPlaying.collect {
                    val dao = AppDatabase.get(this@PassiveTrackingService).dao()
                    tickSoundtrack(System.currentTimeMillis(), dao)
                }
            }
        }
    }

    private fun abortCandidateIfBlockedByExclusiveBt(ctx: RideContextSignals) {
        if (ctx.isBluetoothExclusiveMode &&
            !ctx.isSelectedHeadsetConnected &&
            stateMachine.phase == RideStateMachine.Phase.CANDIDATE
        ) {
            DiagnosticLogManager.log(
                "RIDE",
                "Aborted CANDIDATE -> IDLE because exclusive Bluetooth headset disconnected"
            )
            stateMachine.resetToIdle()
            soundtrackSession.reset()
            _runtimeState.value = _runtimeState.value.copy(
                phase = RideStateMachine.Phase.IDLE,
                candidateMeters = 0.0,
                motoConfidence = 0f,
                currentPlayingSong = null
            )
        }
    }

    private fun shouldRequestActiveGnss(): Boolean {
        val app = application as? MotoTraceApp ?: return false
        val cfg = app.mapConfigStore.config.value
        val btConnected = cfg.enableBluetoothAssist &&
            app.bluetoothHelper.state.value.isSelectedHeadsetConnected
        return if (cfg.enableBluetoothAssist) {
            // In exclusive Bluetooth mode: zero active GNSS wakeups when headset is disconnected
            // and no ride is active; automatically lock GNSS once selected headset connects or a ride is active.
            btConnected || activeRideId != null
        } else {
            cfg.activeGpsBoost
        }
    }

    private fun refreshLocationRegistrationIfNeeded() {
        val wantBoost = shouldRequestActiveGnss()
        if (isListenerRegistered && wantBoost != registeredWithBoost) {
            runCatching { locationManager?.removeUpdates(passiveListener) }
            isListenerRegistered = false
            ensureLocationUpdatesRegistered()
        }
    }

    private fun buildContextSignals(nowMs: Long, allowFgsQuery: Boolean): RideContextSignals {
        val app = application as? MotoTraceApp ?: return RideContextSignals.NONE
        val cfg = app.mapConfigStore.config.value
        val btExclusive = cfg.enableBluetoothAssist

        val bt = if (btExclusive) app.bluetoothHelper.state.value else null
        // When Bluetooth exclusive mode is enabled, ALL other passive detections are muted.
        val nav = if (!btExclusive && cfg.enableNavKeepAliveAssist) {
            app.navKeepAliveDetector.snapshot(nowMs, allowFgsQuery = allowFgsQuery)
        } else {
            null
        }

        return RideContextSignals(
            isBluetoothExclusiveMode = btExclusive,
            hasSelectedHeadsetConfigured = cfg.selectedHeadsetKeys.isNotEmpty(),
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
            isBluetoothExclusiveMode = ctx.isBluetoothExclusiveMode,
            hasConfiguredHeadsets = ctx.hasSelectedHeadsetConfigured,
            isSelectedHeadsetConnected = ctx.isSelectedHeadsetConnected,
            connectedHeadsetName = ctx.connectedHeadsetName,
            isNavKeepAliveActive = ctx.isNavKeepAliveActive
        )
        return ctx
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DiagnosticLogManager.log("SVC", "onStartCommand action=${intent?.action ?: "START_STANDBY"}")
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                serviceScope.launch {
                    sealActiveRideIfNeeded()
                    stopSelfCleanly()
                }
                return START_NOT_STICKY
            }
            ACTION_PAUSE_RIDE -> {
                serviceScope.launch {
                    val now = System.currentTimeMillis()
                    val rId = activeRideId
                    if (rId != null && stateMachine.forceManualPause(now)) {
                        val dao = AppDatabase.get(this@PassiveTrackingService).dao()
                        dao.getRideById(rId)?.let { ride ->
                            dao.updateRide(ride.copy(status = RideStatus.PAUSED, endTimeMs = now))
                        }
                        val ctx = syncContextFieldsToRuntime(now, allowFgsQuery = false)
                        syncSensorDutyCycle(now, ctx)
                        tickSoundtrack(now, dao)
                        syncRuntimeFromDb(rId)
                        updateNotification()
                    }
                }
                return START_STICKY
            }
            ACTION_RESUME_RIDE -> {
                serviceScope.launch {
                    val now = System.currentTimeMillis()
                    val rId = activeRideId
                    if (rId != null && stateMachine.forceManualResume(now)) {
                        val dao = AppDatabase.get(this@PassiveTrackingService).dao()
                        dao.getRideById(rId)?.let { ride ->
                            dao.updateRide(ride.copy(status = RideStatus.RECORDING, endTimeMs = now))
                        }
                        lastMovementTimeMs = now
                        val ctx = syncContextFieldsToRuntime(now, allowFgsQuery = false)
                        syncSensorDutyCycle(now, ctx)
                        tickSoundtrack(now, dao)
                        syncRuntimeFromDb(rId)
                        updateNotification()
                    }
                }
                return START_STICKY
            }
            ACTION_FINISH_RIDE -> {
                serviceScope.launch {
                    val now = System.currentTimeMillis()
                    sealActiveRideIfNeeded()
                    val ctx = syncContextFieldsToRuntime(now, allowFgsQuery = false)
                    withContext(Dispatchers.Main) { refreshLocationRegistrationIfNeeded() }
                    syncSensorDutyCycle(now, ctx)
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

    private fun resolveNotificationId(state: TrackingRuntimeState): Int {
        return if (LiveNotificationHelper.buildSpec(state, this).shouldPromote) {
            LIVE_RIDE_NOTIFICATION_ID
        } else {
            STANDBY_NOTIFICATION_ID
        }
    }

    private fun resolveForegroundServiceType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }
    }

    private fun promoteToForeground() {
        syncContextFieldsToRuntime(System.currentTimeMillis(), allowFgsQuery = false)
        val state = _runtimeState.value
        val targetId = resolveNotificationId(state)
        val notification = LiveNotificationHelper.buildForegroundNotification(this, state)
        ServiceCompat.startForeground(this, targetId, notification, resolveForegroundServiceType())
        currentForegroundNotifId = targetId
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
            val boost = shouldRequestActiveGnss()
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
            DiagnosticLogManager.log(
                "GNSS",
                "Registered location listeners (passive=true, activeGpsBoost=$boost)"
            )
        } catch (e: Exception) {
            DiagnosticLogManager.log("GNSS", "Location registration failed: ${e.javaClass.simpleName}")
        }
    }

    private fun syncSensorDutyCycle(nowMs: Long, ctx: RideContextSignals) {
        val needImu = stateMachine.shouldSampleImuAt(nowMs, ctx)
        sensorMonitor.setSamplingActive(needImu)
        syncMediaDutyCycle()
    }

    private fun isMediaCapturePhaseActive(): Boolean {
        val cfg = (application as? MotoTraceApp)?.mapConfigStore?.config?.value ?: return false
        return cfg.enableMusicMemory && (
            stateMachine.phase == RideStateMachine.Phase.CANDIDATE ||
                stateMachine.phase == RideStateMachine.Phase.RECORDING
            )
    }

    private fun syncMediaDutyCycle() {
        val needMedia = isMediaCapturePhaseActive()
        (application as? MotoTraceApp)?.mediaPlaybackMonitor?.setMonitoringActive(needMedia)
        if (needMedia) {
            if (mediaTickJob?.isActive != true) {
                mediaTickJob = serviceScope.launch {
                    while (isActive && isMediaCapturePhaseActive()) {
                        delay(MEDIA_TICK_INTERVAL_MS)
                        val dao = AppDatabase.get(this@PassiveTrackingService).dao()
                        tickSoundtrack(System.currentTimeMillis(), dao)
                    }
                }
            }
        } else {
            mediaTickJob?.cancel()
            mediaTickJob = null
        }
    }

    private fun daoSoundtrackStore(dao: MotoTraceDao): SoundtrackStore = object : SoundtrackStore {
        override suspend fun insertSegment(segment: RideMusicSegmentEntity): Long =
            dao.insertMusicSegment(segment)

        override suspend fun updateSegment(segment: RideMusicSegmentEntity) =
            dao.updateMusicSegment(segment)
    }

    private suspend fun tickSoundtrack(nowMs: Long, dao: MotoTraceDao) {
        val mediaActive = isMediaCapturePhaseActive()
        val nowPlaying = if (mediaActive) {
            (application as? MotoTraceApp)?.mediaPlaybackMonitor?.snapshotNowPlaying()
        } else {
            null
        }
        soundtrackSession.onPlaybackOrTick(
            nowMs = nowMs,
            nowPlaying = nowPlaying,
            isTrackingPhaseActive = mediaActive,
            store = daoSoundtrackStore(dao)
        )
        val liveLabel = soundtrackSession.currentPlayingLabel
        if (_runtimeState.value.currentPlayingSong != liveLabel) {
            _runtimeState.value = _runtimeState.value.copy(currentPlayingSong = liveLabel)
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
                rawLast?.let { soundtrackSession.updateLocationAnchor(it) }
                soundtrackSession.resumeExistingRide(
                    rideId = unfinished.id,
                    latestSegmentInDb = dao.getLatestMusicSegmentForRide(unfinished.id)
                )
                val ctx = syncContextFieldsToRuntime(now, allowFgsQuery = false)
                withContext(Dispatchers.Main) { refreshLocationRegistrationIfNeeded() }
                syncSensorDutyCycle(now, ctx)
                tickSoundtrack(now, dao)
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
            lastMovementTimeMs = now
            soundtrackSession.bindToActiveRide(newId, seeds, daoSoundtrackStore(dao))
            val ctx = syncContextFieldsToRuntime(now, allowFgsQuery = false)
            withContext(Dispatchers.Main) { refreshLocationRegistrationIfNeeded() }
            syncSensorDutyCycle(now, ctx)
            tickSoundtrack(now, dao)
            syncRuntimeFromDb(newId)
            updateNotification()
        }
    }

    @SuppressLint("MissingPermission")
    private fun getLastKnownSeedFix(nowMs: Long): RawFix? {
        if (!PermissionCompatHelper.inspect(this).hasFineLocation) return null
        val lm = locationManager ?: return null
        val maxSeedAcc = stateMachine.config.maxAccuracyMeters + 10f
        val loc = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        )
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
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else 15f,
            hasHardwareSpeed = loc.hasSpeed()
        )
    }

    private fun handleIncomingLocation(location: Location) {
        val nowMs = if (location.time > 0L) location.time else System.currentTimeMillis()
        val app = application as? MotoTraceApp
        val btExclusive = app?.mapConfigStore?.config?.value?.enableBluetoothAssist == true

        // Only feed passive pulse detector when neither Bluetooth exclusive mode nor self-GPS boost is active
        if (!btExclusive && !registeredWithBoost) {
            app?.navKeepAliveDetector?.onPassiveLocationReceived(location.provider, nowMs)
        }

        val raw = RawFix(
            timestampMs = nowMs,
            lat = location.latitude,
            lon = location.longitude,
            altitudeM = if (location.hasAltitude() && location.altitude != 0.0) location.altitude else null,
            speedMps = if (location.hasSpeed()) location.speed else 0f,
            accuracyM = if (location.hasAccuracy()) location.accuracy else 20f,
            hasHardwareSpeed = location.hasSpeed()
        )

        val effectiveSpeedMps = stateMachine.computeEffectiveSpeedMps(raw)
        sensorMonitor.updateCurrentSpeed(effectiveSpeedMps)
        val verdict = sensorMonitor.currentVerdict(nowMs)

        serviceScope.launch {
            soundtrackSession.updateLocationAnchor(raw)
            val allowFgs = !btExclusive && stateMachine.phase == RideStateMachine.Phase.CANDIDATE
            val ctxSignals = syncContextFieldsToRuntime(nowMs, allowFgsQuery = allowFgs)
            val dao = AppDatabase.get(this@PassiveTrackingService).dao()
            val action = stateMachine.onLocationFix(raw, verdict, ctxSignals)
            syncSensorDutyCycle(nowMs, ctxSignals)
            val fixDesc = String.format(
                Locale.US,
                "prov=%s acc=%.1fm rawSpd=%.1fm/s effSpd=%.1fm/s hwSpd=%b btExcl=%b btConn=%b nav=%b imu=%s(%.2f,n=%d)",
                location.provider ?: "?",
                raw.accuracyM,
                raw.speedMps,
                effectiveSpeedMps,
                raw.hasHardwareSpeed,
                ctxSignals.isBluetoothExclusiveMode,
                ctxSignals.isSelectedHeadsetConnected,
                ctxSignals.isNavKeepAliveActive,
                verdict.transport,
                verdict.motoConfidence,
                verdict.evaluatedWindows
            )

            when (action) {
                is StateMachineAction.Ignore -> {
                    val reason = when {
                        ctxSignals.isBluetoothExclusiveMode && !ctxSignals.isSelectedHeadsetConnected ->
                            "btExclusiveGated"
                        raw.accuracyM > stateMachine.config.maxAccuracyMeters ->
                            "poorAccuracy"
                        else ->
                            "idleOrSubThreshold(${stateMachine.phase})"
                    }
                    if (reason != lastIgnoreReason || (nowMs - lastIgnoreLogMs) >= 30_000L) {
                        lastIgnoreReason = reason
                        lastIgnoreLogMs = nowMs
                        DiagnosticLogManager.log("RIDE", "Ignore[$reason] $fixDesc", nowMs)
                    }
                    tickSoundtrack(nowMs, dao)
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = stateMachine.phase,
                        lastSpeedKmh = effectiveSpeedMps * 3.6f,
                        lastFixLat = raw.lat,
                        lastFixLon = raw.lon,
                        lastFixTimeMs = raw.timestampMs
                    )
                }

                is StateMachineAction.RejectedNonMoto -> {
                    DiagnosticLogManager.log(
                        "RIDE",
                        "RejectedNonMoto(${action.detected}, ${String.format(Locale.US, "%.1f", action.speedKmh)}km/h) $fixDesc",
                        nowMs
                    )
                    // Preserve rolling car/passenger IMU windows across cooldowns so ride-hailing
                    // trips never get a wiped clean slate every few minutes!
                    if (action.detected == DetectedTransport.HIGH_SPEED_RAIL) {
                        sensorMonitor.clearHistory()
                    }
                    soundtrackSession.reset()
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = stateMachine.phase,
                        candidateMeters = 0.0,
                        motoConfidence = 0f,
                        lastRejectedTransport = action.detected,
                        lastRejectedAtMs = nowMs,
                        lastSpeedKmh = action.speedKmh,
                        lastFixLat = raw.lat,
                        lastFixLon = raw.lon,
                        lastFixTimeMs = raw.timestampMs,
                        currentPlayingSong = null
                    )
                    updateNotification()
                }

                is StateMachineAction.BufferingCandidate -> {
                    DiagnosticLogManager.log(
                        "RIDE",
                        String.format(
                            Locale.US,
                            "Candidate pts=%d dist=%.0fm hits=%d/%d fusedConf=%.2f | %s",
                            action.bufferedCount,
                            action.displacementMeters,
                            action.motoSpeedHits,
                            action.requiredMotoHits,
                            action.motoConfidence,
                            fixDesc
                        ),
                        nowMs
                    )
                    lastCandidateFixMs = nowMs
                    tickSoundtrack(nowMs, dao)
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = stateMachine.phase,
                        candidateMeters = action.displacementMeters,
                        motoConfidence = action.motoConfidence,
                        lastSpeedKmh = effectiveSpeedMps * 3.6f,
                        lastFixLat = raw.lat,
                        lastFixLon = raw.lon,
                        lastFixTimeMs = raw.timestampMs
                    )
                    updateNotification()
                }

                is StateMachineAction.StartRideWithBackfill -> {
                    val startMs = action.initialPoints.first().timestampMs
                    val newId = createNewRideInDb(startMs, action.initialPoints)
                    DiagnosticLogManager.log(
                        "RIDE",
                        "START_RIDE rideId=$newId backfilledPts=${action.initialPoints.size} | $fixDesc",
                        nowMs
                    )
                    activeRideId = newId
                    lastMovementTimeMs = action.initialPoints.last().timestampMs
                    soundtrackSession.bindToActiveRide(newId, action.initialPoints, daoSoundtrackStore(dao))
                    withContext(Dispatchers.Main) { refreshLocationRegistrationIfNeeded() }
                    syncSensorDutyCycle(nowMs, ctxSignals)
                    tickSoundtrack(nowMs, dao)
                    syncRuntimeFromDb(newId)
                    updateNotification()
                }

                is StateMachineAction.AppendPoint -> {
                    val rId = activeRideId ?: return@launch
                    if ((nowMs - lastAppendLogMs) >= 30_000L) {
                        lastAppendLogMs = nowMs
                        DiagnosticLogManager.log(
                            "RIDE",
                            String.format(Locale.US, "AppendPoint rideId=%d +%.0fm | %s", rId, action.deltaMeters, fixDesc),
                            nowMs
                        )
                    }
                    appendPointToDb(dao, rId, action.fix, action.deltaMeters, RideStatus.RECORDING)
                    lastMovementTimeMs = action.fix.timestampMs
                    tickSoundtrack(action.fix.timestampMs, dao)
                    syncRuntimeFromDb(rId)
                    updateNotification()
                }

                is StateMachineAction.EnterPaused -> {
                    val rId = activeRideId ?: return@launch
                    DiagnosticLogManager.log("RIDE", "PAUSED rideId=$rId | $fixDesc", nowMs)
                    dao.getRideById(rId)?.let { ride ->
                        dao.updateRide(ride.copy(status = RideStatus.PAUSED, endTimeMs = action.pausedAtMs))
                    }
                    tickSoundtrack(action.pausedAtMs, dao)
                    syncRuntimeFromDb(rId)
                    updateNotification()
                }

                is StateMachineAction.ResumeAndAppend -> {
                    val rId = activeRideId ?: return@launch
                    DiagnosticLogManager.log(
                        "RIDE",
                        String.format(Locale.US, "RESUMED rideId=%d +%.0fm | %s", rId, action.deltaMeters, fixDesc),
                        nowMs
                    )
                    appendPointToDb(dao, rId, action.fix, action.deltaMeters, RideStatus.RECORDING)
                    lastMovementTimeMs = action.fix.timestampMs
                    tickSoundtrack(action.fix.timestampMs, dao)
                    syncRuntimeFromDb(rId)
                    updateNotification()
                }

                is StateMachineAction.AutoFinishRide -> {
                    DiagnosticLogManager.log("RIDE", "AUTO_FINISH rideId=$activeRideId | $fixDesc", nowMs)
                    sealActiveRideIfNeeded()
                    withContext(Dispatchers.Main) { refreshLocationRegistrationIfNeeded() }
                    syncSensorDutyCycle(nowMs, ctxSignals)
                    updateNotification()
                }

                is StateMachineAction.AbortFalsePositiveRide -> {
                    DiagnosticLogManager.log(
                        "RIDE",
                        "ABORT_FALSE_POSITIVE(${action.detected}) rideId=$activeRideId | $fixDesc",
                        nowMs
                    )
                    val rId = activeRideId
                    activeRideId = null
                    if (action.detected == DetectedTransport.HIGH_SPEED_RAIL) {
                        sensorMonitor.clearHistory()
                    }
                    soundtrackSession.reset()
                    if (rId != null) {
                        dao.deleteRide(rId)
                    }
                    withContext(Dispatchers.Main) { refreshLocationRegistrationIfNeeded() }
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = RideStateMachine.Phase.IDLE,
                        activeRideId = null,
                        activeRideStartMs = null,
                        liveDistanceMeters = 0.0,
                        liveMaxAltM = 0.0,
                        candidateMeters = 0.0,
                        motoConfidence = 0f,
                        lastRejectedTransport = action.detected,
                        lastRejectedAtMs = nowMs,
                        currentPlayingSong = null
                    )
                    syncSensorDutyCycle(nowMs, ctxSignals)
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
        soundtrackSession.sealAndReset(System.currentTimeMillis(), daoSoundtrackStore(dao))
        val ride = dao.getRideById(rId)
        if (ride != null) {
            dao.updateRide(ride.copy(status = RideStatus.FINISHED))
            MediaStorePhotoScanner.scanAndSyncRidePhotos(this, dao, rId)
        }
        activeRideId = null
        sensorMonitor.clearHistory()
        stateMachine.resetToIdle()
        syncMediaDutyCycle()
        _runtimeState.value = _runtimeState.value.copy(
            phase = RideStateMachine.Phase.IDLE,
            activeRideId = null,
            activeRideStartMs = null,
            liveDistanceMeters = 0.0,
            liveMaxAltM = 0.0,
            candidateMeters = 0.0,
            motoConfidence = 0f,
            currentPlayingSong = null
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
                    soundtrackSession.reset()
                    sensorMonitor.setSamplingActive(false)
                    syncMediaDutyCycle()
                    _runtimeState.value = _runtimeState.value.copy(
                        phase = RideStateMachine.Phase.IDLE,
                        candidateMeters = 0.0,
                        motoConfidence = 0f,
                        currentPlayingSong = null
                    )
                    updateNotification()
                } else {
                    syncSensorDutyCycle(now, ctx)
                }

                val rId = activeRideId
                if (rId != null && lastMovementTimeMs > 0L) {
                    val idleMs = now - lastMovementTimeMs
                    val finishTimeout = stateMachine.resolveIdleFinishTimeoutMs(lastMovementTimeMs, ctx)

                    if (idleMs >= finishTimeout) {
                        sealActiveRideIfNeeded()
                        withContext(Dispatchers.Main) { refreshLocationRegistrationIfNeeded() }
                        syncSensorDutyCycle(now, ctx)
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
        mediaTickJob?.cancel()
        sensorMonitor.setSamplingActive(false)
        sensorMonitor.clearHistory()
        (application as? MotoTraceApp)?.mediaPlaybackMonitor?.setMonitoringActive(false)
        if (isListenerRegistered) {
            runCatching { locationManager?.removeUpdates(passiveListener) }
            isListenerRegistered = false
        }
        _runtimeState.value = TrackingRuntimeState(isServiceRunning = false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        LiveNotificationHelper.ensureNotificationChannels(this)
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val state = _runtimeState.value
        val targetId = resolveNotificationId(state)
        val notification = LiveNotificationHelper.buildForegroundNotification(this, state)
        val previousId = currentForegroundNotifId

        if (targetId != previousId) {
            val swapped = runCatching {
                ServiceCompat.startForeground(
                    this,
                    targetId,
                    notification,
                    resolveForegroundServiceType()
                )
                currentForegroundNotifId = targetId
                nm.cancel(previousId)
                true
            }.getOrDefault(false)
            if (!swapped) {
                runCatching { nm.notify(previousId, notification) }
            }
        } else {
            runCatching { nm.notify(targetId, notification) }
        }
    }

    override fun onDestroy() {
        sensorMonitor.setSamplingActive(false)
        (application as? MotoTraceApp)?.mediaPlaybackMonitor?.setMonitoringActive(false)
        if (isListenerRegistered) {
            runCatching { locationManager?.removeUpdates(passiveListener) }
            isListenerRegistered = false
        }
        watchdogJob?.cancel()
        mediaTickJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
