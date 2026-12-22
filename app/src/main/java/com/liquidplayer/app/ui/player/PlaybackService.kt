package com.liquidplayer.app.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.liquidplayer.app.LiquidApp

/**
 * Lightweight audio-only background playback.
 *
 * Started only when the "Audio-only background play" setting is on and the player leaves the
 * foreground. The service owns its own ExoPlayer (video track disabled) and exposes it through
 * a Media3 MediaSession, which gives the system notification with play/pause, seek and close.
 *
 * Progress is persisted into PlaybackStore every few seconds while the service runs and again
 * in onDestroy(), so the resume point survives the OS killing the app process in the background.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    companion object {
        private const val TAG = "PlaybackService"
        private const val EXTRA_URI = "lp_uri"
        private const val EXTRA_TITLE = "lp_title"
        private const val EXTRA_POS = "lp_pos"
        private const val ACTION_STOP = "com.liquidplayer.app.action.STOP_BG"
        private const val SAVE_INTERVAL_MS = 5000L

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
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.w(TAG, "startForegroundService failed", it) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, PlaybackService::class.java)) }
        }
    }

    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val persistTicker = object : Runnable {
        override fun run() {
            persistProgress()
            mainHandler.postDelayed(this, SAVE_INTERVAL_MS)
        }
    }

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
        if (intent?.action == ACTION_STOP) {
            runCatching { player?.pause() }
            persistProgress()
            stopSelf()
            return START_NOT_STICKY
        }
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
            mainHandler.removeCallbacks(persistTicker)
            mainHandler.postDelayed(persistTicker, SAVE_INTERVAL_MS)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * The app was swiped away from Recents. If nothing is playing, close the service cleanly.
     * If audio is still playing, let it continue (that is the point of background play).
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        persistProgress()
        if (p == null || !p.playWhenReady || p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) {
            runCatching { p?.pause() }
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    /** Writes uri + position into PlaybackStore so progress survives process death. */
    private fun persistProgress() {
        val p = player ?: return
        val uri = lastUri ?: return
        val pos = runCatching { p.currentPosition }.getOrDefault(lastPositionMs).coerceAtLeast(0L)
        lastPositionMs = pos
        val dur = runCatching { p.duration }.getOrDefault(0L).takeIf { it > 0L } ?: 0L
        if (pos <= 0L && dur <= 0L) return
        val app = application as? LiquidApp ?: return
        val prev = app.playback.entryFor(uri)
        runCatching {
            app.playback.save(
                uri = uri,
                positionMs = pos,
                durationMs = dur,
                speed = prev?.speed ?: 1f,
                aspect = prev?.aspect ?: "Fit",
                brightness = prev?.brightness ?: -1f,
                subDelaySec = prev?.subDelaySec ?: 0f,
                volumeBoostPct = prev?.volumeBoostPct ?: 100
            )
        }.onFailure { Log.w(TAG, "persistProgress failed", it) }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(persistTicker)
        lastPositionMs = runCatching { player?.currentPosition ?: lastPositionMs }.getOrDefault(lastPositionMs)
        persistProgress()
        runCatching { session?.release() }
        session = null
        runCatching { player?.release() }
        player = null
        isRunning = false
        if (instance === this) instance = null
        super.onDestroy()
    }
}
