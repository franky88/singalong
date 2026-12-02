package com.singalong.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Original byte fixtures model corrupt exporter output without copying catalog music. */
class MidiCompatibilityTest {
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()
    private fun vlq(value: Long): ByteArray {
        var rest = value
        val result = mutableListOf((rest and 127).toByte())
        rest = rest shr 7
        while (rest > 0) { result.add(0, ((rest and 127) or 128).toByte()); rest = rest shr 7 }
        return result.toByteArray()
    }
    private fun smf(vararg tracks: ByteArray): ByteArray {
        fun u32(n: Int) = bytes(n shr 24, n shr 16, n shr 8, n)
        return "MThd".encodeToByteArray() + u32(6) + bytes(0, if (tracks.size == 1) 0 else 1, 0, tracks.size, 1, 0xE0) +
            tracks.fold(byteArrayOf()) { all, track -> all + "MTrk".encodeToByteArray() + u32(track.size) + track }
    }
    private val end = bytes(0, 0xFF, 0x2F, 0)
    private val music = bytes(0, 0x90, 60, 100, 0x83, 0x60, 0x80, 60, 0)
    private val brokenDelta = vlq(0xFFFF0000L)
    private val distantDelta = vlq(0x0FFFFFFFL)

    @Test fun recoversOnlyTheDamagedLyricSuffixAndPreservesAllMusicAndGoodCues() {
        val prefix = bytes(0, 0xFF, 5, 3) + "/Go".encodeToByteArray() + music
        val damaged = brokenDelta + bytes(0xFF, 5, 3) + "bad".encodeToByteArray() +
            bytes(0, 0xFF, 5, 0) + brokenDelta + bytes(0xFF, 5, 1, 65) + end
        val laterTrack = bytes(0x87, 0x40, 0x91, 64, 100, 0x83, 0x60, 0x81, 64, 0) + end
        val expected = MidiParser.parse(smf(prefix + end, laterTrack))
        val recovered = MidiParser.parse(smf(prefix + damaged, laterTrack))
        assertEquals(expected.events, recovered.events)
        assertEquals(expected.durationUs, recovered.durationUs)
        assertEquals(expected.lyrics, recovered.lyrics)
        assertEquals(setOf(MidiWarning.INCOMPLETE_LYRICS), recovered.warnings)
    }

    @Test fun neverDiscardsChannelTempoSysexOrUnverifiedBytesAfterABrokenDelta() {
        val tails = listOf(
            bytes(0x90, 64, 100) + end,
            bytes(0xFF, 0x51, 3, 7, 0xA1, 0x20) + end,
            bytes(0xF0, 1, 0xF7) + end,
            bytes(0xFF, 5, 1, 65),
            bytes(0xFF, 5, 1, 65) + end + bytes(0),
            bytes(0xFF, 5, 1, 65, 1, 0xFF, 0x2F, 0),
            bytes(0xFF, 5, 2, 65),
            bytes(0xFF, 5, 1, 65, 0, 0x90, 64, 100) + end,
        )
        for (tail in tails) assertFailsWith<IllegalStateException> { MidiParser.parse(smf(music + brokenDelta + tail)) }
        val paddedDelta = bytes(0x80, 0x80, 0x80, 0x80, 0)
        assertFailsWith<IllegalStateException> { MidiParser.parse(smf(music + paddedDelta + bytes(0xFF, 5, 0) + end)) }
        assertFailsWith<IllegalStateException> { MidiParser.parse(smf(music + bytes(0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0x7F) + bytes(0xFF, 5, 0) + end)) }
    }

