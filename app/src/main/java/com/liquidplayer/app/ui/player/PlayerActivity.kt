package com.liquidplayer.app.ui.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.ui.PlayerView
import com.liquidplayer.app.LiquidApp
import com.liquidplayer.app.data.AppSettings
import com.liquidplayer.app.data.EnginePreferenceStore
import com.liquidplayer.app.data.FileFingerprint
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

@UnstableApi
class PlayerActivity : ComponentActivity() {

    companion object {
        internal const val EXTRA_URIS = "extra_uris"
        internal const val EXTRA_TITLES = "extra_titles"
        internal const val EXTRA_FOLDERS = "extra_folders"
        internal const val EXTRA_MIMES = "extra_mimes"
        internal const val EXTRA_NAMES = "extra_names"
        internal const val EXTRA_WIDTHS = "extra_widths"
        internal const val EXTRA_HEIGHTS = "extra_heights"
        internal const val EXTRA_START = "extra_start"
        internal const val EXTRA_FROM_START = "extra_from_start"
        internal const val EXTRA_TAP_AT = "extra_tap_at"

        /** Process-wide cache of container header probes: null = profile not exposed. */
        private data class HevcProbe(val info: CodecSupport.HevcFileInfo?)
        private val hevcFileCache = ConcurrentHashMap<String, HevcProbe>()

        internal const val CONTROLS_TIMEOUT_MS = 3000L
        private const val PROGRESS_SAVE_MS = 2000L
        /** A LibVLC seek counts as landed when the clock is within this distance of the target. */
        private const val USER_SEEK_TOLERANCE_MS = 1000L
        /** Safety timeout so the seekbar gate never sticks if LibVLC sends no time event. */
        private const val USER_SEEK_TIMEOUT_MS = 1500L
        /** How long a live gesture readout stays on screen after the finger leaves. */
        internal const val HUD_HOLD_MS = 600L

        /**
         * Hard startup budget. After this long with no concrete engine progress the player
         * escalates (ExoPlayer -> LibVLC) and then surfaces an error card with real actions.
         */
        private const val LOAD_TIMEOUT_MS = 12000L
        private const val VLC_LOAD_TIMEOUT_MS = 15000L
        private const val HEVC_FIRST_FRAME_MS = 4500L
        private const val FIRST_FRAME_MS = 9000L
        private const val STALL_TIMEOUT_MS = 18000L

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

        /** Name fragments that identify a video decoder (audio decoders are ignored). */
        private val VIDEO_CODEC_MARKERS = listOf(
            ".avc", ".hevc", ".h264", ".h265", ".vp8", ".vp9", ".av1", ".mpeg4", ".mpeg2", ".h263", ".vc1"
        )

        private val VLC_MIME_TYPES = setOf(
            "video/x-msvideo", "video/avi", "video/msvideo", "video/x-ms-wmv", "video/ms-asf",
            "video/x-ms-asf", "video/x-flv", "video/mp2t", "video/mpeg", "video/x-mpeg",
            "video/mpeg2", "video/x-mpeg2", "video/dvd", "video/x-ogm", "video/ogg",
            "application/ogg", "video/x-divx", "video/x-realvideo", "application/x-mpegurl"
        )

        fun launch(context: Context, videos: List<VideoItem>, index: Int, forceStart: Boolean = false) =
            PlayerLauncher.launch(context, videos, index, forceStart)

        fun launchUri(context: Context, uri: Uri, mime: String?) =
            PlayerLauncher.launchUri(context, uri, mime)
    }

    internal val app: LiquidApp by lazy { application as LiquidApp }

    internal lateinit var player: ExoPlayer
    internal var playerView: PlayerView? = null
    internal var vlc: VlcEngine? = null
    internal var vlcActive by androidx.compose.runtime.mutableStateOf(false)

    /** Per-file escalation memory so an automatic repair is tried at most once per stage. */
    internal var swTriedFor: Int = -1
    private var vlcSwTriedFor: Int = -1

    internal val resumeCtl = ResumeController()
    internal val audioEffects: AudioEffects by lazy { AudioEffects(this) }
    internal val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Engine routing + watchdog bookkeeping (see PlaybackEngineCoordinator). */
    internal val engineCoordinator: PlaybackEngineCoordinator by lazy {
        PlaybackEngineCoordinator(mainHandler, object : PlaybackEngineCoordinator.Callbacks {
            override fun onLoadTimeout(index: Int, elapsedMs: Long) = onLoadTimeout()
            override fun onFirstFrameTimeout(index: Int, elapsedMs: Long) = onFirstFrameTimeout()
            override fun onVideoWatchdog(index: Int) = handleVideoWatchdog(index)
            override fun onStallDetected(index: Int, positionMs: Long) = handleStallDetected(positionMs)
            override fun onSleepTick() = sleepAndLoop.update()
        })
    }

