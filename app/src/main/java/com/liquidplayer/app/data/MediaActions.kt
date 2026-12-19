package com.liquidplayer.app.data

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.provider.MediaStore

/**
 * Real file operations against MediaStore: rename, delete (with the Android 11+
 * user-consent flow) and share. The consent senders are returned to the UI so a
 * single launcher can handle both cases, and the actual operation is only
 * reported as done when MediaStore confirms it.
 */
object MediaActions {

    fun newFileName(video: VideoItem, typedName: String): String {
        val clean = typedName.trim()
        val ext = video.displayName.substringAfterLast('.', "")
        if (ext.isEmpty()) return clean
        return if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
    }

    /** Needs user confirmation on API 30+. Returns null on older versions. */
    fun renameSender(context: Context, video: VideoItem): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            MediaStore.createWriteRequest(context.contentResolver, listOf(video.uri)).intentSender
        } catch (t: Throwable) {
            null
        }
    }

    fun applyRename(context: Context, video: VideoItem, newName: String): Boolean {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, newName)
            }
            context.contentResolver.update(video.uri, values, null, null) > 0
        } catch (t: Throwable) {
            false
        }
    }

    fun deleteSender(context: Context, videos: List<VideoItem>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val pi: PendingIntent = MediaStore.createDeleteRequest(context.contentResolver, videos.map { it.uri })
            pi.intentSender
        } catch (t: Throwable) {
            null
        }
    }

    fun deleteDirect(context: Context, videos: List<VideoItem>): Int {
        var count = 0
        videos.forEach { v ->
            runCatching {
                if (context.contentResolver.delete(v.uri, null, null) > 0) count++
            }
        }
        return count
    }

    fun share(context: Context, video: VideoItem) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = video.mimeType.takeIf { it.isNotBlank() } ?: "video/*"
            putExtra(Intent.EXTRA_STREAM, video.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share ${video.title}")
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        safeStart(context, chooser)
    }

    fun shareMultiple(context: Context, videos: List<VideoItem>) {
        if (videos.size == 1) {
            share(context, videos.first())
            return
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "video/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(videos.map { it.uri }))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share ${videos.size} videos")
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        safeStart(context, chooser)
    }

    fun openWith(context: Context, video: VideoItem) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(video.uri, video.mimeType.takeIf { it.isNotBlank() } ?: "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        safeStart(context, intent)
    }

    private fun safeStart(context: Context, intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            // No app can handle it; the caller's toast covers the user-facing message.
        }
    }

    fun detailsText(video: VideoItem): String = buildString {
        appendLine("Name: ${video.displayName}")
        appendLine("Folder: ${video.folderName}")
        appendLine("Path: ${video.relativePath.ifBlank { "device storage" }}")
        appendLine("Size: ${video.sizeLabel}")
        appendLine("Duration: ${video.durationLabel}")
        appendLine("Resolution: ${video.width} x ${video.height} ${video.resolutionLabel}")
        appendLine("Type: ${video.mimeType}")
        append(
            "Added: " + java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(video.dateAddedSec * 1000))
        )
    }
}
