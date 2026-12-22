package com.liquidplayer.app.ui.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.liquidplayer.app.LiquidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Embedded track selection, external subtitle attachment and async delay shifting for
 * PlayerActivity. Subtitle delay changes never touch the disk on the main thread: the shifted
 * copy is written on Dispatchers.IO and the current ExoPlayer item is rebound afterwards.
 */
@UnstableApi
class SubtitleManager(
    private val context: Context,
    private val app: LiquidApp,
    private val ui: PlayerUiState,
    private val exo: () -> ExoPlayer?,
    private val vlc: () -> VlcEngine?,
    private val vlcActive: () -> Boolean,
    private val playerView: () -> PlayerView?,
    private val rebuildCurrentItem: () -> Unit,
    private val persist: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var externalUri: Uri? = null
    private var externalName: String? = null
    private var delaySec: Float = 0f
    private var resolvedUri: Uri? = null
    private var resolvedDelay: Float? = null
    private var shiftJob: Job? = null

    fun hasExternalSubtitle(): Boolean = externalUri != null
    fun externalSubtitleUri(): Uri? = externalUri
    fun delay(): Float = delaySec

    /** Subtitle configuration for the current media item, with the shifted file when ready. */
    fun subtitleConfigurations(): List<MediaItem.SubtitleConfiguration> {
        val sub = externalUri ?: return emptyList()
        val name = externalName ?: ExternalSubtitles.displayName(context, sub)
        val useResolved = delaySec != 0f && resolvedDelay == delaySec && resolvedUri != null
        val source = if (useResolved) resolvedUri!! else sub
        val mime = ExternalSubtitles.mimeType(sub, name)
        return runCatching {
            listOf(
                MediaItem.SubtitleConfiguration.Builder(source)
                    .setMimeType(mime)
                    .setLanguage("und")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .setLabel(name)
                    .build()
            )
        }.getOrDefault(emptyList())
    }

    fun setExternalSubtitle(uri: Uri) {
        val name = ExternalSubtitles.displayName(context, uri)
        externalUri = uri
        externalName = name
        delaySec = 0f
        resolvedUri = null
        resolvedDelay = null
        shiftJob?.cancel()
        ui.externalSubtitleName = name
        ui.subtitleDelaySec = 0f
        ui.subtitlesEnabled = true
        app.settings.setSubtitles(true)
        if (vlcActive()) vlc()?.setExternalSubtitle(uri) else rebuildCurrentItem()
        ui.hud = "Subtitle added · ${name.take(28)}"
        ui.hudUntil = System.currentTimeMillis() + 1800
    }

    /** User pressed a delay button: applies the delta, shifts off the main thread and persists. */
    fun changeDelay(delta: Float) {
        val v = (delaySec + delta).coerceIn(-5f, 5f)
        applyDelayValue(v)
        ui.hud = String.format(java.util.Locale.US, "Subtitle delay %+.1fs", v)
        ui.hudUntil = System.currentTimeMillis() + 900
    }

    /** Restores a saved per-video delay (from PlaybackEntry). */
    fun applySavedDelay(value: Float) {
        val v = value.coerceIn(-5f, 5f)
        if (v == delaySec && resolvedDelay == v) return
        applyDelayValue(v)
    }

    private fun applyDelayValue(v: Float) {
        delaySec = v
        ui.subtitleDelaySec = v
        val sub = externalUri
        if (vlcActive()) {
            if (sub != null) vlc()?.setSubtitleDelay(v)
            persist()
            return
        }
        if (sub == null) {
            resolvedUri = null
            resolvedDelay = null
            return
        }
        val name = externalName ?: ExternalSubtitles.displayName(context, sub)
        shiftJob?.cancel()
        shiftJob = scope.launch {
            val shifted = withContext(Dispatchers.IO) {
                if (v == 0f) sub else ExternalSubtitles.shiftedUri(context, sub, v, name)
            }
            if (externalUri != sub || delaySec != v) return@launch
            resolvedUri = if (v == 0f) null else shifted
            resolvedDelay = v
            persist()
            if (!vlcActive()) rebuildCurrentItem()
        }
    }

    // ---------------------------------------------------------------- embedded tracks

    fun refreshTracks() {
        if (vlcActive()) {
            val engine = vlc() ?: return
            ui.audioTracks = engine.audioOptions()
            ui.textTracks = engine.textOptions()
            ui.subtitlesEnabled = engine.textOptions().any { it.selected }
            return
        }
        val player = exo() ?: return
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

    fun selectTrack(type: Int, id: String?) {
        if (vlcActive()) {
            val engine = vlc() ?: return
            if (type == C.TRACK_TYPE_AUDIO) {
                id?.removePrefix("a:")?.let { engine.selectAudio(it) }
            } else {
                engine.selectText(id?.removePrefix("t:"))
                ui.subtitlesEnabled = id != null
            }
            refreshTracks()
            return
        }
        val player = exo() ?: return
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

    fun applySubtitleStyle() {
        val view = playerView() ?: return
        val s = app.settings.state.value
        if (vlcActive()) {
            // LibVLC draws subtitles on its own surface; size/colour styling is ExoPlayer-only.
            if (!s.subtitlesEnabled && ui.textTracks.any { it.selected }) vlc()?.selectText(null)
            return
        }
        val size = when (s.subtitleSizeIndex) {
            0 -> 13f
            2 -> 21f
            3 -> 26f
            else -> 17f
        }
        val textColor = when (s.subtitleColorIndex) {
            1 -> 0xFFFFE066.toInt()
            2 -> 0xFF7CE8FF.toInt()
            3 -> 0xFF9CFF9A.toInt()
            else -> android.graphics.Color.WHITE
        }
        val edgeType = when (s.subtitleEdgeIndex) {
            0 -> CaptionStyleCompat.EDGE_TYPE_NONE
            2 -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
            else -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
        }
        val bgAlpha = (s.subtitleBgOpacity.coerceIn(0, 100) * 255 + 50) / 100
        val style = CaptionStyleCompat(
            textColor,
            android.graphics.Color.argb(bgAlpha, 0, 0, 0),
            android.graphics.Color.TRANSPARENT,
            edgeType,
            android.graphics.Color.BLACK,
            null
        )
        view.subtitleView?.setStyle(style)
        view.subtitleView?.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size)
        view.subtitleView?.setBottomPaddingFraction(0.10f)
        if (!s.subtitlesEnabled) {
            val player = exo() ?: return
            val builder = player.trackSelectionParameters.buildUpon()
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            player.trackSelectionParameters = builder.build()
        }
    }

    fun release() {
        shiftJob?.cancel()
    }
}
