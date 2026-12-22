package com.liquidplayer.app.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquidplayer.app.data.AppSettings
import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.formatDuration
import com.liquidplayer.app.ui.components.ChipLabel
import com.liquidplayer.app.ui.components.GlassCard
import com.liquidplayer.app.ui.components.GlassIconButton
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.LocalReducedMotion
import com.liquidplayer.app.ui.theme.Motion
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Drag gesture axis lock, see the gesture surface in PlayerOverlay.
/**
 * What the current surface drag is doing. Decided once, the first time the finger leaves the
 * touch slop, and then kept for the whole gesture so two actions can never fight each other.
 */
private enum class SurfaceGesture { NONE, SEEK, VOLUME, BRIGHTNESS, ZOOM, IGNORE }

/** A full screen height of vertical travel covers 140% of the level, so a short flick moves a bit. */
private const val VERTICAL_SWING = 1.4f
/** A full screen width of horizontal travel scrubs this many seconds. */
private const val HORIZONTAL_SWING_SECONDS = 90f
/** Never drag the window to pure black: it reads as a frozen player. */
private const val MIN_PLAYER_BRIGHTNESS = 0.02f

enum class PlayerPanel { NONE, SPEED, ASPECT, TRACKS, AUDIO, TOOLS }

data class TrackOption(val id: String, val label: String, val selected: Boolean)

/** What a live HUD readout is showing: a bar for a level, plain text for anything else. */
enum class HudKind { TEXT, VOLUME, BRIGHTNESS, SEEK }

class PlayerUiState {
    var title by mutableStateOf("Video")
    var folder by mutableStateOf("")
    var index by mutableStateOf(0)
    var total by mutableStateOf(0)
    var isPlaying by mutableStateOf(false)
    var isBuffering by mutableStateOf(false)
    /** Human readable "what is the engine doing right now" line shown under the spinner. */
    var loadStage by mutableStateOf<String?>(null)
    /** Wall clock of the current load attempt, used to show elapsed seconds. */
    var loadSince by mutableStateOf(0L)
    var controlsVisible by mutableStateOf(true)
    var locked by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var inPip by mutableStateOf(false)
    var boosting by mutableStateOf(false)
    var position by mutableStateOf(0L)
    var duration by mutableStateOf(0L)
    var speed by mutableStateOf(1f)
    var aspect by mutableStateOf("Fit")
    var brightness by mutableStateOf(0.5f)
    var volume by mutableStateOf(0.5f)
    var zoom by mutableStateOf(1f)
    var videoRatio by mutableStateOf(0f)
    var error by mutableStateOf<String?>(null)
    var canTryVlc by mutableStateOf(false)
    var canSoftware by mutableStateOf(false)
    var engineLabel by mutableStateOf("ExoPlayer")
    var panel by mutableStateOf(PlayerPanel.NONE)
    var resumeEntry by mutableStateOf<PlaybackEntry?>(null)
    private var hudText by mutableStateOf<String?>(null)
    var hudKind by mutableStateOf(HudKind.TEXT)
    /** 0..1 fill for the HUD level bar; only read when [hudKind] is not TEXT. */
    var hudLevel by mutableStateOf(0f)
    var hudUntil by mutableStateOf(0L)

    /**
     * Temporary readout shown over the picture. Any text that is not a volume/brightness level
     * drops the HUD back to plain text, so a stale bar can never sit under "Zoom reset".
     */
    var hud: String?
        get() = hudText
        set(value) {
            hudText = value
            if (value == null || !(value.startsWith("Volume") || value.startsWith("Brightness"))) {
                hudKind = HudKind.TEXT
            }
        }
    var hideAt by mutableStateOf(0L)
    var seekDeltaSec by mutableStateOf(0)
    /** Double-tap seek ripple token: increments on every tap so the badge pops each time. */
    var tapSeekSeq by mutableStateOf(0)
    /** -1 = back, +1 = forward for the latest double tap. */
    var tapSeekDir by mutableStateOf(0)
    /** Accumulated double-tap seek amount in seconds (+10, +20, +30...). */
    var tapSeekTotalSec by mutableStateOf(0)
    /** Increments when zoom crosses past 1x or is reset, to bounce the reset pill. */
    var zoomPulseSeq by mutableStateOf(0)
    var audioTracks: List<TrackOption> by mutableStateOf(emptyList())
    var textTracks: List<TrackOption> by mutableStateOf(emptyList())
    var subtitlesEnabled by mutableStateOf(true)
    var subtitleSizeIndex by mutableStateOf(1)
    var subtitleDelaySec by mutableStateOf(0f)
    var externalSubtitleName by mutableStateOf<String?>(null)
    var boostPercent by mutableStateOf(100)
    var eqPreset by mutableStateOf("Normal")
    var eqLevels by mutableStateOf(listOf(0f, 0f, 0f, 0f, 0f))
    /** Human readable sleep timer status ("14:32 left" or "End of video"), null when off. */
    var sleepTimerLabel by mutableStateOf<String?>(null)
    var sleepTimerEndOfVideo by mutableStateOf(false)
    var abA by mutableStateOf<Long?>(null)
    var abB by mutableStateOf<Long?>(null)
    var abLoop by mutableStateOf(false)
}

