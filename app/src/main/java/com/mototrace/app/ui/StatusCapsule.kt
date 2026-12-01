package com.mototrace.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mototrace.app.R
import com.mototrace.app.compat.PermissionSnapshot
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.service.TrackingRuntimeState

internal enum class StatusCapsuleAction {
    GRANT_ALL_PERMS,
    GRANT_PHOTO_PERM,
    PAUSE_RIDE,
    RESUME_RIDE,
    FINISH_RIDE,
    MANUAL_START,
    TOGGLE_AUTO_STANDBY
}

/**
 * Pure action resolver for the expanded status capsule:
 * - When core tracking permission is missing and no ride is active, surfaces only a single
 *   permission action instead of 3 redundant buttons that all route to the same permission dialog.
 */
internal fun resolveStatusCapsuleActions(
    phase: RideStateMachine.Phase,
    canTrackPassively: Boolean,
    canScanGalleryWithGps: Boolean
): List<StatusCapsuleAction> {
    val isActiveSession = phase == RideStateMachine.Phase.RECORDING ||
        phase == RideStateMachine.Phase.PAUSED
    if (!canTrackPassively && !isActiveSession) {
        return listOf(StatusCapsuleAction.GRANT_ALL_PERMS)
    }

    return buildList {
        when (phase) {
            RideStateMachine.Phase.RECORDING -> {
                add(StatusCapsuleAction.PAUSE_RIDE)
                add(StatusCapsuleAction.FINISH_RIDE)
            }
            RideStateMachine.Phase.PAUSED -> {
                add(StatusCapsuleAction.RESUME_RIDE)
                add(StatusCapsuleAction.FINISH_RIDE)
            }
            else -> {
                add(StatusCapsuleAction.MANUAL_START)
                add(StatusCapsuleAction.TOGGLE_AUTO_STANDBY)
            }
        }
        if (!canScanGalleryWithGps) {
            add(StatusCapsuleAction.GRANT_PHOTO_PERM)
        }
    }
}

