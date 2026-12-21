package com.liquidplayer.app.ui.player

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * External subtitle helper: detects the subtitle mime type and, when a sync offset is set,
 * creates a shifted copy in cacheDir as SRT/VTT so ExoPlayer plays the same cue timing that
 * LibVLC gets through its own :sub-delay option.
 */
object ExternalSubtitles {

    private const val CACHE_DIR = "subs"

    fun displayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()
        return queried ?: uri.lastPathSegment?.substringAfterLast('/') ?: "External subtitle"
    }

    fun mimeType(uri: Uri, displayName: String): String {
        val ext = displayName.substringAfterLast('.', "").lowercase().ifBlank {
            uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase() ?: ""
        }
        return when (ext) {
            "vtt" -> "text/vtt"
            "ass", "ssa" -> "text/x-ssa"
            "srt" -> "application/x-subrip"
            else -> "application/x-subrip"
        }
    }

    /**
     * Returns a uri ExoPlayer can read with the requested delay already baked in.
     * delaySec > 0 shows subtitles later, delaySec < 0 shows them earlier.
     */
    fun shiftedUri(context: Context, uri: Uri, delaySec: Float, name: String): Uri {
        if (delaySec == 0f) return uri
        return runCatching {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() } ?: return uri
            val ext = name.substringAfterLast('.', "srt").lowercase()
            val shifted = when (ext) {
                "vtt" -> shiftClockTimes(text, delaySec, srtComma = false, ass = false)
                "ass", "ssa" -> shiftAssTimes(text, delaySec)
                else -> shiftClockTimes(text, delaySec, srtComma = true, ass = false)
            }
            val dir = File(context.applicationContext.cacheDir, CACHE_DIR).apply { mkdirs() }
            val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "subtitle.srt" }
            val out = File(dir, "${safeName.hashCode()}_${delaySec}_${safeName}")
            out.writeText(shifted, Charsets.UTF_8)
            Uri.fromFile(out)
        }.getOrDefault(uri)
    }

    private fun shiftClockTimes(text: String, delaySec: Float, srtComma: Boolean, ass: Boolean): String {
        val offsetMs = (delaySec * 1000).toLong()
        // 00:00:01,000 or 00:00:01.000
        val regex = Regex("(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{3})")
        return regex.replace(text) { m ->
            val h = m.groupValues[1].toInt()
            val mi = m.groupValues[2].toInt()
            val s = m.groupValues[3].toInt()
            val ms = m.groupValues[4].toInt()
            val shifted = (h * 3600000L + mi * 60000L + s * 1000L + ms + offsetMs).coerceAtLeast(0L)
            val nh = shifted / 3600000
            val nm = (shifted % 3600000) / 60000
            val ns = (shifted % 60000) / 1000
            val nms = shifted % 1000
            val sep = if (m.value.contains(',')) "," else "."
            "%02d:%02d:%02d%s%03d".format(nh, nm, ns, sep, nms)
        }
    }

    private fun shiftAssTimes(text: String, delaySec: Float): String {
        val offsetCs = (delaySec * 100).toLong()
        // ASS timestamps: H:MM:SS.cc, only inside Dialogue: lines.
        val lineRegex = Regex("(?m)^(Dialogue:[^,]*,[^,]*,[^,]*),\\s*(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2}),\\s*(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2}),(.*)$")
        val timeRegex = Regex("(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2})")
        return lineRegex.replace(text) { m ->
            val converted = timeRegex.replace(m.value) { t ->
                val h = t.groupValues[1].toInt()
                val mi = t.groupValues[2].toInt()
                val s = t.groupValues[3].toInt()
                val cs = t.groupValues[4].toInt()
                val shifted = (h * 360000L + mi * 6000L + s * 100L + cs + offsetCs).coerceAtLeast(0L)
                val nh = shifted / 360000L
                val nm = (shifted % 360000L) / 6000L
                val ns = (shifted % 6000L) / 100L
                val ncs = shifted % 100L
                "%d:%02d:%02d.%02d".format(nh, nm, ns, ncs)
            }
            converted
        }
    }
}
