package com.liquidplayer.app.ui.player

import android.os.Handler
import com.liquidplayer.app.data.formatDuration

/**
 * Sleep timer countdown and A-B repeat bounds for PlayerActivity.
 *
 * Owns the timer state and the 1-second ticker, keeps the PlayerUiState mirrors in sync, and
 * calls back into the activity for pausing playback or seeking back to A.
 */
class SleepAndLoopController(
    private val handler: Handler,
    private val ui: PlayerUiState,
    private val onPause: () -> Unit,
    private val onSeek: (Long) -> Unit
) {
    private var endAt: Long = 0L
    private var endOfVideo: Boolean = false

    var abA: Long? = null
        private set
    var abB: Long? = null
        private set
    var abLoop: Boolean = false
        private set

    private val ticker = object : Runnable {
        override fun run() {
            update()
            if (endAt > 0L || endOfVideo) handler.postDelayed(this, 1000L)
        }
    }

    fun setTimer(minutes: Int) {
        if (minutes <= 0) {
            clearTimer()
            return
        }
        endOfVideo = false
        endAt = System.currentTimeMillis() + minutes * 60_000L
        ui.sleepTimerEndOfVideo = false
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        update()
    }

    fun setEndOfVideo() {
        endAt = 0L
        endOfVideo = true
        ui.sleepTimerEndOfVideo = true
        ui.sleepTimerLabel = "End of video"
        handler.removeCallbacks(ticker)
    }

    fun clearTimer() {
        endAt = 0L
        endOfVideo = false
        ui.sleepTimerLabel = null
        ui.sleepTimerEndOfVideo = false
        handler.removeCallbacks(ticker)
    }

    fun update() {
        if (endOfVideo) {
            ui.sleepTimerLabel = "End of video"
            ui.sleepTimerEndOfVideo = true
            return
        }
        val end = endAt
        if (end <= 0L) {
            ui.sleepTimerLabel = null
            ui.sleepTimerEndOfVideo = false
            return
        }
        val remaining = end - System.currentTimeMillis()
        if (remaining <= 0L) {
            clearTimer()
            onPause()
            ui.hud = "Sleep timer ended"
            ui.hudUntil = System.currentTimeMillis() + 2000
            return
        }
        ui.sleepTimerEndOfVideo = false
        ui.sleepTimerLabel = "%02d:%02d left".format(remaining / 60000, (remaining % 60000) / 1000)
    }

    /** Called on every progress tick: jumps back to A when playback passes B. */
    fun checkLoop(position: Long) {
        val a = abA
        val b = abB
        if (abLoop && a != null && b != null && position >= b) onSeek(a)
    }

    /**
     * Called when the engine reaches the end of the file. Returns true when the end event was
     * consumed by an A-B loop restart or the end-of-video sleep timer.
     */
    fun handleEnded(): Boolean {
        val a = abA
        val b = abB
        if (abLoop && a != null && b != null) {
            onSeek(a)
            return true
        }
        if (endOfVideo) {
            clearTimer()
            ui.hud = "Sleep timer ended"
            ui.hudUntil = System.currentTimeMillis() + 2000
            return true
        }
        return false
    }

    fun setA() {
        val a = ui.position
        abA = a
        if (abB != null && abB!! <= a) abB = null
        abLoop = false
        ui.abA = a
        ui.abB = abB
        ui.abLoop = false
        ui.hud = "A set at ${formatDuration(a)}"
        ui.hudUntil = System.currentTimeMillis() + 1000
    }

    fun setB() {
        val a = abA
        val p = ui.position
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
    }

    fun toggleLoop() {
        if (abA != null && abB != null) {
            abLoop = !abLoop
            ui.abLoop = abLoop
            ui.hud = if (abLoop) "A-B loop on" else "A-B loop off"
        } else {
            ui.hud = "Set A and B first"
        }
        ui.hudUntil = System.currentTimeMillis() + 1200
    }

    fun clearAb() {
        abA = null
        abB = null
        abLoop = false
        ui.abA = null
        ui.abB = null
        ui.abLoop = false
        ui.hud = "A-B cleared"
        ui.hudUntil = System.currentTimeMillis() + 900
    }

    fun removeCallbacks() {
        handler.removeCallbacks(ticker)
    }
}
