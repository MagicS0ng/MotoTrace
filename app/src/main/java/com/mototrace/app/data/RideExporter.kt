package com.mototrace.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.mototrace.app.R
import com.mototrace.app.data.db.MotoTraceDao
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideMusicSegmentEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.RideSoundtrackMatcher
import com.mototrace.app.ui.UiFormatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

data class RideExportBundle(
    val ride: RideEntity,
    val points: List<TrackPointEntity>,
    val photos: List<RidePhotoEntity>,
    val musicSegments: List<RideMusicSegmentEntity>
)

/**
 * Enhanced GPX 1.1 single-ride & batch ZIP/CSV archive exporter:
 * - Single GPX 1.1 preserves strict schema element ordering (`<metadata>`, `<wpt>`, `<trk>`) for
 *   Garmin, Komoot, OsmAnd, Google Earth, and Relive compatibility while embedding roadside photo
 *   waypoints, matched soundtrack notes, and music start waypoints.
 * - Batch export streams selected rides into a single `.zip` containing `rides_summary.csv`
 *   (UTF-8 with BOM for spreadsheet compatibility) plus deduplicated `rides/<ride>.gpx` tracks.
 * - Supports both system share sheet (`FileProvider`) and user-chosen device folders (`SAF Uri`).
 */
object RideExporter {

    private val isoUtcFormatter: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT
    private const val EXPORT_DIR_NAME = "exports"
    private const val MAX_CACHED_EXPORT_FILES = 6

    fun suggestSingleGpxFileName(
        ride: RideEntity,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm", Locale.US)
            .withZone(zoneId)
            .format(Instant.ofEpochMilli(ride.startTimeMs))
        val cleanTitle = sanitizeFileSegment(ride.title).ifBlank { "ride_${ride.id}" }
        return "MotoTrace_${stamp}_${cleanTitle}.gpx"
    }

    fun suggestBatchZipFileName(
        rideCount: Int,
        nowEpochMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm", Locale.US)
            .withZone(zoneId)
            .format(Instant.ofEpochMilli(nowEpochMs))
        return "MotoTrace_Export_${rideCount}rides_${stamp}.zip"
    }

    fun buildRideGpxXml(
        bundle: RideExportBundle,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val ride = bundle.ride
        val points = bundle.points
        val photos = bundle.photos
        val music = bundle.musicSegments
        val clockFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US).withZone(zoneId)

        val distKm = ride.distanceMeters.coerceAtLeast(0.0) / UiFormatters.METERS_PER_KM
        val distMi = ride.distanceMeters.coerceAtLeast(0.0) / UiFormatters.METERS_PER_MILE
        val maxAltM = ride.maxAltitudeM.roundToInt()
        val maxAltFt = (ride.maxAltitudeM * UiFormatters.FEET_PER_METER).roundToInt()
        val durationMin = ((ride.endTimeMs - ride.startTimeMs).coerceAtLeast(0L) / 60_000L)

        val metaDesc = String.format(
            Locale.US,
            "Distance: %.2f km (%.2f mi) | Duration: %d min | Peak Elevation: %d m (%d ft) | Photos: %d | Soundtrack: %d",
            distKm,
            distMi,
            durationMin,
            maxAltM,
            maxAltFt,
            photos.size,
            music.size
        )

