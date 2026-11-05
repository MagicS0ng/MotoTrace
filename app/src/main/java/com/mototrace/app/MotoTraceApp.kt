package com.mototrace.app

import android.app.Application
import com.mototrace.app.data.MapConfigStore
import org.osmdroid.config.Configuration
import java.io.File

class MotoTraceApp : Application() {
    lateinit var mapConfigStore: MapConfigStore
        private set

    override fun onCreate() {
        super.onCreate()
        mapConfigStore = MapConfigStore(this)

        // Configure Osmdroid offline SQLite tile cache inside app-private cache dir (zero legacy storage permission needed!)
        val osmConf = Configuration.getInstance()
        osmConf.userAgentValue = "${packageName}/${BuildConfig.VERSION_NAME}"
        val basePath = File(cacheDir, "osmdroid").apply { mkdirs() }
        val tileCache = File(basePath, "tiles").apply { mkdirs() }
        osmConf.osmdroidBasePath = basePath
        osmConf.osmdroidTileCache = tileCache
    }
}
