package com.singalong.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StageSettingsTest {
    @Test fun countInUsesTheOffsetVocalBoundaryAndSourceSeconds() {
        val lyrics = LrcParser.parse("[00:00] ♪\n[00:06.500]一緒に歌おう\n[00:11]Encore")
        val cue = lyrics.firstVocalCue()!!
        fun count(position: Long, offset: Int = 500, mode: LyricCountIn = LyricCountIn.THREE) =
            cue.countInAt(position, offset, mode, 20_000)

        assertEquals(VocalCue(6500, "一緒に歌おう"), cue)
        assertNull(count(3_999))
        assertEquals(3, count(4_000))
        assertEquals(2, count(5_000))
        assertEquals(1, count(6_999))
        assertNull(count(7_000))
        assertEquals(2, count(5_000)) // A seek back has the same cue as the first pass.
        assertEquals(5, count(2_000, mode = LyricCountIn.FIVE))
        assertNull(count(5_000, mode = LyricCountIn.OFF))
        assertNull(count(6_000, offset = -500))
    }

    @Test fun embeddedCountInStartsAtTheFirstWordAndSkipsUnavailableCues() {
        val lyrics = Lyrics(listOf(LyricLine(0, ""), LyricLine(1_000, "♪ hello", listOf(
            LyricSpan(1_000, "♪ "), LyricSpan(2_400, "hello"),
        ))))
        val cue = lyrics.firstVocalCue()!!
        assertEquals(2_400, cue.startMs)
        assertEquals(3, cue.countInAt(0, 0, LyricCountIn.THREE, 6_000))
        assertNull(cue.countInAt(0, 0, LyricCountIn.THREE, 2_000))
        assertNull(VocalCue(0, "Hello").countInAt(0, 0, LyricCountIn.THREE, 6_000))
        assertNull(Lyrics(listOf(LyricLine(0, "♪"))).firstVocalCue())
    }
}
