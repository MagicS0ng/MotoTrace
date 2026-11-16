package com.mototrace.app.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface MotoTraceDao {

    @Query("SELECT * FROM rides ORDER BY startTimeMs DESC")
    fun observeAllRides(): Flow<List<RideEntity>>

    @Query("SELECT * FROM rides WHERE id = :rideId LIMIT 1")
    suspend fun getRideById(rideId: Long): RideEntity?

    @Query(
        "SELECT * FROM rides WHERE status IN ('${RideStatus.RECORDING}', '${RideStatus.PAUSED}') ORDER BY endTimeMs DESC LIMIT 1"
    )
    suspend fun findLatestUnfinishedRide(): RideEntity?

    @Insert
    suspend fun insertRide(ride: RideEntity): Long

    @Update
    suspend fun updateRide(ride: RideEntity)

    @Query("DELETE FROM rides WHERE id = :rideId")
    suspend fun deleteRide(rideId: Long)

    @Insert
    suspend fun insertTrackPoints(points: List<TrackPointEntity>)

    @Insert
    suspend fun insertTrackPoint(point: TrackPointEntity): Long

    @Query("SELECT * FROM track_points WHERE rideId = :rideId ORDER BY timestampMs ASC")
    suspend fun getTrackPoints(rideId: Long): List<TrackPointEntity>

    @Query("SELECT * FROM track_points WHERE rideId = :rideId ORDER BY timestampMs DESC LIMIT 1")
    suspend fun getLatestPointForRide(rideId: Long): TrackPointEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRidePhotos(photos: List<RidePhotoEntity>)

    @Query("SELECT * FROM ride_photos WHERE rideId = :rideId ORDER BY takenAtMs ASC")
    suspend fun getRidePhotos(rideId: Long): List<RidePhotoEntity>

    @Query("SELECT * FROM ride_photos ORDER BY takenAtMs ASC")
    fun observeAllPhotos(): Flow<List<RidePhotoEntity>>

    @Query("SELECT * FROM ride_photos ORDER BY takenAtMs ASC")
    suspend fun getAllPhotos(): List<RidePhotoEntity>

    @Query("SELECT * FROM ride_photos WHERE mediaStoreId = :mediaStoreId")
    suspend fun getPhotosByMediaStoreId(mediaStoreId: Long): List<RidePhotoEntity>

    @Query("DELETE FROM ride_photos WHERE id IN (:ids)")
    suspend fun deletePhotosByIds(ids: List<Long>)

    @Query("UPDATE rides SET photoCount = (SELECT COUNT(*) FROM ride_photos WHERE rideId = :rideId) WHERE id = :rideId")
    suspend fun refreshRidePhotoCount(rideId: Long)

    @Transaction
    suspend fun prunePhotosAndRefreshCounts(stalePhotos: List<RidePhotoEntity>) {
        if (stalePhotos.isEmpty()) return
        val affectedRideIds = stalePhotos.map { it.rideId }.distinct()
        stalePhotos.map { it.id }.chunked(200).forEach { chunk ->
            deletePhotosByIds(chunk)
        }
        affectedRideIds.forEach { rId ->
            refreshRidePhotoCount(rId)
        }
    }

    @Transaction
    suspend fun applyPhotoSync(
        toUpsert: List<RidePhotoEntity>,
        toDelete: List<RidePhotoEntity>,
        rideId: Long
    ): Int {
        if (toUpsert.isNotEmpty()) {
            upsertRidePhotos(toUpsert)
        }
        if (toDelete.isNotEmpty()) {
            toDelete.map { it.id }.chunked(200).forEach { chunk ->
                deletePhotosByIds(chunk)
            }
        }
        val currentPhotos = getRidePhotos(rideId)
        val ride = getRideById(rideId)
        if (ride != null && ride.photoCount != currentPhotos.size) {
            refreshRidePhotoCount(rideId)
        }
        return currentPhotos.size
    }

    @Query("SELECT * FROM track_points ORDER BY timestampMs ASC")
    fun observeAllTrackPoints(): Flow<List<TrackPointEntity>>

    @Insert
    suspend fun insertMusicSegment(segment: RideMusicSegmentEntity): Long

    @Insert
    suspend fun insertMusicSegments(segments: List<RideMusicSegmentEntity>)

    @Update
    suspend fun updateMusicSegment(segment: RideMusicSegmentEntity)

    @Query("SELECT * FROM ride_music_segments WHERE rideId = :rideId ORDER BY startedAtMs ASC")
    suspend fun getRideMusicSegments(rideId: Long): List<RideMusicSegmentEntity>

    @Query("SELECT * FROM ride_music_segments WHERE rideId = :rideId ORDER BY startedAtMs DESC LIMIT 1")
    suspend fun getLatestMusicSegmentForRide(rideId: Long): RideMusicSegmentEntity?

    @Query("SELECT * FROM ride_music_segments ORDER BY startedAtMs ASC")
    fun observeAllMusicSegments(): Flow<List<RideMusicSegmentEntity>>

    @Transaction
    suspend fun mergeRides(targetRideId: Long, sourceRideId: Long) {
        val target = getRideById(targetRideId) ?: return
        val source = getRideById(sourceRideId) ?: return
        val srcPoints = getTrackPoints(sourceRideId).map { it.copy(id = 0, rideId = targetRideId) }
        val srcPhotos = getRidePhotos(sourceRideId).map { it.copy(id = 0, rideId = targetRideId) }
        val srcMusic = getRideMusicSegments(sourceRideId).map { it.copy(id = 0, rideId = targetRideId) }
        insertTrackPoints(srcPoints)
        upsertRidePhotos(srcPhotos)
        if (srcMusic.isNotEmpty()) {
            insertMusicSegments(srcMusic)
        }

        val allPoints = getTrackPoints(targetRideId)
        val allPhotos = getRidePhotos(targetRideId)
        updateRide(
            target.copy(
                startTimeMs = minOf(target.startTimeMs, source.startTimeMs),
                endTimeMs = maxOf(target.endTimeMs, source.endTimeMs),
                distanceMeters = target.distanceMeters + source.distanceMeters,
                maxAltitudeM = maxOf(target.maxAltitudeM, source.maxAltitudeM),
                maxSpeedMps = maxOf(target.maxSpeedMps, source.maxSpeedMps),
                pointCount = allPoints.size,
                photoCount = allPhotos.size
            )
        )
        deleteRide(sourceRideId)
    }
}
