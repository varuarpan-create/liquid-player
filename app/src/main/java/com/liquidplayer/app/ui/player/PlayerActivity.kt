package com.liquidplayer.app.ui.player

import android.app.PictureInPictureParams
import android.content.ContentValues
import android.graphics.Bitmap
import android.view.PixelCopy
import android.media.MediaScannerConnection
import android.provider.MediaStore
import android.os.Environment
import android.view.SurfaceView
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.media3.common.MimeTypes
import java.io.File
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import com.liquidplayer.app.LiquidApp
import com.liquidplayer.app.data.AppSettings
import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.ResumeMode
import com.liquidplayer.app.data.VideoItem
import com.liquidplayer.app.data.formatDuration
import com.liquidplayer.app.ui.theme.Accents
import com.liquidplayer.app.ui.theme.LiquidPlayerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

@UnstableApi
class PlayerActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_URIS = "extra_uris"
        private const val EXTRA_TITLES = "extra_titles"
        private const val EXTRA_FOLDERS = "extra_folders"
        private const val EXTRA_MIMES = "extra_mimes"
        private const val EXTRA_NAMES = "extra_names"
        private const val EXTRA_WIDTHS = "extra_widths"
        private const val EXTRA_HEIGHTS = "extra_heights"
        private const val EXTRA_START = "extra_start"
        private const val EXTRA_FROM_START = "extra_from_start"

        private const val CONTROLS_TIMEOUT_MS = 3000L
        private const val PROGRESS_SAVE_MS = 2000L
        /** Lowest window brightness we allow: full black would look like the player froze. */
        private const val MIN_BRIGHTNESS = 0.02f
        /** How long a live gesture readout stays on screen after the finger leaves. */
        private const val HUD_HOLD_MS = 600L

        /**
         * Hard startup budget. A file may not leave the user staring at a spinner forever:
         * after this long with no concrete engine progress the player escalates (ExoPlayer ->
         * software decoders -> LibVLC) and then surfaces an error card with real actions.
         */
        private const val LOAD_TIMEOUT_MS = 12000L
        private const val VLC_LOAD_TIMEOUT_MS = 15000L

        /**
         * First-frame budget for the ExoPlayer attempt, separate from the load timeout above.
         * The load timeout is cleared as soon as the player reaches READY, and READY only means
         * the audio track and the container opened: a video decoder that is being chosen, or one
         * that accepts the stream and then crawls, keeps the screen black past that point with no
         * error to react to. HEVC gets the short budget because on this class of device the
         * usual cause is a 10-bit stream pushed onto an 8-bit decoder or the platform software
         * decoder; every other codec keeps a longer one.
         */
        private const val HEVC_FIRST_FRAME_MS = 4500L
        private const val FIRST_FRAME_MS = 9000L

        /** "Playing but the clock stands still" guard (decoder stall, no error event). */
        private const val STALL_TIMEOUT_MS = 18000L
        /** How close the engine has to get to a requested resume point before it counts as landed. */
        private const val RESUME_TOLERANCE_MS = 2500L
        /** Longest a pending resume point may block progress saving before it is given up on. */
        private const val RESUME_GATE_MAX_MS = 30000L

        /**
         * A saved position may never jump this far backwards in one write, unless the user just
         * seeked there or pressed Restart. Guards against an engine that is still opening.
         */
        private const val BACKWARD_JUMP_GUARD_MS = 20000L
        /** How long a deliberate (user) seek keeps backward saves allowed. */
        private const val USER_SEEK_SAVE_WINDOW_MS = 6000L

        /** Containers Media3 usually refuses on Android; routed to the embedded LibVLC engine. */
        private val VLC_EXTENSIONS = setOf(
            "avi", "divx", "xvid", "wmv", "asf", "wm", "flv", "f4v",
            "mpg", "mpeg", "mpe", "m1v", "m2v", "vob", "ts", "mts", "m2ts", "tp", "trp",
            "ogv", "ogm", "ogg", "rm", "rmvb", "nsv", "amv", "mxf", "dv", "3g2", "wtv", "rec",
            // raw HEVC elementary streams: Media3 has no extractor for these
            "hevc", "h265", "265", "hvc", "hvc1", "hev1"
        )

        /** Extensions/mimes that mean "this file is (probably) H.265". */
        private val HEVC_EXTENSIONS = setOf("hevc", "h265", "265", "hvc", "hvc1", "hev1")

        private val VLC_MIME_TYPES = setOf(
            "video/x-msvideo", "video/avi", "video/msvideo", "video/x-ms-wmv", "video/ms-asf",
            "video/x-ms-asf", "video/x-flv", "video/mp2t", "video/mpeg", "video/x-mpeg",
            "video/mpeg2", "video/x-mpeg2", "video/dvd", "video/x-ogm", "video/ogg",
            "application/ogg", "video/x-divx", "video/x-realvideo", "application/x-mpegurl"
        )

        fun launch(context: Context, videos: List<VideoItem>, index: Int, forceStart: Boolean = false) {
            if (videos.isEmpty()) return
            val safeIndex = index.coerceIn(0, videos.lastIndex)
            val intent = Intent(context, PlayerActivity::class.java)
                .putStringArrayListExtra(EXTRA_URIS, ArrayList(videos.map { it.uri.toString() }))
                .putStringArrayListExtra(EXTRA_TITLES, ArrayList(videos.map { it.title }))
                .putStringArrayListExtra(EXTRA_FOLDERS, ArrayList(videos.map { it.folderName }))
                .putStringArrayListExtra(EXTRA_MIMES, ArrayList(videos.map { it.mimeType }))
                .putStringArrayListExtra(EXTRA_NAMES, ArrayList(videos.map { it.displayName }))
                .putIntegerArrayListExtra(EXTRA_WIDTHS, ArrayList(videos.map { it.width }))
                .putIntegerArrayListExtra(EXTRA_HEIGHTS, ArrayList(videos.map { it.height }))
                .putExtra(EXTRA_START, safeIndex)
                .putExtra(EXTRA_FROM_START, forceStart)
            if (context !is ComponentActivity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }

        /**
         * Plays a single uri that did not come from MediaStore (storage access framework pick,
         * "open with" from Files/Gallery, share sheet). No title/thumbnail metadata exists, so
         * the file name in the uri is used.
         */
        fun launchUri(context: Context, uri: Uri, mime: String?) {
            val name = runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
            val intent = Intent(context, PlayerActivity::class.java)
                .putStringArrayListExtra(EXTRA_URIS, arrayListOf(uri.toString()))
                .putStringArrayListExtra(EXTRA_TITLES, arrayListOf(name.substringBeforeLast('.')))
                .putStringArrayListExtra(EXTRA_FOLDERS, arrayListOf("Opened file"))
                .putStringArrayListExtra(EXTRA_MIMES, arrayListOf(mime ?: ""))
                .putStringArrayListExtra(EXTRA_NAMES, arrayListOf(name))
                .putIntegerArrayListExtra(EXTRA_WIDTHS, arrayListOf(0))
                .putIntegerArrayListExtra(EXTRA_HEIGHTS, arrayListOf(0))
                .putExtra(EXTRA_START, 0)
            if (context !is ComponentActivity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }

    }

    private val app: LiquidApp by lazy { application as LiquidApp }

    private lateinit var player: ExoPlayer
    private var playerView: PlayerView? = null
    private var vlc: VlcEngine? = null
    private var vlcActive by mutableStateOf(false)

    /** Per-file escalation memory so an automatic repair is tried at most once per stage. */
    private var swTriedFor: Int = -1
    private var vlcSwTriedFor: Int = -1

    private val resumeCtl = ResumeController()
    private val audioEffects: AudioEffects by lazy { AudioEffects(this) }
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Engine routing + watchdog bookkeeping (see PlaybackEngineCoordinator). */
    private val engineCoordinator: PlaybackEngineCoordinator by lazy {
        PlaybackEngineCoordinator(mainHandler, object : PlaybackEngineCoordinator.Callbacks {
            override fun onLoadTimeout(index: Int, elapsedMs: Long) = onLoadTimeout()
            override fun onFirstFrameTimeout(index: Int, elapsedMs: Long) = onFirstFrameTimeout()
            override fun onVideoWatchdog(index: Int) = handleVideoWatchdog(index)
            override fun onStallDetected(index: Int, positionMs: Long) = handleStallDetected(positionMs)
            override fun onSleepTick() = updateSleepTimer()
        })
    }

    /** External subtitle + sync offset state. */
    private var externalSubtitleUri: Uri? = null
    private var subtitleDelaySec: Float = 0f

    /** Sleep timer / A-B repeat state. */
    private var sleepEndAt: Long = 0L
    private var sleepEndOfVideo: Boolean = false
    private var abA: Long? = null
    private var abB: Long? = null
    private var abLoop: Boolean = false
    private val sleepTicker = object : Runnable {
        override fun run() {
            updateSleepTimer()
            if (sleepEndAt > 0L || sleepEndOfVideo) mainHandler.postDelayed(this, 1000L)
        }
    }

    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            applyExternalSubtitle(uri)
        }
    }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) captureFrame() else {
            ui.hud = "Storage permission is needed to save screenshots"
            ui.hudUntil = System.currentTimeMillis() + 2200
        }
    }

    private var uris: List<String> = emptyList()
    private var titles: List<String> = emptyList()
    private var folders: List<String> = emptyList()
    private var mimes: List<String> = emptyList()
    private var names: List<String> = emptyList()
    private var widths: List<Int> = emptyList()
    private var heights: List<Int> = emptyList()

    /** What this phone advertises for HEVC; drives engine routing and error text. */
    private val hevcSupport by lazy { CodecSupport.hevc() }


    /** Wrapper so a null probe result (profile not exposed) can also be cached. */
    private data class HevcProbe(val info: CodecSupport.HevcFileInfo?)

    /**
     * HEVC profile of each file, read once from the container header on IO and cached. A null
     * value is cached too (profile not exposed), so a file is never probed twice. Concurrent
     * because the probe runs on IO while routeToVlc reads the cache on the main thread.
     */
    private val hevcFileCache = ConcurrentHashMap<String, HevcProbe>()

    /** Guards an async pre-start probe: a newer playIndex/onNewIntent cancels the old one. */
    private var startGeneration = 0

    private val ui = PlayerUiState()
    private var resumedFor: String? = null

    /**
     * Saved position waiting for ExoPlayer to reach READY with a real duration. Seeking before
     * that is lost or applied against a provisional duration, which restarted resumed files.
     */
    private var pendingReadySeekMs = 0L
    private var saveJobStarted = false
    private var lastSavedAt = 0L
    private var userAspectOverride = false
    private var startFromZero = false

    /**
     * True once the user has dragged the brightness gesture (or a saved per-video override was
     * restored). Only then is the window level worth persisting: otherwise the player is simply
     * following the system brightness and saving a snapshot of it would fight the system slider.
     */
    private var brightnessUserSet = false

    private val audioManager: AudioManager by lazy { getSystemService(AudioManager::class.java) }

    /**
     * Takes a file that came from outside the library ("open with", share sheet, file manager)
     * and turns it into a one item queue. Needed because this app's own list always fills the
     * EXTRA_* arrays; an external uri arrives in intent.data instead.
     */
    private fun adoptExternalIntent(source: Intent?): Boolean {
        val intent = source ?: return false
        val uri: Uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> androidx.core.content.IntentCompat
                .getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        } ?: return false
        val mime = intent.type?.substringBefore(';')?.takeIf { it.startsWith("video/") || it.contains("matroska") } ?: ""
        val name = runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
        uris = listOf(uri.toString())
        titles = listOf(name.substringBeforeLast('.'))
        folders = listOf("Opened file")
        mimes = listOf(mime)
        names = listOf(name)
        widths = listOf(0)
        heights = listOf(0)
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!adoptExternalIntent(intent)) return
        startFromZero = true
        swTriedFor = -1
        engineCoordinator.resetTriedFlags()
        engineCoordinator.forceVlcIndex = -1
        engineCoordinator.resetForItem()
        ui.index = 0
        ui.total = 1
        ui.error = null
        bindQueue(0)
        startPlaybackAt(0)
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uris = intent.getStringArrayListExtra(EXTRA_URIS) ?: emptyList()
        titles = intent.getStringArrayListExtra(EXTRA_TITLES) ?: emptyList()
        folders = intent.getStringArrayListExtra(EXTRA_FOLDERS) ?: emptyList()
        mimes = intent.getStringArrayListExtra(EXTRA_MIMES) ?: emptyList()
        names = intent.getStringArrayListExtra(EXTRA_NAMES) ?: emptyList()
        widths = intent.getIntegerArrayListExtra(EXTRA_WIDTHS) ?: emptyList()
        heights = intent.getIntegerArrayListExtra(EXTRA_HEIGHTS) ?: emptyList()
        if (uris.isEmpty()) adoptExternalIntent(intent)
        if (uris.isEmpty()) {
            finish()
            return
        }
        val start = intent.getIntExtra(EXTRA_START, 0).coerceIn(0, uris.lastIndex)
        startFromZero = intent.getBooleanExtra(EXTRA_FROM_START, false)

        val initialSettings = app.settings.state.value
        if (!initialSettings.audioOnlyBackground) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Immersive playback: the picture is the only thing on screen. The window is laid out
        // edge to edge and both system bars are hidden (status bar with clock/signal/battery,
        // and the gesture/navigation bar), so no bar is drawn over the video. This is a
        // per-window setting, so the library screens and every other app keep their bars.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        hideSystemBars()

        ui.index = start
        ui.total = uris.size
        buildPlayer()
        ui.engineLabel = exoLabel()
        val settings = app.settings.state.value
        ui.aspect = settings.defaultAspect
        ui.brightness = currentScreenBrightness()
        ui.volume = currentVolume()
        ui.subtitlesEnabled = settings.subtitlesEnabled
        ui.subtitleSizeIndex = settings.subtitleSizeIndex
        ui.eqLevels = AudioEffects.PRESET_LEVELS.getValue("Normal").toList()
        ui.hideAt = System.currentTimeMillis() + CONTROLS_TIMEOUT_MS
        bindQueue(start)
        startPlaybackAt(start)

        setContent {
            val settings by app.settings.state.collectAsStateWithLifecycle()
            LiquidPlayerTheme(accent = Accents[settings.accentIndex.coerceIn(0, Accents.lastIndex)]) {
                PlayerScreen(
                    ui = ui,
                    settings = settings,
                    surface = if (vlcActive) vlc?.surface else playerView,
                    actions = actions(),
                    onBack = { finishPlayer() }
                )
                ResumeDialogHost()
            }
        }

        startProgressLoop()
    }

    // ---------------------------------------------------------------- engine

    private fun buildPlayer() {
        buildPlayer(softwareFirst = true)
        ui.engineLabel = exoLabel()
        // LibVLC is created lazily only when the engine routing actually picks it, so a normal
        // ExoPlayer file does not pay LibVLC native startup on the main thread.
    }

    /** Every ExoPlayer instance is software-first now. */
    private fun exoLabel(): String = "ExoPlayer · SW"

    /**
     * Builds (or rebuilds) the ExoPlayer instance with software decoders always first.
     * Platform software decoders (c2.android.* / omx.google.*) sit in front of the hardware
     * ones; hardware stays at the end of the list only as a last resort for a codec that has
     * no software decoder on the device.
     */
    private fun buildPlayer(softwareFirst: Boolean) {
        val settings = app.settings.state.value
        val renderers = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
        val ordered = MediaCodecSelector { mime, secure, tunnel ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel)
            val software = all.filter { isSoftwareCodec(it.name) }
            val hardware = all.filterNot { isSoftwareCodec(it.name) }
            val merged = software + hardware
            if (merged.isEmpty()) all else merged
        }
        renderers.setMediaCodecSelector(ordered)

        player = ExoPlayer.Builder(this, renderers).build().apply {
            setHandleAudioBecomingNoisy(true)
            setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            repeatMode = if (settings.loopSingle) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            addListener(playerListener)
        }

        val view = playerView ?: (layoutInflater.inflate(com.liquidplayer.app.R.layout.player_surface, null) as PlayerView).also {
            it.useController = false
            it.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            playerView = it
        }
        if (!vlcActive) view.player = player
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            ui.isPlaying = playing
            if (playing) {
                clearLoadWatch()
                ui.isBuffering = false
            }
            if (!playing) saveProgress()
            updatePipParams()
        }

        override fun onPlaybackStateChanged(state: Int) {
            ui.isBuffering = state == Player.STATE_BUFFERING
            when (state) {
                Player.STATE_READY -> {
                    clearLoadWatch()
                    ui.duration = player.duration.coerceAtLeast(0L)
                    // Seek only now: the media and its duration are ready.
                    applyPendingExoSeek()
                    maybeOfferResume()
                    applySubtitleStyle()
                    refreshTracks()
                }
                Player.STATE_ENDED -> {
                    ui.ended = true
                    ui.controlsVisible = true
                    val uri = uris.getOrNull(ui.index)
                    if (uri != null) {
                        val dur = player.duration.coerceAtLeast(ui.duration)
                        app.playback.save(uri, dur, dur, ui.speed, ui.aspect, savedBrightness(), finished = true)
                    }
                    if (abLoop && abA != null && abB != null) {
                        seekNow(abA!!)
                        player.playWhenReady = true
                    } else if (sleepEndOfVideo) {
                        clearSleepTimerState()
                        ui.hud = "Sleep timer ended"
                        ui.hudUntil = System.currentTimeMillis() + 2000
                    } else if (app.settings.state.value.autoplayNext && ui.index < uris.lastIndex) {
                        playIndex(ui.index + 1, keepAwake = true)
                    }
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            ui.index = player.currentMediaItemIndex.coerceIn(0, uris.lastIndex)
            ui.title = titles.getOrElse(ui.index) { "Video" }
            ui.folder = folders.getOrElse(ui.index) { "" }
            ui.ended = false
            applySavedStateForCurrent()
        }

        override fun onTracksChanged(tracks: Tracks) {
            refreshTracks()
        }

        override fun onPlayerError(error: PlaybackException) {
            ui.isBuffering = false
            ui.controlsVisible = true
            clearLoadWatch()
            if (!vlcActive && isDecodeFailure(error) && autoRepair(error)) return
            ui.error = describeError(error)
            ui.canTryVlc = !vlcActive
            ui.canSoftware = false
        }

        override fun onRenderedFirstFrame() {
            if (vlcActive) return
            val first = engineCoordinator.markFirstFrameSeen()
            if (first) {
                val took = if (engineCoordinator.loadStartedAt > 0L) System.currentTimeMillis() - engineCoordinator.loadStartedAt else 0L
                android.util.Log.i(
                    "PlayerActivity",
                    "first frame rendered in ${took}ms hevc=${isHevc(ui.index)} pos=${player.currentPosition} " +
                        "file=${names.getOrElse(ui.index) { uris.getOrElse(ui.index) { "" } }}"
                )
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            audioEffects.attach(audioSessionId)
            audioEffects.setBoostPercent(ui.boostPercent)
            audioEffects.setPreset(ui.eqPreset)
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) engineCoordinator.markVideoOutputSeen()
            ui.videoRatio = if (videoSize.width > 0 && videoSize.height > 0) {
                videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            } else 0f
            updatePipParams()
        }
    }

    /**
     * Some devices accept an HEVC track, report no error, play the audio and show nothing:
     * the decoder is chosen, then never delivers a frame. No PlaybackException is raised, so
     * autoRepair() never runs and the user just sees a black video. Watch for "READY and
     * playing but ExoPlayer never reported a video size" once per file and hand it to LibVLC.
     */
    private fun armVideoWatchdog(index: Int, attempt: Int = 0) {
        engineCoordinator.armVideoWatchdog(index, attempt)
    }

    private fun handleVideoWatchdog(index: Int) {
        if (vlcActive || ui.index != index || engineCoordinator.hasVideoOutput()) return
        if (!::player.isInitialized) return
        if (player.playbackState != Player.STATE_READY) {
            mainHandler.postDelayed({ armVideoWatchdog(index) }, 2600L)
            return
        }
        if (player.videoSize.width > 0 && player.videoSize.height > 0) {
            engineCoordinator.markVideoOutputSeen()
            return
        }
        if (engineCoordinator.silentFailureTriedFor == index) return
        val position = if (resumeCtl.pendingTarget > 0L) resumeCtl.pendingTarget else player.currentPosition.coerceAtLeast(0L)
        handOffToVlc(index, position, "No picture from this codec · trying VLC engine")
    }

    // ------------------------------------------------------- first frame guard

    /**
     * Bounded first-frame guard for the ExoPlayer attempt.
     *
     * ExoPlayer only raises an error when a decoder actually fails. A decoder that is being
     * picked, or one that accepts an HEVC stream it cannot keep up with, produces neither a
     * frame nor an error: READY is reached (audio + container), the load watchdog is cleared,
     * and the user watches a black screen. This is the case that used to run until the user
     * gave up. It hands the same file, at the same position, to the LibVLC engine instead.
     *
     * The LibVLC engine brings its own ffmpeg decoders, so this is a bounded budget on the
     * ExoPlayer attempt, not a claim that every file starts faster.
     */
    private fun onFirstFrameTimeout() {
        if (vlcActive) return
        val index = ui.index
        if (index !in uris.indices) return
        if (engineCoordinator.hasVideoOutput()) return
        if (ui.error != null || ui.resumeEntry != null) return
        if (!::player.isInitialized) return
        if (engineCoordinator.firstFrameTriedFor == index) return
        // The user paused while the first frame was still coming: switching engines under a
        // paused video would be a surprise, so keep the file where it is and check again later.
        if (!player.playWhenReady && resumeCtl.pendingTarget <= 0L) {
            android.util.Log.i("PlayerActivity", "first-frame guard deferred: player is paused")
            mainHandler.postDelayed({ onFirstFrameTimeout() }, 3000L)
            return
        }
        val at = if (resumeCtl.pendingTarget > 0L) resumeCtl.pendingTarget else player.currentPosition.coerceAtLeast(0L)
        val elapsed = System.currentTimeMillis() - engineCoordinator.loadStartedAt
        val info = hevcFileInfo(index)
        android.util.Log.w(
            "PlayerActivity",
            "no first frame after ${elapsed}ms state=${player.playbackState} playing=${player.isPlaying} " +
                "hevc=${isHevc(index)} track=${info?.summary() ?: "-"} pos=$at " +
                "file=${names.getOrElse(index) { uris.getOrElse(index) { "" } }}"
        )
        val seconds = String.format(java.util.Locale.US, "%.1f", elapsed / 1000.0)
        val reason = when {
            isHevc(index) && info?.isTenBit == true -> "10-bit HEVC · VLC engine"
            isHevc(index) -> "HEVC: no picture in ${seconds}s · VLC engine"
            else -> "No picture in ${seconds}s · VLC engine"
        }
        handOffToVlc(index, at, reason, elapsed)
    }

    /**
     * Moves the file that is currently open on ExoPlayer to the LibVLC engine and keeps the
     * session as the user left it: same file, same position, same paused/playing state. The
     * resume question is deliberately not asked again here, it was answered when the file
     * opened (and asking again would park the file at 0 behind a dialog).
     */
    private fun handOffToVlc(index: Int, atMs: Long, reason: String, elapsedMs: Long = 0L): Boolean {
        if (vlcActive) return false
        val uriKey = uris.getOrNull(index) ?: return false
        val engine = ensureVlc() ?: return false
        val wasPlaying = if (::player.isInitialized) player.playWhenReady else true
        val target = atMs.coerceAtLeast(0L)
        val entry = app.playback.entryFor(uriKey)
        engineCoordinator.firstFrameTriedFor = index
        engineCoordinator.silentFailureTriedFor = index
        engineCoordinator.vlcTriedFor = index
        engineCoordinator.forceVlcIndex = index
        engineCoordinator.resetForItem()
        ui.error = null
        ui.resumeEntry = null
        ui.hud = reason
        ui.hudUntil = System.currentTimeMillis() + 2600
        if (!applyEngineFor(index)) return false
        if (target > 0L) {
            resumedFor = uriKey
            resumeCtl.arm(target)
            resumeCtl.allowBackwardSave()
        }
        ui.isBuffering = true
        engine.load(
            Uri.parse(uriKey),
            target,
            ui.speed,
            // Allow LibVLC hardware decoding first; VlcEngine falls back once to software.
            false,
            ui.subtitlesEnabled,
            wasPlaying,
            trustedDurMs = entry?.durationMs ?: 0L,
            externalSubtitle = externalSubtitleUri,
            subtitleDelaySec = subtitleDelaySec
        )
        engine.setAspect(ui.aspect)
        ui.engineLabel = if (engine.softwareDecoding) "LibVLC · SW" else "LibVLC"
        beginLoadWatch(index, ui.engineLabel ?: "LibVLC")
        if (entry != null && ui.duration <= 0L) ui.duration = entry.durationMs
        android.util.Log.i(
            "PlayerActivity",
            "handed to LibVLC at ${target}ms autoplay=$wasPlaying after ${elapsedMs}ms reason=$reason " +
                "file=${names.getOrElse(index) { uriKey }}"
        )
        return true
    }

    // --------------------------------------------------------- startup watchdog

    /**
     * Arms the bounded startup watchdog for one load attempt. Every path that asks an engine
     * to open a file goes through here, so no code path can leave the spinner spinning with
     * no way out. Cleared by [clearLoadWatch] the moment the engine shows real progress.
     */
    private fun beginLoadWatch(index: Int, engine: String) {
        engineCoordinator.beginLoadWatch(index, engine, isHevc(index))
        ui.isBuffering = true
        ui.loadStage = "Starting $engine"
        ui.loadSince = System.currentTimeMillis()
        ui.hudUntil = 0L
    }

    private fun clearLoadWatch() {
        engineCoordinator.clearLoadWatch()
        ui.loadStage = null
        ui.loadSince = 0L
    }

    /** True once the active engine has actually produced something (ready, playing, picture). */
    private fun engineHasOutput(): Boolean {
        if (vlcActive) {
            val engine = vlc ?: return false
            return engine.isPlayingNow() || engine.positionMs() > 0L || engine.lengthMs() > 0L
        }
        if (!::player.isInitialized) return false
        if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) return true
        return player.isPlaying
    }

    /**
     * Startup budget exhausted. Order of escalation:
     *  1. still on ExoPlayer  -> hand the file to the built-in LibVLC engine,
     *  2. ExoPlayer, decoder not yet software -> rebuild with software decoders first,
     *  3. nothing worked -> real error card (Retry / Try VLC / Software / Open externally / Close).
     * The spinner is always turned off here, whatever happens next.
     */
    private fun onLoadTimeout() {
        val index = engineCoordinator.loadWatchIndex
        if (index !in uris.indices) return
        if (ui.error != null || ui.resumeEntry != null) return
        if (engineHasOutput()) {
            clearLoadWatch()
            return
        }
        android.util.Log.w(
            "PlayerActivity",
            "load timeout after ${System.currentTimeMillis() - ui.loadSince}ms " +
                "engine=${engineCoordinator.loadWatchEngine} vlc=$vlcActive state=${if (::player.isInitialized) player.playbackState else -1} " +
                "file=${names.getOrElse(index) { uris[index] }}"
        )
        ui.isBuffering = false
        ui.controlsVisible = true
        clearLoadWatch()

        val seconds = if (vlcActive) VLC_LOAD_TIMEOUT_MS / 1000 else LOAD_TIMEOUT_MS / 1000
        val name = names.getOrElse(index) { uris.getOrElse(index) { "this file" } }

        // LibVLC already runs software decoding, and ExoPlayer is built software-first, so the
        // only remaining step is one handoff from ExoPlayer to LibVLC.
        if (!vlcActive) {
            val at = if (resumeCtl.pendingTarget > 0L) resumeCtl.pendingTarget
                else if (::player.isInitialized) player.currentPosition.coerceAtLeast(0L) else 0L
            if (handOffToVlc(index, at, "Nothing after ${seconds}s · trying the VLC engine", elapsedMs = seconds * 1000L)) return
        }

        val engineName = if (vlcActive) "LibVLC" else "ExoPlayer"
        ui.error = buildString {
            append("$engineName could not start this file within $seconds seconds")
            if (isHevc(index)) append(" (HEVC)")
            append(". The engine never reported a first frame, which usually means the codec")
            append(" stalls this device's decoder or the file cannot be read where it is stored.")
            append("\n\nFile: $name")
            append("\nEngine: $engineName")
            val mime = mimes.getOrElse(index) { "" }
            if (mime.isNotBlank()) append(" · $mime")
            if (isHevc(index)) append("\n" + hevcDiagnosis())
            append("\nTry another engine below, or open the file in another player to check it is not damaged.")
        }
        ui.canTryVlc = !vlcActive
        ui.canSoftware = false
    }

    /** Playing but the position is not moving: same escalation, without waiting for an error. */
    private fun trackStall(position: Long) {
        engineCoordinator.trackStall(ui.isPlaying, ui.resumeEntry != null, position)
    }

    private fun handleStallDetected(position: Long) {
        val index = ui.index
        android.util.Log.w("PlayerActivity", "playback stalled at ${position}ms on $index (vlc=$vlcActive)")
        if (!vlcActive && engineCoordinator.vlcTriedFor != index) {
            if (handOffToVlc(index, position, "Playback stalled · trying the VLC engine")) return
        }
        ui.isBuffering = false
        ui.controlsVisible = true
        ui.error = "Playback stopped advancing at ${formatDuration(position)}. " +
            "The decoder accepted the file but stopped delivering frames, which on this device " +
            "usually means the codec profile is beyond what it can decode in real time. " +
            "Try the VLC engine or open the file in another player."
        ui.canTryVlc = !vlcActive
        ui.canSoftware = false
    }

    /**
     * Cheap pre-flight read check. A content:// uri whose grant is gone (file re-picked from
     * another app, SD card removed, permission revoked) fails deep inside the engine and used
     * to leave the spinner up; fail fast with a message the user can act on instead.
     */
    private fun accessError(uriKey: String): String? {
        val uri = Uri.parse(uriKey)
        return when (uri.scheme?.lowercase()) {
            "content" -> {
                val ok = runCatching {
                    contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
                }.getOrDefault(false)
                if (ok) null else "The app cannot read this file any more. The storage permission " +
                    "was revoked or the file was moved. Pick it again from the gallery, or grant " +
                    "video access in Android Settings > Apps > XPlayer > Permissions."
            }
            "file" -> {
                val path = uri.path ?: return null
                if (java.io.File(path).canRead()) null else "This file is not readable by the app " +
                    "(it was moved, deleted, or sits in a folder Android no longer allows access to)."
            }
            else -> null
        }
    }

    // ------------------------------------------------------- automatic repair

    private fun isDecodeFailure(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> true
        // Media3 reports "no compatible decoder" as unspecified on several devices.
        PlaybackException.ERROR_CODE_UNSPECIFIED -> error.cause != null
        else -> false
    }

    /**
     * Tries to fix a broken file without the user touching Settings: ExoPlayer already runs
     * software decoding, so the only repair left is handing the file to the embedded LibVLC
     * engine (also software decoding). Returns true when a repair was started.
     */
    private fun autoRepair(error: PlaybackException): Boolean {
        val index = ui.index
        if (engineCoordinator.vlcTriedFor != index) {
            engineCoordinator.vlcTriedFor = index
            val at = if (resumeCtl.pendingTarget > 0L) resumeCtl.pendingTarget
                else if (::player.isInitialized) player.currentPosition.coerceAtLeast(0L) else 0L
            if (handOffToVlc(index, at, "Switching to VLC engine")) return true
        }
        return false
    }

    /**
     * Restarts the current file in the same position with a freshly built ExoPlayer.
     * Deferred to the next main-loop turn because it is normally called from inside
     * ExoPlayer's own error callback, and releasing a player from its listener is unsafe.
     */
    private fun rebuildPlayer(softwareFirst: Boolean) {
        mainHandler.post { rebuildPlayerNow(softwareFirst) }
    }

    private fun rebuildPlayerNow(softwareFirst: Boolean) {
        val index = ui.index.coerceIn(0, uris.lastIndex)
        val position = maxOf(
            if (::player.isInitialized) player.currentPosition.coerceAtLeast(0L) else 0L,
            resumeCtl.pendingTarget
        )
        ui.error = null
        ui.isBuffering = true
        playerView?.player = null
        runCatching { if (::player.isInitialized) player.release() }
        buildPlayer(softwareFirst)
        val view = playerView
        if (view != null && !vlcActive) view.player = player
        bindQueue(index)
        applyAspect(ui.aspect)
        player.prepare()
        // Decoupled from prepare(): the position is applied in STATE_READY, once the media and
        // its real duration exist. Seeking before that was dropped or clamped.
        if (position > 0L) {
            pendingReadySeekMs = position
            resumeCtl.arm(position)
            player.playWhenReady = false
        } else {
            pendingReadySeekMs = 0L
            player.playWhenReady = true
        }
        ui.engineLabel = exoLabel()
        armVideoWatchdog(index)
        beginLoadWatch(index, ui.engineLabel)
    }

    // ------------------------------------------------------- engine routing

    /** True when the file at [index] looks like H.265 from its mime type or extension. */
    private fun isHevc(index: Int): Boolean {
        val mime = mimes.getOrElse(index) { "" }.lowercase().substringBefore(';')
        if (mime == CodecSupport.MIME_HEVC || mime == "video/x-h265" || mime == "video/h265") return true
        val name = names.getOrElse(index) { uris.getOrElse(index) { "" } }
        val ext = name.substringAfterLast('.', "").lowercase().substringBefore('?')
        return ext in HEVC_EXTENSIONS
    }

    /**
     * HEVC profile of this file from the cache. Cache-only on the main thread; the real header
     * probe runs on IO in [probeHevcFile] so opening a file never waits on MediaExtractor.
     */
    private fun hevcFileInfo(index: Int): CodecSupport.HevcFileInfo? {
        val uriKey = uris.getOrNull(index) ?: return null
        return hevcFileCache[uriKey]?.info
    }

    /** Runs on an IO thread. Stores null too so a file is never probed twice. */
    private fun probeHevcFile(index: Int): CodecSupport.HevcFileInfo? {
        val uriKey = uris.getOrNull(index) ?: return null
        hevcFileCache[uriKey]?.let { return it.info }
        val info = runCatching { CodecSupport.probeHevcFile(this, Uri.parse(uriKey)) }.getOrNull()
        val existing = hevcFileCache.putIfAbsent(uriKey, HevcProbe(info))
        val result = existing?.info ?: info
        android.util.Log.i(
            "PlayerActivity",
            "HEVC header probe ${names.getOrElse(index) { uriKey }}: ${result?.summary() ?: "profile not exposed"}"
        )
        return result
    }

    /**
     * Main-thread-safe routing check. It uses only cached capabilities (warmed on IO by
     * LiquidApp and the pre-start probe), so the engine is picked once, before any prepare().
     */
    private fun routeToVlc(index: Int): Boolean {
        val name = names.getOrElse(index) { uris.getOrElse(index) { "" } }
        val mime = mimes.getOrElse(index) { "" }.lowercase()
        // HEVC and every other codec stay on ExoPlayer's software-first renderer; LibVLC is
        // only picked for containers ExoPlayer cannot open, so startup needs no codec probe.
        return engineCoordinator.routeToVlc(index, name, mime, VLC_EXTENSIONS, VLC_MIME_TYPES)
    }

    private fun ensureVlc(): VlcEngine? {
        vlc?.let { return it }
        val engine = runCatching { VlcEngine(this) }.getOrElse { error ->
            android.util.Log.e("PlayerActivity", "LibVLC engine init failed", error)
            ui.hud = "LibVLC engine could not start on this device"
            ui.hudUntil = System.currentTimeMillis() + 2400
            return null
        }
        engine.onStateChanged = {
            val playing = engine.isPlayingNow()
            ui.isPlaying = playing
            if (playing) {
                ui.isBuffering = false
                clearLoadWatch()
            }
            if (!playing && engine.lengthMs() > 0L) clearLoadWatch()
            if (vlcActive) {
                ui.engineLabel = if (engine.softwareDecoding) "LibVLC · SW" else "LibVLC"
            }
            val length = engine.lengthMs()
            if (length > 0L) ui.duration = length
            if (!playing) saveProgress()
            updatePipParams()
        }
        engine.onTracksChanged = { refreshTracks() }
        engine.onEnded = {
            ui.ended = true
            ui.controlsVisible = true
            val uri = uris.getOrNull(ui.index)
            if (uri != null) {
                val dur = engine.lengthMs().takeIf { it > 0L } ?: ui.duration
                app.playback.save(uri, dur, dur, ui.speed, ui.aspect, savedBrightness(), finished = true)
            }
            if (abLoop && abA != null && abB != null) {
                seekNow(abA!!)
                vlc?.play()
            } else if (sleepEndOfVideo) {
                clearSleepTimerState()
                ui.hud = "Sleep timer ended"
                ui.hudUntil = System.currentTimeMillis() + 2000
            } else if (app.settings.state.value.autoplayNext && ui.index < uris.lastIndex) {
                playIndex(ui.index + 1, keepAwake = true)
            }
        }
        engine.onError = { message ->
            ui.error = message
            ui.canTryVlc = false
            ui.canSoftware = false
            ui.isBuffering = false
            ui.controlsVisible = true
            clearLoadWatch()
        }
        vlc = engine
        return engine
    }

    /**
     * Points the UI at the right engine before a file is loaded.
     * Returns true when the LibVLC engine is active and ready to receive the file.
     */
    private fun applyEngineFor(index: Int): Boolean {
        val useVlc = routeToVlc(index)
        if (useVlc) {
            val engine = ensureVlc()
            if (engine == null) {
                // LibVLC is unusable here; stay on ExoPlayer instead of showing a black screen.
                engineCoordinator.forceVlcIndex = -1
                if (vlcActive) {
                    vlcActive = false
                    playerView?.player = player
                }
                ui.engineLabel = exoLabel()
                return false
            }
            if (!vlcActive) {
                if (::player.isInitialized) player.pause()
                playerView?.player = null
            }
            vlcActive = true
            pendingReadySeekMs = 0L
            ui.engineLabel = if (engine.softwareDecoding) "LibVLC · SW" else "LibVLC"
        } else {
            if (vlcActive) {
                vlc?.stop()
                vlcActive = false
                if (::player.isInitialized) playerView?.player = player
            }
            // Label follows the ExoPlayer instance that is really built (SW only if softwareFirst).
            ui.engineLabel = exoLabel()
        }
        return vlcActive
    }

    // ------------------------------------------------------- engine accessors

    private fun positionNow(): Long = when {
        vlcActive -> vlc?.positionMs() ?: 0L
        ::player.isInitialized -> player.currentPosition.coerceAtLeast(0L)
        else -> 0L
    }

    private fun durationNow(): Long = when {
        vlcActive -> vlc?.lengthMs()?.takeIf { it > 0L } ?: ui.duration
        ::player.isInitialized -> player.duration.takeIf { it > 0L } ?: ui.duration
        else -> ui.duration
    }

    private fun playingNow(): Boolean = if (vlcActive) vlc?.isPlayingNow() ?: false else ::player.isInitialized && player.isPlaying

    /**
     * Longest duration we can trust for the current file: the live engine value, but never
     * smaller than the duration the saved entry carries. For fragmented MP4 libvlc reports a
     * short provisional length first, and clamping a user seek (or a resume) to that pulled
     * playback backwards.
     */
    private fun trustedDurationNow(): Long {
        val saved = uris.getOrNull(ui.index)?.let { app.playback.entryFor(it)?.durationMs } ?: 0L
        return maxOf(durationNow(), saved)
    }

    private fun seekNow(ms: Long) {
        resumeCtl.allowBackwardSave()
        val max = trustedDurationNow()
        val target = if (max > 0L) ms.coerceIn(0L, max) else ms.coerceAtLeast(0L)
        if (vlcActive) vlc?.seekTo(target) else if (::player.isInitialized) player.seekTo(target)
        ui.position = target
    }

    private fun speedNow(value: Float) {
        val v = value.coerceIn(0.25f, 4f)
        if (vlcActive) vlc?.setSpeed(v) else if (::player.isInitialized) player.setPlaybackSpeed(v)
    }

    private fun startVlc(uriKey: String, entry: PlaybackEntry?, s: AppSettings) {
        val engine = vlc ?: return
        val decision = PlayerController.decideResume(entry, s.resumeMode, startFromZero)
        val startMs = decision.startMs
        val autoplay = decision.autoplay
        when (decision.action) {
            ResumeAction.RESUME -> {
                resumedFor = uriKey
                resumeCtl.arm(decision.startMs)
            }
            ResumeAction.ASK -> {
                ui.resumeEntry = entry
                // Park on the resume point while the dialog is up: the file opens at a real
                // position instead of 0, so a background save can never overwrite it with 0.
                resumeCtl.arm(decision.startMs)
            }
            ResumeAction.START -> Unit
        }
        ui.isBuffering = true
        engine.load(
            Uri.parse(uriKey),
            startMs,
            ui.speed,
            // Allow LibVLC hardware decoding first; VlcEngine falls back once to software.
            false,
            ui.subtitlesEnabled,
            autoplay,
            trustedDurMs = entry?.durationMs ?: 0L,
            externalSubtitle = externalSubtitleUri,
            subtitleDelaySec = subtitleDelaySec
        )
        engine.setAspect(ui.aspect)
        ui.engineLabel = if (engine.softwareDecoding) "LibVLC · SW" else "LibVLC"
        beginLoadWatch(ui.index, ui.engineLabel ?: "LibVLC")
        if (entry != null && ui.duration <= 0L) ui.duration = entry.durationMs
    }

    // ------------------------------------------------------- error actions

    private fun retryPlayback() {
        val index = ui.index
        swTriedFor = -1
        engineCoordinator.resetTriedFlags()
        engineCoordinator.resetForItem()
        ui.error = null
        ui.isBuffering = true
        if (vlcActive) {
            vlc?.reload()
            beginLoadWatch(index, ui.engineLabel ?: "LibVLC")
        } else if (::player.isInitialized) {
            if (player.mediaItemCount == 0) bindQueue(index)
            player.prepare()
            player.playWhenReady = true
            beginLoadWatch(index, ui.engineLabel ?: exoLabel())
        }
    }

    private fun openExternally() {
        val uri = uris.getOrNull(ui.index) ?: return
        val mime = mimes.getOrElse(ui.index) { "video/*" }.ifBlank { "video/*" }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse(uri), mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val chooser = Intent.createChooser(intent, "Open with")
        runCatching { startActivity(chooser) }
            .onFailure { ui.hud = "No other app can open this file" }
    }

    private fun tryVlcForCurrent() {
        val index = ui.index
        ui.error = null
        engineCoordinator.forceVlcIndex = index
        engineCoordinator.vlcTriedFor = index
        if (vlcActive) {
            // Already on the embedded LibVLC engine (software decoding): try the VLC app next.
            launchExternalVlc()
            return
        }
        if (!applyEngineFor(index)) {
            ui.error = "The built-in LibVLC engine is not available on this device, so this file " +
                "can only be opened with another player. Use Open externally."
            ui.canTryVlc = false
            ui.canSoftware = false
            return
        }
        ui.isBuffering = true
        startVlc(uris[index], app.playback.entryFor(uris[index]), app.settings.state.value)
    }

    /** Kept for the error card action: both engines already decode in software. */
    private fun useSoftwareDecoderNow() {
        ui.canSoftware = false
        if (vlcActive) {
            ui.error = null
            ui.isBuffering = true
            ui.hud = "LibVLC software decoding"
            ui.hudUntil = System.currentTimeMillis() + 1600
            vlc?.forceSoftware()
            return
        }
        val index = ui.index
        val at = if (resumeCtl.pendingTarget > 0L) resumeCtl.pendingTarget
            else if (::player.isInitialized) player.currentPosition.coerceAtLeast(0L) else 0L
        ui.error = null
        handOffToVlc(index, at, "Trying VLC engine")
    }

    private fun launchExternalVlc() {
        val uri = uris.getOrNull(ui.index) ?: return
        val mime = mimes.getOrElse(ui.index) { "video/*" }.ifBlank { "video/*" }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse(uri), mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            .setPackage("org.videolan.vlc")
        runCatching { startActivity(intent) }
            .onFailure {
                ui.error = "The VLC app is not installed. Install VLC from Play Store, or use Open externally."
                ui.canTryVlc = false
            }
    }

    private fun buildMediaItem(i: Int): MediaItem {
        val builder = MediaItem.Builder()
            .setUri(Uri.parse(uris[i]))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(titles.getOrElse(i) { "Video" })
                    .setArtist(folders.getOrElse(i) { "" })
                    .build()
            )
        val sub = externalSubtitleUri
        if (sub != null) {
            val name = ui.externalSubtitleName ?: ExternalSubtitles.displayName(this, sub)
            val resolved = ExternalSubtitles.shiftedUri(this, sub, subtitleDelaySec, name)
            val mime = ExternalSubtitles.mimeType(sub, name)
            runCatching {
                builder.setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(resolved)
                            .setMimeType(mime)
                            .setLanguage("und")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .setLabel(name)
                            .build()
                    )
                )
            }
        }
        return builder.build()
    }

    private fun bindQueue(start: Int) {
        val items = uris.indices.map { i -> buildMediaItem(i) }
        if (!vlcActive) player.setMediaItems(items, start, 0L)
        ui.index = start
        ui.total = items.size
        ui.title = titles.getOrElse(start) { "Video" }
        ui.folder = folders.getOrElse(start) { "" }
        val entry = app.playback.entryFor(uris[start])
        ui.speed = entry?.speed?.takeIf { it in 0.25f..4f } ?: app.settings.state.value.defaultSpeed
        ui.aspect = entry?.aspect ?: app.settings.state.value.defaultAspect
        entry?.brightness?.takeIf { it > 0f }?.let { applyBrightness(it) }
        if (!vlcActive) player.setPlaybackSpeed(ui.speed)
    }

    private fun preparePlayback(start: Int) {
        val s = app.settings.state.value
        val uriKey = uris.getOrNull(start) ?: return
        // Fail fast when the file is no longer readable instead of letting the engine sit in a
        // buffering state forever. This is the most common cause of a spinner that never ends.
        accessError(uriKey)?.let { message ->
            ui.isBuffering = false
            ui.controlsVisible = true
            ui.error = message
            ui.canTryVlc = false
            ui.canSoftware = false
            return
        }
        val entry = app.playback.entryFor(uriKey)
        if (vlcActive) {
            startVlc(uriKey, entry, s)
            return
        }
        if (startFromZero) {
            // "Play from start": forget the old point explicitly and allow saves to move back.
            app.playback.clearPosition(uriKey)
            resumeCtl.allowBackwardSave()
        }
        if (player.mediaItemCount == 0 || player.currentMediaItemIndex != start) bindQueue(start)
        val decision = PlayerController.decideResume(entry, s.resumeMode, startFromZero)
        player.prepare()
        beginLoadWatch(start, exoLabel())
        when (decision.action) {
            ResumeAction.START -> {
                pendingReadySeekMs = 0L
                ui.resumeEntry = null
                player.playWhenReady = decision.autoplay
            }
            ResumeAction.RESUME -> {
                // Seek after READY (applyPendingExoSeek), not before prepare().
                pendingReadySeekMs = decision.startMs
                resumeCtl.arm(decision.startMs)
                resumedFor = uriKey
                player.playWhenReady = false
            }
            ResumeAction.ASK -> {
                pendingReadySeekMs = 0L
                player.playWhenReady = false
                ui.resumeEntry = entry
            }
        }
        armVideoWatchdog(start)
    }

    /**
     * Applies the saved start position once ExoPlayer is READY and has a real duration, then
     * starts playback. Called from STATE_READY and after a decoder rebuild.
     */
    private fun applyPendingExoSeek() {
        if (vlcActive || !::player.isInitialized) return
        val target = pendingReadySeekMs
        if (target <= 0L) return
        if (player.playbackState != Player.STATE_READY) return
        val dur = player.duration
        if (dur <= 0L) return
        pendingReadySeekMs = 0L
        val safe = target.coerceIn(0L, dur)
        resumeCtl.allowBackwardSave()
        android.util.Log.i("PlayerActivity", "resume seek applied after READY: ${safe}ms dur=${dur}ms")
        player.seekTo(safe)
        ui.position = safe
        player.playWhenReady = true
    }

    /**
     * Single entry point for opening a queue item. There is no codec probe and no initial
     * hardware attempt: the engine is picked from the file extension/mime alone and starts
     * once, straight into software decoding.
     */
    private fun startPlaybackAt(index: Int) {
        if (index !in uris.indices) return
        beginSelectedEngine(index, ++startGeneration)
    }

    /** Applies the one cached engine decision, then prepares that engine a single time. */
    private fun beginSelectedEngine(index: Int, gen: Int) {
        if (gen != startGeneration || isFinishing || isDestroyed) return
        if (index !in uris.indices) return
        applyEngineFor(index)
        val info = hevcFileInfo(index)
        android.util.Log.i(
            "PlayerActivity",
            "engine selected: ${if (vlcActive) "LibVLC" else exoLabel()} hevc=${isHevc(index)} " +
                "file=${names.getOrElse(index) { uris[index] }}"
        )
        if (vlcActive) {
            startVlc(uris[index], app.playback.entryFor(uris[index]), app.settings.state.value)
        } else {
            preparePlayback(index)
        }
    }

    private fun maybeOfferResume() {
        val uri = uris.getOrNull(ui.index) ?: return
        if (resumedFor == uri) return
        val s = app.settings.state.value
        val entry = app.playback.entryFor(uri) ?: return
        if (entry.completed || entry.positionMs < 4000L) return
        if (s.resumeMode == ResumeMode.ASK && ui.resumeEntry == null) {
            player.playWhenReady = false
            ui.resumeEntry = entry
        }
    }

    private fun applySavedStateForCurrent() {
        val uri = uris.getOrNull(ui.index) ?: return
        val s = app.settings.state.value
        val entry = app.playback.entryFor(uri)
        ui.speed = entry?.speed?.takeIf { it in 0.25f..4f } ?: s.defaultSpeed
        speedNow(ui.speed)
        if (!userAspectOverride) ui.aspect = entry?.aspect ?: s.defaultAspect
        val b = entry?.brightness ?: -1f
        applyBrightness(if (b > 0f) b else -1f)
        applySubtitleStyle()
        refreshTracks()
    }

    private fun playIndex(index: Int, keepAwake: Boolean) {
        if (index !in uris.indices) return
        saveProgress()
        resumeCtl.arm(0L)
        ui.error = null
        ui.ended = false
        resumedFor = null
        val entry = app.playback.entryFor(uris[index])
        ui.speed = entry?.speed?.takeIf { it in 0.25f..4f } ?: app.settings.state.value.defaultSpeed
        ui.aspect = entry?.aspect ?: app.settings.state.value.defaultAspect
        applyBrightness(entry?.brightness?.takeIf { it > 0f } ?: -1f)
        ui.index = index
        ui.title = titles.getOrElse(index) { "Video" }
        ui.folder = folders.getOrElse(index) { "" }
        ui.duration = entry?.durationMs ?: 0L
        ui.position = 0L
        bindQueue(index)
        if (vlcActive) vlc?.setAspect(ui.aspect)
        startPlaybackAt(index)
        if (keepAwake && !ui.locked) ui.controlsVisible = false
        ui.hideAt = System.currentTimeMillis() + CONTROLS_TIMEOUT_MS
    }

    // ---------------------------------------------------------------- tracks

    private fun refreshTracks() {
        if (vlcActive) {
            val engine = vlc ?: return
            ui.audioTracks = engine.audioOptions()
            ui.textTracks = engine.textOptions()
            ui.subtitlesEnabled = engine.textOptions().any { it.selected }
            return
        }
        val tracks = player.currentTracks
        val audio = mutableListOf<TrackOption>()
        val text = mutableListOf<TrackOption>()
        tracks.groups.forEach { group ->
            val type = group.type
            if (type == C.TRACK_TYPE_AUDIO || type == C.TRACK_TYPE_TEXT) {
                for (i in 0 until group.length) {
                    if (!group.isTrackSupported(i)) continue
                    val format = group.getTrackFormat(i)
                    val label = buildString {
                        append(format.label ?: format.language ?: "Track ${i + 1}")
                        val extras = listOfNotNull(
                            format.language?.uppercase(),
                            format.channelCount.takeIf { type == C.TRACK_TYPE_AUDIO && it > 0 }?.let { "${it}ch" },
                            format.sampleMimeType?.substringAfter('/')?.uppercase()
                        ).distinct()
                        if (extras.isNotEmpty()) append("  ·  ${extras.joinToString("  ·  ")}")
                    }
                    val selected = group.isTrackSelected(i)
                    val option = TrackOption("${group.mediaTrackGroup.id}:$i", label, selected)
                    if (type == C.TRACK_TYPE_AUDIO) audio.add(option) else text.add(option)
                }
            }
        }
        ui.audioTracks = audio
        ui.textTracks = text
        ui.subtitlesEnabled = !player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    }

    private fun selectTrack(type: Int, id: String?) {
        if (vlcActive) {
            val engine = vlc ?: return
            if (type == C.TRACK_TYPE_AUDIO) {
                id?.removePrefix("a:")?.let { engine.selectAudio(it) }
            } else {
                engine.selectText(id?.removePrefix("t:"))
                ui.subtitlesEnabled = id != null
            }
            refreshTracks()
            return
        }
        val builder = player.trackSelectionParameters.buildUpon()
        if (id == null) {
            if (type == C.TRACK_TYPE_TEXT) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            }
            player.trackSelectionParameters = builder.build()
            refreshTracks()
            return
        }
        val tracks = player.currentTracks
        for (group in tracks.groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) {
                if ("${group.mediaTrackGroup.id}:$i" == id) {
                    if (type == C.TRACK_TYPE_TEXT) {
                        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    }
                    builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                    player.trackSelectionParameters = builder.build()
                    refreshTracks()
                    return
                }
            }
        }
    }

    private fun applySubtitleStyle() {
        val view = playerView ?: return
        val s = app.settings.state.value
        if (vlcActive) {
            // LibVLC draws subtitles on its own surface; size/colour styling is ExoPlayer-only.
            if (!s.subtitlesEnabled && ui.textTracks.any { it.selected }) vlc?.selectText(null)
            return
        }
        val size = when (s.subtitleSizeIndex) {
            0 -> 13f
            2 -> 21f
            3 -> 26f
            else -> 17f
        }
        val style = CaptionStyleCompat(
            android.graphics.Color.WHITE,
            android.graphics.Color.argb(150, 0, 0, 0),
            android.graphics.Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_NONE,
            android.graphics.Color.BLACK,
            null
        )
        view.subtitleView?.setStyle(style)
        view.subtitleView?.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size)
        view.subtitleView?.setBottomPaddingFraction(0.10f)
        if (!s.subtitlesEnabled) {
            val builder = player.trackSelectionParameters.buildUpon()
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            player.trackSelectionParameters = builder.build()
        }
    }

    // ---------------------------------------------------------------- window

    /**
     * Sticky immersive fullscreen. Hides the status bar (clock / signal / battery) and the
     * navigation or gesture bar so the video is the only thing on screen. BAR_BY_SWIPE keeps a
     * standard Android escape hatch: an edge swipe reveals the bars temporarily and the system
     * takes them away again by itself; [reassertImmersive] also puts them back if anything in
     * the system re-shows them while the player is on screen.
     *
     * Only this window is touched: leaving the player restores the bars for the rest of the
     * app and for other apps, because the controller belongs to this activity's window.
     */
    private fun hideSystemBars() {
        if (isFinishing || isDestroyed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** Re-hides the system bars when they are visible again (focus change, PiP exit, ...). */
    private fun reassertImmersive() {
        if (isFinishing || isDestroyed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) return
        if (window.decorView.windowVisibility != View.VISIBLE) return
        val insets = ViewCompat.getRootWindowInsets(window.decorView)
        val barsShown = insets == null ||
            insets.isVisible(WindowInsetsCompat.Type.statusBars()) ||
            insets.isVisible(WindowInsetsCompat.Type.navigationBars())
        if (barsShown) hideSystemBars()
    }

    private fun currentScreenBrightness(): Float {
        val value = window.attributes.screenBrightness
        if (value >= 0f) return value.coerceIn(MIN_BRIGHTNESS, 1f)
        // No per-window override yet: fall back to the system brightness the user set in
        // Settings, so the first drag starts from the level they actually see. Reading it needs
        // no permission (only WRITE_SETTINGS does, and this never writes the system value).
        val system = runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull()
        val level = system?.let { it.coerceIn(0, 255) / 255f } ?: 0.5f
        return level.coerceIn(MIN_BRIGHTNESS, 1f)
    }

    /**
     * Brightness lives on this window only ([WindowManager.LayoutParams.screenBrightness]), which
     * needs no permission and reverts to the system level when the player closes. A negative
     * value means "follow the system" and is what a video with no saved override restores.
     */
    private fun applyBrightness(value: Float) {
        val lp = window.attributes
        val override = if (value < 0f) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            value.coerceIn(MIN_BRIGHTNESS, 1f)
        }
        lp.screenBrightness = override
        window.attributes = lp
        brightnessUserSet = override >= 0f
        ui.brightness = if (override < 0f) currentScreenBrightness() else override
    }

    /** Per-video brightness to persist: -1 when the player is simply following the system. */
    private fun savedBrightness(): Float = if (brightnessUserSet) ui.brightness else -1f

    private fun currentVolume(): Float {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    private fun applyVolume(value: Float) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val steps = (value.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, steps, 0)
        }
        ui.volume = currentVolume()
    }

    private fun currentRatio(): Float = if (ui.videoRatio > 0f) ui.videoRatio else 16f / 9f

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (isInPictureInPictureMode) {
            setPictureInPictureParams(pipParams(autoEnter = true))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setPictureInPictureParams(pipParams(autoEnter = ui.isPlaying))
        }
    }

    private fun pipParams(autoEnter: Boolean): PictureInPictureParams {
        val ratio = currentRatio().coerceIn(0.42f, 2.39f)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter && !isFinishing)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            ui.hud = "Picture in picture needs Android 8 or newer"
            return
        }
        runCatching { enterPictureInPictureMode(pipParams(autoEnter = false)) }
            .onFailure { ui.hud = "Picture in picture is not available on this device" }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ui.isPlaying && !isFinishing
        ) {
            runCatching { enterPictureInPictureMode(pipParams(autoEnter = false)) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPip, newConfig)
        ui.inPip = isInPip
        ui.controlsVisible = false
        ui.panel = PlayerPanel.NONE
        // Back to fullscreen from the PiP window: the bars have to go again.
        if (!isInPip) {
            hideSystemBars()
            mainHandler.postDelayed({ reassertImmersive() }, 250L)
        }
    }

    // ---------------------------------------------------------------- lifecycle

    private fun startProgressLoop() {
        if (saveJobStarted) return
        saveJobStarted = true
        lifecycleScope.launch {
            var immersiveTick = 0
            while (true) {
                ui.position = positionNow()
                val d = durationNow()
                if (d > 0) ui.duration = d
                // Safety net: if READY arrived before a duration was available, apply the
                // pending saved-position seek now.
                if (!vlcActive && pendingReadySeekMs > 0L) applyPendingExoSeek()
                trackStall(ui.position)
                // A-B repeat: jump back to A when playback reaches B.
                if (abLoop && abA != null && abB != null) {
                    val a = abA!!
                    val b = abB!!
                    if (ui.position >= b) seekNow(a)
                }
                val now = System.currentTimeMillis()
                if (now - lastSavedAt > PROGRESS_SAVE_MS) {
                    lastSavedAt = now
                    saveProgress()
                }
                // Safety net for "the bars came back": the loop runs while a video is open, so
                // the status and navigation bars stay gone through play, pause and every
                // controls show/hide cycle, not only right after onCreate.
                if (immersiveTick++ % 4 == 0) reassertImmersive()
                delay(250)
            }
        }
    }

    private fun saveProgress(sync: Boolean = false) {
        val uri = uris.getOrNull(ui.index) ?: return
        if (resumeCtl.targetPending(positionNow())) return
        val pos = positionNow()
        val dur = durationNow()
        if (pos <= 0L && dur <= 0L) return
        val saved = app.playback.entryFor(uri)?.positionMs ?: 0L
        // Guard against a position that is far behind what we already know: an engine that is
        // still opening, or a seek libvlc dropped, reports a small number, and writing it back
        // silently destroyed the resume point (so the next open started from the beginning).
        // A deliberate user seek (or Restart, which clears the entry) opens this for a moment.
        if (resumeCtl.wouldJumpBackwards(saved, pos)) return
        // Writes are asynchronous on Dispatchers.IO; "sync" no longer blocks the UI thread.
        app.playback.save(uri, pos, dur, ui.speed, ui.aspect, savedBrightness(), sync = sync)
    }

    // ---------------------------------------------------------------- external subtitles

    private fun applyExternalSubtitle(uri: Uri) {
        val name = ExternalSubtitles.displayName(this, uri)
        externalSubtitleUri = uri
        subtitleDelaySec = 0f
        ui.externalSubtitleName = name
        ui.subtitleDelaySec = 0f
        ui.subtitlesEnabled = true
        app.settings.setSubtitles(true)
        if (vlcActive) {
            vlc?.setExternalSubtitle(uri)
        } else if (::player.isInitialized) {
            applyExoSubtitleChange()
        }
        ui.hud = "Subtitle added · ${name.take(28)}"
        ui.hudUntil = System.currentTimeMillis() + 1800
    }

    /** Rebinds the current ExoPlayer item with the shifted external subtitle at the same position. */
    private fun applyExoSubtitleChange() {
        if (vlcActive || !::player.isInitialized) return
        val pos = positionNow()
        val wasPlaying = player.playWhenReady
        player.setMediaItem(buildMediaItem(ui.index), pos)
        player.prepare()
        player.playWhenReady = wasPlaying
    }

    // ---------------------------------------------------------------- sleep timer / A-B

    private fun pausePlaybackNow() {
        if (vlcActive) vlc?.pause() else if (::player.isInitialized) player.pause()
    }

    private fun clearSleepTimerState() {
        sleepEndAt = 0L
        sleepEndOfVideo = false
        ui.sleepTimerLabel = null
        ui.sleepTimerEndOfVideo = false
        mainHandler.removeCallbacks(sleepTicker)
    }

    private fun updateSleepTimer() {
        if (sleepEndOfVideo) {
            ui.sleepTimerLabel = "End of video"
            ui.sleepTimerEndOfVideo = true
            return
        }
        val end = sleepEndAt
        if (end <= 0L) {
            ui.sleepTimerLabel = null
            ui.sleepTimerEndOfVideo = false
            return
        }
        val remaining = end - System.currentTimeMillis()
        if (remaining <= 0L) {
            clearSleepTimerState()
            pausePlaybackNow()
            ui.hud = "Sleep timer ended"
            ui.hudUntil = System.currentTimeMillis() + 2000
            return
        }
        ui.sleepTimerEndOfVideo = false
        ui.sleepTimerLabel = "%02d:%02d left".format(remaining / 60000, (remaining % 60000) / 1000)
    }

    // ---------------------------------------------------------------- screenshots

    private fun takeScreenshot() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            storagePermissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        captureFrame()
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

    private fun captureFrame() {
        val sv = findSurfaceView(playerView) ?: findSurfaceView(vlc?.surface)
        if (sv == null || sv.width <= 0 || sv.height <= 0) {
            ui.hud = "Screenshot is not available right now"
            ui.hudUntil = System.currentTimeMillis() + 1600
            return
        }
        val texture = findTextureView(playerView) ?: findTextureView(vlc?.surface)
        if (texture != null && sv.width <= 0) {
            val bmp = runCatching { texture.bitmap }.getOrNull()
            if (bmp != null) { saveScreenshot(bmp); return }
        }
        val bmp = Bitmap.createBitmap(sv.width, sv.height, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(sv, bmp, { result ->
                if (result == PixelCopy.SUCCESS) saveScreenshot(bmp) else {
                    bmp.recycle()
                    ui.hud = "Screenshot failed"
                    ui.hudUntil = System.currentTimeMillis() + 1600
                }
            }, mainHandler)
        }.onFailure {
            bmp.recycle()
            ui.hud = "Screenshot failed"
            ui.hudUntil = System.currentTimeMillis() + 1600
        }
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
                val resolver = contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching false
                resolver.openOutputStream(uri)?.use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "LiquidPlayer")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, name)
                file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("image/png"), null)
                true
            }
        }.getOrDefault(false)
        bitmap.recycle()
        ui.hud = if (ok) "Saved to Pictures/LiquidPlayer" else "Could not save screenshot"
        ui.hudUntil = System.currentTimeMillis() + 1800
    }

    private fun finishPlayer() {
        PlaybackService.stop(this)
        saveProgress(sync = true)
        // Opened from the library this activity is not the task root, so a plain finish returns to
        // the library with its scroll position intact. Opened from "open with"/share it owns its own
        // task and has to take that task down with it, otherwise an empty player task is left in
        // recents. finishing the whole task unconditionally (previous behaviour) killed the library
        // too and dropped the user on the launcher.
        if (!isInPictureInPictureMode && isTaskRoot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            finishAndRemoveTask()
        } else {
            finish()
        }
        // No window animation on the way out: the frame is already black, so a slide/fade would read
        // as a second screen. 0,0 keeps the return to the library instant.
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        // Background audio handoff: pull the position back from the service and resume here.
        if (PlaybackService.isRunning) {
            val pos = PlaybackService.currentPositionMs()
            PlaybackService.stop(this)
            if (pos > 0L) seekNow(pos)
            if (vlcActive) vlc?.play() else if (::player.isInitialized) player.playWhenReady = true
            ui.isPlaying = true
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Coming back from the notification shade, a dialog or PiP: the system can re-show the
        // bars, so put the player back into fullscreen.
        if (hasFocus) hideSystemBars()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation / split screen resize makes some ROMs re-evaluate the system bars.
        hideSystemBars()
        mainHandler.postDelayed({ reassertImmersive() }, 300L)
    }

    override fun onPause() {
        super.onPause()
        engineCoordinator.cancelFirstFrameWatchdog()
        // Non-blocking save: disk write is handled on Dispatchers.IO.
        saveProgress()
    }

    override fun onStop() {
        super.onStop()
        if (!isInPictureInPictureMode) {
            val uri = uris.getOrNull(ui.index)
            if (app.settings.state.value.audioOnlyBackground && playingNow() && uri != null) {
                // Hand playback to the MediaSessionService so audio continues in the background.
                PlaybackService.start(this, uri, ui.title, positionNow())
            }
            pausePlaybackNow()
            saveProgress()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        engineCoordinator.removeAll()
        saveProgress()
        PlaybackService.stop(this)
        audioEffects.release()
        playerView?.player = null
        vlc?.release()
        vlc = null
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- helpers

    private fun isSoftwareCodec(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("c2.android.") || n.startsWith("omx.google.") || n.startsWith("c2.google.")
    }

    /**
     * One sentence about what this specific phone can actually do with HEVC, so the error
     * is not a generic "codec not supported". Full HEVC support is never promised here:
     * profile (Main vs Main10), bit depth, level and resolution all change the answer.
     */
    private fun hevcDiagnosis(): String {
        val s = hevcSupport
        val width = widths.getOrElse(ui.index) { 0 }
        val res = when {
            width >= 3840 -> "4K "
            width >= 2560 -> "1440p "
            width >= 1920 -> "1080p "
            else -> ""
        }
        val capability = when {
            s.hardwareMain10 -> "this phone has a 10-bit HEVC (Main10) hardware decoder, so the file must be a profile or level it does not cover"
            s.hardwareDecoder -> "this phone's HEVC hardware decoder covers 8-bit Main only, so a 10-bit (Main10/HDR) file has to be decoded on the CPU"
            s.softwareDecoder -> "this phone lists no hardware HEVC decoder, only the CPU one"
            else -> "this phone has no HEVC decoder at all, so every HEVC file needs LibVLC's decoder"
        }
        val slow = if (width >= 3840 && !s.hardwareMain10) {
            " 4K in software decoding usually cannot keep up in real time. "
        } else ""
        val decoders = if (s.decoderNames.isEmpty()) "" else " Decoders: ${s.decoderNames.joinToString(", ")}."
        // Cache only: describeError runs on the main thread and must not open the container.
        val track = hevcFileInfo(ui.index)?.let { " File track: ${it.summary()}." } ?: ""
        return "HEVC${if (res.isEmpty()) "" else " $res"}: $capability.$slow$decoders$track "
    }

    private fun describeError(error: PlaybackException): String {
        val code = error.errorCodeName
        val dec = error.cause as? MediaCodecDecoderException
        val codec = dec?.codecInfo?.name
        val mime = dec?.codecInfo?.mimeType
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED -> buildString {
                append("This device's video decoder ")
                if (codec != null) append("($codec) ")
                append("could not decode this file")
                if (mime != null) append(" · $mime")
                append(". ")
                val tried = ArrayList<String>()
                if (swTriedFor == ui.index) tried.add("software decoding")
                if (engineCoordinator.vlcTriedFor == ui.index) tried.add("the VLC engine")
                if (tried.isNotEmpty()) {
                    append("Already tried ")
                    append(tried.joinToString(" and "))
                    append(". ")
                }
                if (isHevc(ui.index)) append(hevcDiagnosis())
                append("Some codecs are not decodable on this device. ($code)")
            }
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ->
                "No decoder for this video track on this device" +
                    (mime?.let { " ($it)" } ?: "") + ". The VLC engine was tried too. ($code)"
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
                "The container of this file is damaged or unsupported. Try the VLC engine or another player. ($code)"
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                "The file is missing or was moved. Rescan the library."
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                "No permission to read this file."
            PlaybackException.ERROR_CODE_UNSPECIFIED ->
                "Playback failed. The file may use a codec this build does not support ($code)."
            else -> "Playback error $code"
        }
    }

    private fun actions(): PlayerActions = PlayerActions(
        togglePlay = {
            val wasEnded = ui.ended
            ui.ended = false
            ui.hideAt = System.currentTimeMillis() + CONTROLS_TIMEOUT_MS
            if (vlcActive) {
                if (wasEnded) {
                    seekNow(0L)
                    vlc?.play()
                } else if (playingNow()) vlc?.pause() else vlc?.play()
            } else if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
                player.prepare()
                player.playWhenReady = true
            } else if (player.isPlaying) player.pause() else player.play()
        },
        seekTo = { ms -> seekNow(ms) },
        seekBy = { deltaMs ->
            seekNow(positionNow() + deltaMs)
            val secs = (deltaMs / 1000).toInt()
            ui.hud = if (secs >= 0) "+${secs}s" else "${secs}s"
            // Set after the text: the hud setter resets non-level readouts to TEXT.
            ui.hudKind = HudKind.SEEK
            ui.hudUntil = System.currentTimeMillis() + 650
            ui.hideAt = System.currentTimeMillis() + CONTROLS_TIMEOUT_MS
        },
        setSpeed = { value ->
            val v = value.coerceIn(0.25f, 4f)
            ui.speed = v
            speedNow(v)
            saveProgress()
        },
        setAspect = { value ->
            ui.aspect = value
            userAspectOverride = true
            applyAspect(value)
            saveProgress()
        },
        cycleAspect = {
            val order = listOf("Fit", "Crop", "Stretch", "16:9", "4:3")
            val next = order[(order.indexOf(ui.aspect).takeIf { it >= 0 }?.plus(1) ?: 0) % order.size]
            ui.aspect = next
            userAspectOverride = true
            applyAspect(next)
            ui.hud = next
            ui.hudUntil = System.currentTimeMillis() + 900
            saveProgress()
        },
        toggleLock = {
            ui.locked = !ui.locked
            if (ui.locked) ui.panel = PlayerPanel.NONE
            ui.controlsVisible = !ui.locked
        },
        rotate = { rotateScreen() },
        pip = { enterPip() },
        close = { finishPlayer() },
        selectAudio = { id -> selectTrack(C.TRACK_TYPE_AUDIO, id) },
        selectText = { id -> selectTrack(C.TRACK_TYPE_TEXT, id) },
        setBrightness = { value ->
            applyBrightness(value.coerceIn(MIN_BRIGHTNESS, 1f))
            ui.hudKind = HudKind.BRIGHTNESS
            ui.hudLevel = ((ui.brightness - MIN_BRIGHTNESS) / (1f - MIN_BRIGHTNESS)).coerceIn(0f, 1f)
            ui.hud = "Brightness ${(ui.brightness * 100).roundToInt()}%"
            ui.hudUntil = System.currentTimeMillis() + HUD_HOLD_MS
        },
        setVolume = { value ->
            applyVolume(value)
            ui.hudKind = HudKind.VOLUME
            ui.hudLevel = ui.volume.coerceIn(0f, 1f)
            ui.hud = "Volume ${(ui.volume * 100).roundToInt()}%"
            ui.hudUntil = System.currentTimeMillis() + HUD_HOLD_MS
        },
        next = { if (ui.index < uris.lastIndex) playIndex(ui.index + 1, keepAwake = false) },
        prev = { if (ui.index > 0) playIndex(ui.index - 1, keepAwake = false) },
        setZoom = { z ->
            ui.zoom = z.coerceIn(1f, 4f)
        },
        resetZoom = {
            ui.zoom = 1f
            ui.hud = "Zoom reset"
            ui.hudUntil = System.currentTimeMillis() + 600
        },
        showControls = {
            if (!ui.locked) {
                ui.controlsVisible = true
                ui.hideAt = System.currentTimeMillis() + CONTROLS_TIMEOUT_MS
            }
        },
        hideControls = { ui.controlsVisible = false },
        boost = { on ->
            speedNow(if (on) app.settings.state.value.longPressSpeed else ui.speed)
            ui.boosting = on
        },
        clearError = {
            ui.error = null
        },
        retry = { retryPlayback() },
        openExternal = { openExternally() },
        tryVlc = { tryVlcForCurrent() },
        useSoftware = { useSoftwareDecoderNow() },
        resumeEntry = { entry ->
            ui.resumeEntry = null
            resumeCtl.arm(entry.positionMs)
            // The resume prompt parks a slow file on its first frame, so give the load watchdog
            // a fresh budget: an old 12-15s deadline firing right here used to escalate to a
            // reload that started the file again from 0, which is the "waits, then plays from
            // the beginning" behaviour.
            if (ui.error == null && !engineHasOutput()) {
                beginLoadWatch(ui.index, if (vlcActive) ui.engineLabel ?: "LibVLC" else exoLabel())
            } else {
                clearLoadWatch()
            }
            if (vlcActive) {
                vlc?.resumeAt(entry.positionMs)
            } else if (::player.isInitialized && player.playbackState == Player.STATE_READY) {
                resumeCtl.allowBackwardSave()
                player.seekTo(entry.positionMs)
                player.playWhenReady = true
            } else if (::player.isInitialized) {
                // Not READY yet: seek in STATE_READY, once the duration is real.
                pendingReadySeekMs = entry.positionMs
                player.playWhenReady = false
            }
            resumedFor = uris.getOrNull(ui.index)
        },
        restartEntry = {
            ui.resumeEntry = null
            pendingReadySeekMs = 0L
            resumeCtl.arm(0L)
            // Restart means forget the position: otherwise the engine's 0 could be "saved" and
            // a later open would still offer the old resume point.
            uris.getOrNull(ui.index)?.let { app.playback.clearPosition(it) }
            seekNow(0L)
            resumedFor = uris.getOrNull(ui.index)
            if (vlcActive) vlc?.play() else player.playWhenReady = true
        },
        addSubtitle = {
            ui.panel = PlayerPanel.TRACKS
            runCatching { subtitlePicker.launch(arrayOf("*/*")) }
                .onFailure {
                    ui.hud = "No file picker available"
                    ui.hudUntil = System.currentTimeMillis() + 1800
                }
        },
        setSubtitleDelay = { delta ->
            val v = (subtitleDelaySec + delta).coerceIn(-5f, 5f)
            subtitleDelaySec = v
            ui.subtitleDelaySec = v
            if (vlcActive) {
                vlc?.setSubtitleDelay(v)
            } else if (externalSubtitleUri != null) {
                applyExoSubtitleChange()
            }
            ui.hud = String.format(java.util.Locale.US, "Subtitle delay %+.1fs", v)
            ui.hudUntil = System.currentTimeMillis() + 900
        },
        setSubtitleSize = { index ->
            val idx = index.coerceIn(0, 3)
            ui.subtitleSizeIndex = idx
            app.settings.setSubtitleSize(idx)
            applySubtitleStyle()
        },
        setBoost = { percent ->
            val v = percent.coerceIn(AudioEffects.MIN_BOOST_PERCENT, AudioEffects.MAX_BOOST_PERCENT)
            ui.boostPercent = v
            audioEffects.setBoostPercent(v)
            ui.hud = "Volume boost $v%"
            ui.hudUntil = System.currentTimeMillis() + 800
        },
        setEqPreset = { name ->
            val levels = (AudioEffects.PRESET_LEVELS[name] ?: AudioEffects.PRESET_LEVELS.getValue("Normal")).toList()
            ui.eqPreset = name
            ui.eqLevels = levels
            audioEffects.setPreset(name)
        },
        setEqBand = { index, gain ->
            if (index in 0..4) {
                val levels = ui.eqLevels.toMutableList()
                levels[index] = gain.coerceIn(-15f, 15f)
                ui.eqLevels = levels
                ui.eqPreset = "Custom"
                audioEffects.setBand(index, levels[index])
            }
        },
        setSleepTimer = { minutes ->
            if (minutes <= 0) {
                clearSleepTimerState()
            } else {
                sleepEndOfVideo = false
                sleepEndAt = System.currentTimeMillis() + minutes * 60_000L
                ui.sleepTimerEndOfVideo = false
                mainHandler.removeCallbacks(sleepTicker)
                mainHandler.post(sleepTicker)
                updateSleepTimer()
            }
        },
        setSleepEndOfVideo = {
            sleepEndAt = 0L
            sleepEndOfVideo = true
            ui.sleepTimerEndOfVideo = true
            ui.sleepTimerLabel = "End of video"
            mainHandler.removeCallbacks(sleepTicker)
        },
        clearSleepTimer = { clearSleepTimerState() },
        setAbA = {
            val a = positionNow()
            abA = a
            if (abB != null && abB!! <= a) abB = null
            abLoop = false
            ui.abA = a
            ui.abB = abB
            ui.abLoop = false
            ui.hud = "A set at ${formatDuration(a)}"
            ui.hudUntil = System.currentTimeMillis() + 1000
        },
        setAbB = {
            val a = abA
            val p = positionNow()
            if (a == null) {
                ui.hud = "Set A first"
            } else if (p <= a + 300L) {
                ui.hud = "B must be after A"
            } else {
                abB = p
                abLoop = true
                ui.abB = p
                ui.abLoop = true
                ui.hud = "A-B loop on"
            }
            ui.hudUntil = System.currentTimeMillis() + 1200
        },
        toggleAbLoop = {
            if (abA != null && abB != null) {
                abLoop = !abLoop
                ui.abLoop = abLoop
                ui.hud = if (abLoop) "A-B loop on" else "A-B loop off"
            } else {
                ui.hud = "Set A and B first"
            }
            ui.hudUntil = System.currentTimeMillis() + 1200
        },
        clearAb = {
            abA = null
            abB = null
            abLoop = false
            ui.abA = null
            ui.abB = null
            ui.abLoop = false
            ui.hud = "A-B cleared"
            ui.hudUntil = System.currentTimeMillis() + 900
        },
        screenshot = { takeScreenshot() }
    )

    private fun applyAspect(aspect: String) {
        if (vlcActive) {
            vlc?.setAspect(aspect)
            ui.panel = PlayerPanel.NONE
            return
        }
        val view = playerView ?: return
        view.resizeMode = when (aspect) {
            "Crop" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            "Stretch" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        ui.panel = PlayerPanel.NONE
    }

    private fun rotateScreen() {
        val current = resources.configuration.orientation
        requestedOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        ui.hud = "Orientation changed"
        ui.hudUntil = System.currentTimeMillis() + 700
    }

    @Composable
    private fun ResumeDialogHost() {
        val entry = ui.resumeEntry ?: return
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { ui.resumeEntry = null },
            containerColor = Color(0xFF111117),
            titleContentColor = Color(0xFFF3F2F8),
            textContentColor = Color(0xFF9A9AA8),
            title = { Text("Continue watching?", fontSize = 17.sp) },
            text = {
                Text(
                    "${titles.getOrElse(ui.index) { "This video" }} stopped at " +
                        "${formatDuration(entry.positionMs)} of ${formatDuration(entry.durationMs)}.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { actions().resumeEntry(entry) }) {
                    Text("Resume", color = Color(0xFFB9A6FF))
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { actions().restartEntry() }) {
                    Text("Restart", color = Color(0xFF9A9AA8))
                }
            }
        )
    }

    @Composable
    private fun PlayerScreen(
        ui: PlayerUiState,
        settings: AppSettings,
        surface: View?,
        actions: PlayerActions,
        onBack: () -> Unit
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            // The window is black from the very first frame, so the moment the surface attaches used
            // to be a hard cut from flat black to picture. Crossfading the attach (200ms, the same
            // duration the controls use) bridges it. While surface is still null the overlay's own
            // spinner and load stage line are what the user sees, so no empty frame is ever shown.
            Crossfade(
                targetState = surface,
                animationSpec = tween(160),
                label = "surfaceAttach"
            ) { currentSurface ->
                if (currentSurface != null) {
                    Box(
                        modifier = when (ui.aspect) {
                            "16:9" -> Modifier.aspectRatio(16f / 9f)
                            "4:3" -> Modifier.aspectRatio(4f / 3f)
                            else -> Modifier.fillMaxSize()
                        },
                        contentAlignment = Alignment.Center
                    ) {
                        key(currentSurface) {
                            AndroidView(
                                factory = {
                                    // A View can only have one parent. When the active surface
                                    // switches between PlayerView and LibVLC, detach it first or
                                    // AndroidView crashes with "already has a parent".
                                    (currentSurface.parent as? android.view.ViewGroup)?.removeView(currentSurface)
                                    currentSurface
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = ui.zoom
                                        scaleY = ui.zoom
                                    },
                                update = { }
                            )
                        }
                    }
                }
            }
            PlayerOverlay(ui = ui, settings = settings, actions = actions, onBack = onBack)
        }
    }
}
