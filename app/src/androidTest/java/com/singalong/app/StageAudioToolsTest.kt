package com.singalong.app

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import com.singalong.app.data.LibraryStore
import com.singalong.app.playback.EqualizerAudioProcessor
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.app.playback.pack
import com.singalong.core.EqualizerSettings
import com.singalong.core.PlaybackPhase
import com.singalong.core.SoundFont
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
class StageAudioToolsTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun livePcmEqualizerKeepsFlatSamplesAndChangesEachBand() {
        val frequencies = intArrayOf(70, 1_000, 10_000)
        val pcm = ShortArray(24_000 * frequencies.size) { index ->
            (5_000 * sin(2 * PI * frequencies[index % 3] * (index / 3) / 48_000)).toInt().toShort()
        }
        val input = ByteBuffer.allocateDirect(pcm.size * Short.SIZE_BYTES).order(ByteOrder.nativeOrder())
        val processor = EqualizerAudioProcessor()
        fun process(settings: EqualizerSettings): ShortArray {
            processor.settings = settings.pack()
            input.clear()
            pcm.forEach { input.putShort(it) }
            input.flip()
            processor.queueInput(input)
            assertFalse(input.hasRemaining())
            val output = processor.output
            assertEquals(pcm.size * Short.SIZE_BYTES, output.remaining())
            return ShortArray(pcm.size) { output.short }
        }
        fun rms(samples: ShortArray, channel: Int): Double {
            var squares = 0.0
            for (frame in 4_800 until 24_000) {
                val sample = samples[frame * 3 + channel].toDouble()
                squares += sample * sample
            }
            return sqrt(squares / 19_200)
        }
        try {
            processor.configure(AudioFormat(48_000, 3, C.ENCODING_PCM_16BIT))
            processor.flush()
            assertArrayEquals(pcm, process(EqualizerSettings()))
            assertTrue(processor.hasPcm)
            listOf(EqualizerSettings(bassDb = -6), EqualizerSettings(midDb = -6), EqualizerSettings(trebleDb = -6))
                .forEachIndexed { band, settings ->
                    val filtered = process(settings)
                    frequencies.indices.forEach { channel ->
                        val ratio = rms(filtered, channel) / rms(pcm, channel)
                        val expected = if (channel == band) 0.48..0.65 else 0.93..1.02
                        assertTrue("band $band at ${frequencies[channel]} Hz: $ratio", ratio in expected)
                    }
                }
            processor.flush()
            assertArrayEquals(pcm, process(EqualizerSettings()))
        } finally {
            processor.reset()
        }
    }

    @Test fun midiEqualizerChangesTheRenderedToneAndPreservesTheSourceClock() {
        val tone = MidiAssets.resolveFont(compose.activity.applicationContext,
            SoundFont("SingAlong Basic", SoundFont.LEGACY_BASIC_PATH, 1)).absolutePath
        fun probe(settings: EqualizerSettings) = NativeMidiBridge.renderProbe(
            tone, longArrayOf(0, 10_000_000), intArrayOf(0x90 or (36 shl 8) or (100 shl 16), 0x80 or (36 shl 8)),
            10_000_000, 0, 100, equalizer = settings.pack())
        val flat = probe(EqualizerSettings())
        val cut = probe(EqualizerSettings(bassDb = -6))
        assertTrue("flat=${flat[0]}, bass cut=${cut[0]}", flat[0] > .01 && cut[0] / flat[0] in 0.45..0.75)
        assertEquals(flat[3], cut[3], 0.0)
    }

    @Test fun stageSkipsToTheLeadInAndSavesEqualizerChanges() {
        val context = compose.activity.applicationContext
        val lrc = File.createTempFile("interlude-", ".lrc", context.cacheDir).apply {
            writeText("[00:00]Sing\n[00:04][Interlude]\n[00:16]Sing again")
        }
        lateinit var model: SingAlongViewModel
        val scenario = compose.activityRule.scenario
        scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        try {
            compose.waitUntil(15_000) { !model.state.value.loading }
            val song = model.state.value.library.songs.first { it.id == "demo-first-light" }
            scenario.onActivity { model.play(song) }
            compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.equalizerAvailable }
            scenario.onActivity { model.attachLyrics(song.id, Uri.fromFile(lrc)) }
            compose.waitUntil(15_000) { model.state.value.lyrics.lines.any { it.text == "[Interlude]" } }
            compose.onNodeWithText("Stage", substring = false).performClick()
            scenario.onActivity { model.toggle() }
            compose.waitUntil(10_000) { model.state.value.sessionPhase == PlaybackPhase.PAUSED }
            scenario.onActivity { model.seek(6_000) }
            compose.waitUntil(10_000) { model.state.value.positionMs in 5_980..6_020 }
            val stage = compose.onNodeWithTag("karaoke-stage")
            stage.performScrollToNode(hasText("Skip interlude"))
            compose.onNodeWithText("Skip interlude").performClick()
            compose.waitUntil(10_000) {
                val state = model.state.value
                state.sessionPhase == PlaybackPhase.PAUSED && state.positionMs in 13_980..14_020
            }
            compose.onNodeWithText("Skip interlude").assertDoesNotExist()

            compose.onNodeWithTag("nav-settings").performClick()
            compose.onNodeWithText("Sound & microphone", substring = false).performClick()
            compose.onNodeWithTag("app-settings").performScrollToNode(hasContentDescription("Increase Bass"))
            compose.onNodeWithContentDescription("Increase Bass").performClick()
            compose.onNodeWithTag("Bass-value").assertTextEquals("+1 dB")
            compose.waitUntil(10_000) { LibraryStore(context).read().equalizer == EqualizerSettings(bassDb = 1) }
        } finally {
            scenario.onActivity { model.stop() }
            lrc.delete()
        }
    }
}
