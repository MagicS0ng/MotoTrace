package com.mototrace.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object RideStatus {
    const val RECORDING = "RECORDING"
    const val PAUSED = "PAUSED"
    const val FINISHED = "FINISHED"
}

@Entity(tableName = "rides")
data class RideEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val status: String = RideStatus.RECORDING,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val distanceMeters: Double = 0.0,
    val maxAltitudeM: Double = 0.0,
    val maxSpeedMps: Float = 0f,
    val pointCount: Int = 0,
    val photoCount: Int = 0
)

@Entity(
    tableName = "track_points",
    foreignKeys = [
        ForeignKey(
            entity = RideEntity::class,
            parentColumns = ["id"],
            childColumns = ["rideId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("rideId"), Index("timestampMs")]
)
data class TrackPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rideId: Long,
    val timestampMs: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double?,
    val speedMps: Float,
    val accuracyM: Float
)

@Entity(
    tableName = "ride_photos",
    foreignKeys = [
        ForeignKey(
            entity = RideEntity::class,
            parentColumns = ["id"],
            childColumns = ["rideId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("rideId"),
        Index(value = ["rideId", "mediaStoreId"], unique = true)
    ]
)
data class RidePhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rideId: Long,
    val mediaStoreId: Long,
    val contentUri: String,
    val displayName: String,
    val takenAtMs: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double?,
    val isInterpolated: Boolean = false
)

@Entity(
    tableName = "ride_music_segments",
    foreignKeys = [
        ForeignKey(
            entity = RideEntity::class,
            parentColumns = ["id"],
            childColumns = ["rideId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("rideId"),
        Index("startedAtMs")
    ]
)
data class RideMusicSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rideId: Long,
    val title: String,
    val artist: String,
    val album: String = "",
    val sourcePackage: String = "",
    val startedAtMs: Long,
    val endedAtMs: Long,
    val startLat: Double,
    val startLon: Double,
    val startAltitudeM: Double?,
    val playCount: Int = 1
) {
    val displayLabel: String
        get() = if (artist.isNotBlank()) "$title - $artist" else title
}
