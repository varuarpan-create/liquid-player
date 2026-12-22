package com.liquidplayer.app.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import java.io.File

/** Size and modified time of one media file, used to key engine results. */
data class FileFingerprint(val size: Long, val modified: Long)

/** Last engine + decoder pair that produced a first frame for one file version. */
data class EnginePreference(val engine: String, val decoder: String)

/**
 * Remembers, per file version (URI + size + modified time), which engine (ExoPlayer / LibVLC)
 * and which decoder (hardware / software) actually worked. The next open of the same file goes
 * straight to the working combo instead of repeating a slow failure.
 *
 * Backed by SharedPreferences for a synchronous read at player startup. Writes are async.
 */
class EnginePreferenceStore(context: Context) {

    companion object {
        const val ENGINE_EXO = "exo"
        const val ENGINE_VLC = "vlc"
        const val DECODER_HW = "hw"
        const val DECODER_SW = "sw"
        private const val PREFS = "lp_engine"
        private const val MAX_ENTRIES = 300

        fun key(uriKey: String, size: Long, modified: Long): String =
            "${PlaybackStore.canonicalKey(uriKey)}|$size|$modified"

        /** Reads size and modified time from a content:// or file:// media URI. */
        fun fingerprint(context: Context, uri: Uri): FileFingerprint? {
            val scheme = uri.scheme?.lowercase()
            if (scheme == "file") {
                val path = uri.path ?: return null
                val file = runCatching { File(path) }.getOrNull() ?: return null
                if (!file.exists()) return null
                return FileFingerprint(file.length(), file.lastModified())
            }
            if (scheme != "content") return null
            var size = -1L
            var modified = -1L
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.SIZE, android.provider.MediaStore.MediaColumns.DATE_MODIFIED),
                    null, null, null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                        val mi = c.getColumnIndex(android.provider.MediaStore.MediaColumns.DATE_MODIFIED)
                        if (mi >= 0 && !c.isNull(mi)) modified = c.getLong(mi)
                    }
                }
            }
            if (size < 0) {
                runCatching {
                    context.contentResolver.query(
                        uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null
                    )?.use { c ->
                        if (c.moveToFirst()) {
                            val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                        }
                    }
                }
            }
            return if (size >= 0L) FileFingerprint(size, modified) else null
        }
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun get(uriKey: String, size: Long, modified: Long): EnginePreference? {
        val raw = prefs.getString(key(uriKey, size, modified), null) ?: return null
        val parts = raw.split('|')
        if (parts.size < 2) return null
        return EnginePreference(parts[0], parts[1])
    }

    @Synchronized
    fun put(uriKey: String, size: Long, modified: Long, engine: String, decoder: String) {
        val k = key(uriKey, size, modified)
        val old = prefs.getString(k, null)
        if (old != null) {
            val parts = old.split('|')
            if (parts.size >= 2 && parts[0] == engine && parts[1] == decoder) return
        }
        val all = prefs.all
        val editor = prefs.edit().putString(k, "$engine|$decoder|${System.currentTimeMillis()}")
        if (all.size >= MAX_ENTRIES && !all.containsKey(k)) {
            val oldest = all.entries
                .filter { it.key != k }
                .sortedBy { (it.value as? String)?.substringAfterLast('|')?.toLongOrNull() ?: 0L }
                .take((all.size - MAX_ENTRIES) + 20)
            oldest.forEach { editor.remove(it.key) }
        }
        editor.apply()
    }
}
