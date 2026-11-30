package com.mototrace.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mototrace.app.R
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideMusicSegmentEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.domain.ElevationProfileInterpolator
import com.mototrace.app.domain.ElevationSample
import com.mototrace.app.domain.RideSoundtrackMatcher

@Composable
fun SelectedRideDetailContent(
    ride: RideEntity,
    profile: List<ElevationSample>,
    photos: List<RidePhotoEntity>,
    musicSegments: List<RideMusicSegmentEntity>,
    externalScrubSample: ElevationSample?,
    onBackToOverview: () -> Unit,
    onScrubSampleChange: (sample: ElevationSample?, fromChart: Boolean) -> Unit,
    onLocateMusicSegment: (RideMusicSegmentEntity) -> Unit,
    onOpenPhotoAt: (Int) -> Unit,
    onPhotoLoadError: (RidePhotoEntity) -> Unit,
    onRescanPhotos: () -> Unit,
    onRename: () -> Unit,
    onExportGpx: () -> Unit,
    onMergePrevious: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val haptics = rememberMotoHaptics()
    var menuExpanded by remember { mutableStateOf(false) }
    var activeScrubTsMs by remember(ride.id) { mutableLongStateOf(0L) }

    LaunchedEffect(externalScrubSample) {
        if (externalScrubSample != null) {
            activeScrubTsMs = externalScrubSample.timestampMs
        }
    }

    val activeMatchedSong = remember(activeScrubTsMs, musicSegments) {
        if (activeScrubTsMs > 0L) RideSoundtrackMatcher.findAtTimestamp(musicSegments, activeScrubTsMs)
        else null
    }

    val rideColor = RideTrackColors.colorForRide(
        ride.id,
        palette.isDark,
        style.isPixel,
        style.isMonochromeGame
    )
    val sep = stringResource(R.string.notif_part_sep)
    val durationLabel = formatHumanDuration(ride.endTimeMs - ride.startTimeMs)
    val headerMeta = listOfNotNull(
        formatCardDate(ride.startTimeMs),
        stringResource(R.string.detail_meta_duration, durationLabel),
        if (ride.maxAltitudeM > 1.0) {
            stringResource(R.string.fmt_max_altitude, ride.maxAltitudeM.toInt())
        } else {
            null
        }
    ).joinToString(sep)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Back + GPX Export / Overflow Menu (GPX export omitted from overflow since it is already top-level)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MotoPillButton(
                    label = stringResource(R.string.detail_back_all_rides),
                    containerColor = palette.cardSurface,
                    contentColor = palette.textPrimary,
                    leadingIcon = if (style.isPixel) PixelIcons.ArrowBack else Icons.AutoMirrored.Rounded.ArrowBack,
                    leadingIconSize = if (style.isPixel) 14.dp else 15.dp,
                    horizontalPadding = 12.dp,
                    haptic = HapticKind.TICK,
                    onClick = onBackToOverview
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MotoPillButton(
                        label = stringResource(R.string.detail_action_export_gpx),
                        containerColor = palette.cardSurface,
                        contentColor = palette.textPrimary,
                        fontSize = 12.sp,
                        horizontalPadding = 13.dp,
                        haptic = HapticKind.CONFIRM,
                        onClick = onExportGpx
                    )

                    Box {
                        Box(
                            modifier = if (style.isPixel) {
                                Modifier
                                    .padding(end = 2.dp, bottom = 2.dp)
                                    .size(32.dp)
                                    .pixelSurface(
                                        fillColor = palette.cardSurface,
                                        borderColor = style.inkBorder,
                                        shadowColor = style.hardShadow,
                                        bevelColor = style.bevelHighlight,
                                        pixelUnit = style.pixelUnit,
                                        shadowOffset = 2.dp
                                    )
                                    .tactileClickable(haptic = HapticKind.CLICK) { menuExpanded = true }
                            } else {
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(palette.cardSurface)
                                    .tactileClickable(haptic = HapticKind.CLICK) { menuExpanded = true }
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (style.isPixel) PixelIcons.MoreHoriz else Icons.Rounded.MoreHoriz,
                                contentDescription = stringResource(R.string.common_more_actions),
                                tint = palette.textPrimary,
                                modifier = Modifier.size(if (style.isPixel) 15.dp else 18.dp)
                            )
                        }

                        RideOverflowMenu(
                            expanded = menuExpanded,
                            onDismiss = { menuExpanded = false },
                            onRescanPhotos = onRescanPhotos,
                            onRename = onRename,
                            onExportGpx = null,
                            onMergePrevious = onMergePrevious,
                            onDelete = {
                                haptics.heavy()
                                onDelete()
                            }
                        )
                    }
                }
            }
        }

        // 2. Trip Title + Distance & Metadata
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = ride.title,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = headerMeta,
                        style = TabularStyle,
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(
                            R.string.fmt_km_short,
                            UiFormatters.formatMetersAsKm(ride.distanceMeters)
                        ),
                        style = motoNumericStyle(),
                        fontSize = if (style.isPixel) 17.sp else 23.sp,
                        fontWeight = FontWeight.Bold,
                        color = rideColor
                    )
                }
            }
        }

        // 3. Two-Way Linked Elevation Profile (Scrubbing Chart <-> Panning Map + Soundtrack Sync)
        item {
            ElevationProfileCard(
                profile = profile,
                maxAltitudeM = ride.maxAltitudeM,
                routeColor = rideColor,
                musicSegments = musicSegments,
                externalSample = externalScrubSample,
                onScrubSample = { sample, fromChart ->
                    activeScrubTsMs = sample?.timestampMs ?: 0L
                    onScrubSampleChange(sample, fromChart)
                }
            )
        }

        // 3b. Sparse In-Ride Soundtrack Accordion (invisible when 0 songs recorded)
        if (musicSegments.isNotEmpty()) {
            item {
                RideSoundtrackAccordion(
                    musicSegments = musicSegments,
                    activeSegmentId = activeMatchedSong?.id,
                    routeColor = rideColor,
                    onLocateSegment = onLocateMusicSegment
                )
            }
        }

        // 4. Road-Photo Strip
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.detail_photos_header, photos.size),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    // Avoid showing a duplicate rescan trigger right above the clickable empty-state card
                    if (photos.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.detail_photos_rescan),
                            fontSize = 12.sp,
                            color = palette.accent,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .tactileClickable(haptic = HapticKind.CLICK, onClick = onRescanPhotos)
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }

                if (photos.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (style.isPixel) {
                                    Modifier.pixelSurface(
                                        fillColor = palette.cardSurface,
                                        borderColor = style.inkBorder,
                                        pixelUnit = style.pixelUnit
                                    )
                                } else {
                                    Modifier
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(palette.cardSurface)
                                }
                            )
                            .tactileClickable(pressedScale = 0.98f, haptic = HapticKind.CLICK, onClick = onRescanPhotos)
                            .padding(vertical = 20.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.detail_photos_empty),
                            fontSize = 12.5.sp,
                            color = palette.textSecondary
                        )
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(photos, key = { _, p -> p.id }) { idx, ph ->
                            Box(
                                modifier = Modifier
                                    .then(if (style.isPixel) Modifier.padding(end = 2.dp, bottom = 2.dp) else Modifier)
                                    .width(104.dp)
                                    .height(80.dp)
                                    .then(
                                        if (style.isPixel) {
                                            Modifier
                                                .pixelOutline(
                                                    borderColor = style.inkBorder,
                                                    pixelUnit = style.pixelUnit,
                                                    shadowColor = style.hardShadow,
                                                    shadowOffset = 2.dp
                                                )
                                                .clip(PixelSteppedShape(style.pixelUnit))
                                        } else {
                                            Modifier.clip(RoundedCornerShape(14.dp))
                                        }
                                    )
                                    .background(palette.cardSurface)
                                    .tactileClickable(
                                        pressedScale = 0.95f,
                                        haptic = HapticKind.CLICK
                                    ) { onOpenPhotoAt(idx) }
                            ) {
                                AsyncImage(
                                    model = ph.contentUri,
                                    contentDescription = ph.displayName,
                                    contentScale = ContentScale.Crop,
                                    onError = { onPhotoLoadError(ph) },
                                    modifier = Modifier.fillMaxSize()
                                )
                                ph.altitudeM?.let { alt ->
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(5.dp)
                                            .clip(if (style.isPixel) PixelSteppedShape(1.dp) else RoundedCornerShape(6.dp))
                                            .background(MotoOverlayColors.BadgeScrim)
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.fmt_altitude_short, alt.toInt()),
                                            style = motoNumericStyle(),
                                            fontSize = if (style.isPixel) 9.sp else 10.sp,
                                            color = MotoOverlayColors.OnMediaPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ElevationProfileCard(
    profile: List<ElevationSample>,
    maxAltitudeM: Double,
    routeColor: Color,
    musicSegments: List<RideMusicSegmentEntity>,
    externalSample: ElevationSample?,
    onScrubSample: (sample: ElevationSample?, fromChart: Boolean) -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val haptics = rememberMotoHaptics()
    var chartSample by remember(profile) { mutableStateOf<ElevationSample?>(null) }

    LaunchedEffect(externalSample) {
        if (externalSample != null) {
            chartSample = externalSample
        }
    }

    val activeSample = externalSample ?: chartSample
    val activeSong = remember(activeSample, musicSegments) {
        activeSample?.let { RideSoundtrackMatcher.findAtTimestamp(musicSegments, it.timestampMs) }
    }

    DisposableEffect(profile) {
        onDispose { onScrubSample(null, false) }
    }

    val cardContent: @Composable () -> Unit = {
        if (profile.size < 2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.elevation_label),
                    fontSize = 13.sp,
                    color = palette.textSecondary
                )
                Text(
                    text = if (maxAltitudeM > 1.0) {
                        stringResource(R.string.fmt_max_altitude, maxAltitudeM.toInt())
                    } else {
                        stringResource(R.string.elevation_insufficient)
                    },
                    style = TabularStyle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary
                )
            }
        } else {
            val minAlt = remember(profile) { profile.minOf { it.altitudeM } }
            val maxAlt = remember(profile) { profile.maxOf { it.altitudeM } }
            val altSpan = (maxAlt - minAlt).coerceAtLeast(20.0)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val sample = activeSample
                    if (sample != null) {
                        Text(
                            text = stringResource(
                                R.string.elevation_scrub_distance,
                                UiFormatters.formatKmValue(sample.distanceKm)
                            ),
                            style = TabularStyle,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = routeColor
                        )
                        Text(
                            text = stringResource(R.string.fmt_altitude_long, sample.altitudeM.toInt()),
                            style = TabularStyle,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.elevation_hint),
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                        Text(
                            text = stringResource(R.string.elevation_range, minAlt.toInt(), maxAlt.toInt()),
                            style = motoNumericStyle(),
                            fontSize = if (style.isPixel) 10.sp else 12.sp,
                            color = palette.textMuted
                        )
                    }
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(94.dp)
                        .pointerInput(profile) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                var lastTickBucket = -1

                                fun updateFromX(xPx: Float) {
                                    val prog = (xPx / size.width.toFloat().coerceAtLeast(1f))
                                        .coerceIn(0f, 1f)
                                    val bucket = (prog * 24f).toInt()
                                    if (bucket != lastTickBucket) {
                                        lastTickBucket = bucket
                                        haptics.tick()
                                    }
                                    val interpolated = ElevationProfileInterpolator.interpolateAt(profile, prog)
                                    chartSample = interpolated
                                    onScrubSample(interpolated, true)
                                }

                                updateFromX(down.position.x)

                                do {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                    if (change != null && change.pressed) {
                                        if (change.positionChange() != Offset.Zero) {
                                            change.consume()
                                        }
                                        updateFromX(change.position.x)
                                    }
                                } while (event.changes.any { it.pressed })

                                onScrubSample(chartSample, false)
                            }
                        }
                ) {
                    val w = size.width
                    val h = size.height
                    val topPad = 10f
                    val botPad = 8f
                    val usableH = (h - topPad - botPad).coerceAtLeast(10f)

                    fun mapPoint(s: ElevationSample): Offset {
                        val x = s.progress * w
                        val normY = ((s.altitudeM - minAlt) / altSpan).toFloat().coerceIn(0f, 1f)
                        val y = topPad + usableH * (1f - normY)
                        return Offset(x, y)
                    }

                    if (style.isPixel) {
                        // Retro 16-bit stepped terrain elevation bar chart with subtle dot matrix grid
                        val gridStep = 14.dp.toPx()
                        val dotPx = 1.5.dp.toPx()
                        var gx = gridStep * 0.5f
                        while (gx < w) {
                            var gy = topPad
                            while (gy <= topPad + usableH) {
                                drawRect(
                                    color = palette.divider,
                                    topLeft = Offset(gx, gy),
                                    size = androidx.compose.ui.geometry.Size(dotPx, dotPx)
                                )
                                gy += gridStep
                            }
                            gx += gridStep
                        }

                        val columns = 28
                        val colW = w / columns
                        val gap = 1.5.dp.toPx().coerceAtMost(colW * 0.25f)
                        val barW = (colW - gap).coerceAtLeast(2f)
                        val baseY = topPad + usableH
                        val capH = 2.5.dp.toPx()

                        for (c in 0 until columns) {
                            val prog = (c + 0.5f) / columns
                            val sample = ElevationProfileInterpolator.interpolateAt(profile, prog) ?: continue
                            val normY = ((sample.altitudeM - minAlt) / altSpan).toFloat().coerceIn(0f, 1f)
                            val quantizedSteps = (normY * 12f).toInt().coerceIn(1, 12)
                            val barTop = baseY - usableH * (quantizedSteps / 12f)
                            val xLeft = c * colW + gap * 0.5f
                            val barH = (baseY - barTop).coerceAtLeast(capH)

                            val isActiveCol = activeSample != null &&
                                (activeSample.progress * columns).toInt().coerceIn(0, columns - 1) == c

                            drawRect(
                                color = if (isActiveCol) routeColor.copy(alpha = 0.55f) else routeColor.copy(alpha = 0.28f),
                                topLeft = Offset(xLeft, barTop),
                                size = androidx.compose.ui.geometry.Size(barW, barH)
                            )
                            drawRect(
                                color = if (isActiveCol) style.inkBorder else routeColor,
                                topLeft = Offset(xLeft, barTop),
                                size = androidx.compose.ui.geometry.Size(barW, capH)
                            )
                        }

                        // Pixel baseline rail
                        drawRect(
                            color = style.inkBorder,
                            topLeft = Offset(0f, baseY),
                            size = androidx.compose.ui.geometry.Size(w, 2.dp.toPx())
                        )

                        activeSample?.let { sel ->
                            val cursor = mapPoint(sel)
                            val dashH = 4.dp.toPx()
                            var dy = 2f
                            while (dy < baseY) {
                                drawRect(
                                    color = style.inkBorder.copy(alpha = 0.55f),
                                    topLeft = Offset(cursor.x - 1.dp.toPx(), dy),
                                    size = androidx.compose.ui.geometry.Size(2.dp.toPx(), dashH.coerceAtMost(baseY - dy))
                                )
                                dy += dashH * 2f
                            }
                            val outer = 10.dp.toPx()
                            val inner = 6.dp.toPx()
                            drawRect(
                                color = style.inkBorder,
                                topLeft = Offset(cursor.x - outer / 2f, cursor.y - outer / 2f),
                                size = androidx.compose.ui.geometry.Size(outer, outer)
                            )
                            drawRect(
                                color = palette.cardElevated,
                                topLeft = Offset(cursor.x - inner / 2f, cursor.y - inner / 2f),
                                size = androidx.compose.ui.geometry.Size(inner, inner)
                            )
                        }
                    } else {
                        drawLine(
                            color = palette.divider,
                            start = Offset(0f, topPad + usableH * 0.5f),
                            end = Offset(w, topPad + usableH * 0.5f),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawLine(
                            color = palette.divider,
                            start = Offset(0f, topPad + usableH),
                            end = Offset(w, topPad + usableH),
                            strokeWidth = 1.dp.toPx()
                        )

                        val pts = profile.map(::mapPoint)
                        val strokePath = Path().apply {
                            moveTo(pts.first().x, pts.first().y)
                            for (i in 1 until pts.size) {
                                val prev = pts[i - 1]
                                val cur = pts[i]
                                val midX = (prev.x + cur.x) * 0.5f
                                cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
                            }
                        }

                        val fillPath = Path().apply {
                            addPath(strokePath)
                            lineTo(pts.last().x, h)
                            lineTo(pts.first().x, h)
                            close()
                        }

                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    routeColor.copy(alpha = 0.28f),
                                    routeColor.copy(alpha = 0.02f)
                                ),
                                startY = 0f,
                                endY = h
                            )
                        )

                        drawPath(
                            path = strokePath,
                            color = routeColor,
                            style = Stroke(
                                width = 2.6.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )

                        activeSample?.let { sel ->
                            val cursor = mapPoint(sel)
                            drawLine(
                                color = palette.textPrimary.copy(alpha = 0.35f),
                                start = Offset(cursor.x, 2f),
                                end = Offset(cursor.x, h - 2f),
                                strokeWidth = 1.2.dp.toPx()
                            )
                            drawCircle(
                                color = routeColor.copy(alpha = 0.28f),
                                radius = 9.dp.toPx(),
                                center = cursor
                            )
                            drawCircle(
                                color = palette.onAccent,
                                radius = 5.5.dp.toPx(),
                                center = cursor
                            )
                            drawCircle(
                                color = routeColor,
                                radius = 3.8.dp.toPx(),
                                center = cursor
                            )
                        }
                    }
                }

                // Sparse Soundtrack Sync Strip: 0px when silent ride; constant-height zero-jitter row when music exists
                if (musicSegments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (style.isPixel) PixelIcons.MusicNote else Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = if (activeSong != null) routeColor else palette.textMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        val stripText = when {
                            activeSample == null ->
                                stringResource(R.string.soundtrack_strip_hint, musicSegments.size)
                            activeSong != null -> if (activeSong.playCount > 1) {
                                stringResource(
                                    R.string.soundtrack_strip_playing_loop,
                                    activeSong.displayLabel,
                                    activeSong.playCount
                                )
                            } else {
                                stringResource(R.string.soundtrack_strip_playing, activeSong.displayLabel)
                            }
                            else -> stringResource(R.string.soundtrack_strip_silent)
                        }
                        Text(
                            text = stripText,
                            fontSize = 11.5.sp,
                            fontWeight = if (activeSong != null) FontWeight.Medium else FontWeight.Normal,
                            color = if (activeSong != null) palette.textPrimary else palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (style.isPixel) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 2.dp, bottom = 2.dp)
                .pixelSurface(
                    fillColor = palette.cardSurface,
                    borderColor = style.inkBorder,
                    shadowColor = style.hardShadow,
                    bevelColor = style.bevelHighlight,
                    pixelUnit = style.pixelUnit,
                    shadowOffset = 2.dp
                )
        ) {
            cardContent()
        }
    } else {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.cardSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            cardContent()
        }
    }
}

