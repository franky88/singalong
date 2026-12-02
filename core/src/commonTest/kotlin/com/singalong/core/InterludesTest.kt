package com.singalong.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InterludesTest {
    @Test fun labeledLyricsEndAtTheNextVocalAndLeaveALeadIn() {
        val lyrics = LrcParser.parse("[00:00]Start\n[00:04][Interlude]\n[00:16]Sing again")
        val interval = lyrics.interludes(emptyList(), 500).single()
        assertEquals(Interlude(4_500, 16_500), interval)
        assertNull(interval.skipTargetAt(4_499, 32_000))
        assertEquals(14_500L, interval.skipTargetAt(7_000, 32_000))
        assertNull(interval.skipTargetAt(14_000, 32_000))
        assertNull(interval.skipTargetAt(7_000, 16_000))
    }

    @Test fun explicitMidiBoundsStayInSourceTimeAndStopAtEarlierVocals() {
        val markers = listOf(InterludeMarker(5_000, InterludeBoundary.START), InterludeMarker(20_000, InterludeBoundary.END))
        assertEquals(listOf(Interlude(5_000, 20_000)), Lyrics(emptyList()).interludes(markers, 500))
        val lyrics = Lyrics(listOf(LyricLine(2_000, "A word", listOf(LyricSpan(2_000, "A "), LyricSpan(10_000, "word")))))
        assertEquals(listOf(Interlude(5_000, 10_500)), lyrics.interludes(markers, 500))
    }

    @Test fun unlabeledGapsAndOpenEndedBreaksDoNotCreateSkips() {
        assertTrue(LrcParser.parse("[00:00]Sing\n[00:15]Sing again").interludes(emptyList(), 0).isEmpty())
        assertTrue(LrcParser.parse("[00:00]Sing\n[00:04][Instrumental]").interludes(emptyList(), 0).isEmpty())
        val lyrics = LrcParser.parse("[00:00][Instrumental]\n[00:07][Interlude end]\n[00:08]Sing")
        assertEquals(8_000L, lyrics.firstVocalCue()?.startMs)
        assertEquals(listOf(Interlude(0, 7_000)), lyrics.interludes(emptyList(), 0))
    }
}
