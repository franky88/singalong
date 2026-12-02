package com.singalong.app

import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.MidiParser
import com.singalong.core.SoundFont
import org.junit.Assert.*
import org.junit.Test

class MidiShutdownTest {
    @Test fun rapidNativeStartPauseCloseAndNaturalEndRemainSafe() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val font = MidiAssets.resolveFont(context, SoundFont())
        val song = MidiParser.parse(context.assets.open("first_light.mid").use { it.readBytes() })
        val times = song.events.map { it.timeUs }.toLongArray()
        val messages = song.events.map { it.message }.toIntArray()
        repeat(30) { index ->
            val handle = NativeMidiBridge.create(font.path, times, messages, song.durationUs)
            try {
                assertTrue(NativeMidiBridge.start(handle))
                Thread.sleep(if (index % 2 == 0) 12 else 35)
                NativeMidiBridge.pause(handle)
            } finally { NativeMidiBridge.close(handle) }
            assertFalse(NativeMidiBridge.start(handle))
        }
        val handle = NativeMidiBridge.create(font.path, times, messages, song.durationUs)
        try {
            assertTrue(NativeMidiBridge.start(handle))
            val firstDeadline = System.currentTimeMillis() + 3000
            while (NativeMidiBridge.snapshot(handle)[0] < 100 && System.currentTimeMillis() < firstDeadline) Thread.sleep(20)
            NativeMidiBridge.pause(handle)
            val paused = NativeMidiBridge.snapshot(handle)[0]
            assertTrue(NativeMidiBridge.prepareResume(handle))
            val callbacksBeforeResume = NativeMidiBridge.snapshot(handle)[10]
            assertTrue(NativeMidiBridge.start(handle))
            val resumedDeadline = System.currentTimeMillis() + 3000
            var resumed = NativeMidiBridge.snapshot(handle)
            while ((resumed[0] <= paused + 100 || resumed[10] <= callbacksBeforeResume + 2) &&
                System.currentTimeMillis() < resumedDeadline) {
                Thread.sleep(20)
                resumed = NativeMidiBridge.snapshot(handle)
            }
            assertTrue("MIDI must advance after rebuilding suspended output", resumed[0] > paused + 100)
            assertTrue(resumed[10] > callbacksBeforeResume + 2)
            val startsBeforeSeeks = resumed[9]
            assertEquals(2L, startsBeforeSeeks)
            repeat(4) { index ->
                val target = (index + 1) * 1000L
                assertTrue(NativeMidiBridge.seek(handle, target))
                assertTrue(NativeMidiBridge.start(handle))
                val deadline = System.currentTimeMillis() + 3000
                while (NativeMidiBridge.snapshot(handle)[0] <= target && System.currentTimeMillis() < deadline) Thread.sleep(20)
                assertTrue("MIDI must advance after a live seek", NativeMidiBridge.snapshot(handle)[0] > target)
            }
            assertTrue(NativeMidiBridge.seek(handle, song.durationUs / 1000 - 100))
            assertTrue(NativeMidiBridge.start(handle))
            val deadline = System.currentTimeMillis() + 5000
            while (NativeMidiBridge.snapshot(handle)[3] == 0L && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertEquals(1L, NativeMidiBridge.snapshot(handle)[3])
            assertEquals(0L, NativeMidiBridge.snapshot(handle)[2])
            assertEquals("Live seeks must reuse the running output stream", startsBeforeSeeks, NativeMidiBridge.snapshot(handle)[9])
        } finally { NativeMidiBridge.close(handle) }
        println("MIDI shutdown stress cycles=30 plus natural-end passed")
    }
}
