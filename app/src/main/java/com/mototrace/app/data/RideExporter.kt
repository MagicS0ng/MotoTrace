package com.mototrace.app.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.mototrace.app.R
import com.mototrace.app.data.db.MotoTraceDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * Standard GPX 1.1 export (with track points + photo waypoints).
 */
object RideExporter {

    private val isoUtc = DateTimeFormatter.ISO_INSTANT

    suspend fun exportRideGpxAndShare(context: Context, dao: MotoTraceDao, rideId: Long) {
        val file = withContext(Dispatchers.IO) {
            val ride = dao.getRideById(rideId) ?: return@withContext null
            val points = dao.getTrackPoints(rideId)
            val photos = MediaStorePhotoScanner.reconcileRidePhotos(context, dao, rideId)

            val sb = StringBuilder()
            sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            sb.appendLine("""<gpx version="1.1" creator="MotoTrace" xmlns="http://www.topografix.com/GPX/1/1">""")
            sb.appendLine("  <metadata><name>${escapeXml(ride.title)}</name></metadata>")

            photos.forEach { ph ->
                sb.appendLine("""  <wpt lat="${ph.lat}" lon="${ph.lon}">""")
                ph.altitudeM?.let { sb.appendLine("    <ele>$it</ele>") }
                sb.appendLine("    <time>${isoUtc.format(Instant.ofEpochMilli(ph.takenAtMs))}</time>")
                sb.appendLine("    <name>${escapeXml(ph.displayName)}</name>")
                sb.appendLine("  </wpt>")
            }

            sb.appendLine("  <trk>")
            sb.appendLine("    <name>${escapeXml(ride.title)}</name>")
            sb.appendLine("    <trkseg>")
            points.forEach { pt ->
                sb.appendLine("""      <trkpt lat="${pt.lat}" lon="${pt.lon}">""")
                pt.altitudeM?.let { sb.appendLine("        <ele>$it</ele>") }
                sb.appendLine("        <time>${isoUtc.format(Instant.ofEpochMilli(pt.timestampMs))}</time>")
                sb.appendLine("      </trkpt>")
            }
            sb.appendLine("    </trkseg>")
            sb.appendLine("  </trk>")
            sb.appendLine("</gpx>")

            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val outFile = File(exportDir, "mototrace_ride_${ride.id}.gpx")
            outFile.writeText(sb.toString(), Charsets.UTF_8)
            outFile
        } ?: return

        shareFile(context, file, "application/gpx+xml", context.getString(R.string.share_gpx_title))
    }

    private fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun escapeXml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