    internal val ui = PlayerUiState()

    /** Pure feature helpers extracted from the activity. */
    internal val sleepAndLoop: SleepAndLoopController by lazy {
        SleepAndLoopController(
            handler = mainHandler,
            ui = ui,
            onPause = { pausePlaybackNow() },
            onSeek = { ms -> seekNow(ms) }
        )
    }

    internal val windowCtl: PlayerWindowController by lazy {
        PlayerWindowController(
            activity = this,
            ui = ui,
            handler = mainHandler,
            exoPlayerView = { playerView },
            vlcAspect = { aspect -> vlc?.setAspect(aspect) }
        )
    }

    internal val frameCapture: FrameCapture by lazy {
        FrameCapture(this, mainHandler, ui) { listOf(playerView, vlc?.surface) }
    }

    internal val subtitleManager: SubtitleManager by lazy {
        SubtitleManager(
            context = this,
            app = app,
            ui = ui,
            exo = { if (::player.isInitialized) player else null },
            vlc = { vlc },
            vlcActive = { vlcActive },
            playerView = { playerView },
            rebuildCurrentItem = { rebuildCurrentItemFromSubtitle() },
            // Only persist once the item is actually open; a restored delay during bindQueue
            // must not write the previous item's position onto the new uri.
            persist = { if (vlcActive || (::player.isInitialized && player.playbackState == Player.STATE_READY)) saveProgress() }
        )
    }

