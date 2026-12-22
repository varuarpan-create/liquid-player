package com.liquidplayer.app.ui.player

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
    /** Saved points at or past this share of the duration restart from the beginning. */
    const val NEAR_END_FRACTION = 0.95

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
        if (entry.durationMs > 0L && entry.positionMs >= (entry.durationMs * NEAR_END_FRACTION).toLong()) {
            return ResumeDecision(ResumeAction.START, 0L, true)
        }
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
}
