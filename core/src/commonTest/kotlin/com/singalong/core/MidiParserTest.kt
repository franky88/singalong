package com.singalong.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertNull

class MidiParserTest {
    private fun smf(vararg tracks: ByteArray, format: Int = if (tracks.size == 1) 0 else 1, division: Int = 480): ByteArray {
        fun u32(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        return "MThd".encodeToByteArray() + u32(6) + byteArrayOf(0, format.toByte(), 0, tracks.size.toByte(),
            (division shr 8).toByte(), division.toByte()) + tracks.fold(byteArrayOf()) { all, track ->
            all + "MTrk".encodeToByteArray() + u32(track.size) + track
        }
    }
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()
    private val notes = bytes(0,0x90,60,100, 0x83,0x60,0x80,60,0, 0,0xFF,0x2F,0)

    private fun namedNotes(name: String, vararg channels: Int): ByteArray {
        val label = name.encodeToByteArray()
        return bytes(0, 0xFF, 3, label.size) + label + channels.fold(byteArrayOf()) { result, channel ->
            result + bytes(0, 0x90 or channel, 60, 100, 0x83, 0x60, 0x80 or channel, 60, 0)
        } + bytes(0, 0xFF, 0x2F, 0)
    }

    @Test fun labelsSelectAnExclusiveNonPercussionMelodyChannel() {
        val sequence = MidiParser.parse(smf(namedNotes("Song title"), namedNotes("Melody  F/Fm", 4),
            namedNotes("Bass", 1), namedNotes("Drums", 9)))
        assertEquals("Song title", sequence.title)
        assertEquals(4, sequence.melody.detectedChannel)
        assertEquals(listOf(MidiMelodyChannel(1, "Bass"), MidiMelodyChannel(4, "Melody  F/Fm")), sequence.melody.channels)
        assertEquals(1, sequence.melody.selectedChannel(MelodySettings(1, muted = true)))
        assertNull(sequence.melody.selectedChannel(MelodySettings(6, muted = true)))
        assertFailsWith<IllegalArgumentException> { MelodySettings(9) }
    }

    @Test fun sharedChannelsMultipleCandidatesAndSongTitlesNeedManualSelection() {
        val header = namedNotes("Title")
        assertNull(MidiParser.parse(smf(header, namedNotes("Melody", 4), namedNotes("Backing", 4))).melody.detectedChannel)
        assertNull(MidiParser.parse(smf(header, namedNotes("Melody", 4, 6))).melody.detectedChannel)
        assertNull(MidiParser.parse(smf(header, namedNotes("Melody", 4), namedNotes("Lead vocals", 7))).melody.detectedChannel)
        assertNull(MidiParser.parse(smf(header, namedNotes("Melody", 9))).melody.detectedChannel)
        assertNull(MidiParser.parse(smf(namedNotes("Melody", 1))).melody.detectedChannel)
        assertNull(MidiParser.parse(smf(namedNotes("Melody", 1), namedNotes("Backing", 2))).melody.detectedChannel)
    }

    @Test fun defaultTempoAndChannelMessages() {
        val sequence = MidiParser.parse(smf(notes))
        assertEquals(listOf(0L,500_000L), sequence.events.map { it.timeUs })
        assertEquals(500_000L, sequence.durationUs)
        assertEquals(0x90 or (60 shl 8) or (100 shl 16), sequence.events.first().message)
    }

    @Test fun mergesTracksAndIntegratesTempoChanges() {
        val tempos = bytes(0,0xFF,0x51,3,7,0xA1,0x20, 0x83,0x60,0xFF,0x51,3,3,0xD0,0x90,
            0x83,0x60,0xFF,0x2F,0)
        val melody = bytes(0x83,0x60,0x90,60,100, 0x83,0x60,0x80,60,0, 0,0xFF,0x2F,0)
        val sequence = MidiParser.parse(smf(tempos, melody))
        assertEquals(listOf(500_000L,750_000L), sequence.events.map { it.timeUs })
        assertEquals(750_000L,sequence.durationUs)
    }

    @Test fun markerTimesUseTempoChangesWithoutAddingChannelEvents() {
        fun marker(name: String) = bytes(0xFF, 6, name.length) + name.encodeToByteArray()
        val track = bytes(0, 0xFF, 0x51, 3, 7, 0xA1, 0x20, 0x83, 0x60) + marker("Interlude") +
            bytes(0, 0xFF, 0x51, 3, 3, 0xD0, 0x90, 0x83, 0x60) + marker("Interlude end") + bytes(0, 0xFF, 0x2F, 0)
        val result = MidiParser.parse(smf(track, notes))
        assertEquals(listOf(InterludeMarker(500, InterludeBoundary.START), InterludeMarker(750, InterludeBoundary.END)),
            result.interludeMarkers)
        assertEquals(2, result.events.size)
        assertEquals(750_000L, result.durationUs)
    }

    @Test fun embeddedLyricsShareTheMergedTempoMap() {
        val tempos = bytes(0,0xFF,0x51,3,7,0xA1,0x20, 0x83,0x60,0xFF,0x51,3,3,0xD0,0x90,
            0x83,0x60,0xFF,0x2F,0)
        val melody = bytes(0,0x90,60,100, 0x87,0x40,0x80,60,0, 0,0xFF,0x2F,0)
        val lyrics = bytes(0,0xFF,5,3) + "/Go".encodeToByteArray() +
            bytes(0x83,0x60,0xFF,5,5) + " now ".encodeToByteArray() +
            bytes(0x83,0x60,0xFF,5,5) + "/Home".encodeToByteArray() + bytes(0,0xFF,0x2F,0)
        val sequence = MidiParser.parse(smf(tempos,melody,lyrics))
        assertEquals(listOf(0L,750L),sequence.lyrics.lines.map { it.startMs })
        assertEquals(listOf(0L,500L),sequence.lyrics.lines.first().spans.map { it.startMs })
        assertEquals("Go now",sequence.lyrics.lines.first().text)
        assertEquals("Home",sequence.lyrics.lines.last().text)
        assertEquals(750_000L,sequence.events.last().timeUs)
    }

    @Test fun handlesRunningStatusOneByteMessagesAndSysex() {
        val track = bytes(0,0xC0,5, 0,0xD0,30, 0,0x90,60,100, 0x83,0x60,60,0,
            0,0xF0,3,0x7E,0x7F,0xF7, 0,0xFF,0x2F,0)
        val events = MidiParser.parse(smf(track)).events
        assertEquals(4, events.size)
        assertEquals(0xC0 or (5 shl 8), events[0].message)
        assertEquals(500_000L, events.last().timeUs)
    }

    @Test fun sameTickOrderIsDeterministicAcrossTracks() {
        val a = bytes(0,0xC0,7, 0,0x90,60,100, 1,0x80,60,0, 0,0xFF,0x2F,0)
        val b = bytes(0,0xC1,8, 0,0x91,64,100, 1,0x81,64,0, 0,0xFF,0x2F,0)
        val events = MidiParser.parse(smf(a,b)).events
        assertEquals(listOf(0xC0,0x90,0xC1,0x91), events.take(4).map { it.message and 255 })
        assertTrue(events.zipWithNext().all { (x,y) -> x.timeUs <= y.timeUs })
    }

    @Test fun rejectsTruncationSmpteType2AndBrokenRunningStatus() {
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(notes).dropLast(1).toByteArray()) }
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(notes, division = 0xE728)) }
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(notes, format = 2)) }
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(bytes(0,60,100))) }
    }

    @Test fun rejectsInvalidVlqDataTempoAndExcessiveDuration() {
        assertFailsWith<IllegalStateException> { MidiParser.parse(smf(bytes(0xFF,0xFF,0xFF,0xFF,0))) }
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(bytes(0,0x90,60,0xFF))) }
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(bytes(0,0xFF,0x51,3,0,0,0))) }
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(bytes(0,0x90,60,100,
            0xFF,0xFF,0xFF,0x7F,0x80,60,0,0,0xFF,0x2F,0), division = 1)) }
    }
}