    /** Cumulative double-tap seek state (for the live +10s / +20s / +30s readout). */
    internal var tapSeekTotalSec: Int = 0
    internal var tapSeekDir: Int = 0
    internal var tapSeekAt: Long = 0L

    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            subtitleManager.setExternalSubtitle(uri)
        }
    }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) frameCapture.captureFrame() else {
            ui.hud = "Storage permission is needed to save screenshots"
            ui.hudUntil = System.currentTimeMillis() + 2200
        }
    }

    internal var uris: List<String> = emptyList()
    internal var titles: List<String> = emptyList()
    internal var folders: List<String> = emptyList()
    internal var mimes: List<String> = emptyList()
    internal var names: List<String> = emptyList()
    internal var widths: List<Int> = emptyList()
    internal var heights: List<Int> = emptyList()

    /** What this phone advertises for HEVC; drives engine routing and error text. */
    internal val hevcSupport by lazy { CodecSupport.hevc() }

    /** Wall clock of the launcher tap, for end-to-end startup timing logs. */
    internal var tapAt: Long = 0L

    /** Last video decoder name reported by Media3, used to persist hw/sw success. */
    private var lastVideoDecoderName: String? = null

    /** True when the saved result for the current file asks for software decoding. */
    internal var preferSoftwareForCurrent: Boolean = false

    /** Cached size + modified time per URI, so engine lookups never query twice. */
    private val fingerprintCache = ConcurrentHashMap<String, FileFingerprint>()

    /** Guards an async pre-start probe: a newer playIndex/onNewIntent cancels the old one. */
    private var startGeneration = 0

    internal var resumedFor: String? = null

    /** True from a user seek until LibVLC confirms the target position (or the 1.5 s timeout). */
    internal var isUserSeeking: Boolean = false
    private var userSeekTargetMs: Long = 0L
    private val userSeekTimeout = Runnable {
        if (isUserSeeking) finishUserSeek(positionNow())
    }

    /**
     * Saved position waiting for ExoPlayer to reach READY with a real duration.
     */
    internal var pendingReadySeekMs = 0L
    private var saveJobStarted = false
    private var lastSavedAt = 0L
    internal var userAspectOverride = false
    private var startFromZero = false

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
        applySmartOrientation(0)
        probeHevcAsync(0)
        bindQueue(0)
        startPlaybackAt(0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tapAt = intent.getLongExtra(EXTRA_TAP_AT, 0L)
        val createdNow = System.currentTimeMillis()
        android.util.Log.i(
            "PlayerTiming",
            "activity created" + if (tapAt > 0L) " +${createdNow - tapAt}ms" else ""
        )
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
        // Pick the window orientation from the real video dimensions before anything is drawn,
        // so a movie opens straight into landscape and a vertical clip into portrait.
        applySmartOrientation(start)
        // Start the HEVC container probe on IO right away. It never blocks the UI thread or
        // other files; the result is cached for the routing and watchdog decisions.
        probeHevcAsync(start)

        val initialSettings = app.settings.state.value
        if (!initialSettings.audioOnlyBackground) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Immersive playback: the window is laid out edge to edge and both system bars are
        // hidden. This is a per-window setting, so the library and other apps keep their bars.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        windowCtl.hideSystemBars()

        ui.index = start
        ui.total = uris.size
        buildPlayer()
        ui.engineLabel = exoLabel()
        val settings = app.settings.state.value
        ui.aspect = settings.defaultAspect
        ui.brightness = windowCtl.currentScreenBrightness()
        ui.volume = windowCtl.currentVolume()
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
                    actions = buildActions(),
                    onBack = { finishPlayer() }
                )
                ResumeDialogHost(
                    entry = ui.resumeEntry,
                    title = titles.getOrElse(ui.index) { "This video" },
                    onResume = { entry -> resumeFromEntry(entry) },
                    onRestart = { restartFromEntry() }
                )
            }
        }

        startProgressLoop()
    }

    // ---------------------------------------------------------------- engine

    private fun buildPlayer() {
        buildPlayer(softwareFirst = false)
        ui.engineLabel = exoLabel()
        // LibVLC is created lazily only when the engine routing actually picks it, so a normal
        // ExoPlayer file does not pay LibVLC native startup on the main thread.
    }

    /** Hardware decoding is the default; the saved engine result may ask for software. */
    private fun exoLabel(): String = "ExoPlayer"

    /**
     * Builds (or rebuilds) the ExoPlayer instance. Hardware decoders come first and Media3
     * decoder fallback is enabled, so a codec that fails on hardware falls to the software
     * decoder without restarting the player. Software-first is only used when it is explicitly
     * requested (saved per-file result or the user's decoder setting).
     */
    private fun buildPlayer(softwareFirst: Boolean = preferSoftwareForCurrent) {
        val settings = app.settings.state.value
        val renderers = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
        val ordered = MediaCodecSelector { mime, secure, tunnel ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel)
            val software = all.filter { isSoftwareCodec(it.name) }
            val hardware = all.filterNot { isSoftwareCodec(it.name) }
            val merged = if (softwareFirst) software + hardware else hardware + software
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
            addAnalyticsListener(object : AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long
                ) {
                    lastVideoDecoderName = decoderName
                }
            })
        }

        val view = playerView ?: (layoutInflater.inflate(com.liquidplayer.app.R.layout.player_surface, null) as PlayerView).also {
            it.useController = false
            it.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            playerView = it
        }
        if (!vlcActive) view.player = player
    }

    private val playerListener: Player.Listener = createPlayerListener()

    /**
     * Some devices accept an HEVC track, report no error, play the audio and show nothing.
     * Watch for "READY and playing but ExoPlayer never reported a video size" once per file.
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

    private fun onFirstFrameTimeout() {
        if (vlcActive) return
        val index = ui.index
        if (index !in uris.indices) return
        if (engineCoordinator.hasVideoOutput()) return
        if (ui.error != null || ui.resumeEntry != null) return
        if (!::player.isInitialized) return
        if (engineCoordinator.firstFrameTriedFor == index) return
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
     * session as the user left it: same file, same position, same paused/playing state.
     */
    internal fun handOffToVlc(index: Int, atMs: Long, reason: String, elapsedMs: Long = 0L): Boolean {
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
        engine.exactSeekEnabled = app.settings.state.value.exactSeek
        engine.load(
            Uri.parse(uriKey),
            target,
            ui.speed,
            // Use the saved decoder for this file; otherwise LibVLC tries hardware first and
            // falls back to software once on error.
            preferSoftwareForCurrent,
            ui.subtitlesEnabled,
            wasPlaying,
            trustedDurMs = entry?.durationMs ?: 0L,
            externalSubtitle = subtitleManager.externalSubtitleUri(),
            subtitleDelaySec = subtitleManager.delay()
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

    internal fun beginLoadWatch(index: Int, engine: String) {
        engineCoordinator.beginLoadWatch(index, engine, isHevc(index))
        ui.isBuffering = true
        ui.loadStage = "Starting $engine"
        ui.loadSince = System.currentTimeMillis()
        ui.hudUntil = 0L
    }

    internal fun clearLoadWatch() {
        engineCoordinator.clearLoadWatch()
        ui.loadStage = null
        ui.loadSince = 0L
    }

    /** True once the active engine has actually produced something (ready, playing, picture). */
    internal fun engineHasOutput(): Boolean {
        if (vlcActive) {
            val engine = vlc ?: return false
            return engine.isPlayingNow() || engine.positionMs() > 0L || engine.lengthMs() > 0L
        }
        if (!::player.isInitialized) return false
        if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) return true
        return player.isPlaying
    }

    /**
     * Startup budget exhausted: hand ExoPlayer files to LibVLC, then show a real error card.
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

    // ------------------------------------------------------- automatic repair

    /**
     * Restarts the current file in the same position with a freshly built ExoPlayer.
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
        bindQueue(index, position)
        applyAspect(ui.aspect)
        pendingReadySeekMs = 0L
        if (position > 0L) {
            resumeCtl.arm(position)
            resumeCtl.allowBackwardSave()
        }
        player.prepare()
        player.playWhenReady = true
        ui.engineLabel = exoLabel()
        armVideoWatchdog(index)
        beginLoadWatch(index, ui.engineLabel)
    }

    // ------------------------------------------------------- engine routing

    /** True when the file at [index] is H.265 from mime, extension or container probe. */
    internal fun isHevc(index: Int): Boolean {
        val mime = mimes.getOrElse(index) { "" }.lowercase().substringBefore(';')
        if (mime == CodecSupport.MIME_HEVC || mime == "video/x-h265" || mime == "video/h265") return true
        val name = names.getOrElse(index) { uris.getOrElse(index) { "" } }
        val ext = name.substringAfterLast('.', "").lowercase().substringBefore('?')
        if (ext in HEVC_EXTENSIONS) return true
        // MKV files often arrive as video/x-matroska with an .mkv name. The cached probe is
        // the only reliable signal for those; an unknown (null) result returns false.
        return hevcFileInfo(index) != null
    }

    internal fun hevcFileInfo(index: Int): CodecSupport.HevcFileInfo? {
        val uriKey = uris.getOrNull(index) ?: return null
        return hevcFileCache[uriKey]?.info
    }

    /**
     * Probes the container header off the main thread and caches the result (including a null
     * "profile not exposed" result). Does not block prepare or playback of this or other files.
     */
    internal fun probeHevcAsync(index: Int) {
        val uriKey = uris.getOrNull(index) ?: return
        if (hevcFileCache.containsKey(uriKey)) return
        val uri = runCatching { Uri.parse(uriKey) }.getOrNull() ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            if (hevcFileCache.containsKey(uriKey)) return@launch
            val info = runCatching { CodecSupport.probeHevcFile(this@PlayerActivity, uri) }.getOrNull()
            hevcFileCache[uriKey] = HevcProbe(info)
            withContext(Dispatchers.Main) {
                android.util.Log.i(
                    "PlayerActivity",
                    "hevc probe: ${info?.summary() ?: "unknown profile"} " +
                        "file=${names.getOrElse(index) { uriKey }}"
                )
            }
        }
    }

    /**
     * Saved engine + decoder result for this exact file version (URI + size + modified).
     * The fingerprint query is cached per URI, so it runs once per file per process.
     */
    internal fun savedEnginePref(index: Int): com.liquidplayer.app.data.EnginePreference? {
        val uriKey = uris.getOrNull(index) ?: return null
        val fp = fingerprintFor(uriKey) ?: return null
        return app.enginePrefs.get(uriKey, fp.size, fp.modified)
    }

    private fun fingerprintFor(uriKey: String): FileFingerprint? {
        fingerprintCache[uriKey]?.let { return it }
        val uri = runCatching { Uri.parse(uriKey) }.getOrNull() ?: return null
        val fp = runCatching { EnginePreferenceStore.fingerprint(this, uri) }.getOrNull() ?: return null
        fingerprintCache[uriKey] = fp
        return fp
    }

    /** Writes which engine and decoder produced a first frame for the current file. */
    internal fun recordEngineSuccess(index: Int, engine: String, decoder: String) {
        val uriKey = uris.getOrNull(index) ?: return
        val fp = fingerprintFor(uriKey) ?: return
        app.enginePrefs.put(uriKey, fp.size, fp.modified, engine, decoder)
        android.util.Log.i(
            "PlayerActivity",
            "engine saved: $engine/$decoder file=${names.getOrElse(index) { uriKey }}"
        )
    }

    internal fun tapElapsedMs(): Long =
        if (tapAt > 0L) System.currentTimeMillis() - tapAt else 0L

    private fun routeToVlc(index: Int): Boolean {
        val name = names.getOrElse(index) { uris.getOrElse(index) { "" } }
        val mime = mimes.getOrElse(index) { "" }.lowercase()
        if (engineCoordinator.routeToVlc(index, name, mime, VLC_EXTENSIONS, VLC_MIME_TYPES)) return true
        // Same file version that LibVLC played last time: skip the slow ExoPlayer attempt.
        return savedEnginePref(index)?.engine == EnginePreferenceStore.ENGINE_VLC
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
                if (vlcActive) {
                    recordEngineSuccess(
                        ui.index,
                        EnginePreferenceStore.ENGINE_VLC,
                        if (engine.softwareDecoding) EnginePreferenceStore.DECODER_SW
                        else EnginePreferenceStore.DECODER_HW
                    )
                }
            }
            if (!playing && engine.lengthMs() > 0L) clearLoadWatch()
            if (vlcActive) {
                ui.engineLabel = if (engine.softwareDecoding) "LibVLC · SW" else "LibVLC"
            }
            val length = engine.lengthMs()
            if (length > 0L) ui.duration = length
            if (!playing) saveProgress()
            windowCtl.updatePipParams()
        }
        engine.onPositionChanged = { pos ->
            if (isUserSeeking && kotlin.math.abs(pos - userSeekTargetMs) <= USER_SEEK_TOLERANCE_MS) {
                finishUserSeek(pos)
            }
        }
        engine.onTracksChanged = { subtitleManager.refreshTracks() }
        engine.onEnded = {
            ui.ended = true
            ui.controlsVisible = true
            val uri = uris.getOrNull(ui.index)
            if (uri != null) {
                val dur = engine.lengthMs().takeIf { it > 0L } ?: ui.duration
                app.playback.save(
                    uri, dur, dur, ui.speed, ui.aspect, windowCtl.savedBrightness(),
                    finished = true,
                    subDelaySec = subtitleManager.delay(),
                    volumeBoostPct = ui.boostPercent
                )
            }
            if (sleepAndLoop.handleEnded()) {
                // A-B loop or sleep timer already acted on the end event.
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
        engine.exactSeekEnabled = app.settings.state.value.exactSeek
        vlc = engine
        return engine
    }

    /**
     * Points the UI at the right engine before a file is loaded.
     * Returns true when the LibVLC engine is active and ready to receive the file.
     */
    internal fun applyEngineFor(index: Int): Boolean {
        val useVlc = routeToVlc(index)
        if (useVlc) {
            val engine = ensureVlc()
            if (engine == null) {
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
            ui.engineLabel = exoLabel()
        }
        return vlcActive
    }

    // ------------------------------------------------------- engine accessors

    /** True once the ExoPlayer instance exists; safe to call from helper files. */
    internal fun isPlayerInitialized(): Boolean = ::player.isInitialized

    internal fun positionNow(): Long = when {
        vlcActive -> vlc?.positionMs() ?: 0L
        ::player.isInitialized -> player.currentPosition.coerceAtLeast(0L)
        else -> 0L
    }

    private fun durationNow(): Long = when {
        vlcActive -> vlc?.lengthMs()?.takeIf { it > 0L } ?: ui.duration
        ::player.isInitialized -> player.duration.takeIf { it > 0L } ?: ui.duration
        else -> ui.duration
    }

    internal fun playingNow(): Boolean = if (vlcActive) vlc?.isPlayingNow() ?: false else ::player.isInitialized && player.isPlaying

    /**
     * Longest duration we can trust for the current file: the live engine value, but never
     * smaller than the duration the saved entry carries.
     */
    private fun trustedDurationNow(): Long {
        val saved = uris.getOrNull(ui.index)?.let { app.playback.entryFor(it)?.durationMs } ?: 0L
        return maxOf(durationNow(), saved)
    }

    internal fun seekNow(ms: Long) {
        resumeCtl.allowBackwardSave()
        val max = trustedDurationNow()
        val target = if (max > 0L) ms.coerceIn(0L, max) else ms.coerceAtLeast(0L)
        if (vlcActive) {
            beginUserSeek(target)
            vlc?.exactSeekEnabled = app.settings.state.value.exactSeek
            vlc?.seekTo(target)
        } else if (::player.isInitialized) {
            player.seekTo(target)
        }
        ui.position = target
    }

    /**
     * Starts the seekbar gate for a user seek. The gate holds [ui] at the target so the
     * seekbar never snaps back to the old position while LibVLC decodes the exact frame.
     */
    private fun beginUserSeek(target: Long) {
        isUserSeeking = true
        userSeekTargetMs = target
        mainHandler.removeCallbacks(userSeekTimeout)
        mainHandler.postDelayed(userSeekTimeout, USER_SEEK_TIMEOUT_MS)
        ui.position = target
    }

    /** Ends the gate, locks the final position and saves the resume point at once. */
    private fun finishUserSeek(confirmedPos: Long) {
        if (!isUserSeeking) return
        isUserSeeking = false
        mainHandler.removeCallbacks(userSeekTimeout)
        val target = userSeekTargetMs
        userSeekTargetMs = 0L
        // The user picked this point: drop any old pending resume gate before saving.
        resumeCtl.arm(0L)
        val pos = if (confirmedPos > 0L) confirmedPos else target
        ui.position = pos
        ui.isBuffering = false
        saveProgress()
    }

    private fun cancelUserSeek() {
        if (!isUserSeeking) return
        isUserSeeking = false
        userSeekTargetMs = 0L
        mainHandler.removeCallbacks(userSeekTimeout)
    }

    internal fun speedNow(value: Float) {
        val v = value.coerceIn(0.25f, 4f)
        if (vlcActive) vlc?.setSpeed(v) else if (::player.isInitialized) player.setPlaybackSpeed(v)
    }

    internal fun startVlc(uriKey: String, entry: PlaybackEntry?, s: AppSettings) {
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
                resumeCtl.arm(decision.startMs)
            }
            ResumeAction.START -> Unit
        }
        ui.isBuffering = true
        android.util.Log.i(
            "PlayerTiming",
            "prepare engine=LibVLC +${tapElapsedMs()}ms start=${startMs}ms " +
                "file=${names.getOrElse(ui.index) { uriKey }}"
        )
        engine.load(
            Uri.parse(uriKey),
            startMs,
            ui.speed,
            preferSoftwareForCurrent,
            ui.subtitlesEnabled,
            autoplay,
            trustedDurMs = entry?.durationMs ?: 0L,
            externalSubtitle = subtitleManager.externalSubtitleUri(),
            subtitleDelaySec = subtitleManager.delay()
        )
        engine.setAspect(ui.aspect)
        ui.engineLabel = if (engine.softwareDecoding) "LibVLC · SW" else "LibVLC"
        beginLoadWatch(ui.index, ui.engineLabel ?: "LibVLC")
        engine.exactSeekEnabled = s.exactSeek
        if (entry != null && ui.duration <= 0L) ui.duration = entry.durationMs
    }

    // ------------------------------------------------------- error actions

    internal fun retryPlayback() {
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

    internal fun buildMediaItem(i: Int): MediaItem {
        val builder = MediaItem.Builder()
            .setUri(Uri.parse(uris[i]))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(titles.getOrElse(i) { "Video" })
                    .setArtist(folders.getOrElse(i) { "" })
                    .build()
            )
        val subs = subtitleManager.subtitleConfigurations()
        if (subs.isNotEmpty()) {
            runCatching { builder.setSubtitleConfigurations(subs) }
        }
        return builder.build()
    }

    private fun bindQueue(start: Int, startPositionMs: Long = 0L) {
        ui.index = start
        ui.total = uris.size
        ui.title = titles.getOrElse(start) { "Video" }
        ui.folder = folders.getOrElse(start) { "" }
        val entry = app.playback.entryFor(uris[start])
        ui.speed = entry?.speed?.takeIf { it in 0.25f..4f } ?: app.settings.state.value.defaultSpeed
        ui.aspect = entry?.aspect ?: app.settings.state.value.defaultAspect
        entry?.brightness?.takeIf { it > 0f }?.let { windowCtl.applyBrightness(it) }
        ui.boostPercent = (entry?.volumeBoostPct ?: 100).coerceIn(100, 200)
        audioEffects.setBoostPercent(ui.boostPercent)
        subtitleManager.applySavedDelay(entry?.subDelaySec ?: 0f)
        val items = uris.indices.map { i -> buildMediaItem(i) }
        // Pass the resume position to the player before prepare(). Media3 opens the source at
        // that position straight away instead of decoding from 0 and seeking after READY.
        if (!vlcActive) player.setMediaItems(items, start, startPositionMs.coerceAtLeast(0L))
        if (!vlcActive) player.setPlaybackSpeed(ui.speed)
    }

    private fun preparePlayback(start: Int) {
        val s = app.settings.state.value
        val uriKey = uris.getOrNull(start) ?: return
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
            app.playback.clearPosition(uriKey)
            resumeCtl.allowBackwardSave()
        }
        val decision = PlayerController.decideResume(entry, s.resumeMode, startFromZero)
        val startAt = if (decision.action == ResumeAction.RESUME) decision.startMs else 0L
        lastVideoDecoderName = null
        bindQueue(start, startAt)
        android.util.Log.i(
            "PlayerTiming",
            "prepare engine=${exoLabel()} +${tapElapsedMs()}ms start=${startAt}ms " +
                "file=${names.getOrElse(start) { uriKey }}"
        )
        player.prepare()
        beginLoadWatch(start, exoLabel())
        when (decision.action) {
            ResumeAction.START -> {
                pendingReadySeekMs = 0L
                ui.resumeEntry = null
                player.playWhenReady = decision.autoplay
            }
            ResumeAction.RESUME -> {
                // The start position is already in setMediaItems; no seek after READY.
                pendingReadySeekMs = 0L
                resumeCtl.arm(decision.startMs)
                resumedFor = uriKey
                player.playWhenReady = decision.autoplay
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
     * Applies the saved start position once ExoPlayer is READY and has a real duration.
     */
    internal fun applyPendingExoSeek() {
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

    /** Logs the first frame and saves which decoder worked for this file version. */
    internal fun onExoFirstFrame() {
        recordEngineSuccess(
            ui.index,
            EnginePreferenceStore.ENGINE_EXO,
            if (lastVideoDecoderWasSoftware()) EnginePreferenceStore.DECODER_SW else EnginePreferenceStore.DECODER_HW
        )
    }

    /** Single entry point for opening a queue item. */
    private fun startPlaybackAt(index: Int) {
        if (index !in uris.indices) return
        beginSelectedEngine(index, ++startGeneration)
    }

    /** Applies the one cached engine decision, then prepares that engine a single time. */
    private fun beginSelectedEngine(index: Int, gen: Int) {
        if (gen != startGeneration || isFinishing || isDestroyed) return
        if (index !in uris.indices) return
        probeHevcAsync(index)
        val saved = savedEnginePref(index)
        preferSoftwareForCurrent = saved?.decoder == EnginePreferenceStore.DECODER_SW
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

    internal fun maybeOfferResume() {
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

    internal fun applySavedStateForCurrent() {
        val uri = uris.getOrNull(ui.index) ?: return
        val s = app.settings.state.value
        val entry = app.playback.entryFor(uri)
        ui.speed = entry?.speed?.takeIf { it in 0.25f..4f } ?: s.defaultSpeed
        speedNow(ui.speed)
        if (!userAspectOverride) ui.aspect = entry?.aspect ?: s.defaultAspect
        val b = entry?.brightness ?: -1f
        windowCtl.applyBrightness(if (b > 0f) b else -1f)
        // Per-video audio boost and subtitle delay are restored with the file.
        ui.boostPercent = (entry?.volumeBoostPct ?: 100).coerceIn(100, 200)
        audioEffects.setBoostPercent(ui.boostPercent)
        subtitleManager.applySavedDelay(entry?.subDelaySec ?: 0f)
        subtitleManager.applySubtitleStyle()
        subtitleManager.refreshTracks()
    }

    internal fun playIndex(index: Int, keepAwake: Boolean) {
        if (index !in uris.indices) return
        cancelUserSeek()
        saveProgress()
        resumeCtl.arm(0L)
        ui.error = null
        ui.ended = false
        resumedFor = null
        val entry = app.playback.entryFor(uris[index])
        ui.speed = entry?.speed?.takeIf { it in 0.25f..4f } ?: app.settings.state.value.defaultSpeed
        ui.aspect = entry?.aspect ?: app.settings.state.value.defaultAspect
        windowCtl.applyBrightness(entry?.brightness?.takeIf { it > 0f } ?: -1f)
        ui.index = index
        applySmartOrientation(index)
        probeHevcAsync(index)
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

    /** Rebinds the current ExoPlayer item with a freshly shifted subtitle, at the same position. */
    private fun rebuildCurrentItemFromSubtitle() {
        if (vlcActive || !::player.isInitialized) return
        if (player.playbackState != Player.STATE_READY) return
        val pos = positionNow()
        val wasPlaying = player.playWhenReady
        player.setMediaItem(buildMediaItem(ui.index), pos)
        player.prepare()
        player.playWhenReady = wasPlaying
    }

    // ---------------------------------------------------------------- window

    internal fun applyAspect(aspect: String) = windowCtl.applyAspect(aspect, vlcActive)

    internal fun enterPip() = windowCtl.enterPip()

    internal fun rotateScreen() = windowCtl.rotateScreen()

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        windowCtl.onUserLeaveHint()
    }

    override fun onPictureInPictureModeChanged(isInPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPip, newConfig)
        windowCtl.onPipChanged(isInPip)
    }

    // ---------------------------------------------------------------- lifecycle

    private fun startProgressLoop() {
        if (saveJobStarted) return
        saveJobStarted = true
        lifecycleScope.launch {
            var immersiveTick = 0
            while (true) {
                if (isUserSeeking) {
                    // Hold the seekbar at the requested target until LibVLC confirms it.
                    val pos = positionNow()
                    if (kotlin.math.abs(pos - userSeekTargetMs) <= USER_SEEK_TOLERANCE_MS) {
                        finishUserSeek(pos)
                    } else {
                        ui.position = userSeekTargetMs
                    }
                } else {
                    ui.position = positionNow()
                }
                val d = durationNow()
                if (d > 0) ui.duration = d
                if (!vlcActive && pendingReadySeekMs > 0L) applyPendingExoSeek()
                trackStall(ui.position)
                sleepAndLoop.checkLoop(ui.position)
                val now = System.currentTimeMillis()
                if (now - lastSavedAt > PROGRESS_SAVE_MS) {
                    lastSavedAt = now
                    saveProgress()
                }
                if (immersiveTick++ % 4 == 0) windowCtl.reassertImmersive()
                delay(250)
            }
        }
    }

    internal fun saveProgress(sync: Boolean = false) {
        val uri = uris.getOrNull(ui.index) ?: return
        // Do not save the old clock while a user seek is still decoding to its target.
        if (isUserSeeking) return
        if (resumeCtl.targetPending(positionNow())) return
        val pos = positionNow()
        val dur = durationNow()
        if (pos <= 0L && dur <= 0L) return
        val saved = app.playback.entryFor(uri)?.positionMs ?: 0L
        if (resumeCtl.wouldJumpBackwards(saved, pos)) return
        // Writes are asynchronous on Dispatchers.IO; "sync" no longer blocks the UI thread.
        app.playback.save(
            uri, pos, dur, ui.speed, ui.aspect, windowCtl.savedBrightness(), sync = sync,
            subDelaySec = subtitleManager.delay(),
            volumeBoostPct = ui.boostPercent
        )
    }

    private fun pausePlaybackNow() {
        if (vlcActive) vlc?.pause() else if (::player.isInitialized) player.pause()
    }

    internal fun resumeFromEntry(entry: PlaybackEntry) {
        ui.resumeEntry = null
        resumeCtl.arm(entry.positionMs)
        // The resume prompt parks a slow file on its first frame, so give the load watchdog a
        // fresh budget: an old deadline firing right here used to escalate to a reload at 0.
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
            pendingReadySeekMs = entry.positionMs
            player.playWhenReady = false
        }
        resumedFor = uris.getOrNull(ui.index)
    }

    internal fun restartFromEntry() {
        ui.resumeEntry = null
        pendingReadySeekMs = 0L
        resumeCtl.arm(0L)
        // Restart means forget the position: otherwise a later open would still offer it.
        uris.getOrNull(ui.index)?.let { app.playback.clearPosition(it) }
        seekNow(0L)
        resumedFor = uris.getOrNull(ui.index)
        if (vlcActive) vlc?.play() else if (::player.isInitialized) player.playWhenReady = true
    }

    internal fun takeScreenshot() = frameCapture.takeScreenshot {
        storagePermissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    internal fun pickSubtitle() {
        ui.panel = PlayerPanel.TRACKS
        runCatching { subtitlePicker.launch(arrayOf("*/*")) }
            .onFailure {
                ui.hud = "No file picker available"
                ui.hudUntil = System.currentTimeMillis() + 1800
            }
    }

    internal fun finishPlayer() {
        PlaybackService.stop(this)
        saveProgress(sync = true)
        // Opened from the library this activity is not the task root, so a plain finish returns
        // to the library with its scroll position intact. Opened from "open with"/share it owns
        // its own task and has to take that task down with it.
        if (!isInPictureInPictureMode && isTaskRoot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            finishAndRemoveTask()
        } else {
            finish()
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        windowCtl.hideSystemBars()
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
        if (hasFocus) windowCtl.hideSystemBars()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        windowCtl.hideSystemBars()
        mainHandler.postDelayed({ windowCtl.reassertImmersive() }, 300L)
    }

    override fun onPause() {
        super.onPause()
        engineCoordinator.cancelFirstFrameWatchdog()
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
        mainHandler.removeCallbacks(userSeekTimeout)
        mainHandler.removeCallbacksAndMessages(null)
        engineCoordinator.removeAll()
        sleepAndLoop.removeCallbacks()
        subtitleManager.release()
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

    /**
     * Smart auto-orientation on launch: landscape videos (movies/series) use sensor landscape,
     * vertical videos (reels/camera clips) use portrait. Rotation metadata (90/270) is applied
     * before the width/height comparison inside [VideoOrientation].
     */
    private fun applySmartOrientation(index: Int) {
        val uri = uris.getOrNull(index) ?: return
        val landscape = VideoOrientation.isLandscape(
            this,
            Uri.parse(uri),
            widths.getOrElse(index) { 0 },
            heights.getOrElse(index) { 0 }
        )
        VideoOrientation.apply(this, landscape)
    }

    private fun isSoftwareCodec(name: String): Boolean = CodecSupport.isSoftwareCodec(name)

    /** True for decoder names that belong to a video codec, not an audio one. */
    private fun isVideoDecoderName(name: String): Boolean {
        val n = name.lowercase()
        return VIDEO_CODEC_MARKERS.any { n.contains(it) }
    }

    internal fun lastVideoDecoderWasSoftware(): Boolean {
        val name = lastVideoDecoderName ?: return preferSoftwareForCurrent
        return isSoftwareCodec(name)
    }
}
