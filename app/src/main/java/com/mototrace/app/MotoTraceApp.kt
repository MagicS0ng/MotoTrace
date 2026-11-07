package com.mototrace.app

import android.app.Application
import com.mototrace.app.compat.BluetoothHeadsetHelper
import com.mototrace.app.compat.NavigationKeepAliveDetector
import com.mototrace.app.data.MapConfigStore
import org.osmdroid.config.Configuration
import java.io.File

class MotoTraceApp : Application() {
    lateinit var mapConfigStore: MapConfigStore
        private set

    lateinit var bluetoothHelper: BluetoothHeadsetHelper
        private set

    lateinit var navKeepAliveDetector: NavigationKeepAliveDetector
        private set

    override fun onCreate() {
        super.onCreate()
        mapConfigStore = MapConfigStore(this)
        bluetoothHelper = BluetoothHeadsetHelper(this, mapConfigStore).also { it.start() }
        navKeepAliveDetector = NavigationKeepAliveDetector(this).also { it.start() }

        val osmConf = Configuration.getInstance()
        osmConf.userAgentValue = "${packageName}/${BuildConfig.VERSION_NAME}"
        val basePath = File(cacheDir, "osmdroid").apply { mkdirs() }
        val tileCache = File(basePath, "tiles").apply { mkdirs() }
        osmConf.osmdroidBasePath = basePath
        osmConf.osmdroidTileCache = tileCache
    }
}
