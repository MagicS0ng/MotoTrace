package com.mototrace.app

import com.mototrace.app.compat.LiveNotificationHelper
import com.mototrace.app.data.DistanceUnitMode
import com.mototrace.app.data.DistanceUnitSystem
import com.mototrace.app.data.RideExportBundle
import com.mototrace.app.data.RideExporter
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideMusicSegmentEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.RideStatus
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.ui.UiFormatters
import com.mototrace.app.ui.labelRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneOffset
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class ExportAndLocalizationTest {

    @Test
    fun `distance unit system resolves imperial for US and UK road locales and respects unicode ms extension`() {
        assertEquals(DistanceUnitSystem.IMPERIAL, DistanceUnitSystem.fromLocale(Locale.US))
        assertEquals(DistanceUnitSystem.IMPERIAL, DistanceUnitSystem.fromLocale(Locale.UK))
        assertEquals(DistanceUnitSystem.IMPERIAL, DistanceUnitSystem.fromLocale(Locale("my", "MM")))
        assertEquals(DistanceUnitSystem.IMPERIAL, DistanceUnitSystem.fromLocale(Locale("en", "LR")))

        assertEquals(DistanceUnitSystem.METRIC, DistanceUnitSystem.fromLocale(Locale.SIMPLIFIED_CHINESE))
        assertEquals(DistanceUnitSystem.METRIC, DistanceUnitSystem.fromLocale(Locale.CANADA))
        assertEquals(DistanceUnitSystem.METRIC, DistanceUnitSystem.fromLocale(Locale.GERMANY))
        assertEquals(DistanceUnitSystem.METRIC, DistanceUnitSystem.fromLocale(Locale.JAPAN))

        // Android 14+ Regional Preferences Unicode extension override (-u-ms-*)
        val canadaImperialOverride = Locale.forLanguageTag("en-CA-u-ms-ussystem")
        assertEquals(DistanceUnitSystem.IMPERIAL, DistanceUnitSystem.fromLocale(canadaImperialOverride))

        val usMetricOverride = Locale.forLanguageTag("en-US-u-ms-metric")
        assertEquals(DistanceUnitSystem.METRIC, DistanceUnitSystem.fromLocale(usMetricOverride))

        // Explicit user mode overrides locale auto-detection
        assertEquals(DistanceUnitSystem.METRIC, DistanceUnitMode.METRIC.resolve(Locale.US))
        assertEquals(DistanceUnitSystem.IMPERIAL, DistanceUnitMode.IMPERIAL.resolve(Locale.CHINA))
    }

    @Test
    fun `metric and imperial conversions format distance, elevation, and compact live chips accurately`() {
        // 16,093.44 m == 10.0 mi == 16.1 km
        assertEquals("16.1", UiFormatters.formatMajorDistanceFromMeters(16_093.44, DistanceUnitSystem.METRIC))
        assertEquals("10.0", UiFormatters.formatMajorDistanceFromMeters(16_093.44, DistanceUnitSystem.IMPERIAL))

        // 1000 m == 3281 ft
        assertEquals(1000, UiFormatters.metersToElevationValue(1000.0, DistanceUnitSystem.METRIC))
        assertEquals(3281, UiFormatters.metersToElevationValue(1000.0, DistanceUnitSystem.IMPERIAL))

        // Live Update status chip strictly <= 7 chars in both metric and imperial
        val miDecimal = LiveNotificationHelper.formatCompactKmChip(
            distanceMeters = 16_093.44,
            context = null,
            unitSystem = DistanceUnitSystem.IMPERIAL
        )
        assertEquals("10.0mi", miDecimal)
        assertTrue(miDecimal.length <= 7)

        val miLarge = LiveNotificationHelper.formatCompactKmChip(
            distanceMeters = 400_000.0,
            context = null,
            unitSystem = DistanceUnitSystem.IMPERIAL
        )
        assertEquals("248mi", miLarge)
        assertTrue(miLarge.length <= 7)

        val miCapped = LiveNotificationHelper.formatCompactKmChip(
            distanceMeters = 30_000_000.0,
            context = null,
            unitSystem = DistanceUnitSystem.IMPERIAL
        )
        assertEquals("9999mi", miCapped)
        assertTrue(miCapped.length <= 7)

        val modeResIds = DistanceUnitMode.entries.map { it.labelRes }
        assertEquals(DistanceUnitMode.entries.size, modeResIds.toSet().size)
        modeResIds.forEach { assertNotEquals(0, it) }
    }

    @Test
    fun `single GPX export produces well-formed GPX 1_1 XML with ordered metadata, photo & music waypoints, and track`() {
        val baseMs = 1_715_000_000_000L
        val ride = RideEntity(
            id = 42L,
            title = "Mountain Pass & Sunset <Run>",
            status = RideStatus.FINISHED,
            startTimeMs = baseMs,
            endTimeMs = baseMs + 3_600_000L,
            distanceMeters = 48_280.32,
            maxAltitudeM = 1_524.0,
            maxSpeedMps = 25.0f,
            pointCount = 2,
            photoCount = 1
        )
        val points = listOf(
            TrackPointEntity(1, 42L, baseMs, 25.7000, 100.1600, 1480.0, 12f, 5f),
            TrackPointEntity(2, 42L, baseMs + 1_800_000L, 25.7500, 100.2000, 1524.0, 18f, 5f)
        )
        val music = listOf(
            RideMusicSegmentEntity(
                id = 1,
                rideId = 42L,
                title = "Highway Star\u0007", // includes control char to verify XML sanitization
                artist = "Deep Purple",
                album = "Machine Head",
                startedAtMs = baseMs + 300_000L,
                endedAtMs = baseMs + 1_200_000L,
                startLat = 0.0, // zero coordinates -> should fallback to nearest track point
                startLon = 0.0,
                startAltitudeM = null,
                playCount = 2
            )
        )
        val photos = listOf(
            RidePhotoEntity(
                id = 1,
                rideId = 42L,
                mediaStoreId = 900L,
                contentUri = "content://media/external/images/media/900",
                displayName = "IMG_CORNER_01.JPG",
                takenAtMs = baseMs + 600_000L, // falls inside music playback window
                lat = 25.7200,
                lon = 100.1800,
                altitudeM = 1502.0,
                isInterpolated = true
            )
        )

        val xml = RideExporter.buildRideGpxXml(
            RideExportBundle(ride, points, photos, music),
            zoneId = ZoneOffset.UTC
        )

        // Parse with standard DOM XML parser to prove strict XML well-formedness & escaping
        val doc = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))

        val root = doc.documentElement
        assertEquals("gpx", root.localName)
        assertEquals("1.1", root.getAttribute("version"))

        // Verify strict GPX 1.1 top-level element sequence: metadata -> wpt* -> trk
        val topElementTags = buildList {
            val children = root.childNodes
            for (i in 0 until children.length) {
                val n = children.item(i)
                if (n.nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
                    add(n.localName)
                }
            }
        }
        assertEquals(listOf("metadata", "wpt", "wpt", "trk"), topElementTags)

        assertTrue(xml.contains("Playing: Highway Star - Deep Purple"))
        assertTrue(xml.contains("Loop x2"))
        assertTrue(xml.contains("Soundtrack:"))
    }

    @Test
    fun `batch ZIP export writes UTF-8 BOM CSV summary and deduplicates identically named rides`() {
        val ts = 1_715_000_000_000L
        val rideA = RideEntity(
            id = 1L,
            title = "Morning Loop, \" Ridge \"",
            status = RideStatus.FINISHED,
            startTimeMs = ts,
            endTimeMs = ts + 1_800_000L,
            distanceMeters = 16_093.44,
            maxAltitudeM = 1000.0
        )
        // Identical title and start timestamp -> must never collide in ZipOutputStream
        val rideB = rideA.copy(id = 2L, distanceMeters = 32_186.88)

        val bundles = listOf(
            RideExportBundle(rideA, emptyList(), emptyList(), emptyList()),
            RideExportBundle(rideB, emptyList(), emptyList(), emptyList())
        )

        val baos = ByteArrayOutputStream()
        RideExporter.writeBatchZipArchive(bundles, baos, ZoneOffset.UTC)

        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries[entry.name] = zis.readBytes()
                zis.closeEntry()
            }
        }

        assertEquals(3, entries.size)
        assertTrue(entries.containsKey("rides_summary.csv"))
        val gpxEntries = entries.keys.filter { it.startsWith("rides/") && it.endsWith(".gpx") }
        assertEquals(2, gpxEntries.size)
        assertNotEquals(gpxEntries[0], gpxEntries[1])

        val csvBytes = entries.getValue("rides_summary.csv")
        // Verify UTF-8 BOM
        assertEquals(0xEF.toByte(), csvBytes[0])
        assertEquals(0xBB.toByte(), csvBytes[1])
        assertEquals(0xBF.toByte(), csvBytes[2])

        val csvText = String(csvBytes, 3, csvBytes.size - 3, Charsets.UTF_8)
        val lines = csvText.trim().lines()
        assertEquals(3, lines.size)
        assertTrue(lines[1].contains("\"Morning Loop, \"\" Ridge \"\"\""))
        assertTrue(lines[1].contains(",16.09,10.00,1000,3281,"))
    }

    @Test
    fun `default English and Simplified Chinese string resources have identical keys and format placeholders`() {
        val moduleRoot = sequenceOf(File("src/main/res"), File("app/src/main/res"))
            .first { it.isDirectory }
        val enFile = File(moduleRoot, "values/strings.xml")
        val zhFile = File(moduleRoot, "values-zh/strings.xml")
        assertTrue("Default English strings.xml must exist", enFile.isFile)
        assertTrue("Simplified Chinese strings.xml must exist", zhFile.isFile)

        fun parseStringMap(file: File): Map<String, String> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            val result = LinkedHashMap<String, String>()
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as org.w3c.dom.Element
                val name = el.getAttribute("name")
                assertTrue("Duplicate string key $name in ${file.path}", !result.containsKey(name))
                result[name] = el.textContent
            }
            return result
        }

        val enMap = parseStringMap(enFile)
        val zhMap = parseStringMap(zhFile)

        assertEquals("Missing in zh: ${enMap.keys - zhMap.keys}, Extra in zh: ${zhMap.keys - enMap.keys}", enMap.keys, zhMap.keys)

        val placeholderRegex = Regex("""%(\d+\$)?[-+# 0,(]*\d*(\.\d+)?[a-zA-Z]""")
        enMap.forEach { (key, enVal) ->
            val zhVal = zhMap.getValue(key)
            val enTokens = placeholderRegex.findAll(enVal).map { it.value }.toSet()
            val zhTokens = placeholderRegex.findAll(zhVal).map { it.value }.toSet()
            assertEquals("Format placeholder mismatch for key '$key'", enTokens, zhTokens)
        }
    }
}
