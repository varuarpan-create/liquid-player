package com.liquidplayer.app.ui.player

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquidplayer.app.data.formatDuration
import com.liquidplayer.app.ui.components.ChipLabel
import com.liquidplayer.app.ui.components.GlassCard
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.components.clickableNoRipple
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.LocalReducedMotion
import com.liquidplayer.app.ui.theme.Motion
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Player panels split out of PlayerUi.kt so the overlay file stays focused on the gesture
 * surface, HUD and transport controls.
 */
@Composable
internal fun PlayerPanelCard(
    ui: PlayerUiState,
    actions: PlayerActions,
    panel: PlayerPanel = ui.panel
) {
    val accent = LocalAccent.current
    GlassCard(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        contentPadding = 14.dp
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            when (panel) {
                PlayerPanel.SPEED -> {
                    Text("Playback speed", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f).forEach { s ->
                            GlassPill(selected = ui.speed == s, onClick = { actions.setSpeed(s) }) {
                                ChipLabel("${trimSpeed(s)}x", ui.speed == s)
                            }
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf(2f, 2.5f, 3f, 3.5f, 4f).forEach { s ->
                            GlassPill(selected = ui.speed == s, onClick = { actions.setSpeed(s) }) {
                                ChipLabel("${trimSpeed(s)}x", ui.speed == s)
                            }
                        }
                    }
                }
                PlayerPanel.ASPECT -> {
                    Text("Aspect ratio", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf("Fit", "Crop", "Stretch", "16:9", "4:3").forEach { a ->
                            GlassPill(selected = ui.aspect == a, onClick = { actions.setAspect(a) }) {
                                ChipLabel(a, ui.aspect == a)
                            }
                        }
                    }
                }
                PlayerPanel.TRACKS -> {
                    Text("Audio track", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    if (ui.audioTracks.isEmpty()) {
                        Text("This file has no selectable audio tracks", color = TextSecondary, fontSize = 11.5.sp)
                    } else {
                        ui.audioTracks.forEach { track ->
                            TrackRow(track, accent.primary) { actions.selectAudio(track.id) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.ClosedCaption, null, tint = TextPrimary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Subtitles", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (ui.textTracks.isEmpty()) {
                        Text("This file has no embedded subtitles", color = TextSecondary, fontSize = 11.5.sp)
                    } else {
                        TrackRow(
                            TrackOption("off", "Off", !ui.subtitlesEnabled),
                            accent.primary
                        ) { actions.selectText(null) }
                        ui.textTracks.forEach { track ->
                            TrackRow(track, accent.primary) { actions.selectText(track.id) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassPill(selected = true, onClick = { actions.addSubtitle() }) {
                            ChipLabel("Add subtitle", true)
                        }
                        ui.externalSubtitleName?.let { name ->
                            Text(
                                name,
                                color = TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Delay", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(2.dp))
                        GlassPill(onClick = { actions.setSubtitleDelay(ui.subtitleDelaySec - 0.5f) }) {
                            ChipLabel("-0.5s", false)
                        }
                        GlassPill(onClick = { actions.setSubtitleDelay(ui.subtitleDelaySec - 0.1f) }) {
                            ChipLabel("-0.1s", false)
                        }
                        Text(
                            String.format(java.util.Locale.US, "%+.1fs", ui.subtitleDelaySec),
                            color = accent.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        GlassPill(onClick = { actions.setSubtitleDelay(ui.subtitleDelaySec + 0.1f) }) {
                            ChipLabel("+0.1s", false)
                        }
                        GlassPill(onClick = { actions.setSubtitleDelay(ui.subtitleDelaySec + 0.5f) }) {
                            ChipLabel("+0.5s", false)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Size", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        listOf("Small" to 0, "Normal" to 1, "Large" to 2, "Huge" to 3).forEach { (label, value) ->
                            GlassPill(selected = ui.subtitleSizeIndex == value, onClick = { actions.setSubtitleSize(value) }) {
                                ChipLabel(label, ui.subtitleSizeIndex == value)
                            }
                        }
                    }
                }
                PlayerPanel.AUDIO -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Volume boost", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        Text("${ui.boostPercent}%", color = accent.primary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = ui.boostPercent.toFloat(),
                        onValueChange = { actions.setBoost(it.roundToInt()) },
                        valueRange = 100f..200f,
                        colors = SliderDefaults.colors(
                            thumbColor = accent.primary,
                            activeTrackColor = accent.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.18f)
                        )
                    )
                    Text(
                        if (ui.boostPercent <= 100) "Off (normal volume)" else "Boosts quiet audio. High boost can distort loud scenes.",
                        color = TextSecondary,
                        fontSize = 10.5.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("5-band equalizer", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        AudioEffects.PRESETS.filter { it != "Custom" }.forEach { preset ->
                            GlassPill(selected = ui.eqPreset == preset, onClick = { actions.setEqPreset(preset) }) {
                                ChipLabel(preset.substringBefore(" /"), ui.eqPreset == preset)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    AudioEffects.BAND_LABELS.forEachIndexed { index, label ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${label}Hz", color = TextSecondary, fontSize = 10.5.sp, modifier = Modifier.width(42.dp))
                            Slider(
                                value = ui.eqLevels.getOrElse(index) { 0f },
                                onValueChange = { actions.setEqBand(index, it) },
                                valueRange = -15f..15f,
                                modifier = Modifier.weight(1f).height(30.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = accent.primary,
                                    activeTrackColor = accent.primary,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.14f)
                                )
                            )
                            Text(
                                String.format(java.util.Locale.US, "%+.0f", ui.eqLevels.getOrElse(index) { 0f }),
                                color = TextSecondary,
                                fontSize = 10.5.sp,
                                modifier = Modifier.width(28.dp)
                            )
                        }
                    }
                    Text(
                        if (ui.eqPreset == "Custom") "Preset: Custom" else "Preset: ${ui.eqPreset}",
                        color = TextSecondary,
                        fontSize = 10.5.sp
                    )
                }
                PlayerPanel.TOOLS -> {
                    Text("Sleep timer", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf(0 to "Off", 15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m").forEach { (mins, label) ->
                            GlassPill(
                                selected = !ui.sleepTimerEndOfVideo &&
                                    ((mins == 0 && ui.sleepTimerLabel == null) ||
                                        (ui.sleepTimerLabel != null && ui.sleepTimerLabel!!.startsWith(label))),
                                onClick = { actions.setSleepTimer(mins) }
                            ) { ChipLabel(label, false) }
                        }
                        GlassPill(selected = ui.sleepTimerEndOfVideo, onClick = { actions.setSleepEndOfVideo() }) {
                            ChipLabel("End of video", ui.sleepTimerEndOfVideo)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        ui.sleepTimerLabel ?: "Player pauses when the timer ends",
                        color = if (ui.sleepTimerLabel != null) accent.primary else TextSecondary,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("A–B repeat", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassPill(selected = ui.abA != null, onClick = { actions.setAbA() }) {
                            ChipLabel("Set A", ui.abA != null)
                        }
                        GlassPill(selected = ui.abB != null, onClick = { actions.setAbB() }) {
                            ChipLabel("Set B", ui.abB != null)
                        }
                        GlassPill(selected = ui.abLoop, onClick = { actions.toggleAbLoop() }) {
                            ChipLabel(if (ui.abLoop) "Loop ON" else "Loop OFF", ui.abLoop)
                        }
                        GlassPill(onClick = { actions.clearAb() }) {
                            ChipLabel("Clear", false)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "A: ${ui.abA?.let { formatDuration(it) } ?: "--"}   B: ${ui.abB?.let { formatDuration(it) } ?: "--"}",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
                PlayerPanel.NONE -> Unit
            }
        }
    }
}

@Composable
internal fun TrackRow(track: TrackOption, accentColor: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (track.selected) accentColor.copy(alpha = 0.16f) else Color.Transparent)
            .pointerInput(track.id) { detectTapGestures { onClick() } }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (track.selected) accentColor else Color.White.copy(alpha = 0.25f))
        )
        Spacer(Modifier.width(9.dp))
        Text(
            track.label,
            color = if (track.selected) TextPrimary else TextSecondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Backdrop dim behind glass panels: fades 0 -> 0.45 in 170 ms on open and back in 140 ms on close.
 * Tapping the dim closes the panel.
 */
@Composable
internal fun PanelDim(visible: Boolean, onDismiss: () -> Unit) {
    val reduced = LocalReducedMotion.current
    val alpha by animateFloatAsState(
        targetValue = if (visible) 0.45f else 0f,
        animationSpec = tween(
            durationMillis = Motion.duration(if (visible) 170 else 140, reduced),
            easing = if (visible) Motion.EnterEase else Motion.ExitEase
        ),
        label = "panelDim"
    )
    if (alpha > 0.001f) {
        val interaction = remember { MutableInteractionSource() }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { this.alpha = alpha }
                .background(Color.Black)
                .clickableNoRipple(interaction, onDismiss)
        )
    }
}

/**
 * Swipe-down to dismiss a glass panel. Dragging follows the finger; on release a fast flick or a
 * drag past 72 dp closes the panel, otherwise the panel springs back with velocity follow-through.
 */
@Composable
internal fun Modifier.panelSwipeToDismiss(onDismiss: () -> Unit): Modifier {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var dragY by remember { mutableFloatStateOf(0f) }
    val settle = remember { Animatable(0f) }
    var settling by remember { mutableStateOf(false) }
    val displayY = if (settling) settle.value else dragY
    return this
        .graphicsLayer { translationY = displayY }
        .pointerInput(Unit) {
            val threshold = with(density) { 72.dp.toPx() }
            var velocity = 0f
            fun reset() {
                velocity = 0f
            }
            fun springBack() {
                scope.launch {
                    settle.snapTo(dragY)
                    settling = true
                    dragY = 0f
                    if (reduced) settle.snapTo(0f) else settle.animateTo(0f, Motion.LiquidSpring)
                    settling = false
                }
            }
            detectVerticalDragGestures(
                onDragStart = { reset() },
                onVerticalDrag = { change, dragAmount ->
                    change.consume()
                    // Rough velocity estimate: px/s, smoothed.
                    velocity = velocity * 0.6f + dragAmount * 60f * 0.4f
                    dragY = (dragY + dragAmount).coerceAtLeast(0f)
                },
                onDragEnd = {
                    if (dragY > threshold || velocity > 700f) {
                        dragY = 0f
                        currentOnDismiss()
                    } else {
                        springBack()
                    }
                    reset()
                },
                onDragCancel = {
                    springBack()
                    reset()
                }
            )
        }
}

/**
 * Top padding for the player controls. The system bars are hidden while the player is open, so
 * this is normally zero; it still keeps the controls clear of a camera cutout (punch hole or
 * notch) now that the video and the overlay are drawn edge to edge.
 */
@Composable
internal fun Modifier.safeTopInset(): Modifier = this.windowInsetsPadding(
    WindowInsets.systemBars.only(WindowInsetsSides.Top)
        .union(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
)

/** Bottom padding for the player controls: navigation bar inset when shown, cutout otherwise. */
@Composable
internal fun Modifier.safeBottomInset(): Modifier = this.windowInsetsPadding(
    WindowInsets.systemBars.only(WindowInsetsSides.Bottom)
        .union(WindowInsets.displayCutout.only(WindowInsetsSides.Bottom))
)

internal fun trimSpeed(value: Float): String {
    val rounded = (value * 100).toInt() / 100.0
    return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
}
