package com.mototrace.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.res.stringResource
import com.mototrace.app.R
import com.mototrace.app.data.db.RideEntity

@Composable
fun SingleRideExportDialog(
    ride: RideEntity,
    isBusy: Boolean,
    onSaveToDevice: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val sep = stringResource(R.string.notif_part_sep)
    val summaryMeta = listOf(
        formatCardDate(ride.startTimeMs),
        formatDistanceShortFromMeters(ride.distanceMeters)
    ).joinToString(sep)

    MotoExportDialogShell(onDismiss = if (isBusy) ({}) else onDismiss) {
        Text(
            text = stringResource(R.string.export_single_dialog_title),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (style.isPixel) {
                        Modifier.pixelSurface(
                            fillColor = palette.cardSurface,
                            borderColor = style.inkBorder,
                            pixelUnit = 1.5.dp
                        )
                    } else {
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.cardSurface)
                    }
                )
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = ride.title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = summaryMeta,
                style = TabularStyle,
                fontSize = 12.sp,
                color = palette.textSecondary
            )
        }

        Text(
            text = stringResource(R.string.export_single_dialog_sub),
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = palette.textSecondary
        )

        ExportDialogActionFooter(
            isBusy = isBusy,
            canProceed = true,
            onDismiss = onDismiss,
            onShare = onShare,
            onSaveToDevice = onSaveToDevice
        )
    }
}

@Composable
fun BatchRideExportDialog(
    rides: List<RideEntity>,
    selectedIds: Set<Long>,
    isBusy: Boolean,
    onToggleRide: (Long) -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    onSaveToDevice: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val sep = stringResource(R.string.notif_part_sep)

    MotoExportDialogShell(onDismiss = if (isBusy) ({}) else onDismiss) {
        Text(
            text = stringResource(R.string.export_batch_dialog_title),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary
        )

        Text(
            text = stringResource(R.string.export_batch_dialog_sub),
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = palette.textSecondary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.export_batch_selected_fmt, selectedIds.size, rides.size),
                style = TabularStyle,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MotoPillButton(
                    label = stringResource(R.string.export_batch_select_all),
                    containerColor = palette.cardSurface,
                    contentColor = palette.textPrimary,
                    fontSize = 11.5.sp,
                    horizontalPadding = 11.dp,
                    verticalPadding = 5.dp,
                    haptic = HapticKind.TICK,
                    onClick = { if (!isBusy) onSelectAll() }
                )
                MotoPillButton(
                    label = stringResource(R.string.export_batch_clear_all),
                    containerColor = palette.cardSurface,
                    contentColor = palette.textSecondary,
                    fontSize = 11.5.sp,
                    horizontalPadding = 11.dp,
                    verticalPadding = 5.dp,
                    haptic = HapticKind.TICK,
                    onClick = { if (!isBusy) onClearAll() }
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 264.dp)
                .then(
                    if (style.isPixel) {
                        Modifier.pixelSurface(
                            fillColor = palette.cardSurface,
                            borderColor = style.inkBorder,
                            pixelUnit = 1.5.dp
                        )
                    } else {
                        Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.cardSurface)
                            .border(1.dp, palette.divider, RoundedCornerShape(16.dp))
                    }
                ),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            items(rides, key = { it.id }) { ride ->
                val checked = ride.id in selectedIds
                val rideColor = RideTrackColors.colorForRide(
                    ride.id,
                    palette.isDark,
                    style.isPixel,
                    style.isMonochromeGame
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactileClickable(
                            enabled = !isBusy,
                            pressedScale = 0.99f,
                            haptic = HapticKind.TICK,
                            onClick = { onToggleRide(ride.id) }
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .then(
                                if (style.isPixel) {
                                    Modifier.pixelSurface(
                                        fillColor = if (checked) palette.accent else palette.sheetSurface,
                                        borderColor = if (checked) palette.accent else style.inkBorder,
                                        pixelUnit = 1.5.dp
                                    )
                                } else {
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (checked) palette.accent else palette.sheetSurface)
                                        .border(
                                            width = 1.5.dp,
                                            color = if (checked) palette.accent else palette.divider,
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (checked) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = palette.onAccent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .then(
                                if (style.isPixel) Modifier.background(rideColor)
                                else Modifier.clip(CircleShape).background(rideColor)
                            )
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = ride.title,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = listOf(
                                formatShortDate(ride.startTimeMs),
                                formatHumanDuration(ride.endTimeMs - ride.startTimeMs)
                            ).joinToString(sep),
                            style = TabularStyle,
                            fontSize = 11.5.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Text(
                        text = formatDistanceShortFromMeters(ride.distanceMeters),
                        style = motoNumericStyle(),
                        fontSize = if (style.isPixel) 11.sp else 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                }
            }
        }

        ExportDialogActionFooter(
            isBusy = isBusy,
            canProceed = selectedIds.isNotEmpty(),
            onDismiss = onDismiss,
            onShare = onShare,
            onSaveToDevice = onSaveToDevice
        )
    }
}

@Composable
private fun ExportDialogActionFooter(
    isBusy: Boolean,
    canProceed: Boolean,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onSaveToDevice: () -> Unit
) {
    val palette = MotoTheme.palette
    HorizontalDivider(color = palette.divider)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MotoPillButton(
            label = stringResource(R.string.common_cancel),
            containerColor = palette.cardSurface,
            contentColor = palette.textSecondary,
            fontSize = 12.5.sp,
            horizontalPadding = 13.dp,
            verticalPadding = 9.dp,
            haptic = HapticKind.TICK,
            onClick = { if (!isBusy) onDismiss() }
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MotoPillButton(
                label = if (isBusy) {
                    stringResource(R.string.export_batch_busy)
                } else {
                    stringResource(R.string.export_action_share)
                },
                leadingIcon = if (isBusy) null else Icons.Rounded.Share,
                leadingIconSize = 14.dp,
                containerColor = palette.cardElevated,
                contentColor = if (canProceed && !isBusy) palette.textPrimary else palette.textMuted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                horizontalPadding = 13.dp,
                verticalPadding = 9.dp,
                haptic = HapticKind.CONFIRM,
                onClick = { if (!isBusy && canProceed) onShare() }
            )

            MotoPillButton(
                label = if (isBusy) {
                    stringResource(R.string.export_batch_busy)
                } else {
                    stringResource(R.string.export_action_save_device)
                },
                leadingIcon = if (isBusy) null else Icons.Rounded.FileDownload,
                leadingIconSize = 15.dp,
                containerColor = if (canProceed && !isBusy) palette.actionPrimaryBg else palette.pillSurface,
                contentColor = if (canProceed && !isBusy) palette.actionPrimaryFg else palette.textMuted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                horizontalPadding = 15.dp,
                verticalPadding = 9.dp,
                haptic = HapticKind.CONFIRM,
                onClick = { if (!isBusy && canProceed) onSaveToDevice() }
            )
        }
    }
}

@Composable
private fun MotoExportDialogShell(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val inner: @Composable () -> Unit = {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content
            )
        }
        if (style.isPixel) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(end = 4.dp, bottom = 4.dp)
                    .pixelSurface(
                        fillColor = palette.sheetSurface,
                        borderColor = style.inkBorder,
                        shadowColor = style.inkBorder.copy(alpha = 0.45f),
                        bevelColor = style.bevelHighlight,
                        pixelUnit = style.pixelUnit,
                        shadowOffset = 4.dp
                    )
            ) {
                inner()
            }
        } else {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = palette.sheetSurface,
                shadowElevation = 24.dp,
                border = BorderStroke(1.dp, palette.divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
            ) {
                inner()
            }
        }
    }
}
