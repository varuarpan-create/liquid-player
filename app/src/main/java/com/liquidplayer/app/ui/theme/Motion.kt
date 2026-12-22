package com.liquidplayer.app.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Central motion tokens for Liquid Player.
 *
 * Everything here is fast by design: reveal/press changes finish in 90-200 ms and the springs
 * settle within a few frames, so the app feels instant on 120 Hz panels without long wobbles.
 */
object Motion {
    /** Tap press, icon flip, haptic tick. */
    const val Instant = 90

    /** Chips, pills, control fade, toggles. */
    const val Fast = 140

    /** Navigation transitions, sheets, glass panels. */
    const val Normal = 200

    /** Crisp placement spring (0.80 damping, stiffness 750). */
    val SnapSpring: SpringSpec<Float> = spring(dampingRatio = 0.80f, stiffness = 750f)

    /** Subtle glass overshoot spring (0.68 damping, stiffness 580). */
    val LiquidSpring: SpringSpec<Float> = spring(dampingRatio = 0.68f, stiffness = 580f)

    /** Snappy exit curve. */
    val ExitEase: Easing = FastOutLinearInEasing

    /** Ultra-snappy expo-out entry curve. */
    val EnterEase: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

    /** Generic versions so the same springs work for offsets/sizes, not only Float. */
    fun <T> snapSpring(): SpringSpec<T> = spring(dampingRatio = 0.80f, stiffness = 750f)

    fun <T> liquidSpring(): SpringSpec<T> = spring(dampingRatio = 0.68f, stiffness = 580f)

    fun <T> enterTween(ms: Int = Fast): TweenSpec<T> = tween(durationMillis = ms, easing = EnterEase)

    fun <T> exitTween(ms: Int = Instant): TweenSpec<T> = tween(durationMillis = ms, easing = ExitEase)

    /** Collapse a duration to 0 when the system asks for reduced motion. */
    fun duration(ms: Int, reduced: Boolean): Int = if (reduced) 0 else ms
}

/** True when Android's animator duration scale is 0 (Accessibility "Remove animations"). */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun read(): Boolean = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    var reduced by remember { mutableStateOf(read()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = read()
            }
        }
        runCatching {
            resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                observer
            )
        }
        onDispose { runCatching { resolver.unregisterContentObserver(observer) } }
    }
    return reduced
}

/**
 * Fast cascading entrance for library cards: 25 ms per item, capped at 120 ms in total so long
 * lists stay instant. Runs on graphicsLayer only (alpha + translationY), never layout.
 */
@Composable
fun StaggeredEntrance(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    // Only the first visible cards cascade; later items appear immediately.
    val stagger = !reduced && index <= 5
    val delayMs = (index * 25).coerceAtMost(120)
    var shown by remember { mutableStateOf(!stagger) }
    LaunchedEffect(Unit) {
        if (stagger) {
            if (delayMs > 0) delay(delayMs.toLong())
            shown = true
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = Motion.enterTween(if (reduced) 0 else Motion.Fast),
        label = "staggerAlpha"
    )
    val dy by animateFloatAsState(
        targetValue = if (shown) 0f else with(density) { 16.dp.toPx() },
        animationSpec = if (reduced) tween(0) else Motion.LiquidSpring,
        label = "staggerDy"
    )
    content(
        modifier.graphicsLayer {
            this.alpha = alpha
            translationY = dy
        }
    )
}