class PlayerActions(
    val togglePlay: () -> Unit,
    val seekTo: (Long) -> Unit,
    val seekBy: (Long) -> Unit,
    /** Double-tap seek: -1 = back, +1 = forward. Repeated taps accumulate (10s, 20s, 30s). */
    val doubleTapSeek: (Int) -> Unit,
    val setSpeed: (Float) -> Unit,
    val setAspect: (String) -> Unit,
    val cycleAspect: () -> Unit,
    val toggleLock: () -> Unit,
    val rotate: () -> Unit,
    val pip: () -> Unit,
    val close: () -> Unit,
    val selectAudio: (String?) -> Unit,
    val selectText: (String?) -> Unit,
    val setBrightness: (Float) -> Unit,
    val setVolume: (Float) -> Unit,
    val next: () -> Unit,
    val prev: () -> Unit,
    val setZoom: (Float) -> Unit,
    val resetZoom: () -> Unit,
    val showControls: () -> Unit,
    val hideControls: () -> Unit,
    val boost: (Boolean) -> Unit,
    val clearError: () -> Unit,
    val retry: () -> Unit,
    val openExternal: () -> Unit,
    val tryVlc: () -> Unit,
    val useSoftware: () -> Unit,
    val resumeEntry: (PlaybackEntry) -> Unit,
    val restartEntry: () -> Unit,
    val addSubtitle: () -> Unit,
    val setSubtitleDelay: (Float) -> Unit,
    val setSubtitleSize: (Int) -> Unit,
    val setBoost: (Int) -> Unit,
    val setEqPreset: (String) -> Unit,
    val setEqBand: (Int, Float) -> Unit,
    val setSleepTimer: (Int) -> Unit,
    val setSleepEndOfVideo: () -> Unit,
    val clearSleepTimer: () -> Unit,
    val setAbA: () -> Unit,
    val setAbB: () -> Unit,
    val toggleAbLoop: () -> Unit,
    val clearAb: () -> Unit,
    val screenshot: () -> Unit
)

