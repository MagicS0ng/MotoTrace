package com.mototrace.app.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.mototrace.app.compat.PermissionCompatHelper
import com.mototrace.app.data.db.MotoTraceDao
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.RideStatus
import com.mototrace.app.domain.MediaPresenceState
import com.mototrace.app.domain.PhotoGeoMatcher
import com.mototrace.app.domain.ScannedMediaPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/**
 * Compatible MediaStore scanner & gallery-deletion reconciler across Android 8.0 (API 26) ~ Android 15+ (API 35+):
 * - Supports JPG, HEIC, WEBP, DNG formats via AndroidX ExifInterface.
 * - Calls MediaStore.setRequireOriginal() on API 29+ to prevent system redaction of EXIF GPS.
 * - Falls back gracefully to timestamp interpolation along track points when EXIF GPS is absent.
 * - Automatically prunes indexed RidePhotoEntity rows whose underlying gallery item was deleted or moved
 *   to system Trash (IS_TRASHED=1), without touching ride tracks or music segments, and NEVER deletes
 *   indexed metadata when gallery read permission is temporarily revoked.
 */
object MediaStorePhotoScanner {

    private const val PRE_BUFFER_MS = 5 * 60_000L
    private const val POST_BUFFER_MS = 10 * 60_000L

    private data class ExifLocationData(
        val lat: Double?,
        val lon: Double?,
        val altitudeM: Double?
    )

    private val _prunedUrisFlow = MutableSharedFlow<Set<String>>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** Emits sets of `contentUri` strings whenever deleted/trashed gallery photos are pruned from Room. */
    val prunedUrisFlow: SharedFlow<Set<String>> = _prunedUrisFlow.asSharedFlow()

    suspend fun scanAndSyncRidePhotos(
        context: Context,
        dao: MotoTraceDao,
        rideId: Long
    ): Int = withContext(Dispatchers.IO) {
        val ride = dao.getRideById(rideId) ?: return@withContext 0
        val existingPhotos = dao.getRidePhotos(rideId)
        val perms = PermissionCompatHelper.inspect(context)
        if (!perms.hasMediaRead && !perms.hasPartialMediaOnly) {
            return@withContext existingPhotos.size
        }

        val trackPoints = dao.getTrackPoints(rideId)
        val windowStartMs = ride.startTimeMs - PRE_BUFFER_MS
        val effectiveEndMs = if (ride.status == RideStatus.FINISHED) {
            ride.endTimeMs
        } else {
            maxOf(ride.endTimeMs, System.currentTimeMillis())
        }
        val windowEndMs = effectiveEndMs + POST_BUFFER_MS

        val scanned = queryMediaStoreWindow(context, windowStartMs, windowEndMs)
        val matchedEntities = PhotoGeoMatcher.matchPhotosToTrack(
            rideId = rideId,
            scannedPhotos = scanned,
            trackPoints = trackPoints
        )

        val presenceByMediaId = inspectMediaPresence(context, existingPhotos)
        val diff = PhotoGeoMatcher.computeSyncDiff(
            existingPhotos = existingPhotos,
            matchedFromScan = matchedEntities,
            presenceByMediaId = presenceByMediaId
        )

        val totalPhotos = dao.applyPhotoSync(
            toUpsert = diff.toUpsert,
            toDelete = diff.toDelete,
            rideId = rideId
        )
        if (diff.toDelete.isNotEmpty()) {
            _prunedUrisFlow.tryEmit(diff.toDelete.map { it.contentUri }.toSet())
        }
        totalPhotos
    }

    /**
     * Lightweight batch reconciliation across all indexed ride photos (e.g. on foreground resume or
     * MediaStore ContentObserver notification). Removes only photos confirmed deleted/trashed in Gallery.
     */
    suspend fun reconcileAllIndexedPhotos(
        context: Context,
        dao: MotoTraceDao
    ): Int = withContext(Dispatchers.IO) {
        val allExisting = dao.getAllPhotos()
        if (allExisting.isEmpty()) return@withContext 0

        reconcileIndexedPhotos(context, dao, allExisting)
    }

