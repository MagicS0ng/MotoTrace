package com.mototrace.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.mototrace.app.data.db.RideStatus
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.service.TrackingRuntimeState

enum class OverviewTab {
    RIDES,
    PHOTOS
}

@Composable
fun PeekSummaryContent(
    runtime: TrackingRuntimeState,
    ridesCount: Int,
    selectedRide: RideEntity?,
    selectedRideColor: Color?,
    viewportFocusedRide: RideEntity?,
    viewportFocusedColor: Color?,
    heroKm: Float,
    heroAlt: Float,
    onClearSelectedRide: () -> Unit,
    onSelectViewportRide: (Long) -> Unit,
    onExpandHalf: () -> Unit,
    onManualStart: () -> Unit,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onFinishRide: () -> Unit
) {
    val palette = MotoTheme.palette
    val isRecordingOrPaused = runtime.phase == RideStateMachine.Phase.RECORDING ||
        runtime.phase == RideStateMachine.Phase.PAUSED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
                .tactileClickable(pressedScale = 0.98f, haptic = HapticKind.TICK, onClick = onExpandHalf),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (selectedRide != null && !isRecordingOrPaused) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(selectedRideColor ?: palette.accent)
                    )
                    Text(
                        text = selectedRide.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    MotoPillButton(
                        label = stringResource(R.string.common_all),
                        containerColor = palette.pillSurface,
                        contentColor = palette.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Normal,
                        horizontalPadding = 9.dp,
                        verticalPadding = 3.dp,
                        haptic = HapticKind.TICK,
                        onClick = onClearSelectedRide
                    )
                }
                Text(
                    text = stringResource(
                        R.string.peek_selected_meta,
                        UiFormatters.formatKmValue(heroKm),
                        heroAlt.toInt()
                    ),
                    style = TabularStyle,
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
            } else if (!isRecordingOrPaused && viewportFocusedRide != null) {
                HeroMileageSummary(heroKm = heroKm, compact = true) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.cardSurface)
                            .tactileClickable(
                                haptic = HapticKind.CLICK,
                                onClick = { onSelectViewportRide(viewportFocusedRide.id) }
                            )
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(viewportFocusedColor ?: palette.accent)
                        )
                        Text(
                            text = stringResource(R.string.peek_viewport_ride, viewportFocusedRide.title),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                val subtitle = if (isRecordingOrPaused) {
                    stringResource(R.string.hero_sub_recording, heroAlt.toInt())
                } else {
                    stringResource(R.string.hero_sub_overview, ridesCount, heroAlt.toInt())
                }
                HeroMileageSummary(
                    heroKm = heroKm,
                    subtitle = subtitle,
                    compact = true
                )
            }
        }

        ActiveRideActionButtons(
            phase = runtime.phase,
            onManualStart = onManualStart,
            onPauseRide = onPauseRide,
            onResumeRide = onResumeRide,
            onFinishRide = onFinishRide
        )
    }
}

