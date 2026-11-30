package com.mototrace.app.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mototrace.app.R

/**
 * Custom borderless iOS / One UI style capsule toggle that strictly inherits MotoPalette
 * (eliminating default M3 purple/grey outlines and unchecked track tints).
 */
@Composable
fun MotoSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = MotoTheme.palette.statusReady
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val trackColor by animateColorAsState(
        targetValue = if (checked) activeColor else palette.pillSurface,
        animationSpec = tween(durationMillis = if (style.isPixel) 90 else 180),
        label = "motoSwitchTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) {
            if (style.isPixel) 22.dp else 21.dp
        } else {
            if (style.isPixel) 4.dp else 3.dp
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = if (style.isPixel) Spring.StiffnessHigh else Spring.StiffnessMedium
        ),
        label = "motoSwitchThumb"
    )

    if (style.isPixel) {
        Box(
            modifier = modifier
                .width(46.dp)
                .height(26.dp)
                .pixelSurface(
                    fillColor = trackColor,
                    borderColor = style.inkBorder,
                    pixelUnit = style.pixelUnit
                )
                .tactileClickable(
                    haptic = HapticKind.CLICK,
                    onClick = { onCheckedChange(!checked) }
                ),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                    .size(20.dp)
                    .pixelSurface(
                        fillColor = palette.cardElevated,
                        borderColor = style.inkBorder,
                        bevelColor = style.bevelHighlight,
                        pixelUnit = 1.5.dp
                    )
            )
        }
    } else {
        Box(
            modifier = modifier
                .width(46.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(50))
                .background(trackColor)
                .tactileClickable(
                    pressedScale = 0.94f,
                    haptic = HapticKind.CLICK,
                    onClick = { onCheckedChange(!checked) }
                ),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                    .size(22.dp)
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(palette.onAccent)
            )
        }
    }
}

/**
 * Reusable capsule button replacing scattered Box + clip + background + tactileClickable pills.
 */
