package com.liquidplayer.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalSubtitlesTest {

    @Test
    fun srtForwardShift() {
        val input = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"
        val expected = "1\n00:00:02,500 --> 00:00:03,500\nHello\n"
        assertEquals(expected, ExternalSubtitles.shiftClockTimes(input, 1.5f, srtComma = true, ass = false))
    }

    @Test
    fun srtBackwardShiftClampsAtZero() {
        val input = "1\n00:00:00,500 --> 00:00:02,000\nHello\n"
        val expected = "1\n00:00:00,000 --> 00:00:00,500\nHello\n"
        assertEquals(expected, ExternalSubtitles.shiftClockTimes(input, -1.5f, srtComma = true, ass = false))
    }

    @Test
    fun vttKeepsDotSeparator() {
        val input = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello\n"
        val expected = "WEBVTT\n\n00:00:01.500 --> 00:00:02.500\nHello\n"
        assertEquals(expected, ExternalSubtitles.shiftClockTimes(input, 0.5f, srtComma = false, ass = false))
    }

    @Test
    fun assDialogueTimestampsShift() {
        val input = buildString {
            appendLine("[Events]")
            appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
            appendLine("Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,Hello")
            appendLine("Comment: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,Not shifted")
        }
        val expected = buildString {
            appendLine("[Events]")
            appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
            appendLine("Dialogue: 0,0:00:02.00,0:00:03.50,Default,,0,0,0,,Hello")
            appendLine("Comment: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,Not shifted")
        }
        assertEquals(expected, ExternalSubtitles.shiftAssTimes(input, 1.0f))
    }

    @Test
    fun assBackwardShiftClampsAtZero() {
        val input = "Dialogue: 0,0:00:00.50,0:00:01.00,Default,,0,0,0,,Hi\n"
        val expected = "Dialogue: 0,0:00:00.00,0:00:00.50,Default,,0,0,0,,Hi\n"
        assertEquals(expected, ExternalSubtitles.shiftAssTimes(input, -0.5f))
    }
}
