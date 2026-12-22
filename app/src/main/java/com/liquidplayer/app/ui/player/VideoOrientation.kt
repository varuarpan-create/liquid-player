package com.liquidplayer.app.ui.player

import android.content.Context
import android.content.pm.ActivityInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.ComponentActivity
import java.util.concurrent.ConcurrentHashMap

/**
 * Smart launch orientation: horizontal videos (movies, series) open straight into
 * sensor-landscape, vertical videos (reels, camera clips) open in portrait.
 *
 * Dimensions come from the real file via MediaMetadataRetriever, with the library metadata as a
 * fallback. A 90° or 270° rotation tag swaps width and height so rotated phone videos are
 * classified correctly. Rotation is cached per URI so item changes do not probe twice.
 */
internal object VideoOrientation {
    private val rotationCache = ConcurrentHashMap<String, Int>()

    fun isLandscape(context: Context, uri: Uri, fallbackWidth: Int, fallbackHeight: Int): Boolean {
        var w = fallbackWidth
        var h = fallbackHeight
        val key = uri.toString()
        var rotation = rotationCache[key]
        if (rotation == null) {
            rotation = 0
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull()?.takeIf { it > 0 }?.let { w = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull()?.takeIf { it > 0 }?.let { h = it }
                rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
            } catch (_: Throwable) {
                // Unreadable metadata: keep the library dimensions and no rotation.
            } finally {
                runCatching { retriever.release() }
            }
            rotationCache[key] = rotation
        }
        if (w <= 0 || h <= 0) return false
        val normalized = ((rotation % 360) + 360) % 360
        if (normalized == 90 || normalized == 270) {
            val tmp = w
            w = h
            h = tmp
        }
        return w > h
    }

    /** Applies the requested orientation. The manifest keeps the activity alive on rotation. */
    fun apply(activity: ComponentActivity, landscape: Boolean) {
        val target = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (activity.requestedOrientation != target) {
            activity.requestedOrientation = target
        }
    }
}