@Composable
fun MotoPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MotoTheme.palette.pillSurface,
    contentColor: Color = MotoTheme.palette.textPrimary,
    leadingIcon: ImageVector? = null,
    leadingIconTint: Color = contentColor,
    leadingIconSize: Dp = 15.dp,
    fontSize: TextUnit = 12.5.sp,
    fontWeight: FontWeight = FontWeight.Medium,
    horizontalPadding: Dp = 14.dp,
    verticalPadding: Dp = 7.dp,
    minHeight: Dp = Dp.Unspecified,
    haptic: HapticKind = HapticKind.CLICK,
    pressedScale: Float = 0.95f
) {
    val style = MotoTheme.style
    val baseModifier = if (style.isPixel) {
        val bevel = pixelBevelFor(containerColor)
        modifier
            .padding(end = 2.dp, bottom = 2.dp)
            .then(if (minHeight != Dp.Unspecified) Modifier.heightIn(min = minHeight) else Modifier)
            .pixelSurface(
                fillColor = containerColor,
                borderColor = style.inkBorder,
                shadowColor = style.hardShadow,
                bevelColor = bevel,
                pixelUnit = style.pixelUnit,
                shadowOffset = 2.dp
            )
            .tactileClickable(pressedScale = pressedScale, haptic = haptic, onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding)
    } else {
        modifier
            .then(if (minHeight != Dp.Unspecified) Modifier.heightIn(min = minHeight) else Modifier)
            .clip(RoundedCornerShape(50))
            .background(containerColor)
            .tactileClickable(pressedScale = pressedScale, haptic = haptic, onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding)
    }

    Box(
        modifier = baseModifier,
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = leadingIconTint,
                    modifier = Modifier.size(leadingIconSize)
                )
            }
            Text(
                text = label,
                fontSize = fontSize,
                fontWeight = fontWeight,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Unified sliding pill segmented switcher used across both Overview sheet and Settings sheet.
 */
@Composable
fun MotoSegmentedControl(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MotoTheme.palette.cardSurface,
    indicatorColor: Color = MotoTheme.palette.cardElevated,
    useTabularNumerals: Boolean = false
) {
    if (labels.isEmpty()) return
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val safeIndex = selectedIndex.coerceIn(0, labels.lastIndex)
    val labelFontSize = if (labels.size >= 4) 12.sp else 13.sp

    val containerModifier = if (style.isPixel) {
        modifier
            .fillMaxWidth()
            .height(42.dp)
            .pixelSurface(
                fillColor = containerColor,
                borderColor = style.inkBorder,
                pixelUnit = style.pixelUnit
            )
            .padding(4.dp)
    } else {
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(50))
            .background(containerColor)
            .padding(4.dp)
    }

    BoxWithConstraints(modifier = containerModifier) {
        val segmentWidth = maxWidth / labels.size
        val indicatorOffset by animateDpAsState(
            targetValue = segmentWidth * safeIndex,
            animationSpec = spring(
                dampingRatio = if (style.isPixel) Spring.DampingRatioNoBouncy else 0.80f,
                stiffness = if (style.isPixel) Spring.StiffnessHigh else Spring.StiffnessMedium
            ),
            label = "motoSegmentedSlide"
        )

        Box(
            modifier = Modifier
                .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                .width(segmentWidth)
                .fillMaxHeight()
                .then(
                    if (style.isPixel) {
                        Modifier.pixelSurface(
                            fillColor = indicatorColor,
                            borderColor = style.inkBorder,
                            bevelColor = style.bevelHighlight,
                            pixelUnit = 1.5.dp
                        )
                    } else {
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(indicatorColor)
                    }
                )
        )

        Row(modifier = Modifier.fillMaxSize()) {
            labels.forEachIndexed { idx, label ->
                val selected = safeIndex == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .tactileClickable(
                            pressedScale = 0.97f,
                            haptic = HapticKind.TICK
                        ) { onSelect(idx) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = if (useTabularNumerals) TabularStyle else TextStyle.Default,
                        fontSize = labelFontSize,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) palette.textPrimary else palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    val boxMod = if (style.isPixel) {
        modifier
            .padding(end = 2.dp, bottom = 2.dp)
            .size(38.dp)
            .pixelSurface(
                fillColor = palette.hudGlass,
                borderColor = style.inkBorder,
                shadowColor = style.inkBorder.copy(alpha = 0.35f),
                bevelColor = style.bevelHighlight,
                pixelUnit = style.pixelUnit,
                shadowOffset = 2.dp
            )
            .tactileClickable(haptic = HapticKind.CLICK, onClick = onClick)
    } else {
        modifier
            .size(38.dp)
            .shadow(8.dp, CircleShape)
            .clip(CircleShape)
            .background(palette.hudGlass)
            .tactileClickable(haptic = HapticKind.CLICK, onClick = onClick)
    }
    Box(
        modifier = boxMod,
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = palette.textPrimary,
            modifier = Modifier.size(if (style.isPixel) 18.dp else 19.dp)
        )
    }
}

@Composable
fun MotoExpandableChevron(
    expanded: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = MotoTheme.palette.textSecondary,
    size: Dp = 20.dp
) {
    val style = MotoTheme.style
    if (style.isPixel) {
        Icon(
            imageVector = if (expanded) PixelIcons.ChevronUp else PixelIcons.ChevronDown,
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier.size((size - 4.dp).coerceAtLeast(14.dp))
        )
    } else {
        val rotation by animateFloatAsState(
            targetValue = if (expanded) 180f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "motoChevronRotation"
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier
                .size(size)
                .graphicsLayer { rotationZ = rotation }
        )
    }
}

fun motoAccordionEnter(): EnterTransition =
    expandVertically(
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    ) + fadeIn(tween(150))

fun motoAccordionExit(): ExitTransition =
    shrinkVertically(
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    ) + fadeOut(tween(120))

@Composable
fun EmptyStateBox(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val palette = MotoTheme.palette
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary
            )
            Text(
                text = subtitle,
                fontSize = 12.5.sp,
                color = palette.textSecondary,
                lineHeight = 18.sp
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(4.dp))
                MotoPillButton(
                    label = actionLabel,
                    containerColor = palette.actionPrimaryBg,
                    contentColor = palette.actionPrimaryFg,
                    fontWeight = FontWeight.SemiBold,
                    horizontalPadding = 16.dp,
                    verticalPadding = 9.dp,
                    haptic = HapticKind.CONFIRM,
                    onClick = onAction
                )
            }
        }
    }
}

