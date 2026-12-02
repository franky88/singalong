package com.singalong.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.MidiParser
import com.singalong.core.SoundFont
import com.singalong.core.SoundFontValidator
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MidiPlaybackSmokeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun nativePcmPlaybackSeekPauseAndQueueAdvance() {
        val context = compose.activity.applicationContext
        val font = MidiAssets.resolveFont(context, SoundFont())
        MidiAssets.validateFont(font)
        val header = ByteArray(20)
        font.inputStream().use { assertEquals(header.size, it.read(header)) }
        assertThrows(IllegalArgumentException::class.java) { SoundFontValidator.validate(header) }
        val sequence = MidiParser.parse(context.assets.open("first_light.mid").use { it.readBytes() })
        assertEquals(32_000_000L, sequence.durationUs)
        assertEquals(SoundFont().presets, NativeMidiBridge.inspectFont(font.absolutePath))
        val probe = NativeMidiBridge.renderProbe(font.absolutePath, sequence.events.map { it.timeUs }.toLongArray(),
            sequence.events.map { it.message }.toIntArray(), sequence.durationUs)
        assertTrue("Synthesized PCM must contain sound", probe[0] > .01 && probe[1] > .001)
        assertTrue("PCM output must be finite and bounded", probe[0].isFinite() && probe[0] <= .981)
        println("MIDI offline probe peak=${probe[0]} rms=${probe[1]} frames=${probe[2]}")
        fun instrument(program: Int) = NativeMidiBridge.renderProbe(font.absolutePath,
            longArrayOf(0, 0, 1_000_000), intArrayOf(0xC0 or (program shl 8),
                0x90 or (60 shl 8) or (100 shl 16), 0x80 or (60 shl 8)), 1_000_000)
        val piano = instrument(0)
        val trumpet = instrument(56)
        assertTrue(piano[1] > .001 && trumpet[1] > .001)
        assertFalse("Program changes must select different instruments", piano.contentEquals(trumpet))
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(15_000) { !model.state.value.loading }
        compose.activityRule.scenario.onActivity {
            model.stop(); model.state.value.library.queue.forEach { model.removeReservation(it.id) }
            model.useDefaultSoundFont()
            model.play(model.state.value.library.songs.first { it.id == "demo-midi-first-light" })
        }
        compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.positionMs > 500 &&
            (model.state.value.midiDiagnostics?.peak ?: 0) > 100 }
        val stats = model.state.value.midiDiagnostics!!
        println("MIDI output rate=${stats.sampleRate} buffer=${stats.bufferFrames} xruns=${stats.xruns} peak=${stats.peak}")
        assertTrue(stats.sampleRate in 22050..192000)
        assertTrue(stats.bufferFrames > 0)
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil { !model.state.value.isPlaying }
        val frozen = model.state.value.positionMs
        Thread.sleep(350)
        assertTrue(kotlin.math.abs(model.state.value.positionMs - frozen) < 30)
        compose.activityRule.scenario.onActivity { model.seek(1500) }
        compose.waitUntil(10_000) { !model.state.value.isPreparing && model.state.value.positionMs in 1490..1510 }
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil(10_000) { model.state.value.isPlaying && model.state.value.positionMs > 1600 }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitUntil { !model.state.value.isPlaying }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertFalse(model.state.value.isPlaying)
        compose.activityRule.scenario.onActivity {
            val audio = model.state.value.library.songs.first { it.id == "demo-first-light" }
            model.reserve(audio); model.reserve(audio)
            model.seek(model.state.value.durationMs - 500)
        }
        compose.waitUntil(10_000) { !model.state.value.isPreparing }
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil(15_000) { model.state.value.currentSong?.id == "demo-first-light" && model.state.value.isPlaying }
        assertEquals(1, model.state.value.library.queue.size)
        compose.activityRule.scenario.onActivity {
            model.stop(); model.state.value.library.queue.forEach { model.removeReservation(it.id) }
        }
    }
}
