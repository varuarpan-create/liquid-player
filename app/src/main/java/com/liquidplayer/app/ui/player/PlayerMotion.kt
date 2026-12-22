package com.liquidplayer.app.ui.player

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquidplayer.app.ui.components.GlassIconButton
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.LocalReducedMotion
import com.liquidplayer.app.ui.theme.Motion
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Crisp play/pause morph: the icon container punches 0.82 -> 1.06 -> 1 on every toggle while the
 * old and new glyphs rotate and cross-fade. Runs entirely on graphicsLayer.
 */
@Composable
internal fun PlayPauseIcon(ui: PlayerUiState) {
    val accent = LocalAccent.current
    if (ui.isBuffering) {
        CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            color = accent.primary,
            strokeWidth = 2.dp
        )
        return
    }
    val reduced = LocalReducedMotion.current
    val punch = remember { Animatable(1f) }
    LaunchedEffect(ui.isPlaying, ui.ended) {
        if (reduced) return@LaunchedEffect
        punch.snapTo(0.82f)
        punch.animateTo(1.06f, tween(Motion.Instant, easing = Motion.EnterEase))
        punch.animateTo(1f, Motion.LiquidSpring)
    }
    val glyph = when {
        ui.ended -> Icons.Rounded.Replay
        ui.isPlaying -> Icons.Rounded.Pause
        else -> Icons.Rounded.PlayArrow
    }
    Box(
        Modifier
            .size(30.dp)
            .graphicsLayer {
                scaleX = punch.value
                scaleY = punch.value
            },
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = glyph,
            transitionSpec = {
                (
                    fadeIn(tween(90, easing = Motion.EnterEase)) +
                        scaleIn(initialScale = 0.6f, animationSpec = tween(90, easing = Motion.EnterEase))
                    ).togetherWith(
                    fadeOut(tween(90, easing = Motion.ExitEase)) +
                        scaleOut(targetScale = 0.6f, animationSpec = tween(90, easing = Motion.ExitEase))
                )
            },
            label = "playPauseMorph",
            contentAlignment = Alignment.Center
        ) { icon ->
            // New glyph rotates in from -90 deg while the old one fades out.
            var entered by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { entered = true }
            val rotation by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (entered || reduced) 0f else -90f,
                animationSpec = tween(if (reduced) 0 else 110, easing = Motion.EnterEase),
                label = "iconRotateIn"
            )
            Icon(
                icon,
                "Play or pause",
                tint = accent.primary,
                modifier = Modifier
                    .size(30.dp)
                    .graphicsLayer { rotationZ = rotation }
            )
        }
    }
}

/**
 * Signature double-tap seek: expanding curved liquid arc ripple on the tapped half with fast
 * chevrons moving outward, plus a cumulative seek badge (+10s, +20s, +30s) that pops with the
 * liquid spring on every repeat tap.
 */
