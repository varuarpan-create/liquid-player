package com.liquidplayer.app

import android.app.Application
import com.liquidplayer.app.data.EnginePreferenceStore
import com.liquidplayer.app.data.PlaybackStore
import com.liquidplayer.app.data.SettingsStore
import com.liquidplayer.app.data.VaultStore
import com.liquidplayer.app.data.VideoRepository
import com.liquidplayer.app.ui.player.CodecSupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LiquidApp : Application() {

    lateinit var settings: SettingsStore
        private set
    lateinit var playback: PlaybackStore
        private set
    lateinit var videos: VideoRepository
        private set
    lateinit var vault: VaultStore
        private set
    lateinit var enginePrefs: EnginePreferenceStore
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        playback = PlaybackStore(this)
        videos = VideoRepository(this)
        vault = VaultStore(this)
        enginePrefs = EnginePreferenceStore(this)
        appScope.launch {
            // Warm the MediaCodec probe off the main thread so the player never has to block
            // its first frame on MediaCodecList (HEVC cold start).
            runCatching { CodecSupport.hevc() }
                .onFailure { android.util.Log.w("LiquidApp", "codec probe failed", it) }
            // A failing store read must never take the whole process down on launch.
            runCatching { settings.preload() }
                .onFailure { android.util.Log.e("LiquidApp", "settings preload failed", it) }
            runCatching { playback.preload() }
                .onFailure { android.util.Log.e("LiquidApp", "playback preload failed", it) }
            runCatching { vault.preload() }
                .onFailure { android.util.Log.e("LiquidApp", "vault preload failed", it) }
        }
    }
}
