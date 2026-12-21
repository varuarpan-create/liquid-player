package com.liquidplayer.app.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Lightweight audio-only background playback.
 *
 * Started only when the "Audio-only background play" setting is on and the player leaves the
 * foreground. The service owns its own ExoPlayer (video track disabled) and exposes it through
 * a Media3 MediaSession, which gives the system notification with play/pause, seek and close.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    companion object {
        private const val EXTRA_URI = "lp_uri"
        private const val EXTRA_TITLE = "lp_title"
        private const val EXTRA_POS = "lp_pos"
        private const val ACTION_STOP = "com.liquidplayer.app.action.STOP_BG"

        @Volatile var isRunning: Boolean = false
        @Volatile var lastPositionMs: Long = 0L
        @Volatile var lastUri: String? = null
        private var instance: PlaybackService? = null

        /** Live position of the background player, read on the main thread when returning. */
        fun currentPositionMs(): Long = runCatching { instance?.player?.currentPosition }.getOrNull()
            ?: lastPositionMs

        fun start(context: Context, uri: String, title: String, positionMs: Long) {
            val intent = Intent(context, PlaybackService::class.java)
                .putExtra(EXTRA_URI, uri)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_POS, positionMs)
            runCatching { context.startService(intent) }
                .onFailure { runCatching { context.startForegroundService(intent) } }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, PlaybackService::class.java)) }
        }
    }

    private var player: ExoPlayer? = null
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        instance = this
        val p = ExoPlayer.Builder(this)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true
                )
                val trackParams = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                    .build()
                trackSelectionParameters = trackParams
                repeatMode = Player.REPEAT_MODE_OFF
            }
        player = p
        session = MediaSession.Builder(this, p)
            .setId("liquidplayer_bg")
            .build().also { addSession(it) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val p = player
        val uri = intent?.getStringExtra(EXTRA_URI)
        if (p != null && !uri.isNullOrBlank()) {
            val title = intent.getStringExtra(EXTRA_TITLE) ?: "Liquid Player"
            val pos = intent.getLongExtra(EXTRA_POS, 0L).coerceAtLeast(0L)
            lastUri = uri
            lastPositionMs = pos
            val item = MediaItem.Builder()
                .setUri(Uri.parse(uri))
                .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                .build()
            p.setMediaItem(item)
            val params = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
            p.trackSelectionParameters = params
            p.prepare()
            if (pos > 0L) p.seekTo(pos)
            p.playWhenReady = true
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        lastPositionMs = runCatching { player?.currentPosition ?: lastPositionMs }.getOrDefault(lastPositionMs)
        runCatching { session?.release() }
        session = null
        runCatching { player?.release() }
        player = null
        isRunning = false
        if (instance === this) instance = null
        super.onDestroy()
    }
}
