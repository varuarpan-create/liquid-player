@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.liquidplayer.app.ui.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liquidplayer.app.LiquidApp
import com.liquidplayer.app.data.LibraryFilter
import com.liquidplayer.app.data.LayoutMode
import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.SortOrder
import com.liquidplayer.app.data.VideoFolder
import com.liquidplayer.app.data.VideoItem
import com.liquidplayer.app.data.formatSize
import com.liquidplayer.app.ui.common.VideoActionsHost
import com.liquidplayer.app.ui.components.EmptyState
import com.liquidplayer.app.ui.components.GlassCard
import com.liquidplayer.app.ui.components.GlassIconButton
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.components.ChipLabel
import com.liquidplayer.app.ui.components.glowAndVibrateOnTap
import com.liquidplayer.app.ui.components.MetaText
import com.liquidplayer.app.ui.components.SkeletonBox
import com.liquidplayer.app.ui.components.VideoThumb
import com.liquidplayer.app.ui.player.PlayerActivity
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.Motion
import com.liquidplayer.app.ui.theme.StaggeredEntrance
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary
import kotlinx.coroutines.launch

/** Library cards, rows and grids split out of LibraryScreen.kt. */
@Composable
internal fun RecentContent(
    recent: List<VideoItem>,
    playback: Map<String, PlaybackEntry>,
    folders: List<VideoFolder>,
    onClick: (VideoItem) -> Unit,
    onLongClick: (VideoItem) -> Unit,
    onOpenFolder: (Long) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val folderIndex = if (recent.isNotEmpty()) 2 else 0
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (recent.isNotEmpty()) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 26.dp, top = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Continue watching",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        // Folder jump: scrolls straight down to the Folders section.
                        GlassPill(onClick = { scope.launch { listState.animateScrollToItem(folderIndex) } }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Folders", color = TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.width(3.dp))
                                Icon(Icons.Rounded.ArrowDownward, null, tint = TextSecondary, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(recent, key = { _, it -> "rec-${it.id}" }) { index, video ->
                            val entry = playback[video.idKey]
                            val interaction = remember { MutableInteractionSource() }
                            StaggeredEntrance(index) { mod ->
                                Column(
                                    mod
                                        .glowAndVibrateOnTap(interaction, cornerRadius = 20.dp)
                                        .animateItem(
                                            placementSpec = Motion.snapSpring(),
                                            fadeInSpec = Motion.enterTween(Motion.Fast),
                                            fadeOutSpec = Motion.exitTween(Motion.Instant)
                                        )
                                        .width(216.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .combinedClickable(
                                            interactionSource = interaction,
                                            indication = null,
                                            onClick = { onClick(video) },
                                            onLongClick = { onLongClick(video) }
                                        )
                                ) {
                                    VideoThumb(
                                        uri = video.uri,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                                        durationLabel = video.durationLabel,
                                        progress = entry?.progress ?: 0f,
                                        widthPx = 520
                                    )
                                    Spacer(Modifier.height(7.dp))
                                    Text(
                                        video.title,
                                        color = TextPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    GlassPill {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(LocalAccent.current.primary)
                                            )
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                "Resume at " + com.liquidplayer.app.data.formatDuration(entry?.positionMs ?: 0L),
                                                color = TextSecondary,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "Folders",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 18.dp, top = 18.dp, bottom = 8.dp)
                )
            }
            itemsIndexed(folders.take(6), key = { _, it -> "f-${it.id}" }) { index, folder ->
                StaggeredEntrance(index + 1) { mod ->
                    FolderRow(
                        folder = folder,
                        modifier = mod
                            .animateItem(
                                placementSpec = Motion.snapSpring(),
                                fadeInSpec = Motion.enterTween(Motion.Fast),
                                fadeOutSpec = Motion.exitTween(Motion.Instant)
                            )
                            .padding(horizontal = 18.dp),
                        onClick = { onOpenFolder(folder.id) }
                    )
                }
            }
        }

        // Fast-scroll rail: drag along the right edge to jump through the whole list.
        val total by androidx.compose.runtime.derivedStateOf {
            listState.layoutInfo.totalItemsCount
        }
        if (total > 3) {
            val fraction by androidx.compose.runtime.derivedStateOf {
                val t = listState.layoutInfo.totalItemsCount
                if (t <= 1) 0f else (listState.firstVisibleItemIndex.toFloat() / (t - 1)).coerceIn(0f, 1f)
            }
            BoxWithConstraints(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 4.dp, top = 24.dp, bottom = 24.dp)
                    .width(22.dp)
                    .fillMaxHeight(0.6f)
            ) {
                val thumbHeight = 36.dp
                val railHeight = maxHeight
                Box(
                    Modifier
                        .width(4.dp)
                        .height(railHeight)
                        .align(Alignment.CenterEnd)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                )
                Box(
                    Modifier
                        .width(4.dp)
                        .height(thumbHeight)
                        .align(Alignment.TopEnd)
                        .offset(y = (railHeight - thumbHeight) * fraction)
                        .clip(CircleShape)
                        .background(LocalAccent.current.primary.copy(alpha = 0.85f))
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { change, _ ->
                                change.consume()
                                val t = listState.layoutInfo.totalItemsCount
                                if (t > 0 && size.height > 0) {
                                    val f = (change.position.y / size.height).coerceIn(0f, 1f)
                                    scope.launch { listState.scrollToItem((f * (t - 1)).toInt()) }
                                }
                            }
                        }
                )
            }
        }
    }
}

