package com.singalong.app

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.singalong.app.data.LibraryStore
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.MidiParser
import com.singalong.core.MidiWarning
import com.singalong.core.Song
import com.singalong.core.SongFormat
import com.singalong.core.SoundFont
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

class MidiCompatibilityFlowTest {
    private val compose = createEmptyComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun damagedLyricNoticeSurvivesPauseAndRotationAndClearsForTheNextSong() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "original-damaged-lyrics-test.mid")
        // Original five-second note and text; malformed unsigned lyric delta followed only by lyrics/EOT.
        val track = intArrayOf(0, 0xFF, 5, 3, 47, 71, 111, 0, 0x90, 60, 100,
            0xA5, 0x40, 0x80, 60, 0, 0x8F, 0xFF, 0xFC, 0x80, 5, 0xFF, 5, 1, 65, 0, 0xFF, 0x2F, 0)
            .map { it.toByte() }.toByteArray()
        val payload = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { out ->
                out.writeBytes("MThd"); out.writeInt(6); out.writeShort(0); out.writeShort(1); out.writeShort(480)
                out.writeBytes("MTrk"); out.writeInt(track.size); out.write(track)
            }
        }.toByteArray()
        source.writeBytes(payload)
        try {
            val store = LibraryStore(context)
            val library = store.read()
            val song = Song("compatibility-original", "Original damaged lyric fixture", "SingAlong",
                Uri.fromFile(source).toString(), format = SongFormat.MIDI)
            store.save(library.copy(songs = library.songs + song))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model: SingAlongViewModel
                scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
                compose.waitUntil(30_000) { !model.state.value.loading }
                scenario.onActivity { model.play(song) }
                compose.waitUntil(30_000) { model.state.value.isPlaying && (model.state.value.midiDiagnostics?.peak ?: 0) > 100 }
                assertEquals(setOf(MidiWarning.INCOMPLETE_LYRICS), model.state.value.midiWarnings)
                compose.onNodeWithText("Stage").performClick()
                compose.onNodeWithTag("midi-compatibility-notice").assertIsDisplayed()
                compose.onNodeWithText("Some embedded lyrics were skipped because their timing is damaged. Add an LRC file for complete lyrics.")
                    .assertIsDisplayed()
                scenario.onActivity { model.toggle() }
                compose.waitUntil { !model.state.value.isPlaying }
                UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).takeScreenshot(
                    File(context.getExternalFilesDir(null), "midi-compatibility-0.10.png"))
                scenario.recreate()
                compose.onNodeWithTag("midi-compatibility-notice").assertIsDisplayed()
                assertEquals(setOf(MidiWarning.INCOMPLETE_LYRICS), model.state.value.midiWarnings)
                scenario.onActivity { model.play(model.state.value.library.songs.first { it.id == "demo-first-light" }) }
                compose.waitUntil(30_000) { model.state.value.isPlaying && model.state.value.midiWarnings.isEmpty() }
                compose.onNodeWithTag("midi-compatibility-notice").assertDoesNotExist()
                assertArrayEquals(payload, source.readBytes())
                scenario.onActivity { model.stop() }
            }
        } finally { source.delete() }
    }

    @Test fun nativeBoundaryAcceptsTheLargerTimelineAndRejectsOverBudgetAndDenseInput() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val font = MidiAssets.resolveFont(context, SoundFont()).absolutePath
        val count = MidiParser.MAX_EVENTS
        val times = LongArray(count) { it * 10_000L }
        val messages = IntArray(count) { 0xB0 or (11 shl 8) or (100 shl 16) }
        val handle = NativeMidiBridge.create(font, times, messages, times.last())
        try {
            assertTrue(handle != 0L)
            assertTrue(NativeMidiBridge.seek(handle, 1000))
            assertTrue(NativeMidiBridge.snapshot(handle)[1] > 0)
        } finally { NativeMidiBridge.close(handle) }
        assertThrows(IllegalStateException::class.java) {
            NativeMidiBridge.create(font, LongArray(count + 1), IntArray(count + 1) { 0x90 }, 1000)
        }
        assertThrows(IllegalStateException::class.java) {
            NativeMidiBridge.create(font, LongArray(513), IntArray(513) { 0x90 }, 1000)
        }
        val boundary = NativeMidiBridge.create(font, LongArray(512), IntArray(512) { 0xB0 }, 1000)
        NativeMidiBridge.close(boundary)
    }
}
