package com.liquidplayer.app.ui.player

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi

/** ExoPlayer listener wiring for PlayerActivity, split out so the activity stays small. */
@UnstableApi
internal fun PlayerActivity.createPlayerListener(): Player.Listener = object : Player.Listener {
    override fun onIsPlayingChanged(playing: Boolean) {
        ui.isPlaying = playing
        if (playing) {
            clearLoadWatch()
            ui.isBuffering = false
        }
        if (!playing) saveProgress()
        windowCtl.updatePipParams()
    }

    override fun onPlaybackStateChanged(state: Int) {
        ui.isBuffering = state == Player.STATE_BUFFERING
        when (state) {
            Player.STATE_READY -> {
                android.util.Log.i("PlayerTiming", "READY +${tapElapsedMs()}ms pos=${player.currentPosition}")
                clearLoadWatch()
                ui.duration = player.duration.coerceAtLeast(0L)
                applyPendingExoSeek()
                maybeOfferResume()
                subtitleManager.applySubtitleStyle()
                subtitleManager.refreshTracks()
            }
            Player.STATE_ENDED -> {
                ui.ended = true
                ui.controlsVisible = true
                val uri = uris.getOrNull(ui.index)
                if (uri != null) {
                    val dur = player.duration.coerceAtLeast(ui.duration)
                    app.playback.save(
                        uri, dur, dur, ui.speed, ui.aspect, windowCtl.savedBrightness(),
                        finished = true,
                        subDelaySec = subtitleManager.delay(),
                        volumeBoostPct = ui.boostPercent
                    )
                }
                if (!sleepAndLoop.handleEnded() &&
                    app.settings.state.value.autoplayNext && ui.index < uris.lastIndex
                ) {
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
        subtitleManager.refreshTracks()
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
            android.util.Log.i(
                "PlayerTiming",
                "first frame +${tapElapsedMs()}ms pos=${player.currentPosition} " +
                    "decoder=${lastVideoDecoderWasSoftware()}"
            )
            onExoFirstFrame()
        }
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        audioEffects.attach(audioSessionId)
        audioEffects.setBoostPercent(ui.boostPercent)
        audioEffects.setPreset(ui.eqPreset)
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (videoSize.width > 0 && videoSize.height > 0) engineCoordinator.markVideoOutputSeen()
        ui.videoRatio = if (videoSize.width > 0 && videoSize.height > 0) {
            videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
        } else 0f
        windowCtl.updatePipParams()
    }
}
