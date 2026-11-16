package com.mototrace.app.demo

import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.mototrace.app.MainActivity
import com.mototrace.app.data.db.*
import com.mototrace.app.util.CoordTransform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.OffsetDateTime
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.sin

/** Explicit adb entry point, excluded from release builds. */
class DemoDataActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = TextView(this).apply {
            text = "正在准备演示数据…"
            setPadding(48, 100, 48, 48)
        }
        setContentView(status)
        lifecycleScope.launch {
            try {
                check(Build.VERSION.SDK_INT >= 29) { "演示数据导入需要 Android 10 或以上" }
                val action = intent.getStringExtra("action") ?: "seed"
                require(action in setOf("seed", "clear")) { "action 必须是 seed 或 clear" }
                val summary = withContext(Dispatchers.IO) {
                    importMutex.withLock { prepareDemoData(action == "clear") }
                }
                Log.i("MotoTraceDemo", "${intent.getStringExtra("request")}: $summary")
                startActivity(Intent(this@DemoDataActivity, MainActivity::class.java))
                finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("MotoTraceDemo", "${intent.getStringExtra("request")}: FAILED: ${error.message}", error)
                status.text = "演示数据准备失败：${error.message}"
            }
        }
    }

    private suspend fun prepareDemoData(clearOnly: Boolean): String {
        val db = AppDatabase.get(this)
        val dao = db.dao()
        check(dao.findLatestUnfinishedRide() == null) { "请先结束当前骑行，再导入或清理演示数据" }
        val oldPhotos = demoRides.flatMap { spec ->
            val existing = dao.getRideById(spec.id)
            check(existing == null || existing.title.startsWith("[DEMO]")) { "演示 ID 与已有记录冲突" }
            dao.getRidePhotos(spec.id)
        }
        val routes = assets.open("demo-routes.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONArray("routes")
        }
        val createdUris = mutableListOf<Uri>()
        var committed = false
        try {
            val prepared = if (clearOnly) emptyList() else demoRides.mapIndexed { rideIndex, spec ->
                val geometry = routes.getJSONArray(rideIndex)
                val coordinates = (0 until geometry.length()).map { index ->
                    val coordinate = geometry.getJSONArray(index)
                    coordinate.getDouble(1) to coordinate.getDouble(0)
                }
                val points = spec.trackPoints(coordinates)
                val photos = listOf(0.22, 0.52, 0.81).mapIndexed { photoIndex, fraction ->
                    val point = points[(points.lastIndex * fraction).toInt()]
                    val name = "MotoTrace_DEMO_${rideIndex + 1}_${photoIndex + 1}.jpg"
                    val uri = createDemoPhoto(name, point, rideIndex, photoIndex, createdUris)
                    RidePhotoEntity(
                        rideId = spec.id, mediaStoreId = ContentUris.parseId(uri),
                        contentUri = uri.toString(), displayName = name,
                        takenAtMs = point.timestampMs, lat = point.lat, lon = point.lon,
                        altitudeM = point.altitudeM, isInterpolated = true
                    )
                }
                val songs = listOf("向湖而行", "山间来信", "风经过的地方", "日落之前", "慢慢回家")
                val music = songs.mapIndexed { index, title ->
                    val start = points[index * points.lastIndex / songs.size]
                    val end = points[(index + 1) * points.lastIndex / songs.size]
                    RideMusicSegmentEntity(
                        rideId = spec.id, title = title, artist = "MotoTrace Demo",
                        album = "虚构旅途 · ${rideIndex + 1}", sourcePackage = "",
                        startedAtMs = start.timestampMs, endedAtMs = end.timestampMs,
                        startLat = start.lat, startLon = start.lon, startAltitudeM = start.altitudeM
                    )
                }
                val distance = points.zipWithNext().sumOf { (a, b) ->
                    CoordTransform.haversineMeters(a.lat, a.lon, b.lat, b.lon)
                }
                PreparedRide(
                    RideEntity(
                        id = spec.id, title = spec.title, status = RideStatus.FINISHED,
                        startTimeMs = points.first().timestampMs, endTimeMs = points.last().timestampMs,
                        distanceMeters = distance, maxAltitudeM = points.maxOf { it.altitudeM ?: 0.0 },
                        maxSpeedMps = points.maxOf { it.speedMps }, pointCount = points.size, photoCount = photos.size
                    ), points, photos, music
                )
            }
            db.withTransaction {
                check(dao.findLatestUnfinishedRide() == null) { "骑行已开始，取消演示数据操作" }
                demoRides.forEach { dao.deleteRide(it.id) }
                prepared.forEach {
                    dao.insertRide(it.ride)
                    dao.insertTrackPoints(it.points)
                    dao.upsertRidePhotos(it.photos)
                    dao.insertMusicSegments(it.music)
                }
            }
            committed = true
            oldPhotos.filter { it.displayName.startsWith("MotoTrace_DEMO_") }.forEach {
                contentResolver.delete(Uri.parse(it.contentUri), null, null)
            }
            return if (clearOnly) "CLEARED: demo rides and photos" else
                "SEEDED: ${prepared.size} rides, ${prepared.sumOf { it.points.size }} points, " +
                    "${prepared.sumOf { it.photos.size }} photos, ${prepared.sumOf { it.music.size }} music segments"
        } finally {
            if (!committed) createdUris.forEach { contentResolver.delete(it, null, null) }
        }
    }

    @android.annotation.TargetApi(29)
    private fun createDemoPhoto(
        name: String, point: TrackPointEntity, rideIndex: Int, photoIndex: Int, created: MutableList<Uri>
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MotoTraceDemo")
            put(MediaStore.Images.Media.DATE_TAKEN, point.timestampMs)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = checkNotNull(contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        created.add(uri)
        val bitmap = drawDemoLandscape(rideIndex, photoIndex)
        try {
            checkNotNull(contentResolver.openOutputStream(uri)).use {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it))
            }
        } finally {
            bitmap.recycle()
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        values.put(MediaStore.Images.Media.DATE_TAKEN, point.timestampMs)
        check(contentResolver.update(uri, values, null, null) == 1)
        return uri
    }

    companion object {
        private val importMutex = Mutex()
    }
}

