package com.mototrace.app.compat

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.mototrace.app.MotoTraceApp
import com.mototrace.app.R
import com.mototrace.app.service.PassiveTrackingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Lightweight, privacy-conscious rolling diagnostic logger & one-tap shareable exporter:
 * - Writes into `cacheDir/diag_logs/` with automatic two-file rotation (`<= 1.5 MB` total ceiling),
 *   so daily background standby never bloats storage.
 * - Prepends a complete live snapshot of OS/SDK, permissions, Bluetooth exclusive gate, active audio
 *   routes, and Android 16+ Promoted Live Notification capabilities upon export.
 */
object DiagnosticLogManager {

    private const val LOGCAT_TAG = "MotoTraceDiag"
    private const val LOG_DIR_NAME = "diag_logs"
    private const val CURRENT_LOG_FILE = "diag_current.log"
    private const val PREV_LOG_FILE = "diag_prev.log"
    private const val EXPORT_DIR_NAME = "exports"

    /** 768 KB per rolling segment -> max ~1.5 MB across current + previous segment. */
    const val MAX_SEGMENT_BYTES: Long = 768L * 1024L
    private const val MAX_MEMORY_RING_LINES = 250

    private val lineTimeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
        .withZone(ZoneId.systemDefault())
    private val fileStampFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
        .withZone(ZoneId.systemDefault())

