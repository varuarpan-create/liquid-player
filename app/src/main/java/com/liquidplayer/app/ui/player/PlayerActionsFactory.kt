package com.liquidplayer.app.ui.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlin.math.roundToInt

/**
 * Builds the PlayerActions wiring for PlayerActivity. Split out of the activity so the file
 * stays focused on playback state and engine routing.
 */
@androidx.media3.common.util.UnstableApi
internal fun PlayerActivity.buildActions(): PlayerActions = PlayerActions(
    togglePlay = {
        val wasEnded = ui.ended
        ui.ended = false
        ui.hideAt = System.currentTimeMillis() + PlayerActivity.CONTROLS_TIMEOUT_MS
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
        ui.hideAt = System.currentTimeMillis() + PlayerActivity.CONTROLS_TIMEOUT_MS
    },
    doubleTapSeek = { dir ->
        // Repeated taps in the same direction within 1.5 s accumulate: +10s, +20s, +30s.
        val now = SystemClock.uptimeMillis()
        val step = app.settings.state.value.seekSeconds.coerceAtLeast(1)
        if (tapSeekDir == dir && now - tapSeekAt < 1500L) {
            tapSeekTotalSec += dir * step
        } else {
            tapSeekDir = dir
            tapSeekTotalSec = dir * step
        }
        tapSeekAt = now
        seekNow(positionNow() + dir * step * 1000L)
        val total = tapSeekTotalSec
        // Drives the signature arc ripple + cumulative seek badge overlay.
        ui.tapSeekDir = dir
        ui.tapSeekTotalSec = total
        ui.tapSeekSeq++
        ui.hideAt = System.currentTimeMillis() + PlayerActivity.CONTROLS_TIMEOUT_MS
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
    selectAudio = { id -> subtitleManager.selectTrack(C.TRACK_TYPE_AUDIO, id) },
    selectText = { id -> subtitleManager.selectTrack(C.TRACK_TYPE_TEXT, id) },
    setBrightness = { value ->
        windowCtl.applyBrightness(value.coerceIn(PlayerWindowController.MIN_BRIGHTNESS, 1f))
        ui.hudKind = HudKind.BRIGHTNESS
        ui.hudLevel = ((ui.brightness - PlayerWindowController.MIN_BRIGHTNESS) /
            (1f - PlayerWindowController.MIN_BRIGHTNESS)).coerceIn(0f, 1f)
        ui.hud = "Brightness ${(ui.brightness * 100).roundToInt()}%"
        ui.hudUntil = System.currentTimeMillis() + PlayerActivity.HUD_HOLD_MS
    },
    setVolume = { value ->
        windowCtl.applyVolume(value)
        ui.hudKind = HudKind.VOLUME
        ui.hudLevel = ui.volume.coerceIn(0f, 1f)
        ui.hud = "Volume ${(ui.volume * 100).roundToInt()}%"
        ui.hudUntil = System.currentTimeMillis() + PlayerActivity.HUD_HOLD_MS
    },
    next = { if (ui.index < uris.lastIndex) playIndex(ui.index + 1, keepAwake = false) },
    prev = { if (ui.index > 0) playIndex(ui.index - 1, keepAwake = false) },
    setZoom = { z ->
        val previous = ui.zoom
        ui.zoom = z.coerceIn(1f, 4f)
        // Bounce the reset pill the moment the pinch crosses past 1x.
        if (previous <= 1f && ui.zoom > 1f) ui.zoomPulseSeq++
    },
    resetZoom = {
        ui.zoom = 1f
        ui.zoomPulseSeq++
        ui.hud = "Zoom reset"
        ui.hudUntil = System.currentTimeMillis() + 600
    },
    showControls = {
        if (!ui.locked) {
            ui.controlsVisible = true
            ui.hideAt = System.currentTimeMillis() + PlayerActivity.CONTROLS_TIMEOUT_MS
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
    resumeEntry = { entry -> resumeFromEntry(entry) },
    restartEntry = { restartFromEntry() },
    addSubtitle = { pickSubtitle() },
    setSubtitleDelay = { delta -> subtitleManager.changeDelay(delta) },
    setSubtitleSize = { index ->
        val idx = index.coerceIn(0, 3)
        ui.subtitleSizeIndex = idx
        app.settings.setSubtitleSize(idx)
        subtitleManager.applySubtitleStyle()
    },
    setBoost = { percent ->
        val v = percent.coerceIn(AudioEffects.MIN_BOOST_PERCENT, AudioEffects.MAX_BOOST_PERCENT)
        ui.boostPercent = v
        audioEffects.setBoostPercent(v)
        ui.hud = "Volume boost $v%"
        ui.hudUntil = System.currentTimeMillis() + 800
        saveProgress()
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
    setSleepTimer = { minutes -> sleepAndLoop.setTimer(minutes) },
    setSleepEndOfVideo = { sleepAndLoop.setEndOfVideo() },
    clearSleepTimer = { sleepAndLoop.clearTimer() },
    setAbA = { sleepAndLoop.setA() },
    setAbB = { sleepAndLoop.setB() },
    toggleAbLoop = { sleepAndLoop.toggleLoop() },
    clearAb = { sleepAndLoop.clearAb() },
    screenshot = { takeScreenshot() }
)
