package com.singalong.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.singalong.app.data.LibraryStore
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.SoundFont
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MidiControlsTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun transposeChangesPitchTempoChangesClockAndDrumsKeepPitch() {
        val context = compose.activity.applicationContext
        val tone = MidiAssets.resolveFont(context, SoundFont("SingAlong Basic", SoundFont.LEGACY_BASIC_PATH, 1)).absolutePath
        val generalUser = MidiAssets.resolveFont(context, SoundFont()).absolutePath
        fun probe(key: Int, tempo: Int, channel: Int = 0): DoubleArray = NativeMidiBridge.renderProbe(
            if (channel == 9) generalUser else tone,
            longArrayOf(0,10_000_000),intArrayOf((0x90 or channel) or (60 shl 8) or (100 shl 16),
                (0x80 or channel) or (60 shl 8)),10_000_000,key,tempo)
        val normal = probe(0,100)
        val octave = probe(12,100)
        val fast = probe(0,150)
        val slow = probe(0,50)
        assertEquals(2000.0,normal[3],1.0)
        assertEquals(3000.0,fast[3],1.0)
        assertEquals(1000.0,slow[3],1.0)
        assertTrue(normal[4] > 200)
        assertEquals(normal[4]*2,octave[4],10.0)
        assertEquals(normal[4],fast[4],5.0)
        assertEquals(normal[4],slow[4],5.0)
        val drums = probe(0,100,9)
        val shiftedDrums = probe(12,100,9)
        assertTrue(drums[0] > .01)
        assertEquals(drums[4],shiftedDrums[4],0.0)
        println("MIDI controls probe: pitch=${normal[4]} octave=${octave[4]} fastPitch=${fast[4]} sourceMs=${slow[3]}/${normal[3]}/${fast[3]} drums=${drums[4]}/${shiftedDrums[4]}")
    }

    @Test fun stageControlsPersistAndFollowLiveTempoPauseAndSeek() {
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model=ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(15_000) { !model.state.value.loading }
        compose.activityRule.scenario.onActivity {
            model.stop()
            model.state.value.library.queue.forEach { model.removeReservation(it.id) }
            model.play(model.state.value.library.songs.first { it.id=="demo-midi-first-light" })
            model.setMidiTranspose(0); model.setMidiTempo(100); model.setLyricOffset(0)
        }
        compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.positionMs>500 }
        assertEquals(9,model.state.value.lyrics.lines.size)
        compose.onNodeWithText("Stage").performClick()
        compose.onNodeWithTag("karaoke-stage").performScrollToNode(hasContentDescription("Increase Key"))
        compose.onNodeWithContentDescription("Increase Key").performClick()
        compose.onNodeWithTag("Key-value").assertTextEquals("+1 semitones")
        compose.onNodeWithContentDescription("Increase Tempo").performClick()
        assertEquals(105,model.state.value.currentSong!!.midiTempoPercent)
        val before=model.state.value.positionMs
        compose.activityRule.scenario.onActivity { model.setMidiTempo(150) }
        Thread.sleep(1000)
        val advanced=model.state.value.positionMs-before
        assertTrue("150% source-clock advance=$advanced",advanced in 1100..2100)
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil { !model.state.value.isPlaying }
        val frozen=model.state.value.positionMs
        compose.activityRule.scenario.onActivity { model.setMidiTranspose(-3); model.setMidiTempo(50) }
        Thread.sleep(350)
        assertTrue(kotlin.math.abs(model.state.value.positionMs-frozen)<30)
        compose.onNodeWithTag("karaoke-stage").performScrollToNode(hasContentDescription("Increase Lyric offset"))
        compose.onNodeWithContentDescription("Increase Lyric offset").performClick()
        compose.onNodeWithTag("Lyric offset-value").assertTextEquals("+50 ms")
        compose.activityRule.scenario.onActivity { model.seek(4025) }
        compose.waitUntil(10_000) { !model.state.value.isPreparing && model.state.value.positionMs in 4015..4035 }
        assertEquals(0,model.state.value.lyrics.activeIndexAt(model.state.value.positionMs,50))
        compose.activityRule.scenario.onActivity { model.setLyricOffset(-50) }
        assertEquals(1,model.state.value.lyrics.activeIndexAt(model.state.value.positionMs,-50))
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil { model.state.value.isPlaying }
        val slowStart=model.state.value.positionMs
        Thread.sleep(1000)
        val slowAdvance=model.state.value.positionMs-slowStart
        assertTrue("50% source-clock advance=$slowAdvance",slowAdvance in 300..850)
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil { !model.state.value.isPlaying }
        compose.waitUntil(5000) {
            val saved=LibraryStore(compose.activity.applicationContext).read().songs.first { it.id=="demo-midi-first-light" }
            saved.midiTranspose==-3 && saved.midiTempoPercent==50 && saved.lyricOffsetMs==-50
        }
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertEquals(-3,model.state.value.currentSong!!.midiTranspose)
        assertFalse(model.state.value.isPlaying)
        compose.activityRule.scenario.onActivity {
            model.setMidiTempo(150)
            val audio=model.state.value.library.songs.first { it.id=="demo-first-light" }
            model.reserve(audio); model.reserve(audio)
            model.seek(31_700)
        }
        compose.waitUntil(10_000) { !model.state.value.isPreparing }
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil(15_000) { model.state.value.currentSong?.id=="demo-first-light" && model.state.value.isPlaying }
        Thread.sleep(400)
        assertEquals(1,model.state.value.library.queue.size)
        compose.activityRule.scenario.onActivity {
            model.stop(); model.state.value.library.queue.forEach { model.removeReservation(it.id) }
            model.play(model.state.value.library.songs.first { it.id=="demo-midi-first-light" })
            model.setMidiTranspose(0); model.setMidiTempo(100); model.setLyricOffset(0); model.stop()
        }
    }
}
