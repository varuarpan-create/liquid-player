package com.liquidplayer.app.ui.player

import com.liquidplayer.app.data.DecoderMode
import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.PlaybackStore
import com.liquidplayer.app.data.ResumeMode

/** What the player must do with a saved position when a file is opened. */
enum class ResumeAction { START, RESUME, ASK }

data class ResumeDecision(
    val action: ResumeAction,
    val startMs: Long,
    val autoplay: Boolean
)

/**
 * Pure playback policy, kept out of [PlayerActivity] so resume rules are testable and the
 * activity only wires engine calls.
 */
object PlayerController {

    const val MIN_RESUME_MS = PlaybackStore.MIN_RESUME_MS
    const val NEAR_END_MS = PlaybackStore.NEAR_END_MS

    fun canonicalKey(uri: String): String = PlaybackStore.canonicalKey(uri)

    /**
     * Decides whether a file opens at the saved point, asks the user, or starts at 0.
     * A completed entry or a point below [MIN_RESUME_MS] always starts at 0.
     */
    fun decideResume(
        entry: PlaybackEntry?,
        mode: ResumeMode,
        startFromZero: Boolean
    ): ResumeDecision {
        if (startFromZero || entry == null || entry.completed) return ResumeDecision(ResumeAction.START, 0L, true)
        if (mode == ResumeMode.NEVER || mode == ResumeMode.ALWAYS_RESTART) return ResumeDecision(ResumeAction.START, 0L, true)
        if (entry.positionMs < MIN_RESUME_MS) return ResumeDecision(ResumeAction.START, 0L, true)
        if (entry.durationMs > 0L && entry.positionMs >= entry.durationMs - NEAR_END_MS) {
            return ResumeDecision(ResumeAction.START, 0L, true)
        }
        val target = if (entry.durationMs > 0L) entry.positionMs.coerceIn(0L, entry.durationMs) else entry.positionMs
        return when (mode) {
            ResumeMode.ALWAYS_RESUME -> ResumeDecision(ResumeAction.RESUME, target, true)
            // Park on the saved point while the dialog is up, so a background save can never
            // overwrite the resume point with 0.
            else -> ResumeDecision(ResumeAction.ASK, target, false)
        }
    }

    /** True when a position update is too close to the end to be written without EndReached. */
    fun isNearEnd(positionMs: Long, durationMs: Long): Boolean =
        PlaybackStore.isNearEnd(positionMs, durationMs)

    /**
     * Single engine decision for a HEVC file, from cached capability + header probes only.
     * ExoPlayer is kept only when the phone's hardware decoder covers the file profile:
     *  - no hardware HEVC decoder -> LibVLC,
     *  - 10-bit (Main10) file without a hardware Main10 decoder -> LibVLC up front.
     * Software decoders are never chosen here: LibVLC's own decoders are faster and
     * already active, so there is no ExoPlayer software rebuild first.
     */
    fun hevcNeedsVlc(
        support: CodecSupport.HevcSupport?,
        info: CodecSupport.HevcFileInfo?
    ): Boolean {
        if (support == null) return false
        return support.needsSoftwareFallback(info)
    }

    /** True when ExoPlayer must put the phone's software decoders first (explicit Software). */
    fun exoSoftwareFirst(mode: DecoderMode): Boolean = mode == DecoderMode.SOFTWARE

    /**
     * True when LibVLC must open the file with software decoding.
     *  - Software: always.
     *  - Auto: when the handoff is a codec/profile fallback (for example 10-bit HEVC on an
     *    8-bit hardware decoder), so VLC does not waste a second start on the failed hardware path.
     *  - Hardware: never, the user asked for hardware decoding.
     */
    fun vlcSoftwareFirst(mode: DecoderMode, codecFallback: Boolean): Boolean = when (mode) {
        DecoderMode.SOFTWARE -> true
        DecoderMode.AUTO -> codecFallback
        DecoderMode.HARDWARE -> false
    }

    /** True when ExoPlayer may rebuild with software decoders after a codec failure. */
    fun autoSoftwareRebuild(mode: DecoderMode): Boolean = mode == DecoderMode.AUTO

    /** True when ExoPlayer's platform software decoder can plausibly decode this HEVC file. */
    fun exoSoftwareMayDecodeHevc(
        support: CodecSupport.HevcSupport?,
        info: CodecSupport.HevcFileInfo?
    ): Boolean {
        if (support == null) return true
        if (!support.softwareDecoder) return false
        if (info != null && info.isTenBit) return support.softwareMain10
        return true
    }
}
