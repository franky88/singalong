package com.singalong.app

import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import com.singalong.app.data.LibraryStore
import com.singalong.core.LyricCountIn
import com.singalong.core.LyricPalette
import com.singalong.core.LyricSize
import com.singalong.core.PlaybackPhase
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class StageAppearanceFlowTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun savesAppearanceAndCountsInOnThePausedSeekAndTempoTimeline() {
        val context = compose.activity.applicationContext
        val longLine = "一起唱这首歌 · 한 번 더 불러요 · لنغنِّ هذه الأغنية معًا · One more song"
        val lrc = File.createTempFile("stage-lyrics-", ".lrc", context.cacheDir).apply {
            writeText("[00:00] ♪\n[00:08]$longLine\n[00:17]Encore")
        }
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        try {
            compose.waitUntil(15_000) { !model.state.value.loading }
            compose.onNodeWithTag("nav-settings").performClick()
            compose.waitForIdle()
            androidx.test.uiautomator.UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
                .takeScreenshot(File(context.filesDir, "settings-overview.png"))
            compose.onNodeWithText("Stage & lyrics", substring = false).performClick()
            compose.activityRule.scenario.recreate()
            compose.onNodeWithContentDescription("Back to settings").assertIsDisplayed()
            compose.onNodeWithText("Customize lyrics").performClick()
            compose.onNodeWithText("Choose a preset").performClick()
            compose.onNodeWithText("High contrast", substring = false).performClick()
            compose.onNodeWithTag("stage-choice-Count-in").performScrollTo().performClick()
            compose.onNodeWithText("5 seconds", substring = false).performClick()
            compose.onNodeWithText("Save appearance").performClick()

            compose.waitUntil(10_000) { LibraryStore(context).read().stageSettings.countIn == LyricCountIn.FIVE }
            val saved = LibraryStore(context).read().stageSettings
            assertEquals(LyricPalette.HIGH_CONTRAST, saved.palette)
            assertEquals(LyricSize.LARGE, saved.size)
            assertTrue(saved.outline)
            compose.onNodeWithTag("nav-stage").performClick()

            val song = model.state.value.library.songs.first { it.id == "demo-midi-first-light" }
            compose.activityRule.scenario.onActivity { model.play(song) }
            compose.waitUntil(15_000) { model.state.value.isPlaying }
            compose.activityRule.scenario.onActivity {
                model.toggle()
                model.setMidiTempo(125)
                model.setLyricOffset(500)
                model.attachLyrics(song.id, Uri.fromFile(lrc))
            }
            compose.waitUntil(15_000) { model.state.value.lyrics.lines.any { it.text == longLine } && !model.state.value.isPlaying }
            fun seekPaused(target: Long) {
                compose.activityRule.scenario.onActivity { model.seek(target) }
                compose.waitUntil(15_000) {
                    val state = model.state.value
                    state.sessionPhase == PlaybackPhase.PAUSED && state.positionMs in target - 15..target + 15
                }
            }
            seekPaused(5_300)
            compose.onNodeWithTag("stage-count-in").assertTextEquals("4")
            Thread.sleep(250)
            compose.onNodeWithTag("stage-count-in").assertTextEquals("4")

            compose.activityRule.scenario.onActivity { model.toggle() }
            compose.waitUntil(10_000) { model.state.value.isPlaying && model.state.value.positionMs in 5_700..6_100 }
            compose.activityRule.scenario.onActivity { model.toggle() }
            compose.waitUntil(10_000) { model.state.value.sessionPhase == PlaybackPhase.PAUSED }
            compose.onNodeWithTag("stage-count-in").assertTextEquals("3")

            seekPaused(8_750)
            compose.onNodeWithTag("stage-count-in").assertDoesNotExist()
            val lyric = compose.onNodeWithTag("stage-current-lyric").assertTextEquals(longLine)
            val layouts = mutableListOf<TextLayoutResult>()
            lyric.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> assertTrue(get(layouts)) }
            assertFalse(layouts.single().hasVisualOverflow)
            seekPaused(5_300)
            compose.onNodeWithTag("stage-count-in").assertTextEquals("4")
            assertEquals(saved, model.state.value.library.stageSettings)

            // Cross a cue during real playback, after the seek/count-in assertions above.
            seekPaused(17_200)
            val generation = model.state.value.sessionGeneration
            compose.activityRule.scenario.onActivity { model.toggle() }
            compose.waitUntil(10_000) { model.state.value.positionMs >= 17_550 }
            compose.onNodeWithTag("stage-current-lyric").assertTextEquals("Encore")
            compose.onNodeWithTag("stage-next-lyric").assertTextEquals("♪")
            assertEquals(generation, model.state.value.sessionGeneration)
        } finally {
            compose.activityRule.scenario.onActivity { model.stop() }
            lrc.delete()
        }
    }
}
