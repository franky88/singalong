package com.singalong.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LrcParserTest {
    @Test fun repeatedTimestampsAreSortedAndFractionsUseDecimalPlaces() {
        val lyrics = LrcParser.parse("[00:12.34][00:02.5]Hello\n[00:03.007]World")
        assertEquals(listOf(2500L, 3007L, 12340L), lyrics.lines.map { it.startMs })
        assertEquals(listOf("Hello", "World", "Hello"), lyrics.lines.map { it.text })
    }

    @Test fun globalOffsetAppliesEvenWhenPlacedAfterCues() {
        val lyrics = LrcParser.parse("[00:00.10]Start\n[00:02]Next\n[offset:-200]\n[ti:Demo]\n[ar:Us]")
        assertEquals(listOf(0L, 1800L), lyrics.lines.map { it.startMs })
        assertEquals("Demo", lyrics.title)
        assertEquals("Us", lyrics.artist)
    }

    @Test fun seekingUsesTransportPositionAndHandlesCueBoundaries() {
        val lyrics = LrcParser.parse("[00:02]One\n[00:04]Two\n[00:05]")
        assertEquals(-1, lyrics.activeIndex(1999))
        assertEquals(0, lyrics.activeIndex(2000))
        assertEquals(1, lyrics.activeIndex(4999))
        assertEquals(2, lyrics.activeIndex(5000))
        assertEquals(0, lyrics.activeIndex(2500))
        assertEquals("", lyrics.lines.last().text)
    }

    @Test fun ignoresMetadataAndMalformedTimestamps() {
        val lyrics = LrcParser.parse("[al:Album]\n[00:99]Invalid\nUntimed\n[00:03.4]你好")
        assertEquals(listOf(LyricLine(3400, "你好")), lyrics.lines)
        assertEquals(-1, LrcParser.parse("").activeIndex(10))
    }

    @Test fun oversizedInputIsRejected() {
        assertFailsWith<IllegalArgumentException> { LrcParser.parse("x".repeat(1_048_577)) }
    }
}
