package com.mototrace.app.compat

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.net.Uri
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
 * Notification-free, app-agnostic Map Runtime & Keep-Alive Detector:
 * Works EVEN IF the user disables notification permissions for their navigation app,
 * with ZERO hardcoded third-party map package names:
 *
 * 1. AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE (0 permissions, event-driven):
 *    Captures standard Android navigation guidance audio streams from any map app.
 * 2. LocationManager.GPS_PROVIDER ~1 Hz Keep-Alive Cadence (0 permissions):
 *    Detects sustained satellite lock requested by an active navigation session.
 * 3. Dynamic geo: / CATEGORY_MAPS Foreground Service Discovery (Optional PACKAGE_USAGE_STATS on API 29+):
 *    Resolves installed map apps dynamically via Android PackageManager (RFC 5870 geo: handlers)
 *    and inspects UsageEvents.Event.FOREGROUND_SERVICE_START / STOP in the kernel.
 */
class NavigationKeepAliveDetector(context: Context) {

    companion object {
        private const val NAV_AUDIO_HOLD_MS = 5 * 60_000L
        private const val GNSS_PULSE_WINDOW_MS = 14_000L
        private const val GNSS_MIN_FIXES_IN_WINDOW = 6
        private const val FGS_QUERY_MIN_INTERVAL_MS = 20_000L
        private const val FGS_LOOKBACK_WINDOW_MS = 4 * 3600_000L
        private const val MAP_PKG_CACHE_TTL_MS = 5 * 60_000L

        private const val RFC5870_GEO_URI = "geo:0,0?q=0,0"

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

    private var lastMapDiscoveryMs: Long = 0L
    private var discoveredMapPackages: Set<String> = emptySet()

    private val recentGpsFixTimes = ArrayDeque<Long>(24)

    private val _state = MutableStateFlow(NavKeepAliveSnapshot())
    val state: StateFlow<NavKeepAliveSnapshot> = _state.asStateFlow()

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            val hasNavStream = configs?.any { cfg ->
                cfg.audioAttributes?.usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
            } == true
            if (hasNavStream) {
                val now = System.currentTimeMillis()
                lastNavAudioActiveMs = now
                emitSnapshot(now)
            }
        }
    }

    fun start() {
        if (!callbackRegistered) {
            audioManager?.registerAudioPlaybackCallback(playbackCallback, Handler(Looper.getMainLooper()))
            callbackRegistered = true
        }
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
        if (provider == LocationManager.GPS_PROVIDER) {
            if (recentGpsFixTimes.size >= 24) recentGpsFixTimes.removeFirst()
            recentGpsFixTimes.addLast(nowMs)
        }
        pruneStaleGpsFixes(nowMs)
    }

    @Synchronized
    fun snapshot(nowMs: Long, allowFgsQuery: Boolean): NavKeepAliveSnapshot {
        pruneStaleGpsFixes(nowMs)
        val highFreqGnss = recentGpsFixTimes.size >= GNSS_MIN_FIXES_IN_WINDOW
        val recentNavVoice = lastNavAudioActiveMs > 0L && (nowMs - lastNavAudioActiveMs) <= NAV_AUDIO_HOLD_MS

        if (allowFgsQuery && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasUsageStatsPermission(appContext)) {
            if (nowMs - lastFgsQueryMs >= FGS_QUERY_MIN_INTERVAL_MS) {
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

    private fun pruneStaleGpsFixes(nowMs: Long) {
        while (recentGpsFixTimes.isNotEmpty() && nowMs - recentGpsFixTimes.first() > GNSS_PULSE_WINDOW_MS) {
            recentGpsFixTimes.removeFirst()
        }
    }

    private fun emitSnapshot(nowMs: Long) {
        _state.value = _state.value.copy(
            hasRecentNavVoiceAudio = (nowMs - lastNavAudioActiveMs) <= NAV_AUDIO_HOLD_MS
        )
    }

    /**
     * Dynamically discovers all map / navigation packages installed on the user's device via
     * standard RFC 5870 `geo:` & navigation intent resolution + ApplicationInfo.CATEGORY_MAPS.
     */
    private fun getInstalledMapPackages(nowMs: Long): Set<String> {
        if (discoveredMapPackages.isNotEmpty() && (nowMs - lastMapDiscoveryMs) < MAP_PKG_CACHE_TTL_MS) {
            return discoveredMapPackages
        }
        lastMapDiscoveryMs = nowMs
        val pm = appContext.packageManager
        val selfPkg = appContext.packageName
        val pkgs = mutableSetOf<String>()

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(RFC5870_GEO_URI))
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrDefault(emptyList())

        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg != selfPkg && pkg != "android") {
                pkgs += pkg
            }
        }

        discoveredMapPackages = pkgs
        return pkgs
    }

    private fun isMapPackage(pkg: String, installedGeoHandlers: Set<String>): Boolean {
        if (pkg == appContext.packageName || pkg == "android") return false
        if (pkg in installedGeoHandlers) return true
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getApplicationInfo(pkg, 0)
            }
            appInfo.category == ApplicationInfo.CATEGORY_MAPS
        }.getOrDefault(false)
    }

    @Synchronized
    fun isKnownMapPackage(pkg: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (pkg.isBlank()) return false
        return isMapPackage(pkg, getInstalledMapPackages(nowMs))
    }

    private fun queryActiveMapForegroundService(nowMs: Long): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val usm = usageStatsManager ?: return null
        val geoPackages = getInstalledMapPackages(nowMs)

        return runCatching {
            val startWindow = nowMs - FGS_LOOKBACK_WINDOW_MS
            val events = usm.queryEvents(startWindow, nowMs) ?: return null
            val activeServices = mutableMapOf<String, MutableSet<String>>()
            val checkedNonMapPkgs = hashSetOf<String>()
            val confirmedMapPkgs = HashSet(geoPackages)
            val ev = UsageEvents.Event()

            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                val pkg = ev.packageName ?: continue
                if (pkg in checkedNonMapPkgs) continue
                if (pkg !in confirmedMapPkgs) {
                    if (isMapPackage(pkg, geoPackages)) {
                        confirmedMapPkgs += pkg
                    } else {
                        checkedNonMapPkgs += pkg
                        continue
                    }
                }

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
