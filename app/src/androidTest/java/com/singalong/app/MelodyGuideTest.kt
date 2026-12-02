package com.singalong.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.singalong.app.data.LibraryStore
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.MelodySettings
import com.singalong.core.SoundFont
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MelodyGuideTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun muteCutsAHeldMelodyWhileTheBackingAndDrumsKeepRendering() {
        val font = MidiAssets.resolveFont(compose.activity.applicationContext, SoundFont()).absolutePath
        fun message(status: Int, note: Int, velocity: Int = 0) = status or (note shl 8) or (velocity shl 16)
        val all = listOf(0L to message(0xC2, 56), 0L to message(0xC1, 19),
            0L to message(0x92, 76, 127), 0L to message(0x91, 48, 75), 0L to message(0x99, 36, 100),
            250_000L to message(0x89, 36), 1_700_000L to message(0x82, 76), 1_700_000L to message(0x81, 48))
        fun render(events: List<Pair<Long, Int>>, mute: Int = -1, block: Int = 0) = NativeMidiBridge.renderProbe(font,
            events.map { it.first }.toLongArray(), events.map { it.second }.toIntArray(), 2_000_000,
            mutedChannel = mute, muteAtBlock = block)
        val backing = render(all.filter { it.second and 15 != 2 })
        val full = render(all)
        val muted = render(all, mute = 2)
        val live = render(all, mute = 2, block = 40)
        assertTrue(backing[1] > .001)
        assertEquals(backing[1], muted[1], .00001)
        assertTrue("Live mute must reduce a held note without stopping the mix", live[1] in muted[1]..(full[1] * .95))
        assertEquals(full[3], live[3], 0.0)
        assertThrows(IllegalStateException::class.java) { render(all, mute = 9) }
    }

    @Test fun stageSavesManualSelectionAndChangesItWithoutRestartingTheSong() {
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(15_000) { !model.state.value.loading }
        val id = "demo-midi-first-light"
        val song = model.state.value.library.songs.first { it.id == id }
        compose.activityRule.scenario.onActivity { model.play(song) }
        compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.midiMelody?.channels?.isNotEmpty() == true }
        val generation = model.state.value.sessionGeneration
        compose.onNodeWithText("Stage", substring = false).performClick()
        compose.onNodeWithTag("karaoke-stage").performScrollToNode(hasText("Melody guide"))
        compose.onNodeWithText("Mute melody", substring = false).assertIsNotEnabled()
        compose.onNodeWithTag("melody-channel").performClick()
        compose.onNodeWithText("Channel 1", substring = true).performClick()
        compose.onNodeWithText("Mute melody", substring = false).performClick()
        val store = LibraryStore(compose.activity.applicationContext)
        compose.waitUntil(10_000) { store.read().songs.first { it.id == id }.melody == MelodySettings(0, true) }
        assertTrue(model.state.value.isPlaying)
        assertEquals(generation, model.state.value.sessionGeneration)
        compose.activityRule.scenario.onActivity { model.toggle(); model.seek(6_000) }
        compose.waitUntil(10_000) { !model.state.value.isPreparing && model.state.value.positionMs in 5_980..6_020 }
        assertTrue(model.state.value.currentSong!!.melody.muted)
        compose.onNodeWithText("Guide on", substring = false).performClick()
        compose.waitUntil(10_000) { store.read().songs.first { it.id == id }.melody == MelodySettings(0, false) }
        compose.activityRule.scenario.onActivity { model.stop() }
    }
}
