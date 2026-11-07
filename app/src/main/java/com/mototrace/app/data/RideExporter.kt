package com.mototrace.app.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.mototrace.app.R
import com.mototrace.app.data.db.MotoTraceDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Zero-lock-in data sovereignty:
 * 1. Standard GPX 1.1 export (with track points + photo waypoints).
 * 2. Hugo static blog JSON export directly compatible with the /moto/ frontend schema.
 */
object RideExporter {

    private val isoUtc = DateTimeFormatter.ISO_INSTANT
    private val localFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault())

    suspend fun exportRideGpxAndShare(context: Context, dao: MotoTraceDao, rideId: Long) {
        val file = withContext(Dispatchers.IO) {
            val ride = dao.getRideById(rideId) ?: return@withContext null
            val points = dao.getTrackPoints(rideId)
            val photos = dao.getRidePhotos(rideId)

            val sb = StringBuilder()
            sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            sb.appendLine("""<gpx version="1.1" creator="MotoTrace OpenSource" xmlns="http://www.topografix.com/GPX/1/1">""")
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

    suspend fun exportHugoBlogJsonAndShare(context: Context, dao: MotoTraceDao, rideId: Long) {
        val file = withContext(Dispatchers.IO) {
            val ride = dao.getRideById(rideId) ?: return@withContext null
            val points = dao.getTrackPoints(rideId)
            val photos = dao.getRidePhotos(rideId)

            val coordsArr = JSONArray()
            points.forEach { pt ->
                coordsArr.put(JSONArray().put(pt.lat).put(pt.lon))
            }

            val photosArr = JSONArray()
            photos.forEach { ph ->
                photosArr.put(
                    JSONObject()
                        .put("name", ph.displayName)
                        .put("datetime", localFormatter.format(Instant.ofEpochMilli(ph.takenAtMs)))
                        .put("lat", ph.lat)
                        .put("lon", ph.lon)
                        .put("alt_m", ph.altitudeM?.toInt())
                        .put("interpolated", ph.isInterpolated)
                )
            }

            val root = JSONObject()
                .put("id", "ride-${ride.id}")
                .put("title", ride.title)
                .put("date", localFormatter.format(Instant.ofEpochMilli(ride.startTimeMs)).take(10))
                .put("distance_km", String.format("%.1f", ride.distanceMeters / 1000.0).toDouble())
                .put("max_alt_m", ride.maxAltitudeM.toInt())
                .put("coords", coordsArr)
                .put("photos", photosArr)

            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val outFile = File(exportDir, "mototrace_blog_ride_${ride.id}.json")
            outFile.writeText(root.toString(2), Charsets.UTF_8)
            outFile
        } ?: return

        shareFile(context, file, "application/json", context.getString(R.string.share_blog_json_title))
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
