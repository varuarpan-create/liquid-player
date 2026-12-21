package com.liquidplayer.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Video thumbnail cache with two layers:
 *  - an in-memory LruCache for instant scrolling, and
 *  - a bounded on-disk cache in cacheDir/thumbs (50 MB, LRU by file time) keyed by
 *    URI + last-modified timestamp + width, so thumbnails survive app restarts.
 * Generation uses MediaStore's thumbnail API (API 29+) with a MediaMetadataRetriever fallback.
 */
object ThumbnailLoader {

    private const val DISK_CACHE_DIR = "thumbs"
    private const val DISK_LIMIT_BYTES = 50L * 1024L * 1024L
    private const val JPEG_QUALITY = 82
    private const val DISK_READ_LIMIT_BYTES = 192L * 1024L * 1024L

    private val cache: LruCache<String, Bitmap> by lazy {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()
        object : LruCache<String, Bitmap>(maxKb) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }
    }

    private val diskLock = Any()

    private fun memKey(uri: Uri, width: Int): String = "$uri@$width"

    fun cached(uri: Uri, width: Int): Bitmap? = cache.get(memKey(uri, width))

    /** Last-modified stamp used in the disk file name, so an edited file misses the old cache. */
    private fun lastModified(context: Context, uri: Uri): Long {
        if (uri.scheme != "content") {
            return runCatching { File(uri.path ?: "").lastModified() }.getOrDefault(0L)
        }
        val stamp = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Video.Media.DATE_MODIFIED),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            } ?: 0L
        }.getOrDefault(0L)
        if (stamp > 0L) return stamp
        // Some providers do not expose DATE_MODIFIED: fall back to the descriptor's size.
        return (runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: 0L).coerceAtLeast(0L)
    }

    private fun fileName(uri: Uri, width: Int, stamp: Long): String {
        val raw = uri.toString()
        // Simple stable hash (FNV-1a 64-bit) keeps names short and avoids path characters.
        var hash = -0x340d631b7bdddcdbL
        for (ch in raw) {
            hash = hash xor ch.code.toLong()
            hash *= 0x100000001b3L
        }
        return "${java.lang.Long.toHexString(hash)}_${stamp}_$width.jpg"
    }

    private fun diskDir(context: Context): File =
        File(context.applicationContext.cacheDir, DISK_CACHE_DIR).apply { mkdirs() }

    private fun readDisk(file: File): Bitmap? {
        if (!file.isFile) return null
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0 || opts.outWidth > 4096 || opts.outHeight > 4096) return null
            BitmapFactory.decodeFile(file.absolutePath)
        }.getOrNull()
    }

    private fun writeDisk(context: Context, file: File, bitmap: Bitmap) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            // Touch so the LRU cleanup sees this as the newest file.
            file.setLastModified(System.currentTimeMillis())
            trimDisk(context)
        }
    }

    /** Drops the oldest files until the folder is under the 50 MB budget. */
    private fun trimDisk(context: Context) {
        val dir = diskDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }?.toMutableList() ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_LIMIT_BYTES) return
        files.sortBy { it.lastModified() }
        for (f in files) {
            if (total <= DISK_LIMIT_BYTES) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    suspend fun load(context: Context, uri: Uri, widthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        cached(uri, widthPx)?.let { return@withContext it }
        val ctx = context.applicationContext
        val stamp = lastModified(ctx, uri)
        val file = File(diskDir(ctx), fileName(uri, widthPx, stamp))

        val fromDisk = readDisk(file)
        if (fromDisk != null) {
            cache.put(memKey(uri, widthPx), fromDisk)
            return@withContext fromDisk
        }

        val bmp = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val size = Size(widthPx, (widthPx * 9) / 16)
                ctx.contentResolver.loadThumbnail(uri, size, null)
            } else {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(ctx, uri)
                    retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }.getOrNull()
        if (bmp != null) {
            cache.put(memKey(uri, widthPx), bmp)
            writeDisk(ctx, file, bmp)
        }
        bmp
    }

    fun evict(uri: Uri) {
        cache.snapshot().keys.filter { it.startsWith("$uri@") }.forEach { cache.remove(it) }
        // Disk files for the uri are matched by generating no stamp: remove lazily on size trim.
    }
}
