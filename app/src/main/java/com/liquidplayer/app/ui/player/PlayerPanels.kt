package com.liquidplayer.app.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquidplayer.app.data.AppSettings
import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.formatDuration
import com.liquidplayer.app.ui.components.ChipLabel
import com.liquidplayer.app.ui.components.GlassCard
import com.liquidplayer.app.ui.components.GlassIconButton
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Player panels and inset helpers split out of PlayerUi.kt so the overlay file stays focused
 * on the gesture surface, HUD and transport controls.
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
        Column(Modifier.fillMaxWidth()) {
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
