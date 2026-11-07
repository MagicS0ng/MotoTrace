package com.mototrace.app.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.mototrace.app.data.db.MotoTraceDao
import com.mototrace.app.domain.PhotoGeoMatcher
import com.mototrace.app.domain.ScannedMediaPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Compatible MediaStore scanner across Android 8.0 (API 26) ~ Android 15+ (API 35+):
 * - Supports JPG, HEIC, WEBP, DNG formats via AndroidX ExifInterface.
 * - Calls MediaStore.setRequireOriginal() on API 29+ to prevent system redaction of EXIF GPS.
 * - Falls back gracefully to timestamp interpolation along track points when EXIF GPS is absent.
 */
object MediaStorePhotoScanner {

    private const val PRE_BUFFER_MS = 5 * 60_000L
    private const val POST_BUFFER_MS = 10 * 60_000L

    suspend fun scanAndSyncRidePhotos(
        context: Context,
        dao: MotoTraceDao,
        rideId: Long
    ): Int = withContext(Dispatchers.IO) {
        val ride = dao.getRideById(rideId) ?: return@withContext 0
        val trackPoints = dao.getTrackPoints(rideId)
        val windowStartMs = ride.startTimeMs - PRE_BUFFER_MS
        val windowEndMs = maxOf(ride.endTimeMs, System.currentTimeMillis()) + POST_BUFFER_MS

        val scanned = queryMediaStoreWindow(context, windowStartMs, windowEndMs)
        val matchedEntities = PhotoGeoMatcher.matchPhotosToTrack(
            rideId = rideId,
            scannedPhotos = scanned,
            trackPoints = trackPoints
        )

        if (matchedEntities.isNotEmpty()) {
            dao.upsertRidePhotos(matchedEntities)
        }
        val totalPhotos = dao.getRidePhotos(rideId).size
        if (totalPhotos != ride.photoCount) {
            dao.updateRide(ride.copy(photoCount = totalPhotos))
        }
        totalPhotos
    }

    private fun queryMediaStoreWindow(
        context: Context,
        startMs: Long,
        endMs: Long
    ): List<ScannedMediaPhoto> {
        val resolver = context.contentResolver
        val collection: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.RELATIVE_PATH.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q }
                ?: MediaStore.Images.Media.DATA
        )

        val startSec = startMs / 1000L
        val endSec = endMs / 1000L
        val selection = "(${MediaStore.Images.Media.DATE_TAKEN} BETWEEN ? AND ?) OR " +
            "(${MediaStore.Images.Media.DATE_TAKEN} IS NULL AND ${MediaStore.Images.Media.DATE_ADDED} BETWEEN ? AND ?) OR " +
            "(${MediaStore.Images.Media.DATE_TAKEN} = 0 AND ${MediaStore.Images.Media.DATE_ADDED} BETWEEN ? AND ?)"
        val selectionArgs = arrayOf(
            startMs.toString(), endMs.toString(),
            startSec.toString(), endSec.toString(),
            startSec.toString(), endSec.toString()
        )

        val results = mutableListOf<ScannedMediaPhoto>()
        try {
            resolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Images.Media.DATE_TAKEN} ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val takenCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val pathCol = cursor.getColumnIndex(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                        MediaStore.Images.Media.RELATIVE_PATH
                    else
                        MediaStore.Images.Media.DATA
                )

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "IMG_$id"
                    val pathInfo = if (pathCol >= 0) (cursor.getString(pathCol) ?: "") else ""

                    // Skip system screenshots via Android standard Environment directory semantics
                    val screenshotDirName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Environment.DIRECTORY_SCREENSHOTS
                    } else {
                        "Screenshots"
                    }
                    if (pathInfo.contains(screenshotDirName, ignoreCase = true)) {
                        continue
                    }

                    val rawTaken = cursor.getLong(takenCol)
                    val takenMs = if (rawTaken > 0L) rawTaken else cursor.getLong(addedCol) * 1000L
                    if (takenMs !in startMs..endMs) continue

                    val baseUri = ContentUris.withAppendedId(collection, id)
                    val exifTriple = extractExifGpsAndAlt(context, baseUri)

                    results.add(
                        ScannedMediaPhoto(
                            mediaStoreId = id,
                            contentUri = baseUri.toString(),
                            displayName = name,
                            takenAtMs = takenMs,
                            exifLat = exifTriple.first,
                            exifLon = exifTriple.second,
                            exifAltitudeM = exifTriple.third
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            // Permission not granted yet
        }
        return results
    }

    private fun extractExifGpsAndAlt(context: Context, baseUri: Uri): Triple<Double?, Double?, Double?> {
        val resolver = context.contentResolver
        val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                MediaStore.setRequireOriginal(baseUri)
            } catch (_: Exception) {
                baseUri
            }
        } else {
            baseUri
        }

        val stream = try {
            resolver.openInputStream(targetUri)
        } catch (_: SecurityException) {
            try {
                resolver.openInputStream(baseUri)
            } catch (_: Exception) {
                null
            }
        } catch (_: Exception) {
            null
        } ?: return Triple(null, null, null)

        return stream.use { input ->
            try {
                val exif = ExifInterface(input)
                val latLong = exif.latLong
                val alt = exif.getAltitude(Double.NaN).takeIf { !it.isNaN() && it != 0.0 }
                if (latLong != null) {
                    Triple(latLong[0], latLong[1], alt)
                } else {
                    Triple(null, null, alt)
                }
            } catch (_: Exception) {
                Triple(null, null, null)
            }
        }
    }
}
