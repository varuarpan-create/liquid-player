package com.liquidplayer.app.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Small in-memory video thumbnail cache built on MediaStore's own thumbnail
 * generator (API 29+) with a MediaMetadataRetriever fallback for older devices.
 * No extra image library is pulled in, which keeps the APK light.
 */
object ThumbnailLoader {

    private val cache: LruCache<String, Bitmap> by lazy {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()
        object : LruCache<String, Bitmap>(maxKb) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }
    }

    private fun key(uri: Uri, width: Int): String = "$uri@$width"

    fun cached(uri: Uri, width: Int): Bitmap? = cache.get(key(uri, width))

    suspend fun load(context: Context, uri: Uri, widthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        cached(uri, widthPx)?.let { return@withContext it }
        val bmp = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val size = Size(widthPx, (widthPx * 9) / 16)
                context.contentResolver.loadThumbnail(uri, size, null)
            } else {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }.getOrNull()
        if (bmp != null) cache.put(key(uri, widthPx), bmp)
        bmp
    }

    fun evict(uri: Uri) {
        cache.snapshot().keys.filter { it.startsWith("$uri@") }.forEach { cache.remove(it) }
    }
}