@Composable
fun OverviewSheetContent(
    runtime: TrackingRuntimeState,
    rides: List<RideEntity>,
    groupedPoints: Map<Long, List<TrackPointEntity>>,
    groupedPhotos: Map<Long, List<RidePhotoEntity>>,
    allPhotos: List<RidePhotoEntity>,
    groupedMusic: Map<Long, List<RideMusicSegmentEntity>>,
    viewportFocusedRideId: Long?,
    panSettleScrollTick: Int,
    heroKm: Float,
    heroAlt: Float,
    activeTab: OverviewTab,
    onSelectTab: (OverviewTab) -> Unit,
    onSelectRide: (Long) -> Unit,
    onManualStart: () -> Unit,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onFinishRide: () -> Unit,
    onOpenRidePhotos: (List<RidePhotoEntity>, Long) -> Unit,
    onOpenGalleryAt: (Int) -> Unit,
    onPhotoLoadError: (RidePhotoEntity) -> Unit,
    onRescanAllPhotos: () -> Unit,
    onRescanPhotos: (Long) -> Unit,
    onRenameRide: (RideEntity) -> Unit,
    onExportGpx: (Long) -> Unit,
    onMergePrevious: (Long) -> Unit,
    onDeleteRide: (Long) -> Unit
) {
    val palette = MotoTheme.palette
    val rideListState = rememberLazyListState()
    val isRecordingOrPaused = runtime.phase == RideStateMachine.Phase.RECORDING ||
        runtime.phase == RideStateMachine.Phase.PAUSED

    LaunchedEffect(panSettleScrollTick) {
        if (panSettleScrollTick > 0 && activeTab == OverviewTab.RIDES && viewportFocusedRideId != null) {
            val targetIdx = rides.indexOfFirst { it.id == viewportFocusedRideId }
            if (targetIdx >= 0) {
                runCatching {
                    rideListState.animateScrollToItem(targetIdx)
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Mileage & Primary Action Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val subtitle = if (isRecordingOrPaused) {
                stringResource(R.string.hero_sub_recording, heroAlt.toInt())
            } else {
                stringResource(R.string.hero_sub_overview, rides.size, heroAlt.toInt())
            }
            HeroMileageSummary(
                heroKm = heroKm,
                subtitle = subtitle,
                compact = false
            )

            ActiveRideActionButtons(
                phase = runtime.phase,
                onManualStart = onManualStart,
                onPauseRide = onPauseRide,
                onResumeRide = onResumeRide,
                onFinishRide = onFinishRide
            )
        }

        // Sliding Pill Segmented Switcher
        MotoSegmentedControl(
            labels = listOf(
                stringResource(R.string.tab_recent_rides, rides.size),
                stringResource(R.string.tab_route_photos, allPhotos.size)
            ),
            selectedIndex = activeTab.ordinal,
            onSelect = { idx -> onSelectTab(OverviewTab.entries[idx]) },
            useTabularNumerals = true
        )

        // Content List / Grid
        when (activeTab) {
            OverviewTab.RIDES -> {
                if (rides.isEmpty()) {
                    EmptyStateBox(
                        icon = Icons.Rounded.Route,
                        title = stringResource(R.string.empty_rides_title),
                        subtitle = stringResource(R.string.empty_rides_sub)
                    )
                } else {
                    LazyColumn(
                        state = rideListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(rides, key = { it.id }) { ride ->
                            val ridePhotos = groupedPhotos[ride.id].orEmpty()
                            val ridePts = groupedPoints[ride.id].orEmpty()
                            val rideMusicCount = groupedMusic[ride.id]?.size ?: 0
                            val rideColor = RideTrackColors.colorForRide(ride.id, palette.isDark)
                            TripOverviewCard(
                                ride = ride,
                                points = ridePts,
                                photos = ridePhotos,
                                musicCount = rideMusicCount,
                                rideColor = rideColor,
                                isViewportFocused = (viewportFocusedRideId == ride.id),
                                onSelect = { onSelectRide(ride.id) },
                                onOpenPhotos = { onOpenRidePhotos(ridePhotos, ride.id) },
                                onPhotoLoadError = onPhotoLoadError,
                                onRescanPhotos = { onRescanPhotos(ride.id) },
                                onRename = { onRenameRide(ride) },
                                onExportGpx = { onExportGpx(ride.id) },
                                onMergePrevious = { onMergePrevious(ride.id) },
                                onDelete = { onDeleteRide(ride.id) }
                            )
                        }
                    }
                }
            }

            OverviewTab.PHOTOS -> {
                if (allPhotos.isEmpty()) {
                    EmptyStateBox(
                        icon = Icons.Rounded.PhotoLibrary,
                        title = stringResource(R.string.empty_photos_title),
                        subtitle = stringResource(R.string.empty_photos_sub),
                        actionLabel = if (rides.isNotEmpty()) {
                            stringResource(R.string.empty_photos_action)
                        } else {
                            null
                        },
                        onAction = if (rides.isNotEmpty()) onRescanAllPhotos else null
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(allPhotos, key = { _, p -> p.id }) { idx, photo ->
                            GalleryPhotoTile(
                                photo = photo,
                                onPhotoLoadError = onPhotoLoadError,
                                onClick = { onOpenGalleryAt(idx) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TripOverviewCard(
    ride: RideEntity,
    points: List<TrackPointEntity>,
    photos: List<RidePhotoEntity>,
    musicCount: Int,
    rideColor: Color,
    isViewportFocused: Boolean,
    onSelect: () -> Unit,
    onOpenPhotos: () -> Unit,
    onPhotoLoadError: (RidePhotoEntity) -> Unit,
    onRescanPhotos: () -> Unit,
    onRename: () -> Unit,
    onExportGpx: () -> Unit,
    onMergePrevious: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = MotoTheme.palette
    val haptics = rememberMotoHaptics()
    var menuExpanded by remember { mutableStateOf(false) }
    val sep = stringResource(R.string.notif_part_sep)
    val durLabel = formatHumanDuration(ride.endTimeMs - ride.startTimeMs)
    val metaLine = listOfNotNull(
        formatShortDate(ride.startTimeMs),
        durLabel,
        if (ride.maxAltitudeM > 1.0) stringResource(R.string.fmt_altitude_compact, ride.maxAltitudeM.toInt()) else null,
        if (musicCount > 0) stringResource(R.string.fmt_music_count_compact, musicCount) else null
    ).joinToString(sep)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isViewportFocused) palette.cardElevated else palette.cardSurface,
        border = if (isViewportFocused) BorderStroke(1.5.dp, rideColor.copy(alpha = 0.85f)) else null,
        modifier = Modifier
            .fillMaxWidth()
            .tactileClickable(pressedScale = 0.98f, haptic = HapticKind.CLICK, onClick = onSelect)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RouteSilhouetteBadge(
                    points = points,
                    routeColor = rideColor
                )

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = ride.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = metaLine,
                        style = TabularStyle,
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (photos.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .tactileClickable(haptic = HapticKind.CLICK, onClick = onOpenPhotos)
                            .padding(2.dp),
                        horizontalArrangement = Arrangement.spacedBy((-7).dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        photos.take(2).forEach { ph ->
                            AsyncImage(
                                model = ph.contentUri,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onError = { onPhotoLoadError(ph) },
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .border(1.5.dp, palette.cardSurface, RoundedCornerShape(7.dp))
                            )
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(
                            R.string.fmt_km_short,
                            UiFormatters.formatMetersAsKm(ride.distanceMeters)
                        ),
                        style = TabularStyle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isViewportFocused) rideColor else palette.textPrimary
                    )
                    if (ride.status != RideStatus.FINISHED) {
                        Text(
                            text = stringResource(
                                if (ride.status == RideStatus.RECORDING) R.string.ride_status_recording
                                else R.string.ride_status_paused
                            ),
                            fontSize = 11.sp,
                            color = palette.accent,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Box {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .tactileClickable(haptic = HapticKind.CLICK) { menuExpanded = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = stringResource(R.string.cd_ride_actions),
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    RideOverflowMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        onRescanPhotos = onRescanPhotos,
                        onRename = onRename,
                        onExportGpx = onExportGpx,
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
}

@Composable
private fun RouteSilhouetteBadge(
    points: List<TrackPointEntity>,
    routeColor: Color
) {
    val palette = MotoTheme.palette
    val normalized = remember(points) {
        if (points.size < 2) emptyList()
        else {
            val step = (points.size / 24).coerceAtLeast(1)
            val sampled = points.filterIndexed { idx, _ -> idx % step == 0 || idx == points.lastIndex }
            val minLat = sampled.minOf { it.lat }
            val maxLat = sampled.maxOf { it.lat }
            val minLon = sampled.minOf { it.lon }
            val maxLon = sampled.maxOf { it.lon }
            val span = maxOf(maxLat - minLat, maxLon - minLon).coerceAtLeast(1e-5)
            sampled.map { pt ->
                val nx = ((pt.lon - minLon) / span).toFloat().coerceIn(0f, 1f)
                val ny = (1.0 - (pt.lat - minLat) / span).toFloat().coerceIn(0f, 1f)
                nx to ny
            }
        }
    }

    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.sheetSurface),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(26.dp)) {
            if (normalized.size < 2) {
                val p = Path().apply {
                    moveTo(size.width * 0.15f, size.height * 0.8f)
                    cubicTo(
                        size.width * 0.35f, size.height * 0.25f,
                        size.width * 0.65f, size.height * 0.75f,
                        size.width * 0.85f, size.height * 0.2f
                    )
                }
                drawPath(
                    path = p,
                    color = routeColor,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                )
            } else {
                val path = Path()
                normalized.forEachIndexed { idx, (nx, ny) ->
                    val x = nx * size.width
                    val y = ny * size.height
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = routeColor,
                    style = Stroke(
                        width = 2.3.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}

@Composable
private fun GalleryPhotoTile(
    photo: RidePhotoEntity,
    onPhotoLoadError: (RidePhotoEntity) -> Unit,
    onClick: () -> Unit
) {
    val palette = MotoTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(126.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.cardSurface)
            .tactileClickable(pressedScale = 0.96f, haptic = HapticKind.CLICK, onClick = onClick)
    ) {
        AsyncImage(
            model = photo.contentUri,
            contentDescription = photo.displayName,
            contentScale = ContentScale.Crop,
            onError = { onPhotoLoadError(photo) },
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, MotoOverlayColors.PhotoScrimEnd)
                    )
                )
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatShortDate(photo.takenAtMs),
                style = TabularStyle,
                fontSize = 11.sp,
                color = MotoOverlayColors.OnMediaPrimary
            )
            photo.altitudeM?.let { alt ->
                Text(
                    text = stringResource(R.string.fmt_altitude_short, alt.toInt()),
                    style = TabularStyle,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MotoOverlayColors.OnMediaPrimary
                )
            }
        }
    }
}
