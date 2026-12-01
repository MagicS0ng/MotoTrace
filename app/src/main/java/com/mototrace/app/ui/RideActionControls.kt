package com.mototrace.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mototrace.app.R
import com.mototrace.app.domain.RideStateMachine

/**
 * Shared hero distance figure + subtitle block reused by both Peek and Overview sheet modes.
 */
@Composable
fun HeroMileageSummary(
    heroKm: Float,
    subtitle: String,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = MotoTheme.palette
    HeroMileageSummary(
        heroKm = heroKm,
        compact = compact,
        modifier = modifier
    ) {
        Text(
            text = subtitle,
            style = TabularStyle,
            fontSize = if (compact) 12.sp else 12.5.sp,
            color = palette.textSecondary
        )
    }
}

@Composable
fun HeroMileageSummary(
    heroKm: Float,
    compact: Boolean,
    modifier: Modifier = Modifier,
    subtitleContent: @Composable () -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 2.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = UiFormatters.formatMajorDistanceFromKm(heroKm.toDouble(), LocalUnitSystem.current),
                style = motoNumericStyle(),
                fontSize = when {
                    style.isPixel && compact -> 23.sp
                    style.isPixel -> 27.sp
                    compact -> 26.sp
                    else -> 31.sp
                },
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary
            )
            Spacer(Modifier.width(if (compact) 4.dp else 5.dp))
            Text(
                text = majorDistanceUnitLabel(),
                fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = if (compact) FontWeight.Normal else FontWeight.Medium,
                color = palette.textSecondary,
                modifier = Modifier.padding(bottom = if (compact) 4.dp else 5.dp)
            )
        }
        subtitleContent()
    }
}

@Composable
fun ActiveRideActionButtons(
    phase: RideStateMachine.Phase,
    onManualStart: () -> Unit,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onFinishRide: () -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    when (phase) {
        RideStateMachine.Phase.RECORDING -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = if (style.isPixel) {
                        Modifier
                            .padding(end = 2.dp, bottom = 2.dp)
                            .size(40.dp)
                            .pixelSurface(
                                fillColor = palette.pillSurface,
                                borderColor = style.inkBorder,
                                shadowColor = style.hardShadow,
                                bevelColor = style.bevelHighlight,
                                pixelUnit = style.pixelUnit,
                                shadowOffset = 2.dp
                            )
                            .tactileClickable(haptic = HapticKind.CLICK, onClick = onPauseRide)
                    } else {
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(palette.pillSurface)
                            .tactileClickable(haptic = HapticKind.CLICK, onClick = onPauseRide)
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (style.isPixel) PixelIcons.Pause else Icons.Rounded.Pause,
                        contentDescription = stringResource(R.string.notif_action_pause),
                        tint = palette.textPrimary,
                        modifier = Modifier.size(if (style.isPixel) 16.dp else 19.dp)
                    )
                }
                MotoPillButton(
                    label = stringResource(R.string.notif_action_finish),
                    containerColor = palette.accent,
                    contentColor = palette.onAccent,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    horizontalPadding = 16.dp,
                    verticalPadding = 0.dp,
                    minHeight = 40.dp,
                    haptic = HapticKind.CONFIRM,
                    onClick = onFinishRide
                )
            }
        }

        RideStateMachine.Phase.PAUSED -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MotoPillButton(
                    label = stringResource(R.string.action_resume_short),
                    containerColor = palette.actionPrimaryBg,
                    contentColor = palette.actionPrimaryFg,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    horizontalPadding = 14.dp,
                    verticalPadding = 0.dp,
                    minHeight = 40.dp,
                    haptic = HapticKind.CONFIRM,
                    onClick = onResumeRide
                )
                MotoPillButton(
                    label = stringResource(R.string.notif_action_finish),
                    containerColor = palette.accent,
                    contentColor = palette.onAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    horizontalPadding = 14.dp,
                    verticalPadding = 0.dp,
                    minHeight = 40.dp,
                    haptic = HapticKind.CONFIRM,
                    onClick = onFinishRide
                )
            }
        }

        else -> {
            MotoPillButton(
                label = stringResource(R.string.notif_action_manual_start),
                containerColor = palette.actionPrimaryBg,
                contentColor = palette.actionPrimaryFg,
                leadingIcon = if (style.isPixel) PixelIcons.Add else Icons.Rounded.Add,
                leadingIconSize = if (style.isPixel) 14.dp else 17.dp,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                horizontalPadding = 18.dp,
                verticalPadding = 0.dp,
                minHeight = 42.dp,
                haptic = HapticKind.CONFIRM,
                onClick = onManualStart
            )
        }
    }
}

@Composable
fun RideOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onRescanPhotos: () -> Unit,
    onRename: () -> Unit,
    onExportGpx: (() -> Unit)? = null,
    onMergePrevious: () -> Unit,
    onDelete: () -> Unit
) {
    val entries = buildList {
        add(
            MotoMenuEntry(
                label = stringResource(R.string.menu_rescan_photos),
                icon = Icons.Rounded.PhotoLibrary,
                onClick = onRescanPhotos
            )
        )
        add(
            MotoMenuEntry(
                label = stringResource(R.string.menu_rename_ride),
                icon = Icons.Rounded.Edit,
                onClick = onRename
            )
        )
        if (onExportGpx != null) {
            add(
                MotoMenuEntry(
                    label = stringResource(R.string.menu_export_gpx),
                    icon = Icons.Rounded.Share,
                    onClick = onExportGpx
                )
            )
        }
        add(
            MotoMenuEntry(
                label = stringResource(R.string.menu_merge_previous),
                icon = Icons.AutoMirrored.Rounded.CallMerge,
                onClick = onMergePrevious
            )
        )
        add(
            MotoMenuEntry(
                label = stringResource(R.string.menu_delete_ride),
                icon = Icons.Rounded.DeleteOutline,
                isDestructive = true,
                showDividerAbove = true,
                onClick = onDelete
            )
        )
    }

    MotoPopupMenu(
        expanded = expanded,
        onDismiss = onDismiss,
        entries = entries
    )
}
