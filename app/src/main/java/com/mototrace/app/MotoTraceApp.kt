package com.mototrace.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.mototrace.app.compat.BluetoothHeadsetHelper
import com.mototrace.app.compat.DiagnosticLogManager
import com.mototrace.app.compat.MediaPlaybackMonitor
import com.mototrace.app.compat.NavigationKeepAliveDetector
import com.mototrace.app.compat.StorageMaintenanceHelper
import com.mototrace.app.data.MapConfigStore

class MotoTraceApp : Application(), ImageLoaderFactory {
    lateinit var mapConfigStore: MapConfigStore
        private set

    lateinit var bluetoothHelper: BluetoothHeadsetHelper
        private set

    lateinit var navKeepAliveDetector: NavigationKeepAliveDetector
        private set

    lateinit var mediaPlaybackMonitor: MediaPlaybackMonitor
        private set

    override fun onCreate() {
        super.onCreate()
        DiagnosticLogManager.init(this)
        // Route MapLibre tile cache into cacheDir before any MapLibre class touches FileSource,
        // and purge legacy filesDir/osmdroid bloat asynchronously.
        StorageMaintenanceHelper.prepareCacheRoutingBeforeMapLibre(this)
        StorageMaintenanceHelper.runStartupCleanupAsync(this)

        mapConfigStore = MapConfigStore(this)
        bluetoothHelper = BluetoothHeadsetHelper(this, mapConfigStore).also { it.start() }
        navKeepAliveDetector = NavigationKeepAliveDetector(this).also { it.start() }
        mediaPlaybackMonitor = MediaPlaybackMonitor(this, navKeepAliveDetector)
    }

    override fun newImageLoader(): ImageLoader {
        // Ride photos live in local MediaStore already — disable redundant disk duplication
        // and keep memory cache compact.
        return ImageLoader.Builder(this)
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15)
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
