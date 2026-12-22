package com.liquidplayer.app.ui.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.View
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import org.videolan.libvlc.interfaces.IMedia

/**
 * Fallback playback engine built on LibVLC.
 *
 * ExoPlayer (Media3) stays the primary engine because it uses the device's hardware
 * decoders. LibVLC is created for containers Media3 commonly refuses on Android
 * (AVI, WMV/ASF, FLV, MPEG-PS, TS/M2TS, VOB, OGV and friends) or when the user taps
 * "Try VLC engine" on a failed file. LibVLC carries its own software decoders, so it
 * plays far more formats, but it is still bound by the CPU of the device: 4K/8K and AV1
 * playback quality depends entirely on the phone. Nothing here guarantees universal support.
 *
 * Robustness notes for this class:
 *  - MediaStore files arrive as content:// uris. Those are opened through a real file
 *    descriptor (and kept open for the whole session) instead of being handed to libvlc
 *    as a "content://" location string, which the bundled native stack cannot always open.
 *  - Views are attached only once the VLCVideoLayout is really in a window; attaching a
 *    surface that has no window leaves libvlc without a video output (black screen, audio
 *    only) until the next reload.
 *  - Hardware decoding is tried first when the caller allows it (softwareDecode == false), and
 *    automatically falls back once to software at the current position on EncounteredError.
 *    When softwareDecode == true the hardware decoder is disabled up front.
 */
class VlcEngine(context: Context) {

    companion object {
        private const val TAG = "VlcEngine"
        /** How long libvlc may take to open a (possibly 4K HEVC) input before the first seek. */
        private const val OPEN_GRACE_MS = 1500L
        /**
         * When the file was opened with :start-time, libvlc's demuxer already seeks there.
         * Wait this long for it to land before issuing setTime(), which would be a second
         * seek and a re-buffer cycle.
         */
        private const val START_TIME_GRACE_MS = 3000L
        /** A seek counts as landed when the clock is this close to the target. */
        private const val SEEK_TOLERANCE_MS = 4000L
        /** Exact (precise) seeks land within this distance; matches the player seekbar gate. */
        private const val EXACT_SEEK_TOLERANCE_MS = 1000L
        /** Real setTime() attempts for one resume point, spaced out so the demuxer can catch up. */
        private const val MAX_SEEK_ATTEMPTS = 4
        private const val SEEK_RETRY_MS = 1200L
        /** Precise seeking decodes from the keyframe, so retry slower to avoid restarting it. */
        private const val EXACT_SEEK_RETRY_MS = 2500L
        /** Absolute budget for one pending resume seek; after this the clock wins. */
        private const val SEEK_TOTAL_BUDGET_MS = 12000L
    }

    var onStateChanged: (() -> Unit)? = null
    var onTracksChanged: (() -> Unit)? = null
    var onEnded: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    /** Called on LibVLC TimeChanged / PositionChanged with the current clock in ms. */
    var onPositionChanged: ((Long) -> Unit)? = null

    /** True: precise seek (decode to the target). False: fast keyframe seek. */
    var exactSeekEnabled: Boolean = true

    private val appContext: Context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val libVlc: LibVLC = LibVLC(
        appContext,
        arrayListOf(
            // No global --input-fast-seek: it forces keyframe seeks and fights precise seeking.
            // The fast flag is passed per seek through setTime(time, fast).
            "--file-caching=1000",
            "--audio-time-stretch",
            "--no-sub-autodetect-file",
            "--no-video-title-show"
        )
    )

    private val mediaPlayer = MediaPlayer(libVlc)
    val surface: VLCVideoLayout = VLCVideoLayout(context)

    private var released = false
    private var viewsAttached = false
    private var currentUri: Uri? = null
    private var openFd: ParcelFileDescriptor? = null
    private var lastStartMs = 0L
    /**
     * Duration we already know for this file (from the saved playback entry / MediaStore).
     * Unlike libvlc's live length this does not grow while a fragmented file is being parsed,
     * so it is the only value allowed to limit a seek target.
     */
    private var lastTrustedDurMs = 0L
    /** How many times this open re-opened itself because setTime() never landed (max 1). */
    private var resumeReloads = 0
    private var lastSpeed = 1f
    private var lastSubtitles = true
    private var lastAutoplay = true
    private var lastSoftwareDecode = false
    private var lastExternalSubtitle: Uri? = null
    private var lastSubtitleDelaySec = 0f
    /** Hardware decoding is attempted once per open; after that it stays in software mode. */
    private var hwFallbackUsed = false

