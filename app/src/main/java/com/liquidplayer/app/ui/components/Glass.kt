package com.liquidplayer.app.ui.components

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquidplayer.app.data.ThumbnailLoader
import com.liquidplayer.app.ui.theme.GlowPrimaryAlpha
import com.liquidplayer.app.ui.theme.GlowRadiusFraction
import com.liquidplayer.app.ui.theme.GlowSecondaryAlpha
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AMOLED canvas with a slow-drifting accent light bloom behind everything.
 *
 * The bloom is drawn inside a clip of the canvas and its radius is derived from the shorter screen
 * edge (see [GlowRadiusFraction]), so it stays a small light source in the top corner instead of a
 * full-width haze that climbs over the cards. [glow] comes from Settings > Appearance ("Ambient
 * glass glow"); when it is off the canvas is true black and the drift animation is never created,
 * so nothing invalidates while the phone sits idle.
 */
@Composable
fun LiquidBackground(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") accentIndex: Int = 0,
    glow: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val accent = LocalAccent.current
    Box(modifier.fillMaxSize().background(Color.Black)) {
        if (glow) {
            val transition = rememberInfiniteTransition(label = "bg")
            val shift by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(19000, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "shift"
            )
            Box(
                Modifier
                    .fillMaxSize()
                    // iOS 26 style soft bloom. RenderEffect exists only on API 31+; Android 10
                    // (API 29) and other older GPUs simply draw the plain gradient, no crash.
                    .liquidGlassBlur(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 22f else 0f)
                    .drawWithContent {
                        drawContent()
                        val w = size.width
                        val h = size.height
                        val radius = minOf(w, h) * GlowRadiusFraction
                        clipRect(0f, 0f, w, h) {
                            val first = Offset(w * (0.16f + 0.12f * shift), h * 0.03f)
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        accent.glow.copy(alpha = GlowPrimaryAlpha),
                                        Color.Transparent
                                    ),
                                    center = first,
                                    radius = radius
                                ),
                                radius = radius,
                                center = first
                            )
                            val second = Offset(w * (0.88f - 0.14f * shift), h * 0.26f)
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        accent.secondary.copy(alpha = GlowSecondaryAlpha),
                                        Color.Transparent
                                    ),
                                    center = second,
                                    radius = radius * 0.86f
                                ),
                                radius = radius * 0.86f,
                                center = second
                            )
                            // Fade the blooms out well before the list starts so rows sit on black.
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f), Color.Black),
                                    startY = h * 0.16f,
                                    endY = h * 0.62f
                                )
                            )
                        }
                    }
            )
        }
        content()
    }
}

/** Frosted glass card: translucent gradient fill + lit top edge + soft shadow. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(24.dp),
    tint: Color = Color.White,
    contentPadding: Dp = 16.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val accent = LocalAccent.current
    Box(
        modifier
            .graphicsLayer {
                shadowElevation = 0f
                clip = false
            }
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        tint.copy(alpha = 0.12f),
                        tint.copy(alpha = 0.05f),
                        accent.primary.copy(alpha = 0.045f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.34f),
                        Color.White.copy(alpha = 0.08f),
                        accent.primary.copy(alpha = 0.18f)
                    )
                ),
                shape = shape
            )
    ) {
        Box(Modifier.fillMaxSize().padding(contentPadding), content = content)
    }
}

/** Compact glass pill used for chips, counters and labels. */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val accent = LocalAccent.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "pillScale"
    )
    val shape = CircleShape
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(
                if (selected) {
                    Brush.horizontalGradient(
                        listOf(accent.primary.copy(alpha = 0.85f), accent.secondary.copy(alpha = 0.65f))
                    )
                } else {
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.04f))
                    )
                }
            )
            .border(
                1.dp,
                if (selected) Color.White.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.13f),
                shape
            )
            .then(
                if (onClick != null) Modifier.clickableNoRipple(interaction, onClick) else Modifier
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
fun ChipLabel(text: String, selected: Boolean) {
    Text(
        text = text,
        color = if (selected) Color(0xFF0A0A10) else TextPrimary,
        fontSize = 12.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1
    )
}

/** Round floating glass button. */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "iconScale"
    )
    Box(
        modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.05f))
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
            .clickableNoRipple(interaction, onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/**
 * Blur that is safe on every API level. On API 31+ it uses RenderEffect (guarded with
 * runCatching because some drivers reject large blur radii); below 31 it is a no-op.
 */
fun Modifier.liquidGlassBlur(radius: Float): Modifier {
    if (radius <= 0f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    return this.then(
        graphicsLayer {
            runCatching {
                renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
            }
        }
    )
}

fun Modifier.clickableNoRipple(
    interaction: MutableInteractionSource,
    onClick: () -> Unit
): Modifier = this.then(
    clickable(
        interactionSource = interaction,
        indication = null,
        onClick = onClick
    )
)

/** Rounded thumbnail with skeleton shimmer, progress bar and duration badge. */
@Composable
fun VideoThumb(
    uri: Uri,
    modifier: Modifier = Modifier,
    widthPx: Int = 480,
    durationLabel: String? = null,
    progress: Float = 0f,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(18.dp),
    showFileBadge: Boolean = false
) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf(ThumbnailLoader.cached(uri, widthPx)) }
    LaunchedEffect(uri) {
        if (bitmap == null) {
            bitmap = withContext(Dispatchers.IO) { ThumbnailLoader.load(context, uri, widthPx) }
        }
    }
    Box(modifier.clip(shape).background(Color.White.copy(alpha = 0.04f))) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            ThumbPlaceholder(Modifier.fillMaxSize())
        }
        // bottom scrim so badges stay legible on bright frames
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.62f)
                    )
                )
        )
        if (durationLabel != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    durationLabel,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
        if (progress > 0f) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.25f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(2.5.dp)
                        .background(LocalAccent.current.primary)
                )
            }
        }
    }
}

/**
 * Static stand-in for a thumbnail that is still decoding. Deliberately not animated: a grid can show
 * a dozen of these at once and one infinite transition per card is what made scrolling stutter.
 */
@Composable
private fun ThumbPlaceholder(modifier: Modifier = Modifier) {
    val accent = LocalAccent.current
    Box(
        modifier.background(
            Brush.verticalGradient(
                listOf(accent.primary.copy(alpha = 0.10f), Color.White.copy(alpha = 0.03f))
            )
        )
    )
}

@Composable
fun SkeletonBox(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "skel")
    val x by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "skelX"
    )
    Box(
        modifier.drawWithContent {
            drawContent()
            drawRect(
                Brush.linearGradient(
                    colors = listOf(Color.White.copy(alpha = 0.03f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.03f)),
                    start = androidx.compose.ui.geometry.Offset(size.width * x, 0f),
                    end = androidx.compose.ui.geometry.Offset(size.width * x + size.width * 0.6f, size.height)
                )
            )
        }
        .background(Color.White.copy(alpha = 0.035f))
    )
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        trailing?.invoke()
    }
}

@Composable
fun EmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp)
        ) {
            GlassCard(Modifier.size(84.dp), shape = CircleShape, contentPadding = 0.dp) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (icon != null) icon() else Icon(
                        Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
            androidx.compose.foundation.layout.Spacer(Modifier.size(16.dp))
            Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
            Text(
                message,
                color = TextSecondary,
                fontSize = 12.5.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                overflow = TextOverflow.Clip
            )
        }
    }
}

@Composable
fun MetaText(text: String, modifier: Modifier = Modifier) {
    Text(text, color = TextSecondary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

fun Bitmap?.orNull(): Bitmap? = this