@Composable
internal fun DoubleTapSeekOverlay(ui: PlayerUiState) {
    val accent = LocalAccent.current
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val seq = ui.tapSeekSeq
    val dir = ui.tapSeekDir
    val total = ui.tapSeekTotalSec
    var shownDir by remember { mutableStateOf(dir) }
    var shownTotal by remember { mutableStateOf(total) }
    val ripple = remember { Animatable(0f) }
    val badge = remember { Animatable(1f) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(seq) {
        if (seq <= 0 || dir == 0) return@LaunchedEffect
        shownDir = dir
        shownTotal = total
        visible = true
        if (!reduced) {
            ripple.snapTo(0f)
            launch { ripple.animateTo(1f, tween(240, easing = Motion.EnterEase)) }
            badge.snapTo(0.72f)
            launch { badge.animateTo(1f, Motion.LiquidSpring) }
        } else {
            ripple.snapTo(1f)
            badge.snapTo(1f)
        }
        kotlinx.coroutines.delay(if (reduced) 420 else 780)
        visible = false
    }

    val left = shownDir < 0
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(if (reduced) 0 else 90, easing = Motion.EnterEase)),
            exit = fadeOut(tween(if (reduced) 0 else 110, easing = Motion.ExitEase))
        ) {
            Box(Modifier.fillMaxSize()) {
                // Expanding curved liquid arc from the tapped edge.
                Canvas(Modifier.fillMaxSize()) {
                    val p = ripple.value
                    if (p <= 0f || p >= 1f) return@Canvas
                    val cx = if (left) 0f else size.width
                    val cy = size.height / 2f
                    val baseR = size.width * 0.10f
                    val maxR = size.width * 0.36f
                    val r = baseR + (maxR - baseR) * p
                    val alpha = (1f - p).coerceIn(0f, 1f)
                    val stroke = 2.5.dp.toPx() * (1f - 0.5f * p)
                    val start = if (left) -75f else 105f
                    drawArc(
                        color = accent.primary.copy(alpha = 0.5f * alpha),
                        startAngle = start,
                        sweepAngle = 150f,
                        useCenter = false,
                        topLeft = Offset(cx - r, cy - r),
                        size = Size(r * 2f, r * 2f),
                        style = Stroke(width = stroke)
                    )
                    val r2 = baseR + (maxR - baseR) * (p * 0.7f)
                    drawArc(
                        color = Color.White.copy(alpha = 0.24f * alpha),
                        startAngle = start,
                        sweepAngle = 150f,
                        useCenter = false,
                        topLeft = Offset(cx - r2, cy - r2),
                        size = Size(r2 * 2f, r2 * 2f),
                        style = Stroke(width = stroke * 0.7f)
                    )
                }
                // Fast floating chevrons moving outward.
                val travel = with(density) { 24.dp.toPx() }
                val chevronAlpha = (1f - ripple.value).coerceIn(0f, 1f)
                Row(
                    Modifier
                        .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                        .padding(horizontal = 26.dp)
                        .graphicsLayer {
                            alpha = chevronAlpha
                            translationX = (if (left) -1f else 1f) * travel * ripple.value
                        },
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(2) {
                        Icon(
                            if (left) Icons.Rounded.FastRewind else Icons.Rounded.FastForward,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                // Cumulative seek badge, centered on the tapped half.
                Box(
                    Modifier
                        .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                        .fillMaxHeight()
                        .fillMaxWidth(0.5f),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.graphicsLayer {
                            scaleX = badge.value
                            scaleY = badge.value
                        }
                    ) {
                        GlassPill(selected = true) {
                            Text(
                                if (shownTotal >= 0) "+${shownTotal}s" else "${shownTotal}s",
                                color = Color(0xFF0A0A10),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Long-press speed capsule: slides down with a liquid spring and retracts instantly on release. */
@Composable
internal fun SpeedBoostCapsule(boosting: Boolean, speed: Float) {
    val accent = LocalAccent.current
    val reduced = LocalReducedMotion.current
    val enterMs = Motion.duration(140, reduced)
    val exitMs = Motion.duration(100, reduced)
    val shape = RoundedCornerShape(50)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = boosting,
            enter = fadeIn(tween(enterMs, easing = Motion.EnterEase)) +
                slideInVertically(tween(enterMs, easing = Motion.EnterEase)) { -it } +
                scaleIn(initialScale = 0.9f, animationSpec = Motion.enterTween(enterMs)),
            exit = fadeOut(tween(exitMs, easing = Motion.ExitEase)) +
                slideOutVertically(tween(exitMs, easing = Motion.ExitEase)) { -it } +
                scaleOut(targetScale = 0.92f, animationSpec = Motion.exitTween(exitMs)),
            modifier = Modifier.safeTopInset().padding(top = 58.dp)
        ) {
            Row(
                Modifier
                    .clip(shape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                accent.primary.copy(alpha = 0.30f),
                                Color.White.copy(alpha = 0.12f),
                                accent.secondary.copy(alpha = 0.24f)
                            )
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.30f), shape)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PulsingSpeedBars(accent.primary, reduced)
                Text(
                    "${trimSpeed(speed)}x",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text("Hold for speed", color = TextSecondary, fontSize = 11.sp)
            }
        }
    }
}

/** Four tiny liquid bars that pulse while the speed boost is held. */
@Composable
private fun PulsingSpeedBars(color: Color, reduced: Boolean) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (reduced) {
            repeat(4) { i ->
                Box(
                    Modifier
                        .width(3.dp)
                        .size(width = 3.dp, height = 14.dp)
                        .background(color.copy(alpha = 0.85f), RoundedCornerShape(2.dp))
                )
            }
        } else {
            val transition = rememberInfiniteTransition(label = "boostBars")
            repeat(4) { i ->
                val bar by transition.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(420, delayMillis = i * 70, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "bar$i"
                )
                Box(
                    Modifier
                        .size(width = 3.dp, height = 15.dp)
                        .graphicsLayer {
                            scaleY = bar
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                        }
                        .background(color, RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

/**
 * Locked screen feedback: the lock pill pops in with a spring, and a tap anywhere on the locked
 * screen gives a quick shake + pulse so the user knows touches are ignored while locked.
 */
@Composable
internal fun LockedOverlay(actions: PlayerActions) {
    val accent = LocalAccent.current
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scale = remember { Animatable(1f) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (!reduced) {
            scale.snapTo(0.70f)
            scale.animateTo(1f, Motion.LiquidSpring)
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        // Full-screen tap catcher behind the pill: quick shake/pulse feedback while locked.
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(Unit) {
                    detectTapGestures {
                        scope.launch { lockedFeedback(scale, shake, reduced, density) }
                    }
                }
        )
        Box(Modifier.padding(end = 18.dp)) {
            GlassIconButton(onClick = { actions.toggleLock() }, size = 46.dp) {
                Box(
                    Modifier.graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                        translationX = shake.value
                    }
                ) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = "Unlock controls",
                        tint = accent.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

private suspend fun lockedFeedback(
    scale: Animatable<Float, *>,
    shake: Animatable<Float, *>,
    reduced: Boolean,
    density: Density
) {
    if (reduced) return
    val amp = with(density) { 8.dp.toPx() }
    coroutineScope {
        launch {
            scale.snapTo(1f)
            scale.animateTo(1.16f, tween(90, easing = Motion.EnterEase))
            scale.animateTo(1f, Motion.LiquidSpring)
        }
        shake.snapTo(0f)
        shake.animateTo(-amp, tween(50, easing = Motion.EnterEase))
        shake.animateTo(amp * 0.8f, tween(60, easing = Motion.ExitEase))
        shake.animateTo(-amp * 0.45f, tween(60))
        shake.animateTo(0f, tween(50))
    }
}