@Composable
fun BoxScope.PlayerOverlay(
    ui: PlayerUiState,
    settings: AppSettings,
    actions: PlayerActions,
    onBack: () -> Unit
) {
    val accent = LocalAccent.current
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    var dragPos by remember { mutableStateOf(-1L) }
    // Keeps the last open panel on screen while its exit animation plays (ui.panel is already NONE).
    var lastPanel by remember { mutableStateOf(PlayerPanel.NONE) }
    val displayPanel = if (ui.panel != PlayerPanel.NONE) ui.panel else lastPanel
    SideEffect {
        if (ui.panel != PlayerPanel.NONE) lastPanel = ui.panel
    }

    // auto hide controls while playing
    LaunchedEffect(ui.controlsVisible, ui.hideAt, ui.isPlaying, ui.panel, ui.locked) {
        if (ui.controlsVisible && ui.panel == PlayerPanel.NONE && !ui.locked) {
            val wait = (ui.hideAt - System.currentTimeMillis()).coerceAtLeast(600L)
            delay(wait)
            if (ui.isPlaying) actions.hideControls()
        }
    }

    // ------- gesture surface (below the controls)
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(settings.gesturesEnabled, settings.seekSeconds, ui.locked, ui.duration) {
                if (!settings.gesturesEnabled || ui.locked) return@pointerInput
                detectTapGestures(
                    onTap = {
                        if (ui.controlsVisible) actions.hideControls() else actions.showControls()
                    },
                    onDoubleTap = { offset ->
                        val third = size.width / 3f
                        when {
                            offset.x < third -> actions.doubleTapSeek(-1)
                            offset.x > third * 2 -> actions.doubleTapSeek(1)
                            else -> actions.togglePlay()
                        }
                        actions.showControls()
                    },
                    onPress = {
                        var boosted = false
                        coroutineScope {
                            val job = launch {
                                delay(420)
                                if (ui.duration > 0) {
                                    boosted = true
                                    ui.boosting = true
                                    actions.boost(true)
                                    actions.showControls()
                                }
                            }
                            tryAwaitRelease()
                            job.cancel()
                        }
                        if (boosted) {
                            ui.boosting = false
                            actions.boost(false)
                        }
                    }
                )
            }
            .pointerInput(
                settings.gesturesEnabled,
                ui.locked,
                settings.volumeGesture,
                settings.brightnessGesture,
                settings.swapGestureSides,
                settings.seekSeconds,
                ui.duration
            ) {
                if (!settings.gesturesEnabled || ui.locked) return@pointerInput
                // One detector for every drag on the surface. Taps and the long press speed boost
                // live in the tap detector above; anything that leaves the touch slop lands here,
                // and the first axis past the slop owns the rest of the gesture:
                //   vertical, left half  -> media volume (or brightness when sides are swapped)
                //   vertical, right half -> screen brightness (or volume when sides are swapped)
                //   horizontal           -> seek
                //   two fingers          -> zoom
                // A diagonal swipe therefore cannot seek *and* change a level at the same time,
                // and a micro movement under the slop never moves anything at all.
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val leftSide = downPos.x < size.width / 2f
                    var mode = SurfaceGesture.NONE
                    var startPos = ui.position
                    var startVolume = ui.volume
                    var startBrightness = ui.brightness
                    var zoomBase = ui.zoom

                    while (true) {
                        val event = awaitPointerEvent()
                        val stillDown = event.changes.filter { it.pressed }
                        if (stillDown.isEmpty()) break

                        if (stillDown.size >= 2) {
                            if (mode == SurfaceGesture.NONE || mode == SurfaceGesture.ZOOM) {
                                mode = SurfaceGesture.ZOOM
                                val zoom = event.calculateZoom()
                                if (!zoom.isNaN() && zoom != 1f) {
                                    zoomBase = (zoomBase * zoom).coerceIn(1f, 4f)
                                    actions.setZoom(zoomBase)
                                }
                                event.changes.forEach { it.consume() }
                            }
                            continue
                        }

                        val primary = event.changes.firstOrNull { it.id == down.id } ?: stillDown.first()
                        val totalDx = primary.position.x - downPos.x
                        val totalDy = primary.position.y - downPos.y

                        if (mode == SurfaceGesture.NONE) {
                            if (abs(totalDx) <= slop && abs(totalDy) <= slop) continue
                            val vertical = abs(totalDy) > abs(totalDx)
                            // Swap setting: left = brightness, right = volume when enabled.
                            val volumeSide = if (settings.swapGestureSides) !leftSide else leftSide
                            mode = when {
                                vertical && volumeSide && settings.volumeGesture -> SurfaceGesture.VOLUME
                                vertical && !volumeSide && settings.brightnessGesture -> SurfaceGesture.BRIGHTNESS
                                vertical -> SurfaceGesture.IGNORE
                                else -> SurfaceGesture.SEEK
                            }
                            // Re-read the live values as the baseline: a level may have been changed
                            // by another control while this finger was still inside the slop.
                            startPos = ui.position
                            startVolume = ui.volume
                            startBrightness = ui.brightness
                            if (mode == SurfaceGesture.SEEK) {
                                ui.seekDeltaSec = 0
                                dragPos = ui.position
                            }
                        }
                        if (mode == SurfaceGesture.IGNORE) continue
                        primary.consume()

                        val width = size.width.coerceAtLeast(1).toFloat()
                        val height = size.height.coerceAtLeast(1).toFloat()
                        when (mode) {
                            SurfaceGesture.VOLUME -> {
                                val level = (startVolume - (totalDy / height) * VERTICAL_SWING)
                                    .coerceIn(0f, 1f)
                                actions.setVolume(level)
                            }
                            SurfaceGesture.BRIGHTNESS -> {
                                val level = (startBrightness - (totalDy / height) * VERTICAL_SWING)
                                    .coerceIn(MIN_PLAYER_BRIGHTNESS, 1f)
                                actions.setBrightness(level)
                            }
                            SurfaceGesture.SEEK -> {
                                val secs = ((totalDx / width) * HORIZONTAL_SWING_SECONDS).toInt()
                                ui.seekDeltaSec = secs
                                val maxPos = if (ui.duration > 0L) ui.duration else Long.MAX_VALUE
                                dragPos = (startPos + secs * 1000L).coerceIn(0L, maxPos)
                            }
                            else -> Unit
                        }
                    }

                    if (mode == SurfaceGesture.SEEK) {
                        if (ui.seekDeltaSec != 0) {
                            val maxPos = if (ui.duration > 0L) ui.duration else Long.MAX_VALUE
                            actions.seekTo((startPos + ui.seekDeltaSec * 1000L).coerceIn(0L, maxPos))
                        }
                        ui.seekDeltaSec = 0
                        dragPos = -1L
                        actions.showControls()
                    }
                }
            }
    )

    // ------- seek preview HUD (floating time with horizontal momentum tilt)
    val seeking = ui.seekDeltaSec != 0
    var lastSeekDelta by remember { mutableStateOf(0) }
    var lastSeekPos by remember { mutableStateOf(0L) }
    SideEffect {
        if (seeking) {
            lastSeekDelta = ui.seekDeltaSec
            lastSeekPos = dragPos
        }
    }
    val scrubTilt by animateFloatAsState(
        targetValue = (lastSeekDelta.coerceIn(-60, 60) / 60f) * 5f,
        animationSpec = if (reduced) tween(0) else Motion.LiquidSpring,
        label = "scrubTilt"
    )
    val scrubShiftDp by animateFloatAsState(
        targetValue = lastSeekDelta.coerceIn(-60, 60) * 0.55f,
        animationSpec = Motion.snapSpring(),
        label = "scrubShift"
    )
    val scrubEnterMs = Motion.duration(90, reduced)
    val scrubExitMs = Motion.duration(80, reduced)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = seeking,
            enter = fadeIn(tween(scrubEnterMs, easing = Motion.EnterEase)) +
                scaleIn(initialScale = 0.9f, animationSpec = Motion.enterTween(scrubEnterMs)),
            exit = fadeOut(tween(scrubExitMs, easing = Motion.ExitEase)) +
                scaleOut(targetScale = 0.92f, animationSpec = Motion.exitTween(scrubExitMs))
        ) {
            GlassCard(
                modifier = Modifier.graphicsLayer {
                    rotationZ = scrubTilt
                    translationX = with(density) { scrubShiftDp.dp.toPx() }
                },
                shape = RoundedCornerShape(18.dp),
                contentPadding = 16.dp
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        formatDuration(lastSeekPos.coerceAtLeast(0L)),
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "${if (lastSeekDelta > 0) "+" else ""}${lastSeekDelta}s",
                        color = accent.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    ui.duration.takeIf { it > 0 }?.let {
                        Text("/ ${formatDuration(it)}", color = TextSecondary, fontSize = 11.sp)
                    }
                }
            }
        }
    }

    // ------- signature double-tap seek ripple + cumulative badge
    DoubleTapSeekOverlay(ui)
    // ------- long-press speed capsule
    SpeedBoostCapsule(ui.boosting, settings.longPressSpeed)

    // ------- live gesture HUD (vertical liquid capsule for levels, compact pill for text)
    GestureHud(ui)

    // ------- locked state
    if (ui.locked) {
        LockedOverlay(actions)
        return
    }

    // ------- error
    // ------- loading (never silent: stage + elapsed seconds, and it always ends)
    if (ui.isBuffering && ui.error == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    modifier = Modifier.size(34.dp),
                    color = accent.primary,
                    strokeWidth = 2.4.dp
                )
                val stage = ui.loadStage
                if (stage != null) {
                    Spacer(Modifier.height(10.dp))
                    val elapsed = if (ui.loadSince > 0L) {
                        ((System.currentTimeMillis() - ui.loadSince) / 1000L).coerceAtLeast(0L)
                    } else 0L
                    Text(
                        if (elapsed >= 3L) "$stage · ${elapsed}s" else stage,
                        color = TextSecondary,
                        fontSize = 11.5.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
    ui.error?.let { message ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlassCard(
                Modifier.padding(horizontal = 26.dp),
                shape = RoundedCornerShape(22.dp),
                contentPadding = 20.dp
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Cannot play this video", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = TextSecondary, fontSize = 12.sp, textAlign = TextAlign.Center, lineHeight = 17.sp)
                    Spacer(Modifier.height(14.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassPill(selected = true, onClick = { actions.retry() }) {
                                ChipLabel("Retry", true)
                            }
                            GlassPill(onClick = { actions.openExternal() }) {
                                ChipLabel("Open externally", false)
                            }
                        }
                        if (ui.canSoftware || ui.canTryVlc) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (ui.canSoftware) {
                                    GlassPill(onClick = { actions.useSoftware() }) {
                                        ChipLabel("Software decoder", false)
                                    }
                                }
                                if (ui.canTryVlc) {
                                    GlassPill(onClick = { actions.tryVlc() }) {
                                        ChipLabel("Try VLC engine", false)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Software decoder replays this file without the device's hardware decoder. " +
                                "The VLC engine is the built-in LibVLC player and handles more formats. " +
                                "Some codecs simply are not decodable on this device.",
                            color = TextSecondary.copy(alpha = 0.7f),
                            fontSize = 10.5.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 14.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        GlassPill(onClick = { actions.close() }) {
                            ChipLabel("Close", false)
                        }
                    }
                }
            }
        }
    }

    // ------- panel backdrop dim (fades 0 -> 0.45 behind the glass panels)
    PanelDim(visible = ui.panel != PlayerPanel.NONE, onDismiss = { ui.panel = PlayerPanel.NONE })

    // ------- controls
    val controlsShown = ui.controlsVisible && ui.error == null
    val topOrigin = TransformOrigin(0.5f, 0f)
    val bottomOrigin = TransformOrigin(0.5f, 1f)
    val centerOrigin = TransformOrigin(0.5f, 0.5f)
    val enterMs = Motion.duration(130, reduced)
    val exitMs = Motion.duration(100, reduced)
    val barOffset = with(density) { 18.dp.roundToPx() }
    // Instant controls reveal: 130 ms enter / 100 ms exit, 18 dp slide, 0.98 -> 1 scale.
    fun controlsEnterFor(origin: TransformOrigin, offset: Int): EnterTransition =
        fadeIn(tween(enterMs, easing = Motion.EnterEase)) +
            scaleIn(
                initialScale = 0.98f,
                animationSpec = tween(enterMs, easing = Motion.EnterEase),
                transformOrigin = origin
            ) +
            slideInVertically(tween(enterMs, easing = Motion.EnterEase)) { offset }
    fun controlsExitFor(origin: TransformOrigin, offset: Int): ExitTransition =
        fadeOut(tween(exitMs, easing = Motion.ExitEase)) +
            scaleOut(
                targetScale = 0.98f,
                animationSpec = tween(exitMs, easing = Motion.ExitEase),
                transformOrigin = origin
            ) +
            slideOutVertically(tween(exitMs, easing = Motion.ExitEase)) { offset }

    // Scrims are drawn instantly, never alpha-animated: no full-screen layer is redrawn while
    // the video is playing, which keeps frame pacing steady on API 29 devices.
    if (controlsShown) {
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.32f)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent)
                    )
                )
        )
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.42f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f), Color.Black.copy(alpha = 0.9f))
                    )
                )
        )
    }

    // top bar: compact animated layer (spring scale/translation + short alpha)
    AnimatedVisibility(
        visible = controlsShown,
        enter = controlsEnterFor(topOrigin, -barOffset),
        exit = controlsExitFor(topOrigin, -barOffset),
        modifier = Modifier.align(Alignment.TopCenter)
    ) {
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .safeTopInset()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(onClick = onBack, size = 38.dp) {
                    Icon(Icons.Rounded.ArrowBack, "Close player", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        ui.title,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val sub = buildString {
                        if (ui.folder.isNotBlank()) append(ui.folder)
                        if (ui.total > 1) {
                            if (isNotEmpty()) append("  ·  ")
                            append("${ui.index + 1}/${ui.total}")
                        }
                    }
                    if (sub.isNotBlank()) Text(sub, color = TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                GlassIconButton(onClick = { actions.pip() }, size = 36.dp) {
                    Icon(Icons.Rounded.PictureInPictureAlt, "Picture in picture", tint = TextPrimary, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(6.dp))
                GlassIconButton(onClick = { actions.toggleLock() }, size = 36.dp) {
                    Icon(Icons.Rounded.LockOpen, "Lock controls", tint = TextPrimary, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(6.dp))
                GlassIconButton(onClick = {
                    ui.panel = if (ui.panel == PlayerPanel.NONE) PlayerPanel.TRACKS else PlayerPanel.NONE
                    actions.showControls()
                }, size = 36.dp) {
                    Icon(Icons.Rounded.MoreVert, "Tracks and settings", tint = TextPrimary, modifier = Modifier.size(17.dp))
                }
            }
        }
    }

    // center transport: crisp spring entry, orange play/pause accent
    AnimatedVisibility(
        visible = controlsShown,
        enter = controlsEnterFor(centerOrigin, 0),
        exit = controlsExitFor(centerOrigin, 0),
        modifier = Modifier.align(Alignment.Center)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(26.dp)
        ) {
                if (ui.total > 1) {
                    GlassIconButton(onClick = { actions.prev() }, size = 42.dp) {
                        Icon(Icons.Rounded.SkipPrevious, "Previous video", tint = TextPrimary, modifier = Modifier.size(20.dp))
                    }
                }
                GlassIconButton(onClick = { actions.togglePlay() }, size = 66.dp) {
                    PlayPauseIcon(ui)
                }
                if (ui.total > 1) {
                    GlassIconButton(onClick = { actions.next() }, size = 42.dp) {
                        Icon(Icons.Rounded.SkipNext, "Next video", tint = TextPrimary, modifier = Modifier.size(20.dp))
                    }
                }
        }
    }

    // bottom bar + animated sheet panel
    AnimatedVisibility(
        visible = controlsShown,
        enter = controlsEnterFor(bottomOrigin, barOffset),
        exit = controlsExitFor(bottomOrigin, barOffset),
        modifier = Modifier.align(Alignment.BottomCenter)
    ) {
        Box {
            Column(
                Modifier
                    .fillMaxWidth()
                    .safeBottomInset()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatDuration(if (dragPos >= 0) dragPos else ui.position),
                        color = TextPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Slider(
                            value = ((if (dragPos >= 0) dragPos else ui.position).toFloat())
                                .coerceIn(0f, ui.duration.coerceAtLeast(1L).toFloat()),
                            onValueChange = { dragPos = it.toLong() },
                            onValueChangeFinished = {
                                if (dragPos >= 0) actions.seekTo(dragPos)
                                dragPos = -1L
                                actions.showControls()
                            },
                            valueRange = 0f..(ui.duration.coerceAtLeast(1L).toFloat()),
                            colors = SliderDefaults.colors(
                                thumbColor = accent.primary,
                                activeTrackColor = accent.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.18f)
                            )
                        )
                    }
                    Text(formatDuration(ui.duration), color = TextSecondary, fontSize = 11.5.sp)
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassPill(onClick = {
                        ui.panel = if (ui.panel == PlayerPanel.SPEED) PlayerPanel.NONE else PlayerPanel.SPEED
                        actions.showControls()
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Speed, null, tint = TextPrimary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("${trimSpeed(ui.speed)}x", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    GlassPill(onClick = { actions.cycleAspect() }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AspectRatio, null, tint = TextPrimary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(ui.aspect, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    GlassPill(onClick = {
                        ui.panel = if (ui.panel == PlayerPanel.TRACKS) PlayerPanel.NONE else PlayerPanel.TRACKS
                        actions.showControls()
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Subtitles, null, tint = TextPrimary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                if (ui.textTracks.isEmpty()) "Audio" else "Tracks",
                                color = TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    GlassPill(onClick = {
                        ui.panel = if (ui.panel == PlayerPanel.AUDIO) PlayerPanel.NONE else PlayerPanel.AUDIO
                        actions.showControls()
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.GraphicEq, null, tint = TextPrimary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Audio", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    GlassPill(onClick = {
                        ui.panel = if (ui.panel == PlayerPanel.TOOLS) PlayerPanel.NONE else PlayerPanel.TOOLS
                        actions.showControls()
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Timer, null, tint = TextPrimary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Tools", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    GlassPill(onClick = { actions.screenshot() }) {
                        Icon(Icons.Rounded.CameraAlt, null, tint = TextPrimary, modifier = Modifier.size(15.dp))
                    }
                    GlassPill(onClick = { actions.rotate() }) {
                        Icon(Icons.Rounded.ScreenRotation, null, tint = TextPrimary, modifier = Modifier.size(15.dp))
                    }
                    AnimatedVisibility(
                        visible = ui.zoom > 1f,
                        enter = fadeIn(tween(Motion.duration(Motion.Instant, reduced), easing = Motion.EnterEase)) +
                            scaleIn(initialScale = 0.6f, animationSpec = Motion.LiquidSpring),
                        exit = fadeOut(tween(Motion.duration(Motion.Instant, reduced), easing = Motion.ExitEase)) +
                            scaleOut(targetScale = 0.8f, animationSpec = Motion.exitTween(Motion.duration(Motion.Instant, reduced)))
                    ) {
                        val zoomPop = remember { Animatable(1f) }
                        LaunchedEffect(ui.zoomPulseSeq, ui.zoom > 1f) {
                            if (!reduced && ui.zoom > 1f) {
                                zoomPop.snapTo(0.76f)
                                zoomPop.animateTo(1f, Motion.LiquidSpring)
                            }
                        }
                        Box(
                            Modifier.graphicsLayer {
                                scaleX = zoomPop.value
                                scaleY = zoomPop.value
                            }
                        ) {
                            GlassPill(onClick = { actions.resetZoom() }) {
                                Text("${"%.1f".format(ui.zoom)}x", color = accent.primary, fontSize = 12.sp)
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = ui.panel != PlayerPanel.NONE,
                    enter = fadeIn(tween(Motion.duration(170, reduced), easing = Motion.EnterEase)) +
                        slideInVertically(
                            tween(Motion.duration(170, reduced), easing = Motion.EnterEase)
                        ) { it },
                    exit = fadeOut(tween(Motion.duration(130, reduced), easing = Motion.ExitEase)) +
                        slideOutVertically(
                            tween(Motion.duration(130, reduced), easing = Motion.ExitEase)
                        ) { it }
                ) {
                    Box(
                        Modifier
                            .padding(top = 10.dp)
                            .panelSwipeToDismiss { ui.panel = PlayerPanel.NONE }
                    ) {
                        PlayerPanelCard(ui = ui, actions = actions, panel = displayPanel)
                    }
                }
            }
        }
    }
}

/**
 * Gesture readout isolated from [PlayerOverlay]. Only this small composable reads [ui.hud],
 * [ui.hudKind] and [ui.hudLevel], so a drag update never recomposes the whole player overlay.
 *
 * The level fill is a fixed-size track whose inner bar is scaled with graphicsLayer: no layout
 * pass per drag frame. Enter uses the crisp spring; dismiss is a 160ms fade/scale.
 */
@Composable
private fun GestureHud(ui: PlayerUiState) {
    val accent = LocalAccent.current
    val reduced = LocalReducedMotion.current
    val hud = ui.hud
    var lastHud by remember { mutableStateOf<String?>(null) }
    var lastKind by remember { mutableStateOf(HudKind.TEXT) }
    // Draw the live value in the same frame; remember it only so the exit fade keeps the text.
    val displayHud = hud ?: lastHud
    val displayKind = if (hud != null) ui.hudKind else lastKind
    SideEffect {
        if (hud != null) {
            lastHud = hud
            lastKind = ui.hudKind
        }
    }

    // Auto-hide timer lives here so [PlayerOverlay] does not read the HUD text state.
    LaunchedEffect(ui.hudUntil, hud) {
        val current = hud ?: return@LaunchedEffect
        delay((ui.hudUntil - System.currentTimeMillis()).coerceAtLeast(200L))
        if (ui.hud == current) ui.hud = null
    }

    val levelKind = displayKind == HudKind.VOLUME || displayKind == HudKind.BRIGHTNESS
    val seekKind = displayKind == HudKind.SEEK
    val visible = hud != null
    val level by animateFloatAsState(
        targetValue = ui.hudLevel.coerceIn(0f, 1f),
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.78f, stiffness = 560f),
        label = "gestureLevel"
    )
    // Spring width expansion while a level drag is active (graphicsLayer scale, not layout).
    val expand by animateFloatAsState(
        targetValue = if (visible) 1f else 0.84f,
        animationSpec = if (reduced) tween(0) else Motion.LiquidSpring,
        label = "gestureExpand"
    )
    val enterMs = Motion.duration(130, reduced)
    val exitMs = Motion.duration(110, reduced)
    val capsuleShape = RoundedCornerShape(24.dp)

    // Transparent positioning container only: it draws no scrim and consumes no touches, so the
    // video stays fully visible while the gesture readout is on screen.
    Box(Modifier.fillMaxSize()) {
        // Vertical liquid glass capsule for brightness / volume with smooth animated fill.
        AnimatedVisibility(
            visible = visible && levelKind,
            enter = fadeIn(tween(enterMs, easing = Motion.EnterEase)) +
                scaleIn(initialScale = 0.86f, animationSpec = if (reduced) tween(0) else Motion.LiquidSpring),
            exit = fadeOut(tween(exitMs, easing = Motion.ExitEase)) +
                scaleOut(targetScale = 0.9f, animationSpec = Motion.exitTween(exitMs)),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 22.dp)
        ) {
            Box(
                Modifier
                    .graphicsLayer {
                        scaleX = expand
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
                    .width(42.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .clip(capsuleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.16f),
                                Color.White.copy(alpha = 0.06f),
                                accent.primary.copy(alpha = 0.05f)
                            )
                        )
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.32f),
                                Color.White.copy(alpha = 0.08f),
                                accent.primary.copy(alpha = 0.18f)
                            )
                        ),
                        capsuleShape
                    )
                    .padding(vertical = 10.dp, horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Icon(
                        if (displayKind == HudKind.BRIGHTNESS) Icons.Rounded.Brightness6 else Icons.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = accent.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Box(
                        Modifier
                            .width(12.dp)
                            .height(112.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleY = level
                                    transformOrigin = TransformOrigin(0.5f, 1f)
                                }
                                .clip(CircleShape)
                                .background(Brush.verticalGradient(listOf(accent.secondary, accent.primary)))
                        )
                    }
                    Text(
                        "${(ui.hudLevel * 100f).toInt().coerceIn(0, 100)}%",
                        color = TextPrimary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Compact top pill for text and seek readouts.
        AnimatedVisibility(
            visible = visible && !levelKind,
            enter = fadeIn(tween(Motion.duration(100, reduced), easing = Motion.EnterEase)) +
                scaleIn(initialScale = 0.88f, animationSpec = if (reduced) tween(0) else Motion.LiquidSpring) +
                slideInVertically(tween(Motion.duration(130, reduced), easing = Motion.EnterEase)) { -it / 8 },
            exit = fadeOut(tween(exitMs, easing = Motion.ExitEase)) +
                scaleOut(targetScale = 0.94f, animationSpec = Motion.exitTween(exitMs)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            // Compact pill that sizes to its content only (wrapContentSize), so it never expands
            // into a full-screen box. Top offset keeps it clear of the title / top controls.
            Box(
                Modifier
                    .wrapContentSize()
                    .safeTopInset()
                    .padding(top = if (ui.controlsVisible) 60.dp else 14.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.14f),
                                Color.White.copy(alpha = 0.06f),
                                accent.primary.copy(alpha = 0.05f)
                            )
                        )
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.30f),
                                Color.White.copy(alpha = 0.08f),
                                accent.primary.copy(alpha = 0.16f)
                            )
                        ),
                        RoundedCornerShape(20.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        when (displayKind) {
                            HudKind.BRIGHTNESS -> Icons.Rounded.Brightness6
                            HudKind.VOLUME -> Icons.Rounded.VolumeUp
                            HudKind.SEEK -> if (displayHud?.startsWith("+") == true) Icons.Rounded.FastForward else Icons.Rounded.FastRewind
                            HudKind.TEXT -> Icons.Rounded.Info
                        },
                        contentDescription = null,
                        tint = accent.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        displayHud.orEmpty(),
                        color = if (seekKind) accent.primary else TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (seekKind) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}