    /**
     * Reconciles a single ride's indexed photos and returns the remaining valid list (e.g. prior to GPX export).
     */
    suspend fun reconcileRidePhotos(
        context: Context,
        dao: MotoTraceDao,
        rideId: Long
    ): List<RidePhotoEntity> = withContext(Dispatchers.IO) {
        val existing = dao.getRidePhotos(rideId)
        if (existing.isEmpty()) return@withContext emptyList()

        if (reconcileIndexedPhotos(context, dao, existing) > 0) {
            dao.getRidePhotos(rideId)
        } else {
            existing
        }
    }

    /**
     * On-demand self-healing check triggered when Coil or MapLibre thumbnail loader fails to open a URI
     * (catches raw file-manager deletions before MediaScanner updates MediaStore).
     */
    suspend fun verifyAndPrunePhotoOnReadError(
        context: Context,
        dao: MotoTraceDao,
        photo: RidePhotoEntity
    ): MediaPresenceState = withContext(Dispatchers.IO) {
        val presence = inspectMediaPresence(
            context = context,
            photos = listOf(photo),
            forceOpenStreamCheck = true
        )[photo.mediaStoreId] ?: MediaPresenceState.UNKNOWN_NO_PERMISSION

        if (presence == MediaPresenceState.DELETED_OR_TRASHED) {
            val matchingRows = dao.getPhotosByMediaStoreId(photo.mediaStoreId)
                .ifEmpty { listOf(photo) }
            pruneAndNotify(dao, matchingRows, additionalUris = setOf(photo.contentUri))
        }
        presence
    }

    private suspend fun reconcileIndexedPhotos(
        context: Context,
        dao: MotoTraceDao,
        existing: List<RidePhotoEntity>
    ): Int {
        val diff = PhotoGeoMatcher.computeSyncDiff(
            existingPhotos = existing,
            matchedFromScan = null,
            presenceByMediaId = inspectMediaPresence(context, existing)
        )
        pruneAndNotify(dao, diff.toDelete)
        return diff.toDelete.size
    }

    private suspend fun pruneAndNotify(
        dao: MotoTraceDao,
        photos: List<RidePhotoEntity>,
        additionalUris: Set<String> = emptySet()
    ) {
        if (photos.isEmpty()) return
        dao.prunePhotosAndRefreshCounts(photos)
        _prunedUrisFlow.tryEmit(photos.mapTo(mutableSetOf()) { it.contentUri } + additionalUris)
    }

    fun inspectMediaPresence(
        context: Context,
        photos: List<RidePhotoEntity>,
        forceOpenStreamCheck: Boolean = false
    ): Map<Long, MediaPresenceState> {
        if (photos.isEmpty()) return emptyMap()
        val perms = PermissionCompatHelper.inspect(context)
        if (!perms.hasMediaRead && !perms.hasPartialMediaOnly) {
            return photos.associate { it.mediaStoreId to MediaPresenceState.UNKNOWN_NO_PERMISSION }
        }

        val resolver = context.contentResolver
        val collection: Uri = mediaCollectionUri()
        val result = mutableMapOf<Long, MediaPresenceState>()
        val byMediaId = photos.associateBy { it.mediaStoreId }
        val allIds = byMediaId.keys.toList()

        if (perms.hasMediaRead) {
            for (chunk in allIds.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                val foundAlive = mutableSetOf<Long>()
                var querySucceeded = false

                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val queryArgs = Bundle().apply {
                            putString(
                                ContentResolver.QUERY_ARG_SQL_SELECTION,
                                "${MediaStore.Images.Media._ID} IN ($placeholders)"
                            )
                            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                        }
                        resolver.query(
                            collection,
                            arrayOf(
                                MediaStore.Images.Media._ID,
                                MediaStore.MediaColumns.IS_TRASHED,
                                MediaStore.MediaColumns.IS_PENDING
                            ),
                            queryArgs,
                            null
                        )?.use { c ->
                            querySucceeded = true
                            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                            val trashCol = c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                            val pendCol = c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                            while (c.moveToNext()) {
                                val id = c.getLong(idCol)
                                val trashed = if (trashCol >= 0) c.getInt(trashCol) != 0 else false
                                val pending = if (pendCol >= 0) c.getInt(pendCol) != 0 else false
                                if (!trashed && !pending) {
                                    foundAlive.add(id)
                                }
                            }
                        }
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        resolver.query(
                            collection,
                            arrayOf(MediaStore.Images.Media._ID, MediaStore.MediaColumns.IS_PENDING),
                            "${MediaStore.Images.Media._ID} IN ($placeholders)",
                            args,
                            null
                        )?.use { c ->
                            querySucceeded = true
                            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                            val pendCol = c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                            while (c.moveToNext()) {
                                val id = c.getLong(idCol)
                                val pending = if (pendCol >= 0) c.getInt(pendCol) != 0 else false
                                if (!pending) {
                                    foundAlive.add(id)
                                }
                            }
                        }
                    } else {
                        resolver.query(
                            collection,
                            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATA),
                            "${MediaStore.Images.Media._ID} IN ($placeholders)",
                            args,
                            null
                        )?.use { c ->
                            querySucceeded = true
                            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                            val dataCol = c.getColumnIndex(MediaStore.Images.Media.DATA)
                            while (c.moveToNext()) {
                                val id = c.getLong(idCol)
                                val path = if (dataCol >= 0) c.getString(dataCol) else null
                                if (path.isNullOrBlank() || File(path).exists()) {
                                    foundAlive.add(id)
                                }
                            }
                        }
                    }
                } catch (_: SecurityException) {
                    querySucceeded = false
                } catch (_: Exception) {
                    querySucceeded = false
                }

