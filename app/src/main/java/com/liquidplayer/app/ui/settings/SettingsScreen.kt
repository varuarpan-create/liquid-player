package com.liquidplayer.app.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liquidplayer.app.BuildConfig
import com.liquidplayer.app.LiquidApp
import com.liquidplayer.app.data.ResumeMode
import com.liquidplayer.app.ui.components.GlassCard
import com.liquidplayer.app.ui.components.GlassIconButton
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.components.ChipLabel
import com.liquidplayer.app.ui.components.glowAndVibrateOnTap
import com.liquidplayer.app.ui.theme.Accents
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.LocalReducedMotion
import com.liquidplayer.app.ui.theme.Motion
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary

@Composable
fun SettingsScreen(app: LiquidApp, onBack: () -> Unit) {
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Android 13+ needs POST_NOTIFICATIONS for the background playback notification. The setting
    // is enabled either way: if the user denies, background audio still runs without a shade card.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> app.settings.setAudioOnlyBackground(true) }
    // Reactive count: updates the moment a rescan finishes.
    val videos by app.videos.videos.collectAsStateWithLifecycle()
    BackHandler { onBack() }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .statusBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, null, tint = TextPrimary, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text("Settings", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        }

        LazyColumn(
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item { SectionTitle("Playback") }
            item {
                SettingsCard {
                    ChipsRow(
                        title = "Double-tap seek",
                        subtitle = "How far a double tap skips",
                        options = listOf("5s" to 5, "10s" to 10, "15s" to 15, "30s" to 30),
                        selected = settings.seekSeconds,
                        onSelect = { app.settings.setSeekSeconds(it) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Long-press speed",
                        subtitle = "Temporary boost while holding",
                        options = listOf("1.5x" to 15, "2x" to 20, "3x" to 30, "4x" to 40),
                        selected = (settings.longPressSpeed * 10).toInt(),
                        onSelect = { app.settings.setLongPressSpeed(it / 10f) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Default speed",
                        subtitle = "Speed used when a video has no saved speed",
                        options = listOf("0.5x" to 50, "0.75x" to 75, "1x" to 100, "1.25x" to 125, "1.5x" to 150, "2x" to 200),
                        selected = (settings.defaultSpeed * 100).toInt(),
                        onSelect = { app.settings.setDefaultSpeed(it / 100f) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Resume playback",
                        subtitle = "What happens when you open a video you did not finish",
                        options = listOf(
                            "Ask" to 0,
                            "Always resume" to 1,
                            "Always restart" to 2,
                            "Never" to 3
                        ),
                        selected = when (settings.resumeMode) {
                            ResumeMode.ASK -> 0
                            ResumeMode.ALWAYS_RESUME -> 1
                            ResumeMode.ALWAYS_RESTART -> 2
                            ResumeMode.NEVER -> 3
                        },
                        onSelect = { v ->
                            app.settings.setResumeMode(
                                when (v) {
                                    1 -> ResumeMode.ALWAYS_RESUME
                                    2 -> ResumeMode.ALWAYS_RESTART
                                    3 -> ResumeMode.NEVER
                                    else -> ResumeMode.ASK
                                }
                            )
                        }
                    )
                    Divider()
                    SwitchRow(
                        title = "Autoplay next video",
                        subtitle = "Continue with the next video in the list when one ends",
                        checked = settings.autoplayNext,
                        onChange = { app.settings.setAutoplayNext(it) }
                    )
                    Divider()
                    SwitchRow(
                        title = "Exact Seek (Frame-Accurate)",
                        subtitle = "LibVLC decodes to the exact second instead of snapping to the nearest keyframe",
                        checked = settings.exactSeek,
                        onChange = { app.settings.setExactSeek(it) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Default aspect ratio",
                        subtitle = "Applied when a video has no saved ratio",
                        options = listOf("Fit" to 0, "Crop" to 1, "Stretch" to 2, "16:9" to 3, "4:3" to 4),
                        selected = when (settings.defaultAspect) {
                            "Crop" -> 1
                            "Stretch" -> 2
                            "16:9" -> 3
                            "4:3" -> 4
                            else -> 0
                        },
                        onSelect = { v ->
                            app.settings.setDefaultAspect(
                                when (v) {
                                    1 -> "Crop"
                                    2 -> "Stretch"
                                    3 -> "16:9"
                                    4 -> "4:3"
                                    else -> "Fit"
                                }
                            )
                        }
                    )
                }
            }

            item { SectionTitle("Gestures") }
            item {
                SettingsCard {
                    SwitchRow(
                        title = "Player gestures",
                        subtitle = if (settings.swapGestureSides)
                            "Swipe sideways to seek, up or down for brightness (left) and volume (right), pinch to zoom"
                        else
                            "Swipe sideways to seek, up or down for volume (left) and brightness (right), pinch to zoom",
                        checked = settings.gesturesEnabled,
                        onChange = { app.settings.setGestures(it) }
                    )
                    Divider()
                    SwitchRow(
                        title = "Swap brightness & volume sides",
                        subtitle = if (settings.swapGestureSides)
                            "Left half = brightness, right half = volume"
                        else
                            "Left half = volume, right half = brightness",
                        checked = settings.swapGestureSides,
                        onChange = { app.settings.setSwapGestureSides(it) },
                        enabled = settings.gesturesEnabled
                    )
                    Divider()
                    SwitchRow(
                        title = "Brightness swipe",
                        subtitle = if (settings.swapGestureSides) "Swipe up or down on the left half" else "Swipe up or down on the right half",
                        checked = settings.brightnessGesture,
                        onChange = { app.settings.setBrightnessGesture(it) },
                        enabled = settings.gesturesEnabled
                    )
                    Divider()
                    SwitchRow(
                        title = "Volume swipe",
                        subtitle = if (settings.swapGestureSides) "Swipe up or down on the right half" else "Swipe up or down on the left half",
                        checked = settings.volumeGesture,
                        onChange = { app.settings.setVolumeGesture(it) },
                        enabled = settings.gesturesEnabled
                    )
                }
            }

            item { SectionTitle("Subtitles") }
            item {
                SettingsCard {
                    SwitchRow(
                        title = "Show subtitles",
                        subtitle = "Embedded subtitle tracks are shown when available",
                        checked = settings.subtitlesEnabled,
                        onChange = { app.settings.setSubtitles(it) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Subtitle size",
                        subtitle = null,
                        options = listOf("Small" to 0, "Normal" to 1, "Large" to 2, "Huge" to 3),
                        selected = settings.subtitleSizeIndex,
                        onSelect = { app.settings.setSubtitleSize(it) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Subtitle color",
                        subtitle = null,
                        options = listOf("White" to 0, "Yellow" to 1, "Cyan" to 2, "Green" to 3),
                        selected = settings.subtitleColorIndex,
                        onSelect = { app.settings.setSubtitleColor(it) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Text edge",
                        subtitle = null,
                        options = listOf("None" to 0, "Outline" to 1, "Drop shadow" to 2),
                        selected = settings.subtitleEdgeIndex,
                        onSelect = { app.settings.setSubtitleEdge(it) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Background opacity",
                        subtitle = null,
                        options = listOf("0%" to 0, "30%" to 30, "60%" to 60, "80%" to 80, "100%" to 100),
                        selected = settings.subtitleBgOpacity,
                        onSelect = { app.settings.setSubtitleBgOpacity(it) }
                    )
                }
            }

            item { SectionTitle("Playback in background") }
            item {
                SettingsCard {
                    SwitchRow(
                        title = "Audio-only background play",
                        subtitle = "Keep audio playing with a notification when you leave the app or turn the screen off",
                        checked = settings.audioOnlyBackground,
                        onChange = { enabled ->
                            if (enabled && Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                runCatching { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                                    .onFailure { app.settings.setAudioOnlyBackground(true) }
                            } else {
                                app.settings.setAudioOnlyBackground(enabled)
                            }
                        }
                    )
                }
            }

            item { SectionTitle("Appearance") }
            item {
                SettingsCard {
                    Column(Modifier.fillMaxWidth()) {
                        Text("Accent color", color = TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(10.dp))
                        val reduced = LocalReducedMotion.current
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Accents.forEachIndexed { index, accent ->
                                val selected = settings.accentIndex == index
                                val pop = rememberTogglePop(selected, reduced)
                                val interaction = remember { MutableInteractionSource() }
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .glowAndVibrateOnTap(
                                            interaction = interaction,
                                            onClick = { app.settings.setAccent(index) },
                                            cornerRadius = 100.dp,
                                            pressScale = false
                                        )
                                        .graphicsLayer { scaleX = pop; scaleY = pop },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        // Glowing ring around the active swatch.
                                        Box(
                                            Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(accent.glow.copy(alpha = 0.30f))
                                        )
                                    }
                                    Box(
                                        Modifier
                                            .size(if (selected) 34.dp else 30.dp)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.linearGradient(listOf(accent.primary, accent.secondary))
                                            )
                                            .border(
                                                width = if (selected) 2.dp else 1.dp,
                                                color = if (selected) accent.glow else Color.White.copy(alpha = 0.18f),
                                                shape = CircleShape
                                            )
                                    )
                                }
                            }
                        }
                    }
                    Divider()
                    SwitchRow(
                        title = "Ambient glass glow",
                        subtitle = "Soft colored light behind the glass surfaces. Off is pure AMOLED black",
                        checked = settings.amoled,
                        onChange = { app.settings.setAmoled(it) }
                    )
                    Divider()
                    ChipsRow(
                        title = "Grid columns",
                        subtitle = "Library grid density",
                        options = listOf("2" to 2, "3" to 3, "4" to 4),
                        selected = settings.gridColumns,
                        onSelect = { app.settings.setGridColumns(it) }
                    )
                }
            }

            item { SectionTitle("Library") }
            item {
                SettingsCard {
                    SwitchRow(
                        title = "Auto refresh",
                        subtitle = "Watch storage and rescans when new videos appear",
                        checked = settings.autoRefresh,
                        onChange = { app.settings.setAutoRefresh(it) }
                    )
                    Divider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Rescan library", color = TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text("${videos.size} videos found", color = TextSecondary, fontSize = 11.5.sp)
                        }
                        GlassPill(onClick = { app.videos.refresh() }) {
                            ChipLabel("Rescan", false)
                        }
                    }
                }
            }

            item { SectionTitle("About") }
            item {
                SettingsCard {
                    Column {
                        Text("Liquid Player", color = TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})  ·  " +
                                "Video only, no music or playlist tabs.\n" +
                                "Playback: Media3 (ExoPlayer) software decoding by default, embedded " +
                                "LibVLC software decoding for containers and codecs ExoPlayer cannot open. " +
                                "LibVLC can use hardware decoding when available and falls back to software.",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = TextSecondary,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 2.dp)
    )
}

@Composable
private fun SettingsCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), contentPadding = 14.dp) {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
private fun Divider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.07f))
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .glowAndVibrateOnTap(
                interaction = interaction,
                onClick = { if (enabled) onChange(!checked) },
                enabled = enabled,
                cornerRadius = 14.dp,
                pressScale = false
            )
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (enabled) TextPrimary else TextPrimary.copy(alpha = 0.45f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium
            )
            if (subtitle != null) {
                Text(subtitle, color = TextSecondary, fontSize = 11.5.sp, lineHeight = 15.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        val pop = rememberTogglePop(checked, LocalReducedMotion.current)
        Box(Modifier.graphicsLayer { scaleX = pop; scaleY = pop }) {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = LocalAccent.current.primary,
                    uncheckedThumbColor = Color(0xFF8A8A96),
                    uncheckedTrackColor = Color.White.copy(alpha = 0.12f),
                    uncheckedBorderColor = Color.White.copy(alpha = 0.16f)
                )
            )
        }
    }
}

/** Crisp pop (0.82 -> 1.10 -> 1) whenever [key] changes; first composition stays still. */
@Composable
private fun rememberTogglePop(key: Any?, reduced: Boolean): Float {
    val pop = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(key) {
        if (first) {
            first = false
            return@LaunchedEffect
        }
        if (reduced) return@LaunchedEffect
        pop.snapTo(0.82f)
        pop.animateTo(1.10f, tween(Motion.Instant, easing = Motion.EnterEase))
        pop.animateTo(1f, Motion.LiquidSpring)
    }
    return pop.value
}

@Composable
private fun ChipsRow(
    title: String,
    subtitle: String?,
    options: List<Pair<String, Int>>,
    selected: Int,
    onSelect: (Int) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, color = TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
        if (subtitle != null) {
            Text(subtitle, color = TextSecondary, fontSize = 11.5.sp, lineHeight = 15.sp)
        }
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (label, value) ->
                GlassPill(selected = value == selected, onClick = { onSelect(value) }) {
                    ChipLabel(label, value == selected)
                }
            }
        }
    }
}
