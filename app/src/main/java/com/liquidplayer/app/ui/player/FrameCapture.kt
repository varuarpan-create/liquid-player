package com.liquidplayer.app.ui.player

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat

/**
 * Screenshot capture for API 24-35: reads the live video surface with PixelCopy (or a
 * TextureView bitmap) and saves it to Pictures/LiquidPlayer (MediaStore on API 29+,
 * legacy external storage + media scan below).
 */
class FrameCapture(
    private val activity: ComponentActivity,
    private val handler: Handler,
    private val ui: PlayerUiState,
    private val roots: () -> List<View?>
) {

    fun takeScreenshot(onNeedStoragePermission: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            onNeedStoragePermission()
            return
        }
        captureFrame()
    }

    fun captureFrame() {
        val views = roots()
        val sv = views.firstNotNullOfOrNull { findSurfaceView(it) }
        if (sv == null || sv.width <= 0 || sv.height <= 0) {
            val texture = views.firstNotNullOfOrNull { findTextureView(it) }
            val bmp = texture?.let { runCatching { it.bitmap }.getOrNull() }
            if (bmp != null) {
                saveScreenshot(bmp)
            } else {
                hud("Screenshot is not available right now", 1600)
            }
            return
        }
        val bmp = Bitmap.createBitmap(sv.width, sv.height, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(sv, bmp, { result ->
                if (result == PixelCopy.SUCCESS) {
                    saveScreenshot(bmp)
                } else {
                    bmp.recycle()
                    hud("Screenshot failed", 1600)
                }
            }, handler)
        }.onFailure {
            bmp.recycle()
            hud("Screenshot failed", 1600)
        }
    }

    private fun findSurfaceView(root: View?): SurfaceView? {
        if (root == null) return null
        if (root is SurfaceView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findSurfaceView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findTextureView(root: View?): TextureView? {
        if (root == null) return null
        if (root is TextureView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findTextureView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun saveScreenshot(bitmap: Bitmap) {
        val name = "LiquidPlayer_${System.currentTimeMillis()}.png"
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/LiquidPlayer")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = activity.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching false
                resolver.openOutputStream(uri)?.use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } else {
                val dir = java.io.File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "LiquidPlayer")
                if (!dir.exists()) dir.mkdirs()
                val file = java.io.File(dir, name)
                file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                MediaScannerConnection.scanFile(activity, arrayOf(file.absolutePath), arrayOf("image/png"), null)
                true
            }
        }.getOrDefault(false)
        bitmap.recycle()
        hud(if (ok) "Saved to Pictures/LiquidPlayer" else "Could not save screenshot", 1800)
    }

    private fun hud(text: String, holdMs: Long) {
        ui.hud = text
        ui.hudUntil = System.currentTimeMillis() + holdMs
    }
}
