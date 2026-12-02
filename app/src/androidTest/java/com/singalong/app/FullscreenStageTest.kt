package com.singalong.app

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

@Suppress("DEPRECATION")
class FullscreenStageTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun maximizesLyricsRotatesAndRestoresThePausedTimelineAndSystemBars() {
        val context = compose.activity.applicationContext
        val longLine = "一起唱这首歌 · 한 번 더 불러요 · لنغنِّ هذه الأغنية معًا · One more song"
        val lrc = File.createTempFile("fullscreen-", ".lrc", context.cacheDir).apply {
            writeText("[00:00] ♪\n[00:08]$longLine\n[00:17]Encore")
        }
        lateinit var model: SingAlongViewModel
        val scenario = compose.activityRule.scenario
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        fun barsVisible(): Boolean {
            var visible = true
            scenario.onActivity {
                val insets = ViewCompat.getRootWindowInsets(it.window.decorView)
                visible = if (Build.VERSION.SDK_INT < 30) {
                    // API 29 retains stable root insets after hiding the bars. Check its window flags.
                    val hidden = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    it.window.decorView.systemUiVisibility and hidden != hidden
                } else insets == null || insets.isVisible(WindowInsetsCompat.Type.statusBars()) ||
                    insets.isVisible(WindowInsetsCompat.Type.navigationBars())
            }
            return visible
        }
        fun assertFullWindow() {
            val bounds = compose.onNodeWithTag("maximized-stage").fetchSemanticsNode().boundsInRoot
            scenario.onActivity {
                assertEquals(it.window.decorView.width.toFloat(), bounds.width, 2f)
                assertEquals(it.window.decorView.height.toFloat(), bounds.height, 2f)
            }
            compose.onNodeWithText("Queue", substring = false).assertDoesNotExist()
        }
        fun capture(name: String) {
            compose.waitForIdle()
            device.waitForIdle()
            val image = compose.onNodeWithTag("maximized-stage").captureToImage().asAndroidBitmap()
            File(context.filesDir, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        try {
            compose.waitUntil(15_000) { !model.state.value.loading }
            val song = model.state.value.library.songs.first { it.id == "demo-midi-first-light" }
            scenario.onActivity { model.play(song) }
            compose.waitUntil(15_000) { model.state.value.isPlaying }
            scenario.onActivity {
                model.toggle(); model.setMidiTempo(125); model.setLyricOffset(500)
                model.setStageSettings(StageSettings(size = LyricSize.LARGE, palette = LyricPalette.HIGH_CONTRAST,
                    outline = true, countIn = LyricCountIn.FIVE))
                model.attachLyrics(song.id, Uri.fromFile(lrc))
            }
            compose.waitUntil(15_000) { model.state.value.lyrics.lines.any { it.text == longLine } }
            scenario.onActivity { model.seek(5_300) }
            compose.waitUntil(15_000) { model.state.value.sessionPhase == PlaybackPhase.PAUSED && model.state.value.positionMs in 5_285..5_315 }
            val generation = model.state.value.sessionGeneration
            val operation = model.state.value.sessionOperation
            compose.onNodeWithText("Stage", substring = false).performClick()
            compose.onNodeWithText("Maximize Stage").performClick()
            device.wait(Until.findObject(By.text("GOT IT")), 2_500)?.click()
            compose.waitUntil(10_000) { !barsVisible() }
            assertFullWindow()
            compose.onNodeWithTag("stage-count-in").assertTextEquals("4")
            assertEquals(generation, model.state.value.sessionGeneration)
            assertEquals(operation, model.state.value.sessionOperation)
            assertTrue(model.state.value.positionMs in 5_285..5_315)
            capture("fullscreen-portrait.png")

            compose.onNodeWithContentDescription("Play", useUnmergedTree = true).performClick()
            compose.waitUntil(10_000) { model.state.value.isPlaying && model.state.value.positionMs > 5_600 }
            compose.onNodeWithContentDescription("Pause", useUnmergedTree = true).performClick()
            compose.waitUntil(10_000) { model.state.value.sessionPhase == PlaybackPhase.PAUSED }
            scenario.onActivity { model.seek(8_750) }
            compose.waitUntil(10_000) { model.state.value.sessionPhase == PlaybackPhase.PAUSED && model.state.value.positionMs in 8_735..8_765 }
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(10_000) { context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
            compose.waitUntil(10_000) { !barsVisible() }
            assertFullWindow()
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithTag("stage-current-lyric").assertTextEquals(longLine)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> assertTrue(get(layouts)) }
            assertFalse(layouts.single().hasVisualOverflow)
            val lyricBounds = compose.onNodeWithTag("stage-current-lyric").fetchSemanticsNode().boundsInRoot
            val exitBounds = compose.onNodeWithText("Exit full screen").fetchSemanticsNode().boundsInRoot
            val controlsBounds = compose.onNodeWithContentDescription("Play", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(lyricBounds.top >= exitBounds.bottom)
            assertTrue(lyricBounds.bottom <= controlsBounds.top)
            assertEquals(generation, model.state.value.sessionGeneration)
            assertFalse(model.state.value.isPlaying)
            capture("fullscreen-landscape.png")

            compose.onNodeWithText("Exit full screen").performClick()
            compose.onNodeWithTag("maximized-stage").assertDoesNotExist()
            compose.waitUntil(10_000) { barsVisible() }
            compose.onNodeWithText("Queue", substring = false).assertExists()
            assertTrue(model.state.value.positionMs in 8_735..8_765)
            compose.onNodeWithText("Maximize Stage").performClick()
            compose.onNodeWithTag("maximized-stage").assertExists()
            device.pressBack()
            // UiDevice input is asynchronous with Compose; wait for Back to reach the Activity.
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("maximized-stage").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("maximized-stage").assertDoesNotExist()
            compose.waitUntil(10_000) { barsVisible() }
            compose.onNodeWithText("Maximize Stage").performClick()
            compose.onNodeWithContentDescription("Stop", useUnmergedTree = true).performClick()
            compose.waitUntil(10_000) { model.state.value.currentSong == null }
            compose.onNodeWithTag("maximized-stage").assertDoesNotExist()
            compose.waitUntil(10_000) { barsVisible() }
        } catch (error: Throwable) {
            device.takeScreenshot(File(context.filesDir, "fullscreen-failure.png"))
            scenario.onActivity { println("Fullscreen system UI flags=${it.window.decorView.systemUiVisibility}, insets=${ViewCompat.getRootWindowInsets(it.window.decorView)}") }
            throw error
        } finally {
            scenario.onActivity { model.stop(); it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            lrc.delete()
        }
    }
}