                if (!querySucceeded) {
                    chunk.forEach { id -> result[id] = MediaPresenceState.UNKNOWN_NO_PERMISSION }
                } else {
                    chunk.forEach { id ->
                        result[id] = when {
                            id !in foundAlive -> MediaPresenceState.DELETED_OR_TRASHED
                            forceOpenStreamCheck -> {
                                val entity = byMediaId[id]
                                if (entity != null) probeUriStreamPresence(resolver, entity.contentUri)
                                else MediaPresenceState.PRESENT
                            }
                            else -> MediaPresenceState.PRESENT
                        }
                    }
                }
            }
        } else {
            // Android 14+ Selected Photos Access (READ_MEDIA_VISUAL_USER_SELECTED only):
            // Non-selected photos are omitted from MediaStore cursors, so distinguish IS_TRASHED /
            // FileNotFoundException (truly deleted) from SecurityException (still exists, unselected).
            for (chunk in allIds.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                val explicitState = mutableMapOf<Long, MediaPresenceState>()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        val queryArgs = Bundle().apply {
                            putString(
                                ContentResolver.QUERY_ARG_SQL_SELECTION,
                                "${MediaStore.Images.Media._ID} IN ($placeholders)"
                            )
                            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                        }
                        resolver.query(
                            collection,
                            arrayOf(MediaStore.Images.Media._ID, MediaStore.MediaColumns.IS_TRASHED),
                            queryArgs,
                            null
                        )?.use { c ->
                            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                            val trashCol = c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                            while (c.moveToNext()) {
                                val id = c.getLong(idCol)
                                val trashed = if (trashCol >= 0) c.getInt(trashCol) != 0 else false
                                explicitState[id] = if (trashed) {
                                    MediaPresenceState.DELETED_OR_TRASHED
                                } else {
                                    MediaPresenceState.PRESENT
                                }
                            }
                        }
                    } catch (_: Exception) {
                        // Fall through to per-URI descriptor check
                    }
                }

                chunk.forEach { id ->
                    val known = explicitState[id]
                    val entity = byMediaId[id]
                    result[id] = when {
                        known == MediaPresenceState.DELETED_OR_TRASHED -> MediaPresenceState.DELETED_OR_TRASHED
                        known == MediaPresenceState.PRESENT && !forceOpenStreamCheck -> MediaPresenceState.PRESENT
                        entity != null -> probeUriStreamPresence(resolver, entity.contentUri)
                        else -> MediaPresenceState.UNKNOWN_NO_PERMISSION
                    }
                }
            }
        }

        return result
    }

    private fun probeUriStreamPresence(resolver: ContentResolver, contentUri: String): MediaPresenceState {
        val uri = runCatching { Uri.parse(contentUri) }.getOrNull()
            ?: return MediaPresenceState.DELETED_OR_TRASHED
        return try {
            val afd = resolver.openAssetFileDescriptor(uri, "r")
            if (afd != null) {
                runCatching { afd.close() }
                MediaPresenceState.PRESENT
            } else {
                MediaPresenceState.DELETED_OR_TRASHED
            }
        } catch (_: FileNotFoundException) {
            MediaPresenceState.DELETED_OR_TRASHED
        } catch (_: SecurityException) {
            MediaPresenceState.UNKNOWN_NO_PERMISSION
        } catch (_: Exception) {
            MediaPresenceState.UNKNOWN_NO_PERMISSION
        }
    }

    private fun mediaCollectionUri(): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

    private fun queryMediaStoreWindow(
        context: Context,
        startMs: Long,
        endMs: Long
    ): List<ScannedMediaPhoto> {
        val resolver = context.contentResolver
        val collection: Uri = mediaCollectionUri()

        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_TAKEN)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    MediaStore.Images.Media.RELATIVE_PATH
                else
                    MediaStore.Images.Media.DATA
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.IS_PENDING)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.MediaColumns.IS_TRASHED)
            }
        }.toTypedArray()

        val startSec = startMs / 1000L
        val endSec = endMs / 1000L
        val timeClause = "((${MediaStore.Images.Media.DATE_TAKEN} BETWEEN ? AND ?) OR " +
            "(${MediaStore.Images.Media.DATE_TAKEN} IS NULL AND ${MediaStore.Images.Media.DATE_ADDED} BETWEEN ? AND ?) OR " +
            "(${MediaStore.Images.Media.DATE_TAKEN} = 0 AND ${MediaStore.Images.Media.DATE_ADDED} BETWEEN ? AND ?))"
        val visibilityClause = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                " AND (${MediaStore.MediaColumns.IS_TRASHED} = 0 OR ${MediaStore.MediaColumns.IS_TRASHED} IS NULL)" +
                    " AND (${MediaStore.MediaColumns.IS_PENDING} = 0 OR ${MediaStore.MediaColumns.IS_PENDING} IS NULL)"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                " AND (${MediaStore.MediaColumns.IS_PENDING} = 0 OR ${MediaStore.MediaColumns.IS_PENDING} IS NULL)"
            else -> ""
        }
        val selection = timeClause + visibilityClause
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
                val pendCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                } else -1
                val trashCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                } else -1

                while (cursor.moveToNext()) {
                    if (pendCol >= 0 && cursor.getInt(pendCol) != 0) continue
                    if (trashCol >= 0 && cursor.getInt(trashCol) != 0) continue

                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "IMG_$id"
                    val pathInfo = if (pathCol >= 0) (cursor.getString(pathCol) ?: "") else ""

                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                        pathInfo.isNotBlank() &&
                        !File(pathInfo).exists()
                    ) {
                        continue
                    }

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
                    val exifData = probeAndExtractExif(context, baseUri) ?: continue

                    results.add(
                        ScannedMediaPhoto(
                            mediaStoreId = id,
                            contentUri = baseUri.toString(),
                            displayName = name,
                            takenAtMs = takenMs,
                            exifLat = exifData.lat,
                            exifLon = exifData.lon,
                            exifAltitudeM = exifData.altitudeM
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            // Permission not granted yet
        }
        return results
    }

    /**
     * Opens the MediaStore stream to verify the underlying file actually exists on disk, then parses EXIF.
     * Returns `null` if the file stream cannot be opened (e.g. deleted file / FileNotFoundException),
     * preventing ghost MediaStore rows from being interpolated onto a track.
     */
    private fun probeAndExtractExif(context: Context, baseUri: Uri): ExifLocationData? {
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
        } catch (_: FileNotFoundException) {
            null
        } catch (_: Exception) {
            if (targetUri != baseUri) {
                try {
                    resolver.openInputStream(baseUri)
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
        } ?: return null

        return stream.use { input ->
            try {
                val exif = ExifInterface(input)
                val latLong = exif.latLong
                val alt = exif.getAltitude(Double.NaN).takeIf { !it.isNaN() && it != 0.0 }
                if (latLong != null) {
                    ExifLocationData(latLong[0], latLong[1], alt)
                } else {
                    ExifLocationData(null, null, alt)
                }
            } catch (_: Exception) {
                ExifLocationData(null, null, null)
            }
        }
    }
}
