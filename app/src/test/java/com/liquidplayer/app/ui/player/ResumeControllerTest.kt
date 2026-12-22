package com.liquidplayer.app.ui.player

import com.liquidplayer.app.data.PlaybackEntry
import com.liquidplayer.app.data.ResumeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeControllerTest {

    private fun entry(
        positionMs: Long = 0L,
        durationMs: Long = 100_000L,
        completed: Boolean = false
    ) = PlaybackEntry(
        uri = "content://media/video/1",
        positionMs = positionMs,
        durationMs = durationMs,
        completed = completed
    )

    @Test
    fun nullEntryStartsFromZero() {
        val d = PlayerController.decideResume(null, ResumeMode.ALWAYS_RESUME, false)
        assertEquals(ResumeAction.START, d.action)
        assertEquals(0L, d.startMs)
        assertTrue(d.autoplay)
    }

    @Test
    fun completedEntryStartsFromZero() {
        val d = PlayerController.decideResume(
            entry(positionMs = 50_000L, completed = true),
            ResumeMode.ALWAYS_RESUME,
            false
        )
        assertEquals(ResumeAction.START, d.action)
        assertEquals(0L, d.startMs)
        assertTrue(d.autoplay)
    }

    @Test
    fun startFromZeroOverridesSavedPoint() {
        val d = PlayerController.decideResume(entry(positionMs = 50_000L), ResumeMode.ALWAYS_RESUME, true)
        assertEquals(ResumeAction.START, d.action)
        assertEquals(0L, d.startMs)
        assertTrue(d.autoplay)
    }

    @Test
    fun positionBelowMinimumDoesNotResume() {
        val below = entry(positionMs = PlayerController.MIN_RESUME_MS - 1)
        val d = PlayerController.decideResume(below, ResumeMode.ALWAYS_RESUME, false)
        assertEquals(ResumeAction.START, d.action)
        assertEquals(0L, d.startMs)
        assertTrue(d.autoplay)

        val atMin = entry(positionMs = PlayerController.MIN_RESUME_MS)
        val d2 = PlayerController.decideResume(atMin, ResumeMode.ALWAYS_RESUME, false)
        assertEquals(ResumeAction.RESUME, d2.action)
        assertEquals(PlayerController.MIN_RESUME_MS, d2.startMs)
    }

    @Test
    fun neverAndRestartModesStartFromZero() {
        val e = entry(positionMs = 50_000L)
        for (mode in listOf(ResumeMode.NEVER, ResumeMode.ALWAYS_RESTART)) {
            val d = PlayerController.decideResume(e, mode, false)
            assertEquals(ResumeAction.START, d.action)
            assertEquals(0L, d.startMs)
            assertTrue(d.autoplay)
        }
    }

    @Test
    fun ninetyFivePercentThresholdRestartsFromBeginning() {
        val duration = 100_000L
        val nearEnd = entry(positionMs = 95_000L, durationMs = duration)
        val d = PlayerController.decideResume(nearEnd, ResumeMode.ALWAYS_RESUME, false)
        assertEquals(ResumeAction.START, d.action)
        assertEquals(0L, d.startMs)
        assertTrue(d.autoplay)

        val justBefore = entry(positionMs = 94_999L, durationMs = duration)
        val d2 = PlayerController.decideResume(justBefore, ResumeMode.ALWAYS_RESUME, false)
        assertEquals(ResumeAction.RESUME, d2.action)
        assertEquals(94_999L, d2.startMs)
    }

    @Test
    fun askModeParksOnSavedPointWithoutPlaying() {
        val d = PlayerController.decideResume(entry(positionMs = 50_000L), ResumeMode.ASK, false)
        assertEquals(ResumeAction.ASK, d.action)
        assertEquals(50_000L, d.startMs)
        assertFalse(d.autoplay)
    }

    @Test
    fun alwaysResumeModePlaysFromSavedPoint() {
        val d = PlayerController.decideResume(entry(positionMs = 50_000L), ResumeMode.ALWAYS_RESUME, false)
        assertEquals(ResumeAction.RESUME, d.action)
        assertEquals(50_000L, d.startMs)
        assertTrue(d.autoplay)
    }

    @Test
    fun targetPendingUntilResumePointIsReached() {
        val ctl = ResumeController()
        assertFalse(ctl.targetPending(0L))

        ctl.arm(10_000L)
        assertTrue(ctl.targetPending(0L))
        assertTrue(ctl.targetPending(5_000L))

        // Within the tolerance window the target counts as reached and is cleared.
        assertFalse(ctl.targetPending(8_000L))
        assertFalse(ctl.targetPending(0L))
    }

    @Test
    fun wouldJumpBackwardsOnlyOutsideUserSeekWindow() {
        val ctl = ResumeController()
        assertTrue(ctl.wouldJumpBackwards(savedMs = 30_000L, posMs = 5_000L))
        assertEquals(false, ctl.wouldJumpBackwards(savedMs = 30_000L, posMs = 25_000L))
        assertEquals(false, ctl.wouldJumpBackwards(savedMs = 0L, posMs = 0L))

        ctl.allowBackwardSave()
        assertEquals(false, ctl.wouldJumpBackwards(savedMs = 30_000L, posMs = 5_000L))
    }
}
