package com.liquidplayer.app.data

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** Persisted per-video playback state. */
data class PlaybackEntry(
    val uri: String,
    val positionMs: Long,
    val durationMs: Long,
    val speed: Float = 1f,
    val aspect: String = "Fit",
    val brightness: Float = -1f,
    val updatedAt: Long = 0L,
    val completed: Boolean = false,
    /** Per-video external subtitle delay in seconds (-5..+5). */
    val subDelaySec: Float = 0f,
    /** Per-video loudness boost percent (100..200). */
    val volumeBoostPct: Int = 100
) {
    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

private val Context.pbDataStore: DataStore<Preferences> by preferencesDataStore(name = "lp_playback")

class PlaybackStore(private val context: Context) {

    companion object {
        /** A file only resumes when the saved point is at least this long. */
        const val MIN_RESUME_MS = 4000L
        /** Points this close to the end are never used to wipe a saved resume position. */
        const val NEAR_END_MS = 3000L
        /** Only the most recent entries are kept, so JSON serialization stays small and fast. */
        const val MAX_ENTRIES = 300

        /**
         * One key per file, whichever way the uri arrived (content:// from MediaStore,
         * file:// from "open with", or a raw path). Case of the scheme/authority and a trailing
         * slash no longer create a second, empty entry for the same video.
         */
        fun canonicalKey(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return trimmed
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return trimmed
            val scheme = uri.scheme?.lowercase()
            return when (scheme) {
                "content" -> {
                    val authority = uri.authority?.lowercase() ?: ""
                    val path = (uri.path ?: "").trimEnd('/')
                    "content://$authority$path"
                }
                "file" -> runCatching {
                    val p = uri.path ?: return@runCatching trimmed
                    java.io.File(p).absolutePath
                }.getOrDefault(trimmed)
                null -> trimmed
                else -> trimmed
            }
        }

        fun isNearEnd(positionMs: Long, durationMs: Long): Boolean =
            durationMs > 0L && positionMs >= durationMs - NEAR_END_MS
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val _entries = MutableStateFlow<Map<String, PlaybackEntry>>(emptyMap())
    val entries: StateFlow<Map<String, PlaybackEntry>> = _entries.asStateFlow()

    private val key = stringPreferencesKey("entries")
    private var loaded = false

    suspend fun preload() = mutex.withLock {
        if (loaded) return
        val raw = context.pbDataStore.data.first()[key]
        val map = LinkedHashMap<String, PlaybackEntry>()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val e = PlaybackEntry(
                        uri = o.getString("uri"),
                        positionMs = o.optLong("pos"),
                        durationMs = o.optLong("dur"),
                        speed = o.optDouble("speed", 1.0).toFloat(),
                        aspect = o.optString("aspect", "Fit"),
                        brightness = o.optDouble("bright", -1.0).toFloat(),
                        updatedAt = o.optLong("at"),
                        completed = o.optBoolean("done", false),
                        subDelaySec = o.optDouble("subDelay", 0.0).toFloat().coerceIn(-5f, 5f),
                        volumeBoostPct = o.optInt("boost", 100).coerceIn(100, 200)
                    )
                    val key = canonicalKey(e.uri)
                    val old = map[key]
                    if (old == null) {
                        map[key] = e.copy(uri = key)
                    } else {
                        // Merge duplicate legacy entries for the same file: keep the newest
                        // position, the largest duration and the finished flag only when it
                        // is newer than the saved position.
                        val newer = if (e.updatedAt >= old.updatedAt) e else old
                        val other = if (e.updatedAt >= old.updatedAt) old else e
                        val keepFinished = newer.completed && newer.positionMs <= 0L
                        map[key] = newer.copy(
                            uri = key,
                            positionMs = if (keepFinished) 0L else maxOf(newer.positionMs, other.positionMs),
                            durationMs = maxOf(newer.durationMs, other.durationMs),
                            completed = keepFinished
                        )
                    }
                }
            }
        }
        _entries.value = trim(map)
        loaded = true
    }

    /** Keeps only the [MAX_ENTRIES] most recently touched entries. */
    private fun trim(map: Map<String, PlaybackEntry>): Map<String, PlaybackEntry> {
        if (map.size <= MAX_ENTRIES) return map
        val keep = map.values.sortedByDescending { it.updatedAt }.take(MAX_ENTRIES)
        return LinkedHashMap<String, PlaybackEntry>().apply {
            keep.forEach { put(it.uri, it) }
        }
    }

    fun entryFor(uri: String): PlaybackEntry? =
        _entries.value[canonicalKey(uri)] ?: _entries.value[uri]

    /**
     * Saves a playback position.
     *
     * Two rules matter here, both learned from a real resume bug:
     *  - the stored duration only ever grows. LibVLC reports a provisional length for
     *    fragmented MP4 / MKV while it is still parsing (a 52:41 episode showed up as
     *    ~20:13), and trusting that shorter number marked a deeper position "completed"
     *    and wrote 0, which is why the next open started from the beginning;
     *  - a file is only "completed" when the engine actually reached its end ([finished]).
     *    Being near the end of a provisional duration no longer wipes the position.
     */
    fun save(
        uri: String,
        positionMs: Long,
        durationMs: Long,
        speed: Float,
        aspect: String,
        brightness: Float,
        finished: Boolean = false,
        sync: Boolean = false,
        subDelaySec: Float = 0f,
        volumeBoostPct: Int = 100
    ) {
        val key = canonicalKey(uri)
        val prev = _entries.value[key] ?: _entries.value[uri]
        val safePos = positionMs.coerceAtLeast(0L)
        // Duration is monotonic: keep the largest value we have ever seen for this file.
        var dur = if (durationMs > 0L) maxOf(durationMs, prev?.durationMs ?: 0L) else (prev?.durationMs ?: 0L)
        var pos = if (dur > 0L) safePos.coerceIn(0L, dur) else safePos
        var completed = finished

        if (finished) {
            // Reached the real end (engine EndReached / STATE_ENDED): start fresh next time.
            pos = 0L
            completed = true
        } else {
            // Never let an engine that is still opening (position 0) wipe a saved point.
            if (pos <= 0L && prev != null && !prev.completed && prev.positionMs > 0L) {
                pos = prev.positionMs
                if (dur <= 0L) dur = prev.durationMs
            }
            // Near the end without an EndReached event: keep the last real position and do
            // not write 0 or a near-end value. A provisional (too short) duration from a
            // fragmented container must not mark the file completed either.
            if (dur > 0L && isNearEnd(pos, dur)) {
                if (prev != null && !prev.completed && prev.positionMs > 0L &&
                    prev.positionMs < dur - NEAR_END_MS
                ) {
                    pos = prev.positionMs
                } else {
                    pos = (dur - NEAR_END_MS).coerceAtLeast(0L)
                }
                completed = false
            }
        }
        val entry = PlaybackEntry(
            uri = key,
            positionMs = pos,
            durationMs = dur,
            speed = speed,
            aspect = aspect,
            brightness = brightness,
            updatedAt = System.currentTimeMillis(),
            completed = completed,
            subDelaySec = subDelaySec.coerceIn(-5f, 5f),
            volumeBoostPct = volumeBoostPct.coerceIn(100, 200)
        )
        _entries.value = trim(_entries.value.toMutableMap().apply { put(key, entry) })
        // Never block the caller (pause / stop / destroy used to runBlocking here and ANR on
        // slow storage). The write is serialized on Dispatchers.IO by the Mutex in flush().
        scope.launch { flush() }
    }

    fun clearPosition(uri: String) {
        val key = canonicalKey(uri)
        val cur = _entries.value[key] ?: _entries.value[uri] ?: return
        _entries.value = _entries.value.toMutableMap().apply {
            put(key, cur.copy(uri = key, positionMs = 0, completed = true))
        }
        scope.launch { flush() }
    }

    fun remove(uri: String) {
        val key = canonicalKey(uri)
        if (!_entries.value.containsKey(key) && !_entries.value.containsKey(uri)) return
        _entries.value = _entries.value.toMutableMap().apply {
            remove(key)
            remove(uri)
        }
        scope.launch { flush() }
    }

    /**
     * Schedules an asynchronous flush. Kept for callers that used to ask for a blocking write:
     * it no longer blocks the main thread, so pause / stop / destroy cannot ANR.
     */
    fun flushBlocking() {
        scope.launch { flush() }
    }

    /** Most recently played first. */
    fun history(limit: Int = 30): List<PlaybackEntry> =
        _entries.value.values.sortedByDescending { it.updatedAt }.take(limit)

    private val flushLock = Mutex()

    private suspend fun flush() = flushLock.withLock {
        val arr = JSONArray()
        _entries.value.values.sortedByDescending { it.updatedAt }.take(MAX_ENTRIES).forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("uri", e.uri)
                    put("pos", e.positionMs)
                    put("dur", e.durationMs)
                    put("speed", e.speed.toDouble())
                    put("aspect", e.aspect)
                    put("bright", e.brightness.toDouble())
                    put("at", e.updatedAt)
                    put("done", e.completed)
                    put("subDelay", e.subDelaySec.toDouble())
                    put("boost", e.volumeBoostPct)
                }
            )
        }
        runCatching {
            context.pbDataStore.edit { it[key] = arr.toString() }
        }
    }
}