private data class PreparedRide(
    val ride: RideEntity, val points: List<TrackPointEntity>,
    val photos: List<RidePhotoEntity>, val music: List<RideMusicSegmentEntity>
)

private data class DemoRide(
    val id: Long, val title: String, val start: String, val durationMinutes: Int,
    val baseAltitude: Double, val climb: Double
) {
    fun trackPoints(geometry: List<Pair<Double, Double>>): List<TrackPointEntity> {
        val cumulative = mutableListOf(0.0)
        geometry.zipWithNext().forEach { (a, b) ->
            cumulative.add(cumulative.last() + CoordTransform.haversineMeters(a.first, a.second, b.first, b.second))
        }
        var segment = 1
        val coordinates = (0..240).map { index ->
            val distance = cumulative.last() * index / 240.0
            while (segment < geometry.lastIndex && cumulative[segment] < distance) segment++
            val length = cumulative[segment] - cumulative[segment - 1]
            val t = if (length == 0.0) 0.0 else (distance - cumulative[segment - 1]) / length
            val a = geometry[segment - 1]
            val b = geometry[segment]
            (a.first + (b.first - a.first) * t) to (a.second + (b.second - a.second) * t)
        }
        val startMs = OffsetDateTime.parse(start).toInstant().toEpochMilli()
        val intervalMs = durationMinutes * 60_000L / (coordinates.size - 1)
        return coordinates.mapIndexed { index, (lat, lon) ->
            val previous = coordinates[maxOf(0, index - 1)]
            val fraction = index.toDouble() / coordinates.lastIndex
            TrackPointEntity(
                rideId = id, timestampMs = startMs + index * intervalMs, lat = lat, lon = lon,
                altitudeM = baseAltitude + climb * sin(PI * fraction) + 9 * sin(8 * PI * fraction),
                speedMps = (CoordTransform.haversineMeters(previous.first, previous.second, lat, lon) /
                    (intervalMs / 1000.0)).toFloat(), accuracyM = 5f
            )
        }
    }
}

// Road geometry and its attribution live in debug assets; all ride measurements are synthetic.
private val demoRides = listOf(
    DemoRide(-9001, "[DEMO] 洱海边，追一场日落", "2026-05-03T16:20:00+08:00", 92, 1970.0, 85.0),
    DemoRide(-9002, "[DEMO] 苍山脚下的清晨", "2026-05-02T08:10:00+08:00", 76, 2020.0, 460.0),
    DemoRide(-9003, "[DEMO] 向着湖面的风", "2026-05-01T10:00:00+08:00", 108, 1980.0, 145.0)
)

private fun drawDemoLandscape(rideIndex: Int, photoIndex: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val sunset = rideIndex == 0
    paint.shader = LinearGradient(0f, 0f, 0f, 900f,
        if (sunset) intArrayOf(0xFFEBB290.toInt(), 0xFFF7D8AD.toInt(), 0xFF618E97.toInt())
        else intArrayOf(0xFF96C9DA.toInt(), 0xFFD9E9DD.toInt(), 0xFF3B7D84.toInt()),
        null, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, 1200f, 900f, paint)
    paint.shader = null
    paint.color = 0xFFFFE9BD.toInt()
    canvas.drawCircle(880f - photoIndex * 170, 210f + photoIndex * 25, 64f, paint)
    for (layer in 0..2) {
        paint.color = intArrayOf(0xFF74969D.toInt(), 0xFF527A7F.toInt(), 0xFF2C565A.toInt())[layer]
        val path = Path().apply {
            moveTo(0f, 600f + layer * 45)
            for (x in 0..1200 step 30) {
                val y = 440 + layer * 80 - 90 * sin(x / 210.0 + layer + photoIndex)
                lineTo(x.toFloat(), y.toFloat())
            }
            lineTo(1200f, 900f); lineTo(0f, 900f); close()
        }
        canvas.drawPath(path, paint)
    }
    paint.color = if (sunset) 0xFF9AB8B6.toInt() else 0xFF8EC1C8.toInt()
    canvas.drawPath(Path().apply {
        moveTo(0f, 680f); cubicTo(390f, 590f, 620f, 880f, 1200f, 670f)
        lineTo(1200f, 900f); lineTo(0f, 900f); close()
    }, paint)
    paint.color = 0xFFF9F4E6.toInt()
    paint.textSize = 27f
    canvas.drawText("M O T O T R A C E   /   D E M O", 55f, 815f, paint)
    paint.textSize = 18f
    canvas.drawText("ILLUSTRATED MEMORY  0${rideIndex + 1} / 0${photoIndex + 1}", 55f, 850f, paint)
    return bitmap
}
