package com.liquidplayer.app.ui.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class Accent(val name: String, val primary: Color, val secondary: Color, val glow: Color)

// Vibrant glowing orange tokens for the default Liquid Player theme.
val GlowOrange = Color(0xFFFF6B00)
val GlowOrangeBright = Color(0xFFFF8800)

val Accents = listOf(
    // Orange is the default Liquid Player accent (pitch black + glowing orange, index 0).
    Accent("Orange", GlowOrange, GlowOrangeBright, GlowOrangeBright),
    Accent("Violet", Color(0xFF8B6BFF), Color(0xFF4FC3FF), Color(0xFF7C5CFF)),
    Accent("Cyan", Color(0xFF35D6FF), Color(0xFF6E8CFF), Color(0xFF29C5F6)),
    Accent("Mint", Color(0xFF3BE8A8), Color(0xFF5AD8FF), Color(0xFF2FD69A)),
    Accent("Rose", Color(0xFFFF6F9C), Color(0xFFFFA36B), Color(0xFFFF5F92)),
    Accent("Amber", Color(0xFFFFC15E), Color(0xFFFF8A5B), Color(0xFFFFB44D))
)

val LocalAccent = staticCompositionLocalOf { Accents[0] }

/**
 * Crisp, fast spring used by player controls, sheets and gesture indicators. The high stiffness
 * settles in a few frames and the 0.85 damping gives a small settle without a long wobble.
 */
fun <T> crispSpring(): SpringSpec<T> = spring(dampingRatio = 0.85f, stiffness = 550f)

/*
 * Ambient bloom budget. The canvas behind the library used to paint a radial gradient with the
 * radius tied to the screen *width*, which on a 1080x2400 phone is a 1000px wide haze that covers
 * the entire top half of the screen and bleeds under every glass card. These values keep the light
 * as a small, bounded source: the radius comes from the shorter screen edge and the alphas stay low
 * enough that black stays black.
 */
const val GlowPrimaryAlpha = 0.15f
const val GlowSecondaryAlpha = 0.10f
/** Fraction of the shorter screen edge used as the bloom radius. */
const val GlowRadiusFraction = 0.58f

// AMOLED-first palette: true black canvases, low-alpha glass surfaces.
val AmoledBlack = Color(0xFF000000)
val Surface1 = Color(0xFF0A0A0F)
val Surface2 = Color(0xFF101018)
val TextPrimary = Color(0xFFF3F2F8)
val TextSecondary = Color(0xFF9C9CAD)
val TextTertiary = Color(0xFF6A6A7A)
val GlassStroke = Color(0x33FFFFFF)

private val AppTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        letterSpacing = 0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        letterSpacing = 0.1.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        letterSpacing = 0.15.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        letterSpacing = 0.4.sp
    )
)

@Composable
fun LiquidPlayerTheme(
    accent: Accent = Accents[0],
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val scheme = darkColorScheme(
        primary = accent.primary,
        onPrimary = Color(0xFF06060A),
        secondary = accent.secondary,
        onSecondary = Color(0xFF06060A),
        background = AmoledBlack,
        onBackground = TextPrimary,
        surface = Surface1,
        onSurface = TextPrimary,
        surfaceVariant = Surface2,
        onSurfaceVariant = TextSecondary,
        outline = GlassStroke
    )
    val reducedMotion = rememberReducedMotion()
    CompositionLocalProvider(LocalAccent provides accent, LocalReducedMotion provides reducedMotion) {
        MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = androidx.compose.material3.Shapes(
                extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                small = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                medium = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                large = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
                extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(34.dp)
            ),
            content = content
        )
    }
}
