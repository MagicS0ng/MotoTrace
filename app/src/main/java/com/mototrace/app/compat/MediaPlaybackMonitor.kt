package com.mototrace.app.compat

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mototrace.app.domain.NowPlayingTrack
import com.mototrace.app.service.MotoMediaNotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Protocol-driven, duty-cycled system media metadata monitor:
 * - Primary: Android framework MediaSessionManager + MediaController callbacks, filtering non-music
 *   sessions strictly via standard AudioAttributes usage types, TelecomManager default dialer role,
 *   and dynamic map package discovery — zero hardcoded third-party app or OEM package lists.
 * - Fallback: Standard AOSP `com.android.music.*` playback broadcasts.
 * - Zero standby drain: Listeners and receivers are ONLY registered while a ride is in CANDIDATE or RECORDING.
 */
class MediaPlaybackMonitor(
    context: Context,
    private val navDetector: NavigationKeepAliveDetector
) {
    companion object {
        private val AOSP_MUSIC_BROADCAST_ACTIONS = listOf(
            "com.android.music.metachanged",
            "com.android.music.playstatechanged"
        )

        fun hasMediaSessionPermission(context: Context): Boolean {
            return runCatching {
                NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.packageName)
            }.getOrDefault(false)
        }

        fun openMediaSessionPermissionSettings(context: Context) {
            val component = ComponentName(context, MotoMediaNotificationListenerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val detailIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                    putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(detailIntent) }.isSuccess) {
                    return
                }
            }
            val listIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(listIntent) }
        }
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionManager = appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val telecomManager = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
    private val listenerComponent = ComponentName(appContext, MotoMediaNotificationListenerService::class.java)

    @Volatile
    private var monitoringRequested = false
    @Volatile
    private var sessionListenerRegistered = false
    private var broadcastRegistered = false
    private val activeControllers = linkedMapOf<MediaController, MediaController.Callback>()
    @Volatile
    private var controllerSnapshot: List<MediaController> = emptyList()
    @Volatile
    private var fallbackBroadcastTrack: NowPlayingTrack? = null

    private val _nowPlaying = MutableStateFlow<NowPlayingTrack?>(null)
    val nowPlaying: StateFlow<NowPlayingTrack?> = _nowPlaying.asStateFlow()

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindControllers(controllers.orEmpty())
        evaluateActivePlayback()
    }

    private val legacyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val pkg = intent.`package`.orEmpty()
            if (pkg.isNotEmpty() && shouldIgnorePackage(pkg)) return

            val title = intent.getStringExtra("track")?.trim().orEmpty()
            val artist = intent.getStringExtra("artist")?.trim().orEmpty()
            val album = intent.getStringExtra("album")?.trim().orEmpty()
            val playing = when {
                intent.hasExtra("playing") -> intent.getBooleanExtra("playing", false)
                intent.hasExtra("playstate") -> intent.getBooleanExtra("playstate", false)
                else -> title.isNotEmpty()
            }
            val duration = intent.getLongExtra("length", 0L).coerceAtLeast(0L)
            val position = intent.getLongExtra("position", -1L)

            fallbackBroadcastTrack = if (playing && title.isNotEmpty()) {
                NowPlayingTrack(
                    title = title,
                    artist = artist,
                    album = album,
                    sourcePackage = pkg,
                    isPlaying = true,
                    durationMs = duration,
                    positionMs = position
                )
            } else {
                null
            }
            evaluateActivePlayback()
        }
    }

    fun setMonitoringActive(active: Boolean) {
        mainHandler.post {
            if (monitoringRequested == active) {
                if (active && !sessionListenerRegistered && hasMediaSessionPermission(appContext)) {
                    registerSessionListenerSafely()
                }
                return@post
            }
            monitoringRequested = active
            if (active) {
                registerBroadcastFallbackSafely()
                registerSessionListenerSafely()
                evaluateActivePlayback()
            } else {
                unregisterAllSafely()
                fallbackBroadcastTrack = null
                _nowPlaying.value = null
            }
        }
    }

    fun onListenerServiceConnected() {
        mainHandler.post {
            if (monitoringRequested) {
                registerSessionListenerSafely()
                evaluateActivePlayback()
            }
        }
    }

    /**
     * Computes a fresh snapshot (including interpolated live playback position for loop detection)
     * during active GNSS ticks.
     */
    fun snapshotNowPlaying(): NowPlayingTrack? {
        if (!monitoringRequested) return null
        if (sessionListenerRegistered) {
            resolvePlayingFromControllers()?.let {
                _nowPlaying.value = it
                return it
            }
            _nowPlaying.value = null
            return null
        }
        return fallbackBroadcastTrack.also { _nowPlaying.value = it }
    }

    private fun registerSessionListenerSafely() {
        if (sessionListenerRegistered || !hasMediaSessionPermission(appContext)) return
        val sm = sessionManager ?: return
        runCatching {
            sm.addOnActiveSessionsChangedListener(sessionsChangedListener, listenerComponent, mainHandler)
            sessionListenerRegistered = true
            val current = sm.getActiveSessions(listenerComponent)
            bindControllers(current)
        }
    }

    private fun registerBroadcastFallbackSafely() {
        if (broadcastRegistered) return
        val filter = IntentFilter().apply {
            AOSP_MUSIC_BROADCAST_ACTIONS.forEach { addAction(it) }
        }
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                legacyReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            broadcastRegistered = true
        }
    }

    private fun unregisterAllSafely() {
        clearBoundControllers()
        if (sessionListenerRegistered) {
            runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener) }
            sessionListenerRegistered = false
        }
        if (broadcastRegistered) {
            runCatching { appContext.unregisterReceiver(legacyReceiver) }
            broadcastRegistered = false
        }
    }

    private fun bindControllers(controllers: List<MediaController>) {
        clearBoundControllers()
        for (controller in controllers) {
            if (shouldIgnorePackage(controller.packageName)) continue
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    evaluateActivePlayback()
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    evaluateActivePlayback()
                }

                override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) {
                    evaluateActivePlayback()
                }

                override fun onSessionDestroyed() {
                    evaluateActivePlayback()
                }
            }
            runCatching {
                controller.registerCallback(cb, mainHandler)
                activeControllers[controller] = cb
            }
        }
        controllerSnapshot = activeControllers.keys.toList()
    }

    private fun clearBoundControllers() {
        for ((controller, cb) in activeControllers) {
            runCatching { controller.unregisterCallback(cb) }
        }
        activeControllers.clear()
        controllerSnapshot = emptyList()
    }

    private fun evaluateActivePlayback() {
        if (!monitoringRequested) {
            _nowPlaying.value = null
            return
        }
        if (sessionListenerRegistered) {
            _nowPlaying.value = resolvePlayingFromControllers()
        } else {
            _nowPlaying.value = fallbackBroadcastTrack
        }
    }

    private fun resolvePlayingFromControllers(): NowPlayingTrack? {
        val controllers = runCatching {
            val cached = controllerSnapshot
            if (cached.isNotEmpty()) {
                cached
            } else {
                sessionManager?.getActiveSessions(listenerComponent).orEmpty()
            }
        }.getOrDefault(emptyList())

        for (controller in controllers) {
            val pkg = controller.packageName.orEmpty()
            if (shouldIgnorePackage(pkg)) continue
            if (!isMusicAudioUsage(controller)) continue

            val state = runCatching { controller.playbackState }.getOrNull() ?: continue
            if (state.state != PlaybackState.STATE_PLAYING) continue

            val meta = runCatching { controller.metadata }.getOrNull() ?: continue
            val title = (meta.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))
                ?.trim().orEmpty()
            if (title.isEmpty()) continue

            val artist = (meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: meta.getString(MediaMetadata.METADATA_KEY_AUTHOR)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))
                ?.trim().orEmpty()

            val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
            val durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
            val livePosMs = computeLivePositionMs(state)

            val candidate = NowPlayingTrack(
                title = title,
                artist = artist,
                album = album,
                sourcePackage = pkg,
                isPlaying = true,
                durationMs = durationMs,
                positionMs = livePosMs
            )
            if (candidate.isValidMusicCandidate()) {
                return candidate
            }
        }
        return null
    }

    /**
     * Strictly accepts sessions whose standard Android AudioAttributes indicate media playback,
     * rejecting voice calls, ringtones, alarms, notifications, accessibility TTS, and navigation guidance.
     */
    private fun isMusicAudioUsage(controller: MediaController): Boolean {
        val usage = runCatching { controller.playbackInfo?.audioAttributes?.usage }.getOrNull()
            ?: return true
        return usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_UNKNOWN
    }

    private fun computeLivePositionMs(state: PlaybackState): Long {
        val basePos = state.position
        if (basePos < 0L) return -1L
        val updateTime = state.lastPositionUpdateTime
        if (updateTime <= 0L) return basePos
        val deltaElapsed = (SystemClock.elapsedRealtime() - updateTime).coerceAtLeast(0L)
        val speed = if (state.playbackSpeed > 0f) state.playbackSpeed else 1f
        return basePos + (deltaElapsed * speed).toLong()
    }

    private fun shouldIgnorePackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (pkg == appContext.packageName || pkg == "android") {
            return true
        }
        val defaultDialer = runCatching { telecomManager?.defaultDialerPackage }.getOrNull()
        if (!defaultDialer.isNullOrBlank() && pkg == defaultDialer) {
            return true
        }
        return navDetector.isKnownMapPackage(pkg)
    }
}