/**
 * Borderless tonal text input field matching MotoPalette surfaces in both Light and Dark themes.
 */
@Composable
fun MotoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    label: String? = null,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 3,
    containerColor: Color = MotoTheme.palette.cardSurface
) {
    val palette = MotoTheme.palette
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textSecondary
            )
        }
        val style = MotoTheme.style
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (style.isPixel) {
                        Modifier.pixelSurface(
                            fillColor = containerColor,
                            borderColor = style.inkBorder,
                            pixelUnit = style.pixelUnit
                        )
                    } else {
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(containerColor)
                            .border(1.dp, palette.divider, RoundedCornerShape(14.dp))
                    }
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    fontSize = 14.sp,
                    color = palette.textMuted
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                maxLines = maxLines,
                textStyle = TextStyle(
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                ),
                cursorBrush = SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Unified MotoTrace modal dialog replacing stock Material3 AlertDialog.
 */
@Composable
fun MotoModalDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = stringResource(R.string.common_cancel),
    isDestructive: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val innerContent: @Composable () -> Unit = {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )

                content()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MotoPillButton(
                        label = dismissLabel,
                        containerColor = palette.cardSurface,
                        contentColor = palette.textSecondary,
                        fontSize = 13.5.sp,
                        horizontalPadding = 18.dp,
                        verticalPadding = 10.dp,
                        haptic = HapticKind.TICK,
                        onClick = onDismiss
                    )

                    MotoPillButton(
                        label = confirmLabel,
                        containerColor = if (isDestructive) palette.danger else palette.actionPrimaryBg,
                        contentColor = if (isDestructive) palette.onAccent else palette.actionPrimaryFg,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        horizontalPadding = 20.dp,
                        verticalPadding = 10.dp,
                        haptic = HapticKind.CONFIRM,
                        onClick = onConfirm
                    )
                }
            }
        }

        if (style.isPixel) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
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
                innerContent()
            }
        } else {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = palette.sheetSurface,
                shadowElevation = 24.dp,
                border = BorderStroke(1.dp, palette.divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
            ) {
                innerContent()
            }
        }
    }
}

data class MotoMenuEntry(
    val label: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false,
    val showDividerAbove: Boolean = false,
    val onClick: () -> Unit
)

/**
 * Unified context submenu inheriting MotoPalette (rounded 18.dp, zero M3 purple tint,
 * crisp leading icons, and tactile haptics).
 */
@Composable
fun MotoPopupMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    entries: List<MotoMenuEntry>
) {
    val palette = MotoTheme.palette
    val style = MotoTheme.style
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(0.dp, 6.dp),
        shape = if (style.isPixel) PixelSteppedShape(style.pixelUnit) else RoundedCornerShape(18.dp),
        containerColor = palette.cardElevated,
        tonalElevation = 0.dp,
        shadowElevation = if (style.isPixel) 0.dp else 14.dp,
        border = BorderStroke(
            width = if (style.isPixel) style.pixelUnit else 1.dp,
            color = if (style.isPixel) style.inkBorder else palette.divider
        ),
        modifier = Modifier.widthIn(min = 188.dp)
    ) {
        Column(modifier = Modifier.padding(vertical = 4.dp, horizontal = 6.dp)) {
            entries.forEach { entry ->
                if (entry.showDividerAbove) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp, horizontal = 8.dp),
                        color = palette.divider
                    )
                }
                val itemTint = if (entry.isDestructive) palette.danger else palette.textPrimary
                val iconTint = if (entry.isDestructive) palette.danger else palette.textSecondary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(if (style.isPixel) PixelSteppedShape(1.dp) else RoundedCornerShape(12.dp))
                        .tactileClickable(
                            pressedScale = 0.98f,
                            haptic = if (entry.isDestructive) HapticKind.HEAVY else HapticKind.CLICK,
                            onClick = {
                                onDismiss()
                                entry.onClick()
                            }
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = entry.icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = entry.label,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = itemTint
                    )
                }
            }
        }
    }
}
