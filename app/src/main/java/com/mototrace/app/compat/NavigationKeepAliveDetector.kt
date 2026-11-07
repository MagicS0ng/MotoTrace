package com.mototrace.app.compat

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NavKeepAliveSnapshot(
    val hasRecentNavVoiceAudio: Boolean = false,
    val hasHighFreqGnssPulse: Boolean = false,
    val activeMapForegroundServicePkg: String? = null
) {
    val isNavigationLikelyActive: Boolean
        get() = hasRecentNavVoiceAudio || activeMapForegroundServicePkg != null || hasHighFreqGnssPulse

    val isConfirmedMapAppRunning: Boolean
        get() = hasRecentNavVoiceAudio || activeMapForegroundServicePkg != null
}

/**
 * Notification-free Map Runtime & Keep-Alive Detector:
 * Works EVEN IF the user completely disables notification permissions for AMap / Baidu Maps!
 *
 * Combines 3 compliant Android OS keep-alive signals:
 * 1. AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE (0 permissions, event-driven):
 *    Triggered whenever any background map app plays turn-by-turn voice or speed-camera prompts.
 * 2. 1 Hz Hardware GNSS Keep-Alive Pulse (0 permissions):
 *    Detects sustained ~1 Hz satellite lock requested by an active navigation session.
 * 3. UsageEvents.Event.FOREGROUND_SERVICE_START / STOP (Optional PACKAGE_USAGE_STATS on API 29+):
 *    Detects when a map package holds a background Foreground Service lock in the kernel.
 */
class NavigationKeepAliveDetector(context: Context) {

    companion object {
        val KNOWN_MAP_PACKAGES = mapOf(
            "com.autonavi.minimap" to "高德地图",
            "com.autonavi.amapauto" to "高德车机",
            "com.baidu.BaiduMap" to "百度地图",
            "com.tencent.map" to "腾讯地图",
            "com.google.android.apps.maps" to "Google Maps",
            "com.huawei.maps.app" to "花瓣地图",
            "net.osmand" to "OsmAnd",
            "net.osmand.plus" to "OsmAnd+",
            "com.motoband" to "摩托邦"
        )

        private const val NAV_AUDIO_HOLD_MS = 5 * 60_000L // Hold guidance active for 5 min between highway prompts

        fun hasUsageStatsPermission(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }

        fun openUsageAccessSettings(context: Context) {
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val usageStatsManager = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    private var callbackRegistered = false
    private var lastNavAudioActiveMs: Long = 0L
    private var lastFgsQueryMs: Long = 0L
    private var cachedMapFgsPkg: String? = null
    private val recentGpsFixTimes = ArrayDeque<Long>(24)

    private val _state = MutableStateFlow(NavKeepAliveSnapshot())
    val state: StateFlow<NavKeepAliveSnapshot> = _state.asStateFlow()

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            val hasNavStream = configs?.any { cfg ->
                cfg.audioAttributes?.usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
            } == true
            if (hasNavStream) {
                lastNavAudioActiveMs = System.currentTimeMillis()
                emitSnapshot(System.currentTimeMillis())
            }
        }
    }

    fun start() {
        if (!callbackRegistered) {
            audioManager?.registerAudioPlaybackCallback(playbackCallback, Handler(Looper.getMainLooper()))
            callbackRegistered = true
        }
        // Check initial active streams
        val initialHasNav = runCatching {
            audioManager?.activePlaybackConfigurations?.any {
                it.audioAttributes?.usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
            } == true
        }.getOrDefault(false)
        if (initialHasNav) {
            lastNavAudioActiveMs = System.currentTimeMillis()
        }
    }

    fun stop() {
        if (!callbackRegistered) return
        runCatching { audioManager?.unregisterAudioPlaybackCallback(playbackCallback) }
        callbackRegistered = false
    }

    @Synchronized
    fun onPassiveLocationReceived(provider: String?, nowMs: Long) {
        if (provider == "gps") {
            if (recentGpsFixTimes.size >= 24) recentGpsFixTimes.removeFirst()
            recentGpsFixTimes.addLast(nowMs)
        }
        while (recentGpsFixTimes.isNotEmpty() && nowMs - recentGpsFixTimes.first() > 14_000L) {
            recentGpsFixTimes.removeFirst()
        }
    }

    @Synchronized
    fun snapshot(nowMs: Long, allowFgsQuery: Boolean): NavKeepAliveSnapshot {
        while (recentGpsFixTimes.isNotEmpty() && nowMs - recentGpsFixTimes.first() > 14_000L) {
            recentGpsFixTimes.removeFirst()
        }
        // >= 6 pure GPS fixes within 14s (~0.5 - 1.0 Hz) indicates active navigation GNSS keep-alive
        val highFreqGnss = recentGpsFixTimes.size >= 6

        val recentNavVoice = lastNavAudioActiveMs > 0L && (nowMs - lastNavAudioActiveMs) <= NAV_AUDIO_HOLD_MS

        if (allowFgsQuery && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasUsageStatsPermission(appContext)) {
            // Rate-limit kernel UsageEvents query to at most once every 20s during candidate evaluation
            if (nowMs - lastFgsQueryMs >= 20_000L) {
                lastFgsQueryMs = nowMs
                cachedMapFgsPkg = queryActiveMapForegroundService(nowMs)
            }
        } else {
            cachedMapFgsPkg = null
        }

        return NavKeepAliveSnapshot(
            hasRecentNavVoiceAudio = recentNavVoice,
            hasHighFreqGnssPulse = highFreqGnss,
            activeMapForegroundServicePkg = cachedMapFgsPkg
        ).also { _state.value = it }
    }

    private fun emitSnapshot(nowMs: Long) {
        _state.value = _state.value.copy(
            hasRecentNavVoiceAudio = (nowMs - lastNavAudioActiveMs) <= NAV_AUDIO_HOLD_MS
        )
    }

    private fun queryActiveMapForegroundService(nowMs: Long): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val usm = usageStatsManager ?: return null
        return runCatching {
            val startWindow = nowMs - 4 * 3600_000L
            val events = usm.queryEvents(startWindow, nowMs) ?: return null
            val activeServices = mutableMapOf<String, MutableSet<String>>()
            val ev = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                val pkg = ev.packageName ?: continue
                if (!KNOWN_MAP_PACKAGES.containsKey(pkg)) continue
                val cls = ev.className ?: "default"
                when (ev.eventType) {
                    UsageEvents.Event.FOREGROUND_SERVICE_START -> {
                        activeServices.getOrPut(pkg) { mutableSetOf() }.add(cls)
                    }
                    UsageEvents.Event.FOREGROUND_SERVICE_STOP -> {
                        activeServices[pkg]?.remove(cls)
                        if (activeServices[pkg].isNullOrEmpty()) {
                            activeServices.remove(pkg)
                        }
                    }
                }
            }
            activeServices.keys.firstOrNull()
        }.getOrNull()
    }
}
