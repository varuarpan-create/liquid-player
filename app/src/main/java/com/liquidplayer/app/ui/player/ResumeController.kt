package com.liquidplayer.app.ui.player

import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.ResumeMode

/**
 * Owns the resume position that has been requested from the engine but not reached yet,
 * plus the short window in which backward position saves are allowed after a user seek.
 *
 * Kept out of PlayerActivity so the anti-clobber rules live in one place.
 */
class ResumeController {

    companion object {
        const val RESUME_TOLERANCE_MS = 2500L
        const val RESUME_GATE_MAX_MS = 30000L
        const val BACKWARD_JUMP_GUARD_MS = 20000L
        const val USER_SEEK_SAVE_WINDOW_MS = 6000L
    }

    var pendingTarget: Long = 0L
        private set
    private var pendingSetAt: Long = 0L
    private var allowBackwardUntil: Long = 0L

    fun decide(entry: PlaybackEntry?, mode: ResumeMode, startFromZero: Boolean): ResumeDecision =
        PlayerController.decideResume(entry, mode, startFromZero)

    fun arm(ms: Long) {
        pendingTarget = ms.coerceAtLeast(0L)
        pendingSetAt = if (pendingTarget > 0L) System.currentTimeMillis() else 0L
    }

    /** Allows the next few seconds of saves to move backwards (user seek / restart). */
    fun allowBackwardSave(now: Long = System.currentTimeMillis()) {
        allowBackwardUntil = now + USER_SEEK_SAVE_WINDOW_MS
    }

    /**
     * True while a requested resume target has not been reached yet. Engines report position 0
     * for a moment after opening, and saving that would overwrite the user's resume point.
     */
    fun targetPending(positionNow: Long): Boolean {
        val target = pendingTarget
        if (target <= 0L) return false
        if (positionNow >= target - RESUME_TOLERANCE_MS ||
            System.currentTimeMillis() - pendingSetAt > RESUME_GATE_MAX_MS
        ) {
            arm(0L)
            return false
        }
        return true
    }

    /** Guards against an engine that is still opening writing a far smaller position. */
    fun wouldJumpBackwards(savedMs: Long, posMs: Long): Boolean =
        savedMs > 0L && posMs < savedMs - BACKWARD_JUMP_GUARD_MS &&
            System.currentTimeMillis() > allowBackwardUntil
}
