package com.liquidplayer.app.ui.player

import android.os.Handler
import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.ResumeMode
import com.liquidplayer.app.ui.player.PlayerController
import com.liquidplayer.app.ui.player.ResumeAction
import com.liquidplayer.app.ui.player.ResumeController
import com.liquidplayer.app.ui.player.ResumeDecision
import android.net.Uri

/**
 * Engine routing + watchdog state for PlayerActivity.
 *
 * ExoPlayer runs software decoders first; the only automatic repair left is handing a failed
 * or stalled file to the built-in LibVLC engine. Watchdog timers are owned here; when one
 * fires it calls back into the activity through [Callbacks], which keeps all UI mutations and
 * engine calls on the activity side while the bookkeeping stays testable.
 */
class PlaybackEngineCoordinator(
    private val handler: Handler,
    private val callbacks: Callbacks
) {

    interface Callbacks {
        fun onLoadTimeout(index: Int, elapsedMs: Long)
        fun onFirstFrameTimeout(index: Int, elapsedMs: Long)
        fun onVideoWatchdog(index: Int)
        fun onStallDetected(index: Int, positionMs: Long)
        fun onSleepTick()
    }

    companion object {
        const val LOAD_TIMEOUT_MS = 12000L
        const val VLC_LOAD_TIMEOUT_MS = 15000L
        const val HEVC_FIRST_FRAME_MS = 4500L
        const val FIRST_FRAME_MS = 9000L
        const val STALL_TIMEOUT_MS = 18000L
    }

    private var loadGeneration = 0
    var loadWatchIndex: Int = -1
        private set
    var loadWatchEngine: String = "ExoPlayer"
        private set
    var loadStartedAt: Long = 0L
        private set

    private var firstFrameSeen = false
    private var videoOutputSeen = false

    private var stallPos = -1L
    private var stallSince = 0L

    // Per-file one-shot flags.
    var vlcTriedFor: Int = -1
    var stallTriedFor: Int = -1
    var firstFrameTriedFor: Int = -1
    var silentFailureTriedFor: Int = -1
    var forceVlcIndex: Int = -1

    var sleepTickRunnable: Runnable? = null

    private val loadWatchdog = Runnable {
        val index = loadWatchIndex
        if (index >= 0) callbacks.onLoadTimeout(index, 0L)
    }

    private val firstFrameWatchdog = Runnable {
        if (firstFrameTriedFor == loadWatchIndex) return@Runnable
        if (firstFrameSeen || videoOutputSeen) return@Runnable
        callbacks.onFirstFrameTimeout(loadWatchIndex, System.currentTimeMillis() - loadStartedAt)
    }

    /** Resets per-file escalation memory when a new file starts. */
    fun resetForItem() {
        firstFrameSeen = false
        videoOutputSeen = false
        stallPos = -1L
        stallSince = 0L
    }

    fun markFirstFrameSeen(): Boolean {
        val first = !firstFrameSeen
        firstFrameSeen = true
        videoOutputSeen = true
        handler.removeCallbacks(firstFrameWatchdog)
        return first
    }

    fun cancelFirstFrameWatchdog() {
        handler.removeCallbacks(firstFrameWatchdog)
    }

    fun markVideoOutputSeen() {
        videoOutputSeen = true
    }

    fun hasVideoOutput(): Boolean = videoOutputSeen

    fun armVideoWatchdog(index: Int, attempt: Int = 0) {
        videoOutputSeen = false
        handler.postDelayed({
            if (loadWatchIndex != index || videoOutputSeen) return@postDelayed
            callbacks.onVideoWatchdog(index)
        }, if (attempt <= 0) 2600L else 2600L)
    }

    /** Arms the bounded startup watchdog for one load attempt. */
    fun beginLoadWatch(index: Int, engine: String, isHevc: Boolean) {
        loadGeneration++
        loadWatchIndex = index
        loadWatchEngine = engine
        stallPos = -1L
        stallSince = 0L
        handler.removeCallbacks(loadWatchdog)
        loadStartedAt = System.currentTimeMillis()
        val budget = if (engine.startsWith("LibVLC")) VLC_LOAD_TIMEOUT_MS else LOAD_TIMEOUT_MS
        handler.postDelayed(loadWatchdog, budget)
        handler.removeCallbacks(firstFrameWatchdog)
        if (!engine.startsWith("LibVLC")) {
            firstFrameSeen = false
            firstFrameTriedFor = -1
            val frameBudget = if (isHevc) HEVC_FIRST_FRAME_MS else FIRST_FRAME_MS
            handler.postDelayed(firstFrameWatchdog, frameBudget)
        }
    }

    fun clearLoadWatch() {
        handler.removeCallbacks(loadWatchdog)
        handler.removeCallbacks(firstFrameWatchdog)
    }

    fun removeAll() {
        handler.removeCallbacks(loadWatchdog)
        handler.removeCallbacks(firstFrameWatchdog)
        sleepTickRunnable?.let { handler.removeCallbacks(it) }
    }

    /** Tracks "playing but clock stands still" and reports once per file. */
    fun trackStall(playing: Boolean, resumeDialogOpen: Boolean, position: Long) {
        if (!playing || resumeDialogOpen) {
            stallPos = position
            stallSince = 0L
            return
        }
        if (position > stallPos + 200L || stallPos < 0L) {
            stallPos = position
            stallSince = 0L
            return
        }
        if (stallSince == 0L) {
            stallSince = System.currentTimeMillis()
            return
        }
        if (System.currentTimeMillis() - stallSince < STALL_TIMEOUT_MS) return
        val index = loadWatchIndex
        if (stallTriedFor == index) return
        stallTriedFor = index
        stallSince = 0L
        callbacks.onStallDetected(index, position)
    }

    /**
     * True when the file at [index] must be opened by LibVLC: forced by an earlier handoff, a
     * container extension Media3 usually refuses, or an unsupported mime type.
     */
    fun routeToVlc(
        index: Int,
        fileName: String,
        mime: String,
        vlcExtensions: Set<String>,
        vlcMimes: Set<String>
    ): Boolean {
        if (forceVlcIndex == index) return true
        val ext = fileName.substringAfterLast('.', "").lowercase().substringBefore('?')
        if (ext in vlcExtensions) return true
        return mime in vlcMimes
    }

    fun resetTriedFlags() {
        vlcTriedFor = -1
        stallTriedFor = -1
        firstFrameTriedFor = -1
        silentFailureTriedFor = -1
    }
}
