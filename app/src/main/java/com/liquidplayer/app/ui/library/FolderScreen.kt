@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.liquidplayer.app.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liquidplayer.app.LiquidApp
import com.liquidplayer.app.data.PlaybackStore
import com.liquidplayer.app.data.VideoItem
import com.liquidplayer.app.data.formatDuration
import com.liquidplayer.app.data.formatSize
import com.liquidplayer.app.ui.common.VideoActionsHost
import com.liquidplayer.app.ui.components.EmptyState
import com.liquidplayer.app.ui.components.GlassIconButton
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.components.MetaText
import com.liquidplayer.app.ui.player.PlayerActivity
import com.liquidplayer.app.ui.theme.Motion
import com.liquidplayer.app.ui.theme.StaggeredEntrance
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary

@Composable
fun FolderScreen(app: LiquidApp, folderId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val videos by app.videos.videos.collectAsStateWithLifecycle()
    val playback by app.playback.entries.collectAsStateWithLifecycle()
    val hidden by app.vault.hidden.collectAsStateWithLifecycle()
    var actionTarget by remember { mutableStateOf<VideoItem?>(null) }

    BackHandler { onBack() }

    val members = remember(videos, hidden, folderId) {
        videos.filter { it.folderId == folderId && !hidden.contains(PlaybackStore.canonicalKey(it.uri.toString())) }
            .sortedByDescending { it.dateAddedSec }
    }
    val name = members.firstOrNull()?.folderName ?: "Folder"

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
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    color = TextPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                MetaText(
                    "${members.size} videos  ·  ${formatSize(members.sumOf { it.sizeBytes })} " +
                        "·  ${formatDuration(members.sumOf { it.durationMs })}"
                )
            }
            if (members.isNotEmpty()) {
                GlassPill(selected = true, onClick = { PlayerActivity.launch(context, members, 0) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = Color(0xFF0A0A10), modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Play all", color = Color(0xFF0A0A10), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (members.isEmpty()) {
            Box(Modifier.fillMaxSize()) {
                EmptyState("Folder is empty", "No videos left in this folder.")
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(members, key = { _, it -> it.id }) { index, video ->
                    StaggeredEntrance(index) { mod ->
                        VideoListRow(
                            video = video,
                            entry = playback[video.idKey],
                            onClick = {
                                val index = members.indexOfFirst { it.id == video.id }.coerceAtLeast(0)
                                PlayerActivity.launch(context, members, index)
                            },
                            onLongClick = { actionTarget = video },
                            modifier = mod.animateItem(
                                placementSpec = Motion.snapSpring(),
                                fadeInSpec = Motion.enterTween(Motion.Fast),
                                fadeOutSpec = Motion.exitTween(Motion.Instant)
                            )
                        )
                    }
                }
            }
        }
    }

    VideoActionsHost(
        target = actionTarget,
        queue = members,
        app = app,
        onDismiss = { actionTarget = null },
        onToast = { msg ->
            android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
    )
}
