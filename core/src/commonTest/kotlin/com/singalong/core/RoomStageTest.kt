package com.singalong.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomStageTest {
    @Test fun clockRevisionIgnoresOrdinaryAdvancementButTracksDiscontinuities() {
        val clock = RoomPlaybackClock(2, 0, PlaybackPhase.PLAYING, 1_000, 60_000, 42_000, 100)
        assertTrue(clock.sameTimeline(clock.copy(positionMs = 2_000, sampledAtMs = 43_000)))
        assertFalse(clock.sameTimeline(clock.copy(generation = 3)))
        assertFalse(clock.sameTimeline(clock.copy(operation = 1)))
        assertFalse(clock.sameTimeline(clock.copy(phase = PlaybackPhase.PAUSED)))
        assertFalse(clock.sameTimeline(clock.copy(tempoPercent = 150)))
    }

    @Test fun windowKeepsTheLatestCueAtEachTimestampAndReportsItsBoundary() {
        val lines = (0..100).flatMap { listOf(LyricLine(it * 100L, "early"), LyricLine(it * 100L, "$it")) }
        val lyrics = Lyrics(lines)
        val window = lyrics.roomWindow(525)
        assertEquals((5..20).map(Int::toString), window.lines.map(LyricLine::text))
        assertEquals(2_100L, window.untilMs)
        assertEquals("0", lyrics.roomWindow(-100).lines.first().text)
        assertNull(lyrics.roomWindow(9_900).untilMs)
    }

    @Test fun largeLinesAreBoundedWithoutSplittingUnicodeAndKeepSmallTimedSpans() {
        val longText = "x".repeat(383) + "\uD83D\uDE00" + "tail"
        val spans = listOf(LyricSpan(1_000, "一起 "), LyricSpan(1_200, "唱"))
        val lyrics = Lyrics(listOf(LyricLine(0, longText, listOf(LyricSpan(0, longText))), LyricLine(1_000, "一起 唱", spans)))
        val window = lyrics.roomWindow(0)
        assertEquals("x".repeat(383), window.lines.first().text)
        assertTrue(window.lines.first().spans.isEmpty())
        assertEquals(spans, window.lines.last().spans)
    }
}
