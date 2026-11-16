package com.mototrace.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.mototrace.app.data.db.RideMusicSegmentEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.domain.RideSoundtrackMatcher
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val lbTimeFmt = DateTimeFormatter.ofPattern("yyyy.MM.dd  HH:mm")
    .withZone(ZoneId.systemDefault())

/**
 * Full-bleed edge-to-edge immersive photo lightbox rendered directly inside the Activity's
 * root window:
 * 1. Covers 100% of screen behind top status bar / camera cutout & bottom gesture bar (zero map leak).
 * 2. Uses a strict Column(TopBar + weight(1f) Pager + BottomFilmstrip) so the zoomed photo
 *    NEVER overlaps or gets covered by the bottom filmstrip.
 */
@Composable
fun PhotoLightboxDialog(
    photos: List<RidePhotoEntity>,
    initialIndex: Int = 0,
    musicByRideId: Map<Long, List<RideMusicSegmentEntity>> = emptyMap(),
    onLocateOnMap: (RidePhotoEntity) -> Unit,
    onPhotoLoadError: (RidePhotoEntity) -> Unit = {},
    onDismiss: () -> Unit
) {
    if (photos.isEmpty()) return
    val palette = MotoTheme.palette
    val haptics = rememberMotoHaptics()
    val scope = rememberCoroutineScope()

    BackHandler(onBack = onDismiss)

    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, photos.lastIndex),
        pageCount = { photos.size }
    )
    val filmstripState = rememberLazyListState()
    val safePage = pagerState.currentPage.coerceIn(0, photos.lastIndex)
    val current = photos[safePage]
    val matchedSong = remember(current, musicByRideId) {
        RideSoundtrackMatcher.findForPhoto(
            segments = musicByRideId[current.rideId].orEmpty(),
            photoTakenAtMs = current.takenAtMs
        )
    }

    val enterProgress = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        enterProgress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    var skipInitialTick by remember { mutableStateOf(true) }
    LaunchedEffect(pagerState.currentPage) {
        if (skipInitialTick) {
            skipInitialTick = false
            runCatching {
                filmstripState.scrollToItem((pagerState.currentPage - 2).coerceAtLeast(0))
            }
        } else {
            haptics.tick()
            runCatching {
                filmstripState.animateScrollToItem((pagerState.currentPage - 2).coerceAtLeast(0))
            }
        }
    }

    val dragProgress = (abs(dragOffsetY.value) / 600f).coerceIn(0f, 1f)
    val backdropAlpha = (0.985f * enterProgress.value * (1f - dragProgress * 0.48f)).coerceIn(0f, 0.99f)
    val photoScale = ((0.94f + 0.06f * enterProgress.value) * (1f - dragProgress * 0.12f)).coerceIn(0.6f, 1.05f)
    val chromeAlpha = (enterProgress.value * (1f - dragProgress * 1.2f)).coerceIn(0f, 1f)

    // Root full-bleed backdrop covering top status bar & bottom navigation bar completely
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(50f)
            .background(Color(0xFF0A0A0C).copy(alpha = backdropAlpha))
            .pointerInput(Unit) {
                // Consume background taps so clicks never fall through to map/sheet below
                detectTapGestures { }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onVerticalDrag = { _, dragAmount ->
                        scope.launch {
                            dragOffsetY.snapTo(dragOffsetY.value + dragAmount)
                        }
                    },
                    onDragEnd = {
                        if (abs(dragOffsetY.value) > 150f) {
                            haptics.tick()
                            onDismiss()
                        } else {
                            scope.launch {
                                dragOffsetY.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    )
                                )
                            }
                        }
                    }
                )
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // 1. Dedicated Immersive Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp)
                    .graphicsLayer { alpha = chromeAlpha },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "${safePage + 1} / ${photos.size}",
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        color = Color(0xFFF4F4F6),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                    val altMeta = current.altitudeM?.let { "  ·  海拔 ${it.toInt()} 米" } ?: ""
                    val srcMeta = if (current.isInterpolated) "  ·  轨迹时间匹配" else "  ·  原图定位"
                    Text(
                        text = "${lbTimeFmt.format(Instant.ofEpochMilli(current.takenAtMs))}$altMeta$srcMeta",
                        color = Color(0xFFA1A1AA),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (matchedSong != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(top = 1.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = matchedSong.displayLabel,
                                color = Color(0xFFD4D4D8),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF23252A))
                        .tactileClickable(haptic = HapticKind.TICK, onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = Color(0xFFF4F4F6),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 2. Strictly Bounded Center Photo Stage (never overlaps top bar or bottom filmstrip!)
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .graphicsLayer {
                        translationY = dragOffsetY.value
                        scaleX = photoScale
                        scaleY = photoScale
                        alpha = enterProgress.value.coerceIn(0f, 1f)
                    }
            ) { page ->
                val pagePhoto = photos.getOrNull(page) ?: return@HorizontalPager
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = pagePhoto.contentUri,
                        contentDescription = pagePhoto.displayName,
                        contentScale = ContentScale.Fit,
                        onError = { onPhotoLoadError(pagePhoto) },
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(14.dp))
                    )
                }
            }

            // 3. Dedicated Bottom Controls + Filmstrip (never covered by photo!)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 14.dp)
                    .graphicsLayer { alpha = chromeAlpha },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xFF23252A),
                    modifier = Modifier.tactileClickable(
                        haptic = HapticKind.CONFIRM,
                        onClick = { onLocateOnMap(current) }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MyLocation,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "在地图弯道中定位",
                            color = Color(0xFFF4F4F6),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                if (photos.size > 1) {
                    LazyRow(
                        state = filmstripState,
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        itemsIndexed(photos, key = { _, p -> p.id }) { idx, ph ->
                            val selected = idx == safePage
                            AsyncImage(
                                model = ph.contentUri,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onError = { onPhotoLoadError(ph) },
                                modifier = Modifier
                                    .size(if (selected) 50.dp else 44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        width = if (selected) 2.dp else 0.dp,
                                        color = if (selected) palette.accent else Color.Transparent,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .graphicsLayer {
                                        alpha = if (selected) 1f else 0.62f
                                    }
                                    .tactileClickable(haptic = HapticKind.TICK) {
                                        scope.launch { pagerState.animateScrollToPage(idx) }
                                    }
                            )
                        }
                    }
                }
            }
        }
    }
}
