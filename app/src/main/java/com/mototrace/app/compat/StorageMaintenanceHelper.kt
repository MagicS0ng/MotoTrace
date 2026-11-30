package com.mototrace.app.compat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mototrace.app.ui.createMapLibrePixelHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Conservative, zero-data-loss storage organizer:
 * - NEVER touches `databases/` (rides, GPS points, photo metadata, music history) or `shared_prefs/`.
 * - Smoothly migrates MapLibre's tile cache `mbgl-offline.db` from `filesDir` (counted by Android as
 *   permanent User Data) into `cacheDir/maplibre_tiles` (counted as Cache) while preserving cached
 *   road tiles for offline mountain riding.
 * - Caps MapLibre ambient tile cache at 20 MB with automatic SQLite VACUUM page packing.
 * - Removes only 100% obsolete legacy engine cache (`cache/osmdroid/`) and redundant `cache/image_cache/`.
 */
object StorageMaintenanceHelper {

    private const val MAPLIBRE_PREFS_NAME = "MapboxSharedPreferences"
    private const val KEY_RESOURCES_CACHE_PATH = "fileSourceResourcesCachePath"
    private const val MAP_CACHE_DIR_NAME = "maplibre_tiles"

    /** 20 MB ceiling: plenty of road tiles for no-signal mountain passes, without unbounded growth. */
    const val MAX_AMBIENT_MAP_CACHE_BYTES: Long = 20L * 1024L * 1024L
    const val MIN_CLEARABLE_CACHE_BYTES: Long = 64L * 1024L

    private val mapLibreInitialized = AtomicBoolean(false)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Must run BEFORE `MapLibre.getInstance` or `FileSource.getInstance` is ever called.
     * Smoothly moves existing `files/mbgl-offline.db` into `cache/maplibre_tiles/` if present so
     * previously viewed mountain/rural map tiles remain available offline, then points MapLibre to `cacheDir`.
     */
    fun prepareCacheRoutingBeforeMapLibre(context: Context) {
        val appCtx = context.applicationContext
        val mapCacheDir = File(appCtx.cacheDir, MAP_CACHE_DIR_NAME).apply { mkdirs() }
        val legacyDb = File(appCtx.filesDir, "mbgl-offline.db")
        val targetDb = File(mapCacheDir, "mbgl-offline.db")

        if (legacyDb.exists() && !targetDb.exists()) {
            runCatching {
                if (!legacyDb.renameTo(targetDb)) {
                    legacyDb.copyTo(targetDb, overwrite = false)
                    legacyDb.delete()
                }
            }
        }

        val targetPath = mapCacheDir.absolutePath
        val prefs = appCtx.getSharedPreferences(MAPLIBRE_PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_RESOURCES_CACHE_PATH, null) != targetPath) {
            prefs.edit().putString(KEY_RESOURCES_CACHE_PATH, targetPath).commit()
        }
    }

    /**
     * Lazily initializes MapLibre native engine when `MotoMapView` mounts and applies the 20 MB
     * ambient tile cache cap + automatic SQLite VACUUM packing.
     */
    @Synchronized
    fun ensureMapLibreInitialized(context: Context) {
        val appCtx = context.applicationContext
        prepareCacheRoutingBeforeMapLibre(appCtx)
        MapLibre.getInstance(appCtx)
        if (mapLibreInitialized.compareAndSet(false, true)) {
            runCatching {
                HttpRequestUtil.setOkHttpClient(createMapLibrePixelHttpClient())
            }
            runCatching {
                val offlineManager = OfflineManager.getInstance(appCtx)
                offlineManager.runPackDatabaseAutomatically(true)
                offlineManager.setMaximumAmbientCacheSize(MAX_AMBIENT_MAP_CACHE_BYTES, null)
            }
        }
    }

    /**
     * Asynchronously removes ONLY obsolete dead directories (`cache/osmdroid` from the retired map
     * engine, redundant `cache/image_cache`, and any leftover `files/mbgl-offline.db*` after migration).
     * Never touches `databases/`, `shared_prefs/`, or `cache/exports/`.
     */
    fun runStartupCleanupAsync(context: Context) {
        val appCtx = context.applicationContext
        ioScope.launch {
            val filesDir = appCtx.filesDir
            val migratedDb = File(File(appCtx.cacheDir, MAP_CACHE_DIR_NAME), "mbgl-offline.db")
            if (migratedDb.exists()) {
                listOf(
                    "mbgl-offline.db",
                    "mbgl-offline.db-journal",
                    "mbgl-offline.db-wal",
                    "mbgl-offline.db-shm"
                ).forEach { name ->
                    runCatching { File(filesDir, name).takeIf { it.exists() }?.delete() }
                }
            }

            val cacheDir = appCtx.cacheDir
            runCatching { File(cacheDir, "osmdroid").takeIf { it.exists() }?.deleteRecursively() }
            runCatching { File(cacheDir, "image_cache").takeIf { it.exists() }?.deleteRecursively() }
        }
    }

    fun computeMapCacheBytes(context: Context): Long {
        val appCtx = context.applicationContext
        val dir = File(appCtx.cacheDir, MAP_CACHE_DIR_NAME)
        return sumFileBytes(dir)
    }

    fun formatSizeLabel(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return when {
            bytes < MIN_CLEARABLE_CACHE_BYTES -> "0.0 MB"
            mb < 10.0 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f MB", mb)
        }
    }

    fun clearMapTileCache(context: Context, onComplete: () -> Unit) {
        val appCtx = context.applicationContext
        if (mapLibreInitialized.get()) {
            runCatching {
                val offlineManager = OfflineManager.getInstance(appCtx)
                offlineManager.clearAmbientCache(object : OfflineManager.FileSourceCallback {
                    override fun onSuccess() {
                        offlineManager.packDatabase(object : OfflineManager.FileSourceCallback {
                            override fun onSuccess() = onComplete()
                            override fun onError(message: String) = onComplete()
                        })
                    }

                    override fun onError(message: String) = onComplete()
                })
            }.onFailure {
                onComplete()
            }
        } else {
            ioScope.launch {
                runCatching {
                    val dir = File(appCtx.cacheDir, MAP_CACHE_DIR_NAME)
                    dir.deleteRecursively()
                    dir.mkdirs()
                }
                withContext(Dispatchers.Main) {
                    onComplete()
                }
            }
        }
    }

    private fun sumFileBytes(target: File): Long {
        if (!target.exists()) return 0L
        if (target.isFile) return target.length()
        var total = 0L
        target.listFiles()?.forEach { child ->
            total += sumFileBytes(child)
        }
        return total
    }
}
