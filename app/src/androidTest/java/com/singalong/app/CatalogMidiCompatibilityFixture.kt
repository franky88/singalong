package com.singalong.app

import android.os.SystemClock
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LibraryStore
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.MidiParser
import com.singalong.core.SoundFont
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Explicit opt-in: reads the installed catalog without changing the library or source music. */
class CatalogMidiCompatibilityFixture {
    @Test fun reviewAllTenPreviousExceptionsWithRealNativePlaybackAndCompletion() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("catalogCompatibility") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val library = LibraryStore(context).read()
        val font = MidiAssets.resolveFont(context, SoundFont()).absolutePath
        val recoveredTitles = listOf(56544 to "Habang Ikaw Ay Narito", 41191 to "Cerca De Ti", 62142 to "I Am a Rock", 19651 to "Wishing on a Star",
            26687 to "The Farmer in the Dell", 17510 to "Rebozo De Santa Maria (Aires Del Mayab)", 31709 to "La Promesa Del Amor", 71185 to "Hace Un Ano")
        val report = JSONArray()
        for ((code, title) in recoveredTitles) {
            val song = library.songs.single { Uri.parse(it.uri).fragment?.substringAfterLast('/')?.startsWith("$code - ") == true }
            assertEquals(title, song.title)
            val source = MidiAssets.readMidi(context, song.uri)
            val original = source.copyOf()
            val sequence = MidiParser.parse(source)
            assertArrayEquals(original, source)
            assertTrue(sequence.lyrics.lines.isNotEmpty())
            assertTrue(sequence.durationUs <= 3_600_000_000L)
            val handle = NativeMidiBridge.create(font, sequence.events.map { it.timeUs }.toLongArray(),
                sequence.events.map { it.message }.toIntArray(), sequence.durationUs)
            try {
                val firstNote = sequence.events.first { it.message and 0xF0 == 0x90 && (it.message shr 16) and 127 > 0 }
                assertTrue(NativeMidiBridge.seek(handle, firstNote.timeUs / 1000))
                assertTrue(NativeMidiBridge.start(handle))
                val deadline = SystemClock.elapsedRealtime() + 10_000
                var snapshot = NativeMidiBridge.snapshot(handle)
                while (snapshot[7] <= 100 && SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(40)
                    snapshot = NativeMidiBridge.snapshot(handle)
                }
                assertTrue("Nonzero PCM for $title: ${snapshot.toList()}", snapshot[7] > 100)
                val peak = snapshot[7]
                NativeMidiBridge.pause(handle)
                assertTrue(NativeMidiBridge.seek(handle, (sequence.durationUs / 1000 - 150).coerceAtLeast(0)))
                assertTrue(NativeMidiBridge.start(handle))
                val endDeadline = SystemClock.elapsedRealtime() + 10_000
                while (NativeMidiBridge.snapshot(handle)[3] == 0L && SystemClock.elapsedRealtime() < endDeadline) Thread.sleep(40)
                assertEquals("Natural native completion for $title", 1L, NativeMidiBridge.snapshot(handle)[3])
                report.put(JSONObject().put("title", title).put("status", "plays")
                    .put("warnings", sequence.warnings.toString()).put("events", sequence.events.size)
                    .put("duration_us", sequence.durationUs).put("lyric_lines", sequence.lyrics.lines.size).put("peak", peak))
            } finally { NativeMidiBridge.close(handle) }
        }
        for ((code, title) in listOf(52361 to "Ride", 59406 to "Up out on My Face")) {
            val song = library.songs.single { Uri.parse(it.uri).fragment?.substringAfterLast('/')?.startsWith("$code - ") == true }
            val error = assertThrows(IllegalArgumentException::class.java) { MidiParser.parse(MidiAssets.readMidi(context, song.uri)) }
            assertTrue(error.message!!.startsWith("MIDI duration exceeds one hour."))
            report.put(JSONObject().put("title", title).put("status", "needs_corrected_source").put("error", error.message))
        }
        File(context.getExternalFilesDir(null), "catalog-compatibility-0.10.json").writeText(report.toString(2))
        println("CATALOG COMPATIBILITY: $report")
    }
}