private data class StatusCapsulePresentation(
    val color: Color,
    val pulse: Boolean,
    val title: String,
    val subtitle: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpandableStatusCapsule(
    runtime: TrackingRuntimeState,
    permSnapshot: PermissionSnapshot,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onRequestPermissions: () -> Unit,
    onToggleAutoStandby: () -> Unit,
    onManualStart: () -> Unit,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onFinishRide: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = MotoTheme.palette
    val pulseTransition = rememberInfiniteTransition(label = "statusIslandPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.38f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "islandDotAlpha"
    )

    val needsPerms = !permSnapshot.canTrackPassively || !permSnapshot.canScanGalleryWithGps
    val distStr = formatDistanceLongFromMeters(runtime.liveDistanceMeters)

    val presentation = when {
        needsPerms && !runtime.isServiceRunning ->
            StatusCapsulePresentation(
                color = palette.accent,
                pulse = true,
                title = stringResource(
                    if (permSnapshot.hasCoarseOnly) R.string.hud_perm_precise_title
                    else R.string.hud_perm_enable_title
                ),
                subtitle = stringResource(R.string.hud_perm_sub)
            )

        runtime.phase == RideStateMachine.Phase.RECORDING -> {
            val baseSub = stringResource(
                if (runtime.isSelectedHeadsetConnected) R.string.hud_recording_sub_bt
                else R.string.hud_recording_sub
            )
            val songSub = runtime.currentPlayingSong?.takeIf { it.isNotBlank() }?.let { song ->
                "\n" + stringResource(R.string.hud_recording_now_playing, song)
            }.orEmpty()
            StatusCapsulePresentation(
                color = palette.accent,
                pulse = true,
                title = stringResource(R.string.hud_recording_title, distStr),
                subtitle = "$baseSub$songSub"
            )
        }

        runtime.phase == RideStateMachine.Phase.PAUSED ->
            StatusCapsulePresentation(
                color = palette.statusWarning,
                pulse = false,
                title = stringResource(R.string.hud_paused_title, distStr),
                subtitle = stringResource(R.string.hud_paused_sub)
            )

        runtime.phase == RideStateMachine.Phase.CANDIDATE ->
            StatusCapsulePresentation(
                color = palette.statusWarning,
                pulse = true,
                title = stringResource(R.string.hud_candidate_title),
                subtitle = stringResource(
                    R.string.hud_candidate_sub,
                    formatDisplacementShort(runtime.candidateMeters)
                )
            )

        !runtime.isServiceRunning ->
            StatusCapsulePresentation(
                color = palette.textMuted,
                pulse = false,
                title = stringResource(R.string.hud_stopped_title),
                subtitle = stringResource(R.string.hud_stopped_sub)
            )

        else -> {
            val (shortLabel, subLabel) = when {
                runtime.isSelectedHeadsetConnected -> {
                    val devName = runtime.connectedHeadsetName
                        ?: stringResource(R.string.hud_standby_bt_default_name)
                    stringResource(R.string.hud_standby_bt_ready_title) to
                        stringResource(R.string.hud_standby_bt_ready_sub, devName)
                }

                runtime.isBluetoothExclusiveMode -> {
                    stringResource(R.string.hud_standby_bt_waiting_title) to
                        stringResource(
                            if (runtime.hasConfiguredHeadsets) R.string.hud_standby_bt_waiting_sub
                            else R.string.hud_standby_bt_unset_sub
                        )
                }

                else -> {
                    stringResource(R.string.hud_standby_passive_title) to
                        stringResource(R.string.hud_standby_passive_sub)
                }
            }
            StatusCapsulePresentation(
                color = palette.statusReady,
                pulse = false,
                title = shortLabel,
                subtitle = subLabel
            )
        }
    }

    val actions = resolveStatusCapsuleActions(
        phase = runtime.phase,
        canTrackPassively = permSnapshot.canTrackPassively,
        canScanGalleryWithGps = permSnapshot.canScanGalleryWithGps
    )

    val style = MotoTheme.style
    val capsuleContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(
                horizontal = 14.dp,
                vertical = if (expanded) 12.dp else 9.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (style.isPixel) 8.dp else 8.dp)
                        .alpha(if (presentation.pulse) pulseAlpha else 1f)
                        .then(
                            if (style.isPixel) {
                                Modifier
                                    .background(presentation.color)
                                    .pixelOutline(borderColor = style.inkBorder, pixelUnit = 1.dp)
                            } else {
                                Modifier
                                    .clip(CircleShape)
                                    .background(presentation.color)
                            }
                        )
                )
                Text(
                    text = presentation.title,
                    style = TabularStyle,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (style.isPixel) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = when {
                        style.isPixel && expanded -> PixelIcons.ChevronUp
                        style.isPixel -> PixelIcons.ChevronDown
                        expanded -> Icons.Rounded.KeyboardArrowUp
                        else -> Icons.Rounded.KeyboardArrowDown
                    },
                    contentDescription = null,
                    tint = palette.textSecondary,
                    modifier = Modifier.size(if (style.isPixel) 14.dp else 16.dp)
                )
            }

            if (expanded) {
                Text(
                    text = presentation.subtitle,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    actions.forEach { action ->
                        when (action) {
                            StatusCapsuleAction.GRANT_ALL_PERMS -> MotoPillButton(
                                label = stringResource(R.string.hud_action_grant_perm),
                                containerColor = palette.accent,
                                contentColor = palette.onAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                horizontalPadding = 13.dp,
                                haptic = HapticKind.CONFIRM,
                                onClick = onRequestPermissions
                            )

                            StatusCapsuleAction.GRANT_PHOTO_PERM -> MotoPillButton(
                                label = stringResource(R.string.hud_action_grant_photo_perm),
                                containerColor = palette.accentSoft,
                                contentColor = palette.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                horizontalPadding = 13.dp,
                                haptic = HapticKind.CONFIRM,
                                onClick = onRequestPermissions
                            )

                            StatusCapsuleAction.PAUSE_RIDE -> MotoPillButton(
                                label = stringResource(R.string.notif_action_pause),
                                containerColor = palette.pillSurface,
                                contentColor = palette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                horizontalPadding = 13.dp,
                                onClick = onPauseRide
                            )

                            StatusCapsuleAction.RESUME_RIDE -> MotoPillButton(
                                label = stringResource(R.string.notif_action_resume),
                                containerColor = palette.actionPrimaryBg,
                                contentColor = palette.actionPrimaryFg,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                horizontalPadding = 13.dp,
                                haptic = HapticKind.CONFIRM,
                                onClick = onResumeRide
                            )

                            StatusCapsuleAction.FINISH_RIDE -> MotoPillButton(
                                label = stringResource(R.string.notif_action_finish),
                                containerColor = palette.accent,
                                contentColor = palette.onAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                horizontalPadding = 13.dp,
                                haptic = HapticKind.CONFIRM,
                                onClick = onFinishRide
                            )

                            StatusCapsuleAction.MANUAL_START -> MotoPillButton(
                                label = stringResource(R.string.notif_action_manual_start),
                                containerColor = palette.actionPrimaryBg,
                                contentColor = palette.actionPrimaryFg,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                horizontalPadding = 13.dp,
                                haptic = HapticKind.CONFIRM,
                                onClick = onManualStart
                            )

                            StatusCapsuleAction.TOGGLE_AUTO_STANDBY -> MotoPillButton(
                                label = stringResource(
                                    if (runtime.isServiceRunning) R.string.hud_action_pause_standby
                                    else R.string.hud_action_enable_standby
                                ),
                                containerColor = palette.pillSurface,
                                contentColor = palette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                horizontalPadding = 13.dp,
                                onClick = onToggleAutoStandby
                            )
                        }
                    }
                }
            }
        }
    }

    if (style.isPixel) {
        Box(
            modifier = modifier
                .padding(end = 2.dp, bottom = 2.dp)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    )
                )
                .pixelSurface(
                    fillColor = palette.hudGlass,
                    borderColor = style.inkBorder,
                    shadowColor = style.inkBorder.copy(alpha = 0.35f),
                    bevelColor = style.bevelHighlight,
                    pixelUnit = style.pixelUnit,
                    shadowOffset = 2.dp
                )
                .tactileClickable(
                    haptic = HapticKind.TICK,
                    onClick = onToggleExpand
                )
        ) {
            capsuleContent()
        }
    } else {
        Surface(
            shape = RoundedCornerShape(if (expanded) 22.dp else 50.dp),
            color = palette.hudGlass,
            shadowElevation = 10.dp,
            modifier = modifier
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
                .tactileClickable(
                    pressedScale = 0.97f,
                    haptic = HapticKind.TICK,
                    onClick = onToggleExpand
                )
        ) {
            capsuleContent()
        }
    }
}
