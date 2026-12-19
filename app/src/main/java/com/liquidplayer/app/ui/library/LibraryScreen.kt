@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.liquidplayer.app.ui.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.liquidplayer.app.ui.components.MetaText
import com.liquidplayer.app.ui.components.SkeletonBox
import com.liquidplayer.app.ui.components.VideoThumb
import com.liquidplayer.app.ui.player.PlayerActivity
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary

private val SORT_LABELS = mapOf(
    SortOrder.DATE_ADDED to "Date added",
    SortOrder.NAME to "Name",
    SortOrder.DURATION to "Duration",
    SortOrder.SIZE to "Size",
    SortOrder.DATE_MODIFIED to "Modified"
)

private val FILTER_LABELS = mapOf(
    LibraryFilter.ALL to "All videos",
    LibraryFilter.IN_PROGRESS to "In progress",
    LibraryFilter.WATCHED to "Watched",
    LibraryFilter.LONG to "10 min and up"
)

@Composable
fun LibraryScreen(
    app: LiquidApp,
    onOpenSettings: () -> Unit,
    onOpenFolder: (Long) -> Unit,
    partialAccess: Boolean,
    onFixAccess: () -> Unit
) {
    val context = LocalContext.current
    val videos by app.videos.videos.collectAsStateWithLifecycle()
    val loading by app.videos.loading.collectAsStateWithLifecycle()
    val error by app.videos.error.collectAsStateWithLifecycle()
    val playback by app.playback.entries.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(1) } // 0 Recent, 1 All, 2 Folders
    var sortMenu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<VideoItem?>(null) }
    var actionQueue by remember { mutableStateOf<List<VideoItem>>(emptyList()) }

    val filtered = remember(videos, settings.sortOrder, settings.sortAscending, settings.layout) {
        var list = videos
        list = when (settings.sortOrder) {
            SortOrder.DATE_ADDED -> list.sortedBy { it.dateAddedSec }
            SortOrder.NAME -> list.sortedBy { it.title.lowercase() }
            SortOrder.DURATION -> list.sortedBy { it.durationMs }
            SortOrder.SIZE -> list.sortedBy { it.sizeBytes }
            SortOrder.DATE_MODIFIED -> list.sortedBy { it.dateModifiedSec }
        }
        if (!settings.sortAscending) list = list.reversed()
        list
    }

    val recentEntries = remember(playback, videos) {
        playback.values
            .filter { it.updatedAt > 0 }
            .sortedByDescending { it.updatedAt }
            .mapNotNull { e -> videos.firstOrNull { it.uri.toString() == e.uri } }
            .distinctBy { it.id }
            .take(20)
    }

    val folders = remember(videos) {
        videos.groupBy { it.folderId }.map { (fid, list) ->
            VideoFolder(
                id = fid,
                name = list.first().folderName,
                count = list.size,
                totalSizeBytes = list.sumOf { it.sizeBytes },
                coverUri = list.maxByOrNull { it.dateAddedSec }?.uri
            )
        }.sortedByDescending { it.count }
    }

    var activeFilter by remember { mutableStateOf(LibraryFilter.ALL) }

    val shown = remember(filtered, playback, activeFilter) {
        when (activeFilter) {
            LibraryFilter.ALL -> filtered
            LibraryFilter.IN_PROGRESS -> filtered.filter { v ->
                val p = playback[v.idKey]
                p != null && p.positionMs > 3000 && !p.completed
            }
            LibraryFilter.WATCHED -> filtered.filter { playback[it.idKey]?.completed == true }
            LibraryFilter.LONG -> filtered.filter { it.durationMs >= 10 * 60 * 1000 }
        }
    }

    fun play(list: List<VideoItem>, item: VideoItem) {
        val index = list.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        PlayerActivity.launch(context, list, index)
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Video", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (error != null) error!!
                        else "${videos.size} videos  ·  ${formatSize(videos.sumOf { it.sizeBytes })}",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                GlassIconButton(onClick = { app.videos.refresh() }) {
                    Icon(Icons.Rounded.Refresh, null, tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                GlassIconButton(onClick = onOpenSettings) {
                    Icon(Icons.Rounded.Settings, null, tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
            }

            Spacer(Modifier.height(12.dp))

            if (tab != 2) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box {
                        GlassPill(onClick = { sortMenu = true }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Sort, null, tint = TextSecondary, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                ChipLabel(SORT_LABELS[settings.sortOrder] ?: "Sort", false)
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    if (settings.sortAscending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                                    null,
                                    tint = TextSecondary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = sortMenu,
                            onDismissRequest = { sortMenu = false },
                            containerColor = Color(0xFF15151C)
                        ) {
                            SORT_LABELS.forEach { (order, label) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            label + if (settings.sortOrder == order) (
                                                if (settings.sortAscending) "  ↑" else "  ↓"
                                                ) else "",
                                            color = if (settings.sortOrder == order) LocalAccent.current.primary else TextPrimary,
                                            fontSize = 13.sp
                                        )
                                    },
                                    onClick = {
                                        if (settings.sortOrder == order) {
                                            app.settings.setSortAscending(!settings.sortAscending)
                                        } else {
                                            app.settings.setSort(order)
                                        }
                                        sortMenu = false
                                    }
                                )
                            }
                        }
                    }

                    Box {
                        GlassPill(onClick = { filterMenu = true }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Tune, null, tint = TextSecondary, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                ChipLabel(FILTER_LABELS[activeFilter] ?: "Filter", activeFilter != LibraryFilter.ALL)
                            }
                        }
                        DropdownMenu(
                            expanded = filterMenu,
                            onDismissRequest = { filterMenu = false },
                            containerColor = Color(0xFF15151C)
                        ) {
                            FILTER_LABELS.forEach { (f, label) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            label,
                                            color = if (activeFilter == f) LocalAccent.current.primary else TextPrimary,
                                            fontSize = 13.sp
                                        )
                                    },
                                    onClick = {
                                        activeFilter = f
                                        filterMenu = false
                                    }
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    GlassIconButton(
                        onClick = {
                            app.settings.setLayout(
                                if (settings.layout == LayoutMode.GRID) LayoutMode.LIST else LayoutMode.GRID
                            )
                        },
                        size = 36.dp
                    ) {
                        Icon(
                            if (settings.layout == LayoutMode.GRID) Icons.Rounded.ViewList else Icons.Rounded.GridView,
                            null,
                            tint = TextPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            } else {
                GlassCard(
                    shape = RoundedCornerShape(50),
                    contentPadding = 10.dp
                ) {
                    Text(
                        if (folders.size == 1) "1 folder" else "${folders.size} folders",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            if (partialAccess) {
                Spacer(Modifier.height(10.dp))
                GlassCard(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = 12.dp
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Limited access: only selected videos are visible",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "Manage",
                            color = LocalAccent.current.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .combinedClickable(onClick = onFixAccess, onLongClick = onFixAccess)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && videos.isEmpty() -> SkeletonGrid(settings.gridColumns)
                videos.isEmpty() && !loading -> EmptyState(
                    title = "No videos found",
                    message = "Videos you record, download or copy to this device will appear here automatically."
                )
                else -> when (tab) {
                    0 -> RecentContent(
                        recent = recentEntries,
                        playback = playback,
                        folders = folders,
                        onClick = { item -> play(recentEntries.ifEmpty { filtered }, item) },
                        onLongClick = { item ->
                            actionQueue = recentEntries.ifEmpty { filtered }
                            actionTarget = item
                        },
                        onOpenFolder = onOpenFolder
                    )
                    1 -> AllContent(
                        items = shown,
                        playback = playback,
                        layout = settings.layout,
                        columns = settings.gridColumns,
                        onClick = { item -> play(shown, item) },
                        onLongClick = { item ->
                            actionQueue = shown
                            actionTarget = item
                        }
                    )
                    else -> FoldersContent(
                        folders = folders,
                        onClick = onOpenFolder
                    )
                }
            }
        }

        // Recent / All / Folders sit at the bottom of the list, right above the app's bottom
        // navigation bar, so the switcher is reachable with the thumb while scrolling.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 94.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassPill(selected = tab == 0, onClick = { tab = 0 }) { ChipLabel("Recent", tab == 0) }
            GlassPill(selected = tab == 1, onClick = { tab = 1 }) { ChipLabel("All", tab == 1) }
            GlassPill(selected = tab == 2, onClick = { tab = 2 }) { ChipLabel("Folders", tab == 2) }
        }
    }

    VideoActionsHost(
        target = actionTarget,
        queue = actionQueue,
        app = app,
        onDismiss = { actionTarget = null },
        onToast = { msg ->
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
    )
}