        val sb = StringBuilder(4096)
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="MotoTrace" xmlns="http://www.topografix.com/GPX/1/1">""")
        sb.appendLine("  <metadata>")
        sb.appendLine("    <name>${escapeXml(ride.title)}</name>")
        sb.appendLine("    <desc>${escapeXml(metaDesc)}</desc>")
        sb.appendLine("    <time>${isoUtcFormatter.format(Instant.ofEpochMilli(ride.startTimeMs))}</time>")
        sb.appendLine("  </metadata>")

        // 1. Roadside Photo Waypoints
        photos.forEach { ph ->
            val matchedSong = RideSoundtrackMatcher.findForPhoto(music, ph.takenAtMs)
            val sourceTag = if (ph.isInterpolated) "Route time-matched" else "EXIF GPS"
            val descText = if (matchedSong != null) {
                "$sourceTag | Playing: ${matchedSong.displayLabel}"
            } else {
                sourceTag
            }
            sb.appendLine("""  <wpt lat="${ph.lat}" lon="${ph.lon}">""")
            ph.altitudeM?.let { sb.appendLine("    <ele>$it</ele>") }
            sb.appendLine("    <time>${isoUtcFormatter.format(Instant.ofEpochMilli(ph.takenAtMs))}</time>")
            sb.appendLine("    <name>${escapeXml(ph.displayName)}</name>")
            sb.appendLine("    <desc>${escapeXml(descText)}</desc>")
            sb.appendLine("    <type>Photo</type>")
            sb.appendLine("  </wpt>")
        }

        // 2. Soundtrack Segment Start Waypoints
        music.forEach { seg ->
            val coords = resolveMusicWaypointCoords(seg, points)
            if (coords != null) {
                val (lat, lon, alt) = coords
                val timeRange = "${clockFmt.format(Instant.ofEpochMilli(seg.startedAtMs))}–${clockFmt.format(Instant.ofEpochMilli(seg.endedAtMs))}"
                val descParts = buildList {
                    add(timeRange)
                    if (seg.album.isNotBlank()) add("Album: ${seg.album}")
                    if (seg.playCount > 1) add("Loop x${seg.playCount}")
                }.joinToString(" | ")

                sb.appendLine("""  <wpt lat="$lat" lon="$lon">""")
                alt?.let { sb.appendLine("    <ele>$it</ele>") }
                sb.appendLine("    <time>${isoUtcFormatter.format(Instant.ofEpochMilli(seg.startedAtMs))}</time>")
                sb.appendLine("    <name>${escapeXml("♪ ${seg.displayLabel}")}</name>")
                sb.appendLine("    <desc>${escapeXml(descParts)}</desc>")
                sb.appendLine("    <type>Music</type>")
                sb.appendLine("  </wpt>")
            }
        }

        // 3. Track & Soundtrack Timeline Summary
        sb.appendLine("  <trk>")
        sb.appendLine("    <name>${escapeXml(ride.title)}</name>")
        if (music.isNotEmpty()) {
            val timeline = music.joinToString("; ") { seg ->
                val t = clockFmt.format(Instant.ofEpochMilli(seg.startedAtMs))
                val loopSuffix = if (seg.playCount > 1) " (x${seg.playCount})" else ""
                "[$t] ${seg.displayLabel}$loopSuffix"
            }
            sb.appendLine("    <desc>${escapeXml("Soundtrack: $timeline")}</desc>")
        }
        sb.appendLine("    <trkseg>")
        points.forEach { pt ->
            sb.appendLine("""      <trkpt lat="${pt.lat}" lon="${pt.lon}">""")
            pt.altitudeM?.let { sb.appendLine("        <ele>$it</ele>") }
            sb.appendLine("        <time>${isoUtcFormatter.format(Instant.ofEpochMilli(pt.timestampMs))}</time>")
            sb.appendLine("      </trkpt>")
        }
        sb.appendLine("    </trkseg>")
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }

    fun buildSummaryCsv(
        bundles: List<RideExportBundle>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val localIsoFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US).withZone(zoneId)
        val sb = StringBuilder(1024)
        sb.appendLine(
            "ride_id,title,status,start_time,end_time,duration_min,distance_km,distance_mi,max_altitude_m,max_altitude_ft,max_speed_kmh,max_speed_mph,track_points,photo_count,music_segments,soundtrack_summary"
        )
        bundles.forEach { bundle ->
            val r = bundle.ride
            val durMin = ((r.endTimeMs - r.startTimeMs).coerceAtLeast(0L) / 60_000.0)
            val distKm = r.distanceMeters.coerceAtLeast(0.0) / UiFormatters.METERS_PER_KM
            val distMi = r.distanceMeters.coerceAtLeast(0.0) / UiFormatters.METERS_PER_MILE
            val altM = r.maxAltitudeM.roundToInt()
            val altFt = (r.maxAltitudeM * UiFormatters.FEET_PER_METER).roundToInt()
            val speedKmh = (r.maxSpeedMps.coerceAtLeast(0f) * 3.6)
            val speedMph = speedKmh * (UiFormatters.METERS_PER_KM / UiFormatters.METERS_PER_MILE)
            val soundtrackText = bundle.musicSegments.joinToString(" / ") { seg ->
                if (seg.playCount > 1) "${seg.displayLabel} (x${seg.playCount})" else seg.displayLabel
            }

            val cols = listOf(
                r.id.toString(),
                escapeCsv(r.title),
                escapeCsv(r.status),
                escapeCsv(localIsoFmt.format(Instant.ofEpochMilli(r.startTimeMs))),
                escapeCsv(localIsoFmt.format(Instant.ofEpochMilli(r.endTimeMs))),
                String.format(Locale.US, "%.1f", durMin),
                String.format(Locale.US, "%.2f", distKm),
                String.format(Locale.US, "%.2f", distMi),
                altM.toString(),
                altFt.toString(),
                String.format(Locale.US, "%.1f", speedKmh),
                String.format(Locale.US, "%.1f", speedMph),
                bundle.points.size.toString(),
                bundle.photos.size.toString(),
                bundle.musicSegments.size.toString(),
                escapeCsv(soundtrackText)
            )
            sb.appendLine(cols.joinToString(","))
        }
        return sb.toString()
    }

    fun writeBatchZipArchive(
        bundles: List<RideExportBundle>,
        outputStream: OutputStream,
        zoneId: ZoneId = ZoneId.systemDefault()
    ) {
        val usedEntryNames = HashSet<String>()
        ZipOutputStream(BufferedOutputStream(outputStream)).use { zip ->
            // 1. UTF-8 BOM + CSV summary table at archive root
            zip.putNextEntry(ZipEntry("rides_summary.csv"))
            zip.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            zip.write(buildSummaryCsv(bundles, zoneId).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 2. Individual GPX 1.1 tracks under rides/
            bundles.forEach { bundle ->
                val entryName = buildUniqueZipEntryPath(bundle.ride, usedEntryNames, zoneId)
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(buildRideGpxXml(bundle, zoneId).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            zip.finish()
        }
    }

    suspend fun exportRideGpxAndShare(
        context: Context,
        dao: MotoTraceDao,
        rideId: Long
    ): Boolean {
        val outFile = withContext(Dispatchers.IO) {
            val bundle = loadRideBundle(context, dao, rideId) ?: return@withContext null
            val exportDir = prepareExportCacheDir(context)
            val fileName = suggestSingleGpxFileName(bundle.ride)
            val target = File(exportDir, fileName)
            target.writeText(buildRideGpxXml(bundle), Charsets.UTF_8)
            target
        } ?: return false

        return shareFile(
            context = context,
            file = outFile,
            mimeType = "application/gpx+xml",
            chooserTitle = context.getString(R.string.share_gpx_title)
        )
    }

    suspend fun writeSingleGpxToUri(
        context: Context,
        dao: MotoTraceDao,
        rideId: Long,
        targetUri: Uri
    ): Boolean = withContext(Dispatchers.IO) {
        val bundle = loadRideBundle(context, dao, rideId) ?: return@withContext false
        val xmlBytes = buildRideGpxXml(bundle).toByteArray(Charsets.UTF_8)
        runCatching {
            val stream = context.contentResolver.openOutputStream(targetUri) ?: return@runCatching false
            stream.use { out ->
                out.write(xmlBytes)
                out.flush()
            }
            true
        }.getOrDefault(false)
    }

    suspend fun exportBatchZipAndShare(
        context: Context,
        dao: MotoTraceDao,
        rideIds: List<Long>
    ): Int {
        if (rideIds.isEmpty()) return 0
        val (zipFile, exportedCount) = withContext(Dispatchers.IO) {
            val bundles = loadRideBundles(context, dao, rideIds)
            if (bundles.isEmpty()) return@withContext null to 0
            val exportDir = prepareExportCacheDir(context)
            val target = File(exportDir, suggestBatchZipFileName(bundles.size))
            target.outputStream().use { out ->
                writeBatchZipArchive(bundles, out)
            }
            target to bundles.size
        }
        val file = zipFile ?: return 0
        val shared = shareFile(
            context = context,
            file = file,
            mimeType = "application/zip",
            chooserTitle = context.getString(R.string.share_zip_title)
        )
        return if (shared) exportedCount else 0
    }

    suspend fun writeBatchZipToUri(
        context: Context,
        dao: MotoTraceDao,
        rideIds: List<Long>,
        targetUri: Uri
    ): Int = withContext(Dispatchers.IO) {
        if (rideIds.isEmpty()) return@withContext 0
        val bundles = loadRideBundles(context, dao, rideIds)
        if (bundles.isEmpty()) return@withContext 0
        runCatching {
            val stream = context.contentResolver.openOutputStream(targetUri) ?: return@runCatching 0
            stream.use { out ->
                writeBatchZipArchive(bundles, out)
            }
            bundles.size
        }.getOrDefault(0)
    }

    private suspend fun loadRideBundle(
        context: Context,
        dao: MotoTraceDao,
        rideId: Long
    ): RideExportBundle? {
        val ride = dao.getRideById(rideId) ?: return null
        val points = dao.getTrackPoints(rideId)
        val photos = MediaStorePhotoScanner.reconcileRidePhotos(context, dao, rideId)
        val music = dao.getRideMusicSegments(rideId)
        return RideExportBundle(
            ride = ride,
            points = points,
            photos = photos,
            musicSegments = music
        )
    }

    private suspend fun loadRideBundles(
        context: Context,
        dao: MotoTraceDao,
        rideIds: List<Long>
    ): List<RideExportBundle> {
        val distinctIds = rideIds.distinct()
        return distinctIds
            .mapNotNull { id -> loadRideBundle(context, dao, id) }
            .sortedByDescending { it.ride.startTimeMs }
    }

    private fun resolveMusicWaypointCoords(
        seg: RideMusicSegmentEntity,
        points: List<TrackPointEntity>
    ): Triple<Double, Double, Double?>? {
        if (seg.startLat != 0.0 || seg.startLon != 0.0) {
            return Triple(seg.startLat, seg.startLon, seg.startAltitudeM)
        }
        val nearest = points.minByOrNull { abs(it.timestampMs - seg.startedAtMs) } ?: return null
        return Triple(nearest.lat, nearest.lon, seg.startAltitudeM ?: nearest.altitudeM)
    }

    internal fun buildUniqueZipEntryPath(
        ride: RideEntity,
        usedPaths: MutableSet<String>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm", Locale.US)
            .withZone(zoneId)
            .format(Instant.ofEpochMilli(ride.startTimeMs))
        val baseTitle = sanitizeFileSegment(ride.title).ifBlank { "ride_${ride.id}" }
        val baseStem = "rides/${stamp}_${baseTitle}"
        var candidate = "$baseStem.gpx"
        var suffix = 2
        while (!usedPaths.add(candidate)) {
            candidate = "${baseStem}_$suffix.gpx"
            suffix++
        }
        return candidate
    }

    internal fun sanitizeFileSegment(raw: String, maxLength: Int = 48): String {
        val sb = StringBuilder(raw.length)
        var lastWasUnderscore = false
        for (ch in raw.trim()) {
            val forbidden = ch.code < 0x20 || ch in "\\/:*?\"<>|"
            val ws = ch.isWhitespace()
            if (forbidden || ws) {
                if (!lastWasUnderscore && sb.isNotEmpty()) {
                    sb.append('_')
                    lastWasUnderscore = true
                }
            } else {
                sb.append(ch)
                lastWasUnderscore = (ch == '_')
            }
        }
        val cleaned = sb.toString().trim('_', '.')
        return if (cleaned.length <= maxLength) cleaned else cleaned.take(maxLength).trimEnd('_', '.')
    }

    private fun prepareExportCacheDir(context: Context): File {
        val dir = File(context.cacheDir, EXPORT_DIR_NAME).apply { mkdirs() }
        runCatching {
            val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
            if (files.size >= MAX_CACHED_EXPORT_FILES) {
                files.drop(MAX_CACHED_EXPORT_FILES - 1).forEach { it.delete() }
            }
        }
        return dir
    }

    private fun shareFile(
        context: Context,
        file: File,
        mimeType: String,
        chooserTitle: String
    ): Boolean = runCatching {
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
        true
    }.getOrDefault(false)

    internal fun escapeXml(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (ch in s) {
            when {
                ch == '&' -> sb.append("&amp;")
                ch == '<' -> sb.append("&lt;")
                ch == '>' -> sb.append("&gt;")
                ch == '"' -> sb.append("&quot;")
                ch == '\'' -> sb.append("&apos;")
                ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    internal fun escapeCsv(value: String): String {
        val sanitized = value.filter { it.code >= 0x20 || it == '\t' || it == '\n' || it == '\r' }
        val needsQuotes = sanitized.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (!needsQuotes) {
            sanitized
        } else {
            "\"${sanitized.replace("\"", "\"\"")}\""
        }
    }
}
