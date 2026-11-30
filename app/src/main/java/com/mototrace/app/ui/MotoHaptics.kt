package com.mototrace.app.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

enum class HapticKind {
    NONE,
    TICK,
    CLICK,
    CONFIRM,
    HEAVY
}

/**
 * Graded tactile feedback wrapper mapping interactions to crisp Android system haptics.
 */
@Immutable
class MotoHaptics(private val view: View) {

    fun tick() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(code)
    }

    fun click() {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    fun confirm() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(code)
    }

    fun heavy() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(code)
    }

    fun perform(kind: HapticKind) {
        when (kind) {
            HapticKind.NONE -> Unit
            HapticKind.TICK -> tick()
            HapticKind.CLICK -> click()
            HapticKind.CONFIRM -> confirm()
            HapticKind.HEAVY -> heavy()
        }
    }
}

@Composable
fun rememberMotoHaptics(): MotoHaptics {
    val view = LocalView.current
    return remember(view) { MotoHaptics(view) }
}

/**
 * GPU-composited physical press-and-release spring scale modifier with graded haptics.
 * Never triggers relayout (pure RenderNode scaleX/scaleY transform).
 */
fun Modifier.tactileClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.95f,
    haptic: HapticKind = HapticKind.CLICK,
    role: Role? = Role.Button,
    onClick: () -> Unit
): Modifier = composed {
    val haptics = rememberMotoHaptics()
    val isPixel = MotoTheme.style.isPixel
    val density = LocalDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled && !isPixel) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.65f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "tactileScale"
    )
    // Classic 16-bit 1-pixel drop: snaps cleanly onto the offset shadow instead of blurry sub-pixel scaling
    val pixelDropPx = if (isPixel && isPressed && enabled) {
        with(density) { 2.dp.toPx() }
    } else {
        0f
    }

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = pixelDropPx
            translationY = pixelDropPx
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = {
                haptics.perform(haptic)
                onClick()
            }
        )
}