    @Test fun damagedLyricRecoveryStillEnforcesByteAndEventBudgetsAndMetadataLengths() {
        val oversized = brokenDelta + bytes(0xFF, 5) + vlq(1_048_577) + ByteArray(1_048_577) + end
        assertFailsWith<IllegalStateException> { MidiParser.parse(smf(music + oversized)) }
        val many = ByteArray(20_000 * 4) { index -> bytes(0, 0xFF, 5, 0)[index % 4] }
        assertFailsWith<IllegalStateException> {
            MidiParser.parse(smf(music + brokenDelta + bytes(0xFF, 5, 0) + many + end))
        }
        assertFailsWith<IllegalStateException> {
            MidiParser.parse(smf(music + bytes(0, 0xFF, 5) + brokenDelta + end))
        }
        val halfBudget = brokenDelta + bytes(0xFF, 5) + vlq(600_000) + ByteArray(600_000) + end
        assertFailsWith<IllegalStateException> { MidiParser.parse(smf(music + halfBudget, halfBudget)) }
    }

    @Test fun removesAnOutOfRangeFinalNoteOffOnlyWhenItsKeyWasNeverPlayed() {
        val recovered = MidiParser.parse(smf(music + distantDelta + bytes(0x80, 0, 0) + end))
        val expected = MidiParser.parse(smf(music + end))
        assertEquals(expected.events, recovered.events)
        assertEquals(expected.durationUs, recovered.durationUs)
        assertEquals(setOf(MidiWarning.IGNORED_TRAILING_NOTE_OFF), recovered.warnings)
        val longer = bytes(0x87, 0x40, 0x91, 64, 100, 0x83, 0x60, 0x81, 64, 0) + end
        val merged = MidiParser.parse(smf(music + distantDelta + bytes(0x80, 0, 0) + end, longer))
        assertEquals(1_500_000L, merged.durationUs)
        assertEquals(4, merged.events.size)
    }

    @Test fun retainsOrdinarySilenceAndNoteOffsWithinTheSupportedDuration() {
        val sequence = MidiParser.parse(smf(music + vlq(480) + bytes(0x80, 0, 0) + end))
        assertEquals(1_000_000L, sequence.durationUs)
        assertEquals(3, sequence.events.size)
        assertTrue(sequence.warnings.isEmpty())
        assertEquals(1_000_000L, MidiParser.parse(smf(music + bytes(0x83, 0x60, 0xFF, 0x2F, 0))).durationUs)
    }

    @Test fun rejectsLateRealNotesControlsUsedKeysAndDeclaredLongSilence() {
        val tails = listOf(
            bytes(0x90, 38, 100, 2, 0x90, 38, 0) + end,
            bytes(0xB0, 7, 100) + end,
            bytes(0x80, 60, 0) + end,
            bytes(0x80, 0, 0, 0, 0xB0, 7, 100) + end,
            bytes(0x80, 0, 0, 1, 0xFF, 0x2F, 0),
            bytes(0xFF, 0x2F, 0),
        )
        for (tail in tails) assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(music + distantDelta + tail)) }
        val usedZero = bytes(0, 0x90, 0, 100, 1, 0x80, 0, 0)
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(usedZero + distantDelta + bytes(0x80, 0, 0) + end)) }
    }

    @Test fun supportsTheBoundedLargerTimelineAndRejectsTheNextEvent() {
        fun track(count: Int): ByteArray {
            val events = ByteArray(count * 4)
            for (index in 0 until count) {
                val at = index * 4
                events[at] = 1
                events[at + 1] = (if (index == 0) 0x90 else 0xB0).toByte()
                events[at + 2] = (if (index == 0) 60 else 11).toByte()
                events[at + 3] = 100
            }
            return events + end
        }
        val sequence = MidiParser.parse(smf(track(MidiParser.MAX_EVENTS)))
        assertEquals(150_000, sequence.events.size)
        assertTrue(sequence.warnings.isEmpty())
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(track(MidiParser.MAX_EVENTS + 1))) }
    }

    @Test fun keepsThe512EventDensityBoundary() {
        fun burst(count: Int) = music.take(4).toByteArray() + ByteArray((count - 1) * 4) { index ->
            bytes(0, 0xB0, 11, 100)[index % 4]
        } + end
        assertEquals(512, MidiParser.parse(smf(burst(512))).events.size)
        assertFailsWith<IllegalArgumentException> { MidiParser.parse(smf(burst(513))) }
    }
}
