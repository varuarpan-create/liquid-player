package com.liquidplayer.app.ui.player

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.provider.Settings
import android.util.Rational
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.roundToInt

/**
 * Window-level player controls for PlayerActivity: immersive fullscreen, brightness, media
 * volume, aspect ratio, rotation and Picture-in-Picture. Kept out of the activity so the
 * playback and feature wiring stays readable.
 */
class PlayerWindowController(
    private val activity: ComponentActivity,
    private val ui: PlayerUiState,
    private val handler: Handler,
    private val exoPlayerView: () -> PlayerView?,
    private val vlcAspect: (String) -> Unit
) {
    companion object {
        /** Lowest window brightness we allow: full black would look like the player froze. */
        const val MIN_BRIGHTNESS = 0.02f
    }

    private val audioManager: AudioManager by lazy { activity.getSystemService(AudioManager::class.java) }

    /** True once the user (or a saved override) set brightness; only then is it persisted. */
    var brightnessUserSet: Boolean = false
        private set

    // ---------------------------------------------------------------- immersive

    fun hideSystemBars() {
        if (activity.isFinishing || activity.isDestroyed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity.isInPictureInPictureMode) return
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    fun reassertImmersive() {
        if (activity.isFinishing || activity.isDestroyed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity.isInPictureInPictureMode) return
        val decor = activity.window.decorView
        if (decor.windowVisibility != View.VISIBLE) return
        val insets = ViewCompat.getRootWindowInsets(decor)
        val barsShown = insets == null ||
            insets.isVisible(WindowInsetsCompat.Type.statusBars()) ||
            insets.isVisible(WindowInsetsCompat.Type.navigationBars())
        if (barsShown) hideSystemBars()
    }

    // ---------------------------------------------------------------- brightness / volume

    fun currentScreenBrightness(): Float {
        val value = activity.window.attributes.screenBrightness
        if (value >= 0f) return value.coerceIn(MIN_BRIGHTNESS, 1f)
        // No per-window override yet: fall back to the system brightness the user set in
        // Settings, so the first drag starts from the level they actually see. Reading it needs
        // no permission (only WRITE_SETTINGS does, and this never writes the system value).
        val system = runCatching {
            Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull()
        val level = system?.let { it.coerceIn(0, 255) / 255f } ?: 0.5f
        return level.coerceIn(MIN_BRIGHTNESS, 1f)
    }

    /**
     * Brightness lives on this window only, which needs no permission and reverts to the system
     * level when the player closes. A negative value means "follow the system".
     */
    fun applyBrightness(value: Float) {
        val lp = activity.window.attributes
        val override = if (value < 0f) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            value.coerceIn(MIN_BRIGHTNESS, 1f)
        }
        lp.screenBrightness = override
        activity.window.attributes = lp
        brightnessUserSet = override >= 0f
        ui.brightness = if (override < 0f) currentScreenBrightness() else override
    }

    /** Per-video brightness to persist: -1 when the player is simply following the system. */
    fun savedBrightness(): Float = if (brightnessUserSet) ui.brightness else -1f

    fun currentVolume(): Float {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    fun applyVolume(value: Float) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val steps = (value.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, steps, 0)
        }
        ui.volume = currentVolume()
    }

    // ---------------------------------------------------------------- aspect / rotation

    fun applyAspect(aspect: String, vlcActive: Boolean) {
        if (vlcActive) {
            vlcAspect(aspect)
            ui.panel = PlayerPanel.NONE
            return
        }
        val view = exoPlayerView() ?: return
        view.resizeMode = when (aspect) {
            "Crop" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            "Stretch" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        ui.panel = PlayerPanel.NONE
    }

    fun rotateScreen() {
        val current = activity.resources.configuration.orientation
        activity.requestedOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        ui.hud = "Orientation changed"
        ui.hudUntil = System.currentTimeMillis() + 700
    }

    // ---------------------------------------------------------------- picture in picture

    private fun currentRatio(): Float = if (ui.videoRatio > 0f) ui.videoRatio else 16f / 9f

    fun updatePipParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (activity.isInPictureInPictureMode) {
            activity.setPictureInPictureParams(pipParams(autoEnter = true))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            activity.setPictureInPictureParams(pipParams(autoEnter = ui.isPlaying))
        }
    }

    private fun pipParams(autoEnter: Boolean): PictureInPictureParams {
        val ratio = currentRatio().coerceIn(0.42f, 2.39f)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter && !activity.isFinishing)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            ui.hud = "Picture in picture needs Android 8 or newer"
            return
        }
        runCatching { activity.enterPictureInPictureMode(pipParams(autoEnter = false)) }
            .onFailure { ui.hud = "Picture in picture is not available on this device" }
    }

    fun onUserLeaveHint() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ui.isPlaying && !activity.isFinishing
        ) {
            runCatching { activity.enterPictureInPictureMode(pipParams(autoEnter = false)) }
        }
    }

    fun onPipChanged(isInPip: Boolean) {
        ui.inPip = isInPip
        ui.controlsVisible = false
        ui.panel = PlayerPanel.NONE
        if (!isInPip) {
            hideSystemBars()
            handler.postDelayed({ reassertImmersive() }, 250L)
        }
    }
}