    /**
     * A start / seek position that still has to be delivered to libvlc. libvlc silently drops
     * MediaPlayer.setTime() before the input has been opened and demuxed, which is exactly the
     * window in which a resumed file is being opened: the seek was lost and the video restarted
     * at 0. The target is kept here and re-applied on every state event until the reported time
     * actually reaches it.
     */
    private var pendingSeekMs = 0L
    private var pendingSeekTries = 0
    /** True only for a user seek: initial resume seeks are fast keyframe seeks. */
    private var pendingSeekPrecise = false
    /** When the current pending seek was armed (0 = none), used for the total budget. */
    private var pendingSeekArmedAt = 0L
    /** Earliest time the next setTime() retry may be issued for the pending seek. */
    private var pendingSeekNextAttemptAt = 0L
    /** True once the single wait for the demuxer to open has been used for this seek. */
    private var openGraceUsed = false
    /** True when the current media was opened with :start-time (resume point in demuxer). */
    private var startTimeHintUsed = false
    private var loadStartedAt = 0L
    private var firstPlayingLogged = false
    private val pendingSeekTask = Runnable { applyPendingSeek() }

    /** True when this engine is currently driving libvlc's software decoders. */
    var softwareDecoding: Boolean = false
        private set

    init {
        mediaPlayer.setEventListener(object : MediaPlayer.EventListener {
            override fun onEvent(event: MediaPlayer.Event) {
                if (released) return
                // Cheap main-thread callback used by the player's user-seek gate.
                if (event.type == MediaPlayer.Event.TimeChanged ||
                    event.type == MediaPlayer.Event.PositionChanged
                ) {
                    onPositionChanged?.invoke(positionMs())
                }
                if (event.type == MediaPlayer.Event.Vout) {
                    Log.i("PlayerTiming", "LibVLC vout +${System.currentTimeMillis() - loadStartedAt}ms")
                }
                if (event.type == MediaPlayer.Event.Playing && !firstPlayingLogged) {
                    firstPlayingLogged = true
                    Log.i("PlayerTiming", "LibVLC playing +${System.currentTimeMillis() - loadStartedAt}ms")
                }
                if (event.type != MediaPlayer.Event.EncounteredError) applyPendingSeek()
                when (event.type) {
                    MediaPlayer.Event.Playing,
                    MediaPlayer.Event.Paused,
                    MediaPlayer.Event.Stopped,
                    MediaPlayer.Event.Buffering,
                    MediaPlayer.Event.LengthChanged -> onStateChanged?.invoke()
                    MediaPlayer.Event.ESAdded,
                    MediaPlayer.Event.ESDeleted,
                    MediaPlayer.Event.ESSelected,
                    MediaPlayer.Event.Vout -> onTracksChanged?.invoke()
                    MediaPlayer.Event.EndReached -> onEnded?.invoke()
                    MediaPlayer.Event.EncounteredError -> handleEncounteredError()
                    else -> Unit
                }
            }
        })
        surface.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = attachViews()
            override fun onViewDetachedFromWindow(v: View) = Unit
        })
    }

    private fun attachViews() {
        if (released || viewsAttached) return
        if (!surface.isAttachedToWindow) return
        runCatching { mediaPlayer.attachViews(surface, null, true, false) }
            .onSuccess { viewsAttached = true }
            .onFailure {
                Log.w(TAG, "attachViews failed", it)
                onError?.invoke("LibVLC could not attach its video surface (${it.javaClass.simpleName}).")
            }
    }

    /**
     * Hardware decoding error: retry once in software mode at the current position before
     * reporting a final error. Software mode errors are final and go straight to the UI.
     */
    private fun handleEncounteredError() {
        if (!softwareDecoding && !hwFallbackUsed) {
            hwFallbackUsed = true
            val uri = currentUri
            if (uri != null) {
                val live = positionMs()
                val at = if (live > 1000L) live else maxOf(lastStartMs, pendingSeekMs)
                Log.w(TAG, "hardware decode failed, falling back to software at ${at}ms")
                onStateChanged?.invoke()
                load(
                    uri = uri,
                    startMs = at,
                    speed = lastSpeed,
                    softwareDecode = true,
                    subtitlesEnabled = lastSubtitles,
                    autoplay = lastAutoplay,
                    trustedDurMs = lastTrustedDurMs,
                    externalSubtitle = lastExternalSubtitle,
                    subtitleDelaySec = lastSubtitleDelaySec,
                    resetHwFallback = false
                )
                return
            }
        }
        onError?.invoke(
            "LibVLC could not decode this file in software mode. The codec is not supported on this device."
        )
    }

    private fun closeFd() {
        runCatching { openFd?.close() }
        openFd = null
    }

    /**
     * Builds a Media for the given uri. content:// uris are opened as a file descriptor,
     * which is what libvlc can actually read; plain file/http uris go through the location
     * constructor.
     */
    private fun buildMedia(uri: Uri): Media {
        closeFd()
        if (uri.scheme == "content") {
            val pfd = runCatching { appContext.contentResolver.openFileDescriptor(uri, "r") }
                .onFailure { Log.w(TAG, "openFileDescriptor failed for $uri", it) }
                .getOrNull()
            if (pfd != null) {
                openFd = pfd
                return runCatching { Media(libVlc, pfd.fileDescriptor) }
                    .getOrElse {
                        Log.w(TAG, "Media(fd) failed, falling back to uri", it)
                        closeFd()
                        Media(libVlc, uri)
                    }
            }
        }
        return Media(libVlc, uri)
    }

    /** LibVLC needs a real path (or fd): copy a content:// subtitle into the cache dir. */
    private fun subtitleLocalPath(uri: Uri): String {
        if (uri.scheme == "file") return uri.path ?: uri.toString()
        val dir = java.io.File(appContext.cacheDir, "subs").apply { mkdirs() }
        val name = uri.lastPathSegment?.substringAfterLast('/')?.replace(Regex("[^A-Za-z0-9._-]"), "_")
            ?: "external.srt"
        val out = java.io.File(dir, "vlc_${name.hashCode()}_$name")
        if (!out.exists() || out.length() == 0L) {
            runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
        return out.absolutePath
    }

    fun load(
        uri: Uri,
        startMs: Long,
        speed: Float,
        softwareDecode: Boolean,
        subtitlesEnabled: Boolean,
        autoplay: Boolean,
        trustedDurMs: Long = 0L,
        externalSubtitle: Uri? = null,
        subtitleDelaySec: Float = 0f,
        resetHwFallback: Boolean = true
    ) {
        if (released) return
        if (currentUri != uri) {
            resumeReloads = 0
            hwFallbackUsed = false
        }
        if (resetHwFallback) hwFallbackUsed = false
        currentUri = uri
        loadStartedAt = System.currentTimeMillis()
        firstPlayingLogged = false
        lastStartMs = startMs.coerceAtLeast(0L)
        startTimeHintUsed = lastStartMs > 1000L
        lastTrustedDurMs = trustedDurMs.coerceAtLeast(0L)
        lastSpeed = speed.coerceIn(0.25f, 4f)
        lastSubtitles = subtitlesEnabled
        lastAutoplay = autoplay
        lastSoftwareDecode = softwareDecode || hwFallbackUsed
        lastExternalSubtitle = externalSubtitle
        lastSubtitleDelaySec = subtitleDelaySec.coerceIn(-5f, 5f)
        softwareDecoding = lastSoftwareDecode

        runCatching { mediaPlayer.stop() }
        val media = runCatching { buildMedia(uri) }.getOrElse { error ->
            Log.e(TAG, "cannot build media for $uri", error)
            onError?.invoke("LibVLC could not open this file (${error.javaClass.simpleName}).")
            return
        }
        if (softwareDecoding) {
            runCatching { media.setHWDecoderEnabled(false, false) }
            runCatching { media.addOption(":avcodec-hw=none") }
        } else {
            // Respect the caller: try hardware first. handleEncounteredError() falls back once.
            runCatching { media.setHWDecoderEnabled(true, false) }
        }
        // avcodec-fast allows speed tricks (frame skipping). It is independent of avcodec-hw=none
        // and off by default; keep it explicitly off for exact seeking so decoded frames match time.
        if (exactSeekEnabled) runCatching { media.addOption(":no-avcodec-fast") }
        runCatching { media.addOption(":no-sub-autodetect-file") }
        if (lastSubtitleDelaySec != 0f) {
            runCatching { media.addOption(":sub-delay=${lastSubtitleDelaySec}") }
        }
        lastExternalSubtitle?.let { sub ->
            runCatching {
                val path = subtitleLocalPath(sub)
                media.addSlave(IMedia.Slave(IMedia.Slave.Type.Subtitle, 4, path))
            }.onFailure { Log.w(TAG, "addSlave failed for $sub", it) }
        }
        if (startTimeHintUsed) {
            runCatching { media.addOption(":start-time=${lastStartMs / 1000.0}") }
        }
        mediaPlayer.setMedia(media)
        runCatching { media.release() }
        runCatching { mediaPlayer.setRate(lastSpeed) }
        if (!subtitlesEnabled) runCatching { mediaPlayer.setSpuTrack(-1) }
        if (surface.isAttachedToWindow) attachViews()
        mediaPlayer.play()
        // With :start-time the demuxer seeks itself; the pending seek only fires if the clock
        // does not land near the start point. Initial resume uses a fast seek, not a precise
        // decode-to-frame seek, so the first frame arrives sooner.
        if (lastStartMs > 0L) armPendingSeek(lastStartMs, precise = false) else pendingSeekMs = 0L
        if (!autoplay) {
            // Resume prompt is showing: park on the first frame instead of playing under it.
            main.postDelayed({
                if (!released && !lastAutoplay) runCatching { mediaPlayer.pause() }
            }, 120L)
        }
    }

    fun reload(software: Boolean? = null) {
        val uri = currentUri ?: return
        load(
            uri, lastStartMs, lastSpeed, software ?: lastSoftwareDecode, lastSubtitles, lastAutoplay,
            lastTrustedDurMs, lastExternalSubtitle, lastSubtitleDelaySec,
            resetHwFallback = true
        )
    }

    /** Sets the external subtitle file and reloads the current media at the same position. */
    fun setExternalSubtitle(sub: Uri?) {
        lastExternalSubtitle = sub
        val uri = currentUri ?: return
        val live = positionMs()
        val at = if (live > 1000L) live else lastStartMs
        load(
            uri, at, lastSpeed, lastSoftwareDecode, lastSubtitles, lastAutoplay, lastTrustedDurMs,
            lastExternalSubtitle, lastSubtitleDelaySec, resetHwFallback = false
        )
    }

    /** Applies a subtitle delay in seconds (-5..+5) and reloads at the current position. */
    fun setSubtitleDelay(seconds: Float) {
        lastSubtitleDelaySec = seconds.coerceIn(-5f, 5f)
        val uri = currentUri ?: return
        if (lastExternalSubtitle == null) return
        val live = positionMs()
        val at = if (live > 1000L) live else lastStartMs
        load(
            uri, at, lastSpeed, lastSoftwareDecode, lastSubtitles, lastAutoplay, lastTrustedDurMs,
            lastExternalSubtitle, lastSubtitleDelaySec, resetHwFallback = false
        )
    }

    /** Forces software decoding for the current file (used when hardware decode failed). */
    fun forceSoftware() {
        val uri = currentUri ?: return
        // Keep the position the user was actually at: after a failed hardware open libvlc
        // reports time 0, and reloading from 0 would throw the resume point away.
        val live = positionMs()
        val at = if (live > 1000L) live else lastStartMs
        load(
            uri, at, lastSpeed, true, lastSubtitles, lastAutoplay, lastTrustedDurMs,
            lastExternalSubtitle, lastSubtitleDelaySec, resetHwFallback = true
        )
    }

    fun play() {
        if (released) return
        lastAutoplay = true
        runCatching { mediaPlayer.play() }
    }

    fun pause() {
        if (released) return
        lastAutoplay = false
        runCatching { mediaPlayer.pause() }
    }

    fun stop() {
        if (released) return
        runCatching { mediaPlayer.stop() }
    }

    fun seekTo(ms: Long) {
        if (released) return
        startTimeHintUsed = false
        // User seeks respect the Exact Seek setting; initial resume never uses precise seek.
        armPendingSeek(ms, precise = exactSeekEnabled)
    }

    /** Resume a paused file at [ms] and start playing it. */
    fun resumeAt(ms: Long) {
        if (released) return
        startTimeHintUsed = false
        armPendingSeek(ms, precise = false)
        lastAutoplay = true
        runCatching { mediaPlayer.play() }
        applyPendingSeek()
    }

    /**
     * Targets [ms] as the playback position. The seek itself is only applied once libvlc has a
     * live input (and re-applied until the clock really sits at that point), because setTime()
     * on a media that is still opening is thrown away.
     *
     * The target is never clamped against libvlc's own length. For fragmented MP4 (and any
     * file still being parsed) libvlc reports a provisional length that grows over time, and
     * clamping a 25:17 resume to "length - 1s" is exactly what made resume land at ~20:12 and,
     * when the provisional length was a few seconds, at 0.
     */
    private fun armPendingSeek(ms: Long, precise: Boolean = false) {
        pendingSeekPrecise = precise
        var target = ms.coerceAtLeast(0L)
        // Only a duration we already trust (the saved entry's own duration) may limit the
        // target; libvlc's live length is provisional while the file is being parsed.
        if (lastTrustedDurMs > 0L && target > lastTrustedDurMs) target = lastTrustedDurMs
        if (target == 0L) {
            // Zero is not held in pendingSeekMs (0 means "no pending seek"), so apply it now.
            pendingSeekMs = 0L
            pendingSeekTries = 0
            pendingSeekNextAttemptAt = 0L
            startTimeHintUsed = false
            lastStartMs = 0L
            if (lengthMs() > 0L) runCatching { mediaPlayer.setTime(0L, !precise) }
            return
        }
        pendingSeekMs = target
        pendingSeekTries = 0
        pendingSeekNextAttemptAt = 0L
        openGraceUsed = false
        pendingSeekArmedAt = if (target > 0L) System.currentTimeMillis() else 0L
        if (target > 0L) lastStartMs = target
        applyPendingSeek()
    }

    private fun applyPendingSeek() {
        if (released || pendingSeekMs <= 0L) return
        val target = pendingSeekMs
        val pos = positionMs()
        val precise = pendingSeekPrecise
        val tolerance = if (precise) EXACT_SEEK_TOLERANCE_MS else SEEK_TOLERANCE_MS
        // Absolute distance, not >=: a backward seek starts above the target and must still
        // be issued instead of being mistaken for an already reached resume point.
        if (kotlin.math.abs(pos - target) <= tolerance) {
            // Only now, with the clock actually at the target, is the pending seek dropped.
            Log.i(TAG, "seek position reached: pos=$pos target=${target}ms")
            pendingSeekMs = 0L
            pendingSeekNextAttemptAt = 0L
            resumeReloads = 0
            startTimeHintUsed = false
            return
        }
        val now = System.currentTimeMillis()
        if (pendingSeekArmedAt == 0L) pendingSeekArmedAt = now
        val elapsed = now - pendingSeekArmedAt
        if (elapsed > SEEK_TOTAL_BUDGET_MS) {
            abandonPendingSeek(target)
            return
        }
        // Input not demuxed yet (length still 0): setTime() would be thrown away, so waiting
        // does not consume an attempt.
        if (lengthMs() <= 0L) {
            if (!openGraceUsed) {
                openGraceUsed = true
                schedulePendingSeek(if (startTimeHintUsed) START_TIME_GRACE_MS else OPEN_GRACE_MS)
            } else {
                schedulePendingSeek(SEEK_RETRY_MS)
            }
            return
        }
        // Opened with :start-time: wait for the demuxer to land on the start point. A seek is
        // issued only when the grace window ends and the clock is still not at the target.
        if (startTimeHintUsed && pendingSeekTries == 0 && elapsed < START_TIME_GRACE_MS) {
            schedulePendingSeek((START_TIME_GRACE_MS - elapsed).coerceAtLeast(250L))
            return
        }
        // Grace is over and :start-time did not land: one fast seek, then no more hint waits.
        if (startTimeHintUsed) startTimeHintUsed = false
        val forceFast = !precise
        // Every player event calls this. Do not re-issue setTime() while a precise seek is
        // still decoding / retrying; wait for the scheduled attempt slot instead.
        if (pendingSeekTries > 0 && now < pendingSeekNextAttemptAt) {
            schedulePendingSeek((pendingSeekNextAttemptAt - now).coerceAtLeast(100L))
            return
        }
        if (pendingSeekTries >= MAX_SEEK_ATTEMPTS) {
            abandonPendingSeek(target)
            return
        }
        val retryMs = if (precise) EXACT_SEEK_RETRY_MS else SEEK_RETRY_MS
        pendingSeekTries++
        pendingSeekNextAttemptAt = now + retryMs
        // Initial resume: fast = true (keyframe, quick first frame).
        // User seek with Exact Seek on: fast = false (decode to the exact timestamp).
        runCatching { mediaPlayer.setTime(target, forceFast) }
        schedulePendingSeek(retryMs)
    }

    /**
     * setTime() never landed. Instead of quietly continuing from wherever libvlc happens to be
     * (the bug: 25:17 opened at 20:12), re-open the file with :start-time so the demuxer itself
     * starts at the saved point. Allowed once per open, so a broken file cannot loop.
     */
    private fun abandonPendingSeek(target: Long) {
        pendingSeekMs = 0L
        if (target <= 0L || resumeReloads > 0) return
        val uri = currentUri ?: return
        resumeReloads++
        load(
            uri, target, lastSpeed, lastSoftwareDecode, lastSubtitles, lastAutoplay,
            lastTrustedDurMs, lastExternalSubtitle, lastSubtitleDelaySec, resetHwFallback = false
        )
    }

    private fun schedulePendingSeek(delayMs: Long) {
        if (released || pendingSeekMs <= 0L) return
        main.removeCallbacks(pendingSeekTask)
        main.postDelayed(pendingSeekTask, delayMs)
    }

    fun positionMs(): Long = runCatching { mediaPlayer.time }.getOrDefault(0L).coerceAtLeast(0L)

    fun lengthMs(): Long = runCatching { mediaPlayer.length }.getOrDefault(0L).coerceAtLeast(0L)

    fun isPlayingNow(): Boolean = runCatching { mediaPlayer.isPlaying }.getOrDefault(false)

    fun setSpeed(speed: Float) {
        if (released) return
        lastSpeed = speed.coerceIn(0.25f, 4f)
        runCatching { mediaPlayer.setRate(lastSpeed) }
    }

    fun setAspect(aspect: String) {
        if (released) return
        val scale = when (aspect) {
            "Crop" -> MediaPlayer.ScaleType.SURFACE_FILL
            "Stretch" -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
            "16:9" -> MediaPlayer.ScaleType.SURFACE_16_9
            "4:3" -> MediaPlayer.ScaleType.SURFACE_4_3
            else -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
        }
        runCatching { mediaPlayer.setVideoScale(scale) }
    }

    fun audioOptions(): List<TrackOption> {
        val tracks = runCatching { mediaPlayer.audioTracks }.getOrNull() ?: return emptyList()
        val current = runCatching { mediaPlayer.audioTrack }.getOrDefault(-1)
        return tracks.mapNotNull { track ->
            track ?: return@mapNotNull null
            TrackOption("a:${track.id}", track.name ?: "Audio ${track.id}", track.id == current)
        }
    }

    fun textOptions(): List<TrackOption> {
        val tracks = runCatching { mediaPlayer.spuTracks }.getOrNull() ?: return emptyList()
        val current = runCatching { mediaPlayer.spuTrack }.getOrDefault(-1)
        return tracks.mapNotNull { track ->
            track ?: return@mapNotNull null
            val label = track.name?.takeIf { it.isNotBlank() } ?: "Subtitle ${track.id}"
            TrackOption("t:${track.id}", label, track.id == current && current >= 0)
        }
    }

    fun selectAudio(id: String) {
        val value = id.toIntOrNull() ?: return
        runCatching { mediaPlayer.setAudioTrack(value) }
    }

    fun selectText(id: String?) {
        val value = id?.toIntOrNull() ?: -1
        runCatching { mediaPlayer.setSpuTrack(value) }
    }

    fun release() {
        if (released) return
        released = true
        runCatching { main.removeCallbacksAndMessages(null) }
        runCatching { mediaPlayer.setEventListener(null) }
        runCatching { mediaPlayer.stop() }
        runCatching { mediaPlayer.detachViews() }
        runCatching { mediaPlayer.release() }
        runCatching { libVlc.release() }
        closeFd()
    }
}