@Composable
fun FolderRow(folder: VideoFolder, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    GlassCard(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        contentPadding = 10.dp,
        interactionSource = interaction
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                    onLongClick = onClick
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(width = 92.dp, height = 58.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, LocalAccent.current.primary.copy(alpha = 0.38f), RoundedCornerShape(14.dp))
            ) {
                val cover = folder.coverUri
                if (cover != null) {
                    VideoThumb(cover, Modifier.fillMaxSize(), widthPx = 260, shape = RoundedCornerShape(14.dp))
                } else {
                    Icon(Icons.Rounded.Folder, null, tint = TextSecondary, modifier = Modifier.align(Alignment.Center).size(22.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    folder.name,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(5.dp))
                GlassPill {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(LocalAccent.current.primary)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "${folder.count} videos  ·  ${formatSize(folder.totalSizeBytes)}",
                            color = TextSecondary,
                            fontSize = 10.5.sp,
                            maxLines = 1
                        )
                    }
                }
            }
            Icon(
                Icons.Rounded.Folder,
                null,
                tint = LocalAccent.current.primary.copy(alpha = 0.85f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun VideoGridCard(
    video: VideoItem,
    entry: PlaybackEntry?,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .fillMaxWidth()
            .glowAndVibrateOnTap(interaction, cornerRadius = 20.dp)
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        VideoThumb(
            uri = video.uri,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            durationLabel = video.durationLabel,
            progress = entry?.progress ?: 0f
        )
        Spacer(Modifier.height(8.dp))
        Text(
            video.title,
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(3.dp))
        MetaText(
            buildString {
                if (video.resolutionLabel.isNotBlank()) append(video.resolutionLabel).append("  ·  ")
                append(video.sizeLabel)
            }
        )
    }
}

@Composable
fun VideoListRow(
    video: VideoItem,
    entry: PlaybackEntry?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    GlassCard(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        contentPadding = 8.dp,
        interactionSource = interaction
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                    onLongClick = onLongClick
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VideoThumb(
                uri = video.uri,
                modifier = Modifier.size(width = 118.dp, height = 68.dp),
                durationLabel = video.durationLabel,
                progress = entry?.progress ?: 0f,
                widthPx = 300,
                shape = RoundedCornerShape(12.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    video.title,
                    color = TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                MetaText(
                    buildString {
                        append(video.folderName).append("  ·  ").append(video.sizeLabel)
                        if (video.resolutionLabel.isNotBlank()) append("  ·  ").append(video.resolutionLabel)
                    }
                )
                if (entry != null && entry.positionMs > 3000 && !entry.completed) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Resume at " + com.liquidplayer.app.data.formatDuration(entry.positionMs),
                        color = LocalAccent.current.primary,
                        fontSize = 11.sp
                    )
                }
            }
            Icon(Icons.Rounded.MoreVert, null, tint = TextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun SkeletonGrid(columns: Int) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns.coerceIn(1, 4)),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(12) {
            Column(Modifier.fillMaxWidth()) {
                SkeletonBox(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp)))
                Spacer(Modifier.height(8.dp))
                SkeletonBox(Modifier.fillMaxWidth(0.8f).height(10.dp).clip(RoundedCornerShape(5.dp)))
                Spacer(Modifier.height(6.dp))
                SkeletonBox(Modifier.fillMaxWidth(0.45f).height(8.dp).clip(RoundedCornerShape(4.dp)))
            }
        }
    }
}