    private val writerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "MotoTrace-DiagWriter").apply { isDaemon = true }
    }

    @Volatile
    private var logDir: File? = null

    private val memoryRing = ArrayDeque<String>(MAX_MEMORY_RING_LINES)

    fun init(context: Context) {
        val dir = File(context.applicationContext.cacheDir, LOG_DIR_NAME).apply { mkdirs() }
        logDir = dir
        log(
            "APP",
            "Logger initialized (sdk=${Build.VERSION.SDK_INT}, release=${Build.VERSION.RELEASE}, model=${Build.MODEL})"
        )
    }

    fun log(category: String, message: String, timestampMs: Long = System.currentTimeMillis()) {
        val formattedTime = lineTimeFmt.format(Instant.ofEpochMilli(timestampMs))
        val line = "$formattedTime [$category] $message"

        runCatching { Log.d(LOGCAT_TAG, "[$category] $message") }

        synchronized(memoryRing) {
            if (memoryRing.size >= MAX_MEMORY_RING_LINES) {
                memoryRing.removeFirst()
            }
            memoryRing.addLast(line)
        }

        val targetDir = logDir ?: return
        writerExecutor.execute {
            runCatching {
                appendLineInternal(targetDir, line)
            }
        }
    }

    internal fun appendLineInternal(dir: File, line: String) {
        if (!dir.exists()) dir.mkdirs()
        val current = File(dir, CURRENT_LOG_FILE)
        if (current.exists() && current.length() >= MAX_SEGMENT_BYTES) {
            val prev = File(dir, PREV_LOG_FILE)
            if (prev.exists()) prev.delete()
            current.renameTo(prev)
        }
        File(dir, CURRENT_LOG_FILE).appendText("$line\n", Charsets.UTF_8)
    }

    /**
     * Masks hardware MAC keys (`AA:BB:CC:DD:EE:FF` -> `AA:BB:**:**:**:FF`) so exported logs remain
     * privacy-safe while still distinguishing paired headsets.
     */
    fun maskDeviceKey(rawKey: String?): String {
        if (rawKey.isNullOrBlank()) return "-"
        val trimmed = rawKey.trim()
        val parts = trimmed.split(':')
        return if (parts.size == 6 && parts.all { it.length == 2 }) {
            "${parts[0]}:${parts[1]}:**:**:**:${parts[5]}"
        } else {
            trimmed
        }
    }

    fun formatSizeLabel(bytes: Long): String {
        return when {
            bytes <= 0L -> "0 KB"
            bytes < 1024L -> "1 KB"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%d KB", bytes / 1024L)
            else -> String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
        }
    }

    suspend fun computeLogBytes(context: Context): Long = withContext(Dispatchers.IO) {
        val dir = logDir ?: File(context.applicationContext.cacheDir, LOG_DIR_NAME)
        writerExecutor.submit(Callable {
            val prevLen = File(dir, PREV_LOG_FILE).takeIf { it.exists() }?.length() ?: 0L
            val currLen = File(dir, CURRENT_LOG_FILE).takeIf { it.exists() }?.length() ?: 0L
            prevLen + currLen
        }).get()
    }

    suspend fun clearLogs(context: Context) = withContext(Dispatchers.IO) {
        val dir = logDir ?: File(context.applicationContext.cacheDir, LOG_DIR_NAME)
        synchronized(memoryRing) { memoryRing.clear() }
        writerExecutor.submit(Callable {
            File(dir, PREV_LOG_FILE).takeIf { it.exists() }?.delete()
            File(dir, CURRENT_LOG_FILE).takeIf { it.exists() }?.delete()
        }).get()
    }

    fun snapshotMemoryRing(): List<String> = synchronized(memoryRing) { memoryRing.toList() }

    suspend fun exportAndShare(context: Context): Boolean {
        val exportFile = withContext(Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext
                val dir = logDir ?: File(appCtx.cacheDir, LOG_DIR_NAME)
                val nowMs = System.currentTimeMillis()
                val header = buildDiagnosticSnapshotHeader(appCtx, nowMs)

                val persistedBody = writerExecutor.submit(Callable {
                    buildString {
                        val prev = File(dir, PREV_LOG_FILE)
                        if (prev.exists()) {
                            append(prev.readText(Charsets.UTF_8))
                        }
                        val curr = File(dir, CURRENT_LOG_FILE)
                        if (curr.exists()) {
                            append(curr.readText(Charsets.UTF_8))
                        }
                    }
                }).get()

                val body = persistedBody.ifBlank {
                    snapshotMemoryRing().joinToString("\n")
                }

                val outDir = File(appCtx.cacheDir, EXPORT_DIR_NAME).apply { mkdirs() }
                val fileName = "mototrace_diag_${fileStampFmt.format(Instant.ofEpochMilli(nowMs))}.txt"
                val outFile = File(outDir, fileName)
                outFile.writeText(
                    buildString {
                        append(header)
                        appendLine("================ EVENT LOG ================")
                        if (body.isBlank()) {
                            appendLine("(no recorded events yet)")
                        } else {
                            appendLine(body.trimEnd())
                        }
                    },
                    Charsets.UTF_8
                )
                outFile
            }.getOrNull()
        } ?: return false

        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", exportFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(
                sendIntent,
                context.getString(R.string.share_diag_log_title)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    private fun buildDiagnosticSnapshotHeader(context: Context, nowMs: Long): String {
        val pkgInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "?"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (pkgInfo?.versionCode ?: 0).toLong()
        }

        val app = context.applicationContext as? MotoTraceApp
        val cfg = app?.mapConfigStore?.config?.value
        val perms = PermissionCompatHelper.inspect(context)
        val ignoringBat = RomKeepAliveHelper.isIgnoringBatteryOptimizations(context)
        val hasBtPerm = BluetoothHeadsetHelper.hasBluetoothConnectPermission(context)
        val hasUsagePerm = NavigationKeepAliveDetector.hasUsageStatsPermission(context)
        val hasMediaPerm = MediaPlaybackMonitor.hasMediaSessionPermission(context)
        val notifDiag = LiveNotificationHelper.inspectSystemDiagnostics(context)
        val btDiag = app?.bluetoothHelper?.describeDiagnosticSnapshot() ?: "unavailable"
        val rt = PassiveTrackingService.runtimeState.value

        return buildString {
            appendLine("======== MotoTrace Diagnostic Report ========")
            appendLine("ExportedAt   : ${lineTimeFmt.format(Instant.ofEpochMilli(nowMs))}")
            appendLine("AppVersion   : $versionName ($versionCode)")
            appendLine("Android      : API ${Build.VERSION.SDK_INT} (Release ${Build.VERSION.RELEASE})")
            appendLine("Device       : ${Build.MANUFACTURER} / ${Build.BRAND} / ${Build.MODEL}")
            appendLine("BuildDisplay : ${Build.DISPLAY}")
            appendLine()
            appendLine("-------- Preferences & Gating --------")
            if (cfg != null) {
                val maskedSelected = cfg.selectedHeadsetKeys.joinToString(", ") { maskDeviceKey(it) }.ifEmpty { "none" }
                appendLine("btExclusiveMode    : ${cfg.enableBluetoothAssist}")
                appendLine("selectedHeadsets   : [${cfg.selectedHeadsetKeys.size}] $maskedSelected")
                appendLine("navKeepAliveAssist : ${cfg.enableNavKeepAliveAssist} (effective=${!cfg.enableBluetoothAssist && cfg.enableNavKeepAliveAssist})")
                appendLine("activeGpsBoost     : ${cfg.activeGpsBoost} (effectiveInPassive=${!cfg.enableBluetoothAssist && cfg.activeGpsBoost})")
                appendLine("musicMemory        : ${cfg.enableMusicMemory}")
            } else {
                appendLine("configStore        : unavailable")
            }
            appendLine()
            appendLine("-------- Permissions & Live Updates --------")
            appendLine("fineLocation       : ${perms.hasFineLocation} (coarseOnly=${perms.hasCoarseOnly})")
            appendLine("batteryWhitelist   : $ignoringBat")
            appendLine("bluetoothConnect   : $hasBtPerm")
            appendLine("usageStats         : $hasUsagePerm")
            appendLine("mediaSession       : $hasMediaPerm")
            appendLine(notifDiag)
            appendLine()
            appendLine("-------- Bluetooth & Runtime State --------")
            appendLine("btSnapshot         : $btDiag")
            appendLine("serviceRunning     : ${rt.isServiceRunning}")
            appendLine("phase              : ${rt.phase}")
            appendLine("activeRideId       : ${rt.activeRideId ?: "none"}")
            appendLine("liveDistanceM      : ${String.format(Locale.US, "%.1f", rt.liveDistanceMeters)}")
            appendLine("candidateMeters    : ${String.format(Locale.US, "%.1f", rt.candidateMeters)}")
            appendLine("motoConfidence     : ${String.format(Locale.US, "%.2f", rt.motoConfidence)}")
            appendLine("headsetConnected   : ${rt.isSelectedHeadsetConnected} (${rt.connectedHeadsetName ?: "-"})")
            appendLine("lastSpeedKmh       : ${String.format(Locale.US, "%.1f", rt.lastSpeedKmh)}")
            appendLine("lastRejected       : ${rt.lastRejectedTransport}")
            appendLine()
        }
    }
}
