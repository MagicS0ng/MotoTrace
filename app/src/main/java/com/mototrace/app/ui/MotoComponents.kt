package com.mototrace.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Custom borderless iOS / One UI style capsule toggle that strictly inherits MotoPalette
 * (eliminating default M3 purple/grey outlines and unchecked track tints).
 */
@Composable
fun MotoSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    activeColor: Color = MotoTheme.palette.statusReady,
    modifier: Modifier = Modifier
) {
    val palette = MotoTheme.palette
    val trackColor by animateColorAsState(
        targetValue = if (checked) activeColor else palette.pillSurface,
        animationSpec = tween(durationMillis = 180),
        label = "motoSwitchTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 21.dp else 3.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "motoSwitchThumb"
    )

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
                .offset(x = thumbOffset)
                .size(22.dp)
                .shadow(2.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

/**
 * Borderless tonal text input field matching MotoPalette surfaces in both Light and Dark themes.
 */
@Composable
fun MotoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    label: String? = null,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 3,
    containerColor: Color = MotoTheme.palette.cardSurface,
    modifier: Modifier = Modifier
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(containerColor)
                .border(1.dp, palette.divider, RoundedCornerShape(14.dp))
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
    dismissLabel: String = "取消",
    isDestructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = MotoTheme.palette
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.sheetSurface,
            shadowElevation = 24.dp,
            border = BorderStroke(1.dp, palette.divider),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
        ) {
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
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.cardSurface)
                            .tactileClickable(haptic = HapticKind.TICK, onClick = onDismiss)
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = dismissLabel,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textSecondary
                        )
                    }

                    val primaryBg = if (isDestructive) palette.danger else palette.actionPrimaryBg
                    val primaryFg = if (isDestructive) Color.White else palette.actionPrimaryFg
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(primaryBg)
                            .tactileClickable(haptic = HapticKind.CONFIRM, onClick = onConfirm)
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = confirmLabel,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryFg
                        )
                    }
                }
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
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(0.dp, 6.dp),
        shape = RoundedCornerShape(18.dp),
        containerColor = palette.cardElevated,
        tonalElevation = 0.dp,
        shadowElevation = 14.dp,
        border = BorderStroke(1.dp, palette.divider),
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
                        .clip(RoundedCornerShape(12.dp))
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
