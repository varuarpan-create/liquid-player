package com.liquidplayer.app.data

import android.net.Uri

/** A single video discovered in MediaStore. */
data class VideoItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val title: String,
    val folderId: Long,
    val folderName: String,
    val relativePath: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val dateModifiedSec: Long,
    val width: Int,
    val height: Int,
    val mimeType: String
) {
    val idKey: String get() = uri.toString()

    val resolutionLabel: String
        get() = when {
            width <= 0 || height <= 0 -> ""
            else -> {
                val short = minOf(width, height)
                val long = maxOf(width, height)
                val p = when {
                    long >= 3800 -> "4K"
                    long >= 2500 -> "1440p"
                    long >= 1900 -> "1080p"
                    long >= 1250 -> "720p"
                    long >= 700 -> "480p"
                    else -> "${short}p"
                }
                "$p"
            }
        }

    val durationLabel: String get() = formatDuration(durationMs)

    val sizeLabel: String get() = formatSize(sizeBytes)
}

data class VideoFolder(
    val id: Long,
    val name: String,
    val count: Int,
    val totalSizeBytes: Long,
    val coverUri: Uri?
)

fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.0f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}

enum class SortOrder { DATE_ADDED, NAME, DURATION, SIZE, DATE_MODIFIED }

enum class LibraryFilter { ALL, IN_PROGRESS, WATCHED, LONG }

enum class LayoutMode { GRID, LIST }

enum class ResumeMode { ASK, ALWAYS_RESUME, ALWAYS_RESTART, NEVER }

enum class DecoderMode { AUTO, HARDWARE, SOFTWARE }
