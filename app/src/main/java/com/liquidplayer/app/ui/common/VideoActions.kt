@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.liquidplayer.app.ui.common

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liquidplayer.app.LiquidApp
import com.liquidplayer.app.data.MediaActions
import com.liquidplayer.app.data.VideoItem
import com.liquidplayer.app.ui.components.GlassCard
import com.liquidplayer.app.ui.player.PlayerActivity
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary

/**
 * One place for every video action so the library and folder screens
 * all run the same real code paths (no duplicated or fake buttons).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoActionsHost(
    target: VideoItem?,
    queue: List<VideoItem>,
    app: LiquidApp,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val playback by app.playback.entries.collectAsStateWithLifecycle()

    var renameTarget by remember { mutableStateOf<VideoItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var pendingRename by remember { mutableStateOf<VideoItem?>(null) }
    var pendingRenameName by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<VideoItem?>(null) }

    val renameConsent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val video = pendingRename
        pendingRename = null
        if (result.resultCode == Activity.RESULT_OK && video != null) {
            val ok = MediaActions.applyRename(context, video, pendingRenameName)
            onToast(if (ok) "Renamed" else "Rename failed")
            app.videos.refresh()
        } else {
            onToast("Rename cancelled")
        }
    }

    val deleteConsent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            onToast("Deleted")
            app.videos.refresh()
        } else {
            onToast("Delete cancelled")
        }
    }

    fun requestDelete(video: VideoItem) {
        val sender = MediaActions.deleteSender(context, listOf(video))
        if (sender != null) {
            deleteConsent.launch(IntentSenderRequest.Builder(sender).build())
        } else {
            deleteTarget = video
        }
    }

    fun requestRename(video: VideoItem, newName: String) {
        val fileName = MediaActions.newFileName(video, newName)
        val sender = MediaActions.renameSender(context, video)
        if (sender != null) {
            pendingRename = video
            pendingRenameName = fileName
            renameConsent.launch(IntentSenderRequest.Builder(sender).build())
        } else {
            val ok = MediaActions.applyRename(context, video, fileName)
            onToast(if (ok) "Renamed" else "Rename failed")
            app.videos.refresh()
        }
    }

    if (target != null) {
        val entry = playback[target.idKey]
        val resumeMs = entry?.positionMs ?: 0L
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = Color.Transparent,
            scrimColor = Color.Black.copy(alpha = 0.62f),
            dragHandle = {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .size(width = 42.dp, height = 4.dp)
                            .background(Color.White.copy(alpha = 0.35f), CircleShape)
                    )
                }
            }
        ) {
            GlassCard(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 14.dp),
                shape = RoundedCornerShape(28.dp),
                contentPadding = 12.dp
            ) {
                Column {
                    Text(
                        target.title,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                    Text(
                        "${target.folderName}  ·  ${target.durationLabel}  ·  ${target.sizeLabel}" +
                            if (target.resolutionLabel.isNotBlank()) "  ·  ${target.resolutionLabel}" else "",
                        color = TextSecondary,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                    Spacer(Modifier.height(10.dp))

                    val idx = queue.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
                    SheetRow(Icons.Rounded.PlayArrow, if (resumeMs > 3000) "Resume" else "Play", accent = true) {
                        onDismiss()
                        PlayerActivity.launch(context, queue, idx)
                    }
                    if (resumeMs > 3000) {
                        SheetRow(Icons.Rounded.RestartAlt, "Play from start") {
                            onDismiss()
                            PlayerActivity.launch(context, queue, idx, forceStart = true)
                        }
                    }
                    SheetRow(Icons.Rounded.Title, "Rename") {
                        renameTarget = target
                        renameText = target.title
                        onDismiss()
                    }
                    SheetRow(Icons.Rounded.Share, "Share") {
                        MediaActions.share(context, target)
                        onDismiss()
                    }
                    SheetRow(Icons.Rounded.Lock, "Hide in private folder") {
                        app.vault.hide(target.uri.toString())
                        onDismiss()
                        onToast("Hidden in private folder")
                    }
                    SheetRow(Icons.Rounded.Info, "Details") {
                        onDismiss()
                        onToast(MediaActions.detailsText(target))
                    }
                    SheetRow(Icons.Rounded.Delete, "Delete", danger = true) {
                        onDismiss()
                        requestDelete(target)
                    }
                }
            }
        }
    }

    // Rename dialog
    if (renameTarget != null) {
        val v = renameTarget!!
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = Color(0xFF111117),
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Rename video", fontSize = 17.sp) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Name") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = LocalAccent.current.primary,
                        cursorColor = LocalAccent.current.primary,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = renameText
                    renameTarget = null
                    requestRename(v, name)
                }) { Text("Rename", color = LocalAccent.current.primary) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel", color = TextSecondary) }
            }
        )
    }

    // Legacy delete confirm (Android 10 and below has no consent dialog)
    if (deleteTarget != null) {
        val v = deleteTarget!!
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = Color(0xFF111117),
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Delete video?", fontSize = 17.sp) },
            text = { Text("${v.displayName} will be removed from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    val n = MediaActions.deleteDirect(context, listOf(v))
                    onToast(if (n > 0) "Deleted" else "Delete failed")
                    app.videos.refresh()
                }) { Text("Delete", color = Color(0xFFFF6B7A)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel", color = TextSecondary) }
            }
        )
    }

}

@Composable
private fun SheetRow(
    icon: ImageVector,
    label: String,
    accent: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val tint = when {
        danger -> Color(0xFFFF6B7A)
        accent -> LocalAccent.current.primary
        else -> TextPrimary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