@Composable
private fun RideSoundtrackAccordion(
    musicSegments: List<RideMusicSegmentEntity>,
    activeSegmentId: Long?,
    routeColor: Color,
    onLocateSegment: (RideMusicSegmentEntity) -> Unit
) {
    if (musicSegments.isEmpty()) return
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    var expanded by remember { mutableStateOf(false) }
    val sep = stringResource(R.string.notif_part_sep)

    val previewSummary = remember(musicSegments, sep) {
        musicSegments.map { it.title }.distinct().joinToString(sep)
    }

    val accordionBody: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 1. Compact Single-Line Summary Trigger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .tactileClickable(
                        pressedScale = 0.99f,
                        haptic = HapticKind.TICK,
                        onClick = { expanded = !expanded }
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .then(
                            if (style.isPixel) {
                                Modifier.pixelSurface(
                                    fillColor = routeColor.copy(alpha = 0.16f),
                                    borderColor = style.inkBorder,
                                    pixelUnit = 1.5.dp
                                )
                            } else {
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(routeColor.copy(alpha = 0.14f))
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (style.isPixel) PixelIcons.MusicNote else Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = routeColor,
                        modifier = Modifier.size(if (style.isPixel) 15.dp else 17.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.soundtrack_header, musicSegments.size),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = previewSummary,
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                MotoExpandableChevron(
                    expanded = expanded,
                    contentDescription = stringResource(
                        if (expanded) R.string.cd_collapse_soundtrack else R.string.cd_expand_soundtrack
                    )
                )
            }

            // 2. Bounded Expandable Song List (Tap any track -> Fly map & snap elevation to start bend)
            AnimatedVisibility(
                visible = expanded,
                enter = motoAccordionEnter(),
                exit = motoAccordionExit()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        thickness = if (style.isPixel) 2.dp else 1.dp,
                        color = palette.divider
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 236.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        musicSegments.forEach { seg ->
                            val isActive = activeSegmentId != null && activeSegmentId == seg.id
                            val rowBg by animateColorAsState(
                                targetValue = if (isActive) routeColor.copy(alpha = 0.14f) else Color.Transparent,
                                animationSpec = tween(160),
                                label = "songRowBg"
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(if (style.isPixel) PixelSteppedShape(1.dp) else RoundedCornerShape(11.dp))
                                    .background(rowBg)
                                    .tactileClickable(
                                        pressedScale = 0.98f,
                                        haptic = HapticKind.CLICK,
                                        onClick = { onLocateSegment(seg) }
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = formatClockTime(seg.startedAtMs),
                                    style = motoNumericStyle(),
                                    fontSize = if (style.isPixel) 10.sp else 11.5.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isActive) routeColor else palette.textMuted,
                                    modifier = Modifier.width(if (style.isPixel) 44.dp else 36.dp)
                                )

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = seg.title,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (seg.playCount > 1) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(if (style.isPixel) PixelSteppedShape(1.dp) else RoundedCornerShape(50))
                                                    .background(routeColor.copy(alpha = 0.14f))
                                                    .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.soundtrack_loop_badge, seg.playCount),
                                                    style = TabularStyle,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = routeColor
                                                )
                                            }
                                        }
                                    }

                                    val altStr = seg.startAltitudeM?.let {
                                        stringResource(R.string.fmt_altitude_compact, it.toInt())
                                    }
                                    val subParts = listOfNotNull(
                                        seg.artist.takeIf { it.isNotBlank() },
                                        altStr
                                    )
                                    if (subParts.isNotEmpty()) {
                                        Text(
                                            text = subParts.joinToString(sep),
                                            style = TabularStyle,
                                            fontSize = 11.5.sp,
                                            color = palette.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Icon(
                                    imageVector = if (style.isPixel) PixelIcons.MyLocation else Icons.Rounded.MyLocation,
                                    contentDescription = stringResource(R.string.cd_locate_song_segment),
                                    tint = if (isActive) routeColor else palette.textMuted,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (style.isPixel) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 2.dp, bottom = 2.dp)
                .pixelSurface(
                    fillColor = palette.cardSurface,
                    borderColor = style.inkBorder,
                    shadowColor = style.hardShadow,
                    bevelColor = style.bevelHighlight,
                    pixelUnit = style.pixelUnit,
                    shadowOffset = 2.dp
                )
        ) {
            accordionBody()
        }
    } else {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = palette.cardSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            accordionBody()
        }
    }
}
