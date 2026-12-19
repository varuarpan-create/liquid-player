package com.liquidplayer.app.data

import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * MediaStore-backed video library. Everything is read through the scoped-storage
 * MediaStore API, so no MANAGE_EXTERNAL_STORAGE or path-based access is used.
 */
class VideoRepository(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _videos = MutableStateFlow<List<VideoItem>>(emptyList())
    val videos: StateFlow<List<VideoItem>> = _videos.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var observer: ContentObserver? = null
    private var observing = false

    private val projection = arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.TITLE,
        MediaStore.Video.Media.BUCKET_ID,
        MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        MediaStore.Video.Media.RELATIVE_PATH,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.DATE_MODIFIED,
        MediaStore.Video.Media.WIDTH,
        MediaStore.Video.Media.HEIGHT,
        MediaStore.Video.Media.MIME_TYPE
    )

    fun startObserving() {
        if (observing) return
        observing = true
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                refresh()
            }
        }
        runCatching { context.contentResolver.registerContentObserver(uri, true, o) }
        observer = o
    }

    fun stopObserving() {
        observer?.let { runCatching { context.contentResolver.unregisterContentObserver(it) } }
        observer = null
        observing = false
    }

    fun refresh() {
        scope.launch { load() }
    }

    suspend fun load() = withContext(Dispatchers.IO) {
        _loading.value = true
        val result = ArrayList<VideoItem>()
        var message: String? = null
        try {
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val sort = "${MediaStore.Video.Media.DATE_ADDED} DESC"
            context.contentResolver.query(collection, projection, null, null, sort)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
                val bucketCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
                val bucketNameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val pathCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val addedCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val modCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                val wCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val hCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val display = c.getString(nameCol) ?: "video_$id"
                    val title = c.getString(titleCol) ?: display.substringBeforeLast('.')
                    val bucketId = c.getLong(bucketCol)
                    val bucketName = c.getString(bucketNameCol)
                        ?: c.getString(pathCol)?.trimEnd('/')?.substringAfterLast('/')
                        ?: "Videos"
                    result.add(
                        VideoItem(
                            id = id,
                            uri = uri,
                            displayName = display,
                            title = title.ifBlank { display },
                            folderId = bucketId,
                            folderName = bucketName.ifBlank { "Videos" },
                            relativePath = c.getString(pathCol) ?: "",
                            durationMs = c.getLong(durCol),
                            sizeBytes = c.getLong(sizeCol),
                            dateAddedSec = c.getLong(addedCol),
                            dateModifiedSec = c.getLong(modCol),
                            width = c.getInt(wCol),
                            height = c.getInt(hCol),
                            mimeType = c.getString(mimeCol) ?: "video/*"
                        )
                    )
                }
            }
        } catch (t: Throwable) {
            message = t.message ?: "Could not read the video library"
        }
        _videos.value = result.sortedByDescending { it.dateAddedSec }
        _error.value = message
        _loading.value = false
    }

    fun findById(id: Long): VideoItem? = _videos.value.firstOrNull { it.id == id }

    fun folders(): List<VideoFolder> = _videos.value
        .groupBy { it.folderId }
        .map { (fid, list) ->
            VideoFolder(
                id = fid,
                name = list.first().folderName,
                count = list.size,
                totalSizeBytes = list.sumOf { it.sizeBytes },
                coverUri = list.maxByOrNull { it.dateAddedSec }?.uri
            )
        }
        .sortedByDescending { it.count }

    fun folderVideos(folderId: Long): List<VideoItem> =
        _videos.value.filter { it.folderId == folderId }.sortedByDescending { it.dateAddedSec }

    fun byIds(ids: List<Long>): List<VideoItem> {
        val map = _videos.value.associateBy { it.id }
        return ids.mapNotNull { map[it] }
    }
}
