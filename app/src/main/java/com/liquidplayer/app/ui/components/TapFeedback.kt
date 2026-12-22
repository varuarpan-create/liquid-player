package com.liquidplayer.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.LocalReducedMotion
import com.liquidplayer.app.ui.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Reusable liquid-glass tap feedback for every interactive surface.
 *
 * On press it does four things at once:
 *  1. Glow burst: the element's own orange rim lights up and a soft halo radiates outward,
 *     fading back down in ~420 ms.
 *  2. Micro-shake: a crisp damped horizontal wiggle (±2.5 dp) plus a tiny ±1.3° tilt, ~245 ms.
 *  3. Press dip: scales down to 0.96 and springs back elastically on release.
 *  4. Haptic: a light CLOCK_TICK style click (TextHandleMove) so the tap feels physical.
 *
 * Pass [onClick] to attach the click handling. For rows that also need a long press, pass
 * `onClick = null` and give the same [interaction] to your `combinedClickable`.
 * With [pressScale] = false the caller already animates its own scale (e.g. GlassPill).
 * Reduced-motion users skip the shake/tilt and scale but keep the glow and haptic.
 */
@Composable
fun Modifier.glowAndVibrateOnTap(
    interaction: MutableInteractionSource,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    cornerRadius: Dp = 22.dp,
    pressScale: Boolean = true
): Modifier {
    val accent = LocalAccent.current
    val reduced = LocalReducedMotion.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val pressed by interaction.collectIsPressedAsState()

    val burst = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    val scale by animateFloatAsState(
        targetValue = if (pressScale && pressed && enabled && !reduced) 0.96f else 1f,
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "tapFeedbackScale"
    )
    val ampPx = with(density) { 2.5.dp.toPx() }

    LaunchedEffect(pressed) {
        if (!pressed || !enabled) return@LaunchedEffect
        runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        if (reduced) return@LaunchedEffect
        coroutineScope {
            launch {
                burst.snapTo(1f)
                burst.animateTo(0f, tween(420, easing = Motion.ExitEase))
            }
            launch {
                shake.snapTo(0f)
                shake.animateTo(ampPx, tween(45, easing = Motion.EnterEase))
                shake.animateTo(-ampPx * 0.8f, tween(55))
                shake.animateTo(ampPx * 0.45f, tween(55))
                shake.animateTo(-ampPx * 0.18f, tween(45))
                shake.animateTo(0f, tween(45))
            }
        }
    }

    val tapModifier = this
        .graphicsLayer {
            scaleX = if (pressScale) scale else 1f
            scaleY = if (pressScale) scale else 1f
            translationX = shake.value
            rotationZ = if (reduced) 0f else (shake.value / ampPx) * 1.3f
        }
        .drawBehind {
            val b = burst.value
            if (b <= 0.001f) return@drawBehind
            val crPx = cornerRadius.toPx().coerceAtMost(size.minDimension / 2f)
            val expand = 6.dp.toPx() + 8.dp.toPx() * (1f - b)
            drawRoundRect(
                color = accent.glow.copy(alpha = 0.34f * b),
                topLeft = Offset(-expand, -expand),
                size = Size(size.width + expand * 2f, size.height + expand * 2f),
                cornerRadius = CornerRadius(crPx + expand)
            )
            val inner = 3.dp.toPx()
            drawRoundRect(
                color = accent.primary.copy(alpha = 0.42f * b),
                topLeft = Offset(-inner, -inner),
                size = Size(size.width + inner * 2f, size.height + inner * 2f),
                cornerRadius = CornerRadius(crPx + inner)
            )
        }
        .drawWithContent {
            drawContent()
            val b = burst.value
            if (b <= 0.001f) return@drawWithContent
            val crPx = cornerRadius.toPx().coerceAtMost(size.minDimension / 2f)
            val inset = 0.75.dp.toPx()
            drawRoundRect(
                color = accent.primary.copy(alpha = 0.85f * b),
                topLeft = Offset(inset, inset),
                size = Size(size.width - inset * 2f, size.height - inset * 2f),
                cornerRadius = CornerRadius(crPx),
                style = Stroke(width = 1.6.dp.toPx())
            )
        }

    return if (onClick != null) {
        tapModifier.clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
    } else {
        tapModifier
    }
}
