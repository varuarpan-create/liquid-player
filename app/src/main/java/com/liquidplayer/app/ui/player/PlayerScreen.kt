package com.liquidplayer.app.ui.player

import android.view.View
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import com.liquidplayer.app.data.AppSettings
import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.formatDuration

/**
 * Player surface + overlay host and the resume dialog, split out of PlayerActivity so the
 * activity file holds only playback logic.
 */
@UnstableApi
@Composable
internal fun PlayerScreen(
    ui: PlayerUiState,
    settings: AppSettings,
    surface: View?,
    actions: PlayerActions,
    onBack: () -> Unit
) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        // The window is black from the very first frame, so the moment the surface attaches used
        // to be a hard cut from flat black to picture. Crossfading the attach (160ms) bridges it.
        Crossfade(
            targetState = surface,
            animationSpec = tween(160),
            label = "surfaceAttach"
        ) { currentSurface ->
            if (currentSurface != null) {
                Box(
                    modifier = when (ui.aspect) {
                        "16:9" -> Modifier.aspectRatio(16f / 9f)
                        "4:3" -> Modifier.aspectRatio(4f / 3f)
                        else -> Modifier.fillMaxSize()
                    },
                    contentAlignment = Alignment.Center
                ) {
                    key(currentSurface) {
                        AndroidView(
                            factory = {
                                // A View can only have one parent. When the active surface
                                // switches between PlayerView and LibVLC, detach it first or
                                // AndroidView crashes with "already has a parent".
                                (currentSurface.parent as? android.view.ViewGroup)?.removeView(currentSurface)
                                currentSurface
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = ui.zoom
                                    scaleY = ui.zoom
                                },
                            update = { }
                        )
                    }
                }
            }
        }
        PlayerOverlay(ui = ui, settings = settings, actions = actions, onBack = onBack)
    }
}

@Composable
internal fun ResumeDialogHost(
    entry: PlaybackEntry?,
    title: String,
    onResume: (PlaybackEntry) -> Unit,
    onRestart: () -> Unit
) {
    if (entry == null) return
    AlertDialog(
        onDismissRequest = onRestart,
        containerColor = Color(0xFF111117),
        titleContentColor = Color(0xFFF3F2F8),
        textContentColor = Color(0xFF9A9AA8),
        title = { Text("Continue watching?", fontSize = 17.sp) },
        text = {
            Text(
                "$title stopped at ${formatDuration(entry.positionMs)} of ${formatDuration(entry.durationMs)}.",
                fontSize = 13.sp
            )
        },
        confirmButton = {
            TextButton(onClick = { onResume(entry) }) {
                Text("Resume", color = Color(0xFFB9A6FF))
            }
        },
        dismissButton = {
            TextButton(onClick = onRestart) {
                Text("Restart", color = Color(0xFF9A9AA8))
            }
        }
    )
}
