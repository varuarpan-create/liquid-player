package com.liquidplayer.app.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import com.liquidplayer.app.data.VideoItem

/** Builds the PlayerActivity intents so PlayerActivity.kt stays focused on playback. */
internal object PlayerLauncher {

    fun launch(context: Context, videos: List<VideoItem>, index: Int, forceStart: Boolean = false) {
        if (videos.isEmpty()) return
        android.util.Log.i("PlayerTiming", "tap")
        val safeIndex = index.coerceIn(0, videos.lastIndex)
        val intent = Intent(context, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_TAP_AT, System.currentTimeMillis())
            .putStringArrayListExtra(PlayerActivity.EXTRA_URIS, ArrayList(videos.map { it.uri.toString() }))
            .putStringArrayListExtra(PlayerActivity.EXTRA_TITLES, ArrayList(videos.map { it.title }))
            .putStringArrayListExtra(PlayerActivity.EXTRA_FOLDERS, ArrayList(videos.map { it.folderName }))
            .putStringArrayListExtra(PlayerActivity.EXTRA_MIMES, ArrayList(videos.map { it.mimeType }))
            .putStringArrayListExtra(PlayerActivity.EXTRA_NAMES, ArrayList(videos.map { it.displayName }))
            .putIntegerArrayListExtra(PlayerActivity.EXTRA_WIDTHS, ArrayList(videos.map { it.width }))
            .putIntegerArrayListExtra(PlayerActivity.EXTRA_HEIGHTS, ArrayList(videos.map { it.height }))
            .putExtra(PlayerActivity.EXTRA_START, safeIndex)
            .putExtra(PlayerActivity.EXTRA_FROM_START, forceStart)
        if (context !is ComponentActivity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun launchUri(context: Context, uri: Uri, mime: String?) {
        val name = runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
        val intent = Intent(context, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_TAP_AT, System.currentTimeMillis())
            .putStringArrayListExtra(PlayerActivity.EXTRA_URIS, arrayListOf(uri.toString()))
            .putStringArrayListExtra(PlayerActivity.EXTRA_TITLES, arrayListOf(name.substringBeforeLast('.')))
            .putStringArrayListExtra(PlayerActivity.EXTRA_FOLDERS, arrayListOf("Opened file"))
            .putStringArrayListExtra(PlayerActivity.EXTRA_MIMES, arrayListOf(mime ?: ""))
            .putStringArrayListExtra(PlayerActivity.EXTRA_NAMES, arrayListOf(name))
            .putIntegerArrayListExtra(PlayerActivity.EXTRA_WIDTHS, arrayListOf(0))
            .putIntegerArrayListExtra(PlayerActivity.EXTRA_HEIGHTS, arrayListOf(0))
            .putExtra(PlayerActivity.EXTRA_START, 0)
        if (context !is ComponentActivity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

/**
 * Takes a file that came from outside the library ("open with", share sheet, file manager)
 * and turns it into a one item queue.
 */
internal fun PlayerActivity.adoptExternalIntent(source: Intent?): Boolean {
    val intent = source ?: return false
    val uri: Uri = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> androidx.core.content.IntentCompat
            .getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    } ?: return false
    val mime = intent.type?.substringBefore(';')?.takeIf { it.startsWith("video/") || it.contains("matroska") } ?: ""
    val name = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) c.getString(i) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
    uris = listOf(uri.toString())
    titles = listOf(name.substringBeforeLast('.'))
    folders = listOf("Opened file")
    mimes = listOf(mime)
    names = listOf(name)
    widths = listOf(0)
    heights = listOf(0)
    return true
}
