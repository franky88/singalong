package com.singalong.app

import android.Manifest
import android.content.pm.ActivityInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.singalong.app.recording.WaveReader
import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions

class RecordingFlowTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun microphoneAndMidiTapSaveAcrossRotationAndPauseWithReplayAndDeletion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        lateinit var model: SingAlongViewModel
        val scenario = compose.activityRule.scenario
        scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(20_000) { !model.state.value.loading && !model.state.value.recording.loading }
        val previous = model.state.value.recording.takes.map { it.id }.toSet()
        val previousSettings = model.state.value.recording.settings
        try {
            val song = model.state.value.library.songs.first { it.format == SongFormat.MIDI }
            scenario.onActivity { model.play(song) }
            compose.waitUntil(20_000) { model.state.value.isPlaying }
            compose.onNodeWithTag("nav-settings").performClick()
            compose.onNodeWithText("Sound & microphone", substring = false).performClick()
            compose.onNodeWithTag("app-settings").performScrollToNode(hasTestTag("vocal-preset-Off"))
            compose.onNodeWithTag("vocal-preset-Off").performClick()
            compose.onNodeWithTag("app-settings").performScrollToNode(hasTestTag("microphone-gain"))
            compose.onNodeWithTag("microphone-gain").performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
            compose.waitUntil(10_000) { model.state.value.recording.settings.gainDb == 3 }
            compose.onNodeWithTag("app-settings").performScrollToNode(hasTestTag("voice-timing"))
            compose.onNodeWithTag("voice-timing").performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
            compose.waitUntil(10_000) { model.state.value.recording.settings == RecordingSettings(3, 20) }
            compose.onNodeWithTag("app-settings").performScrollToNode(hasTestTag("vocal-preset-Echo"))
            compose.onNodeWithTag("vocal-preset-Echo").performClick()
            compose.waitUntil(10_000) { model.state.value.recording.settings == RecordingSettings(3, 20, 25, 10) }
            compose.onNodeWithTag("app-settings").performScrollToNode(hasTestTag("vocal-echo"))
            compose.onNodeWithTag("vocal-echo").performSemanticsAction(SemanticsActions.SetProgress) { it(35f) }
            compose.waitUntil(10_000) { model.state.value.recording.settings.echoPercent == 35 }
            compose.onNodeWithTag("app-settings").performScrollToNode(hasTestTag("vocal-reverb"))
            compose.onNodeWithTag("vocal-reverb").performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
            compose.waitUntil(10_000) { model.state.value.recording.settings == RecordingSettings(3, 20, 35, 30) }
            compose.waitForIdle()
            UiDevice.getInstance(instrumentation).takeScreenshot(File(context.filesDir, "vocal-effects-settings.png"))
            UiDevice.getInstance(instrumentation).takeScreenshot(File(context.filesDir, "settings-microphone.png"))
            compose.onNodeWithTag("nav-stage").performClick()
            compose.onNodeWithTag("karaoke-stage").performScrollToNode(hasText("Record from beginning"))
            compose.onNodeWithText("Record from beginning").performClick()
            compose.waitUntil(20_000) { model.state.value.recording.phase == CapturePhase.RECORDING && model.state.value.isPlaying }
            val generation = model.state.value.sessionGeneration
            compose.onNodeWithTag("nav-settings").performClick()
            compose.onNodeWithText("Sound & microphone", substring = false).performClick()
            compose.onNodeWithTag("app-settings").performScrollToNode(hasTestTag("vocal-echo"))
            compose.onNodeWithTag("vocal-echo").assertIsNotEnabled()
            compose.onNodeWithTag("nav-stage").performClick()
            compose.onNodeWithText("Stage", substring = false).performClick()
            compose.onNodeWithTag("karaoke-stage").performScrollToNode(hasTestTag("recording-card"))
            compose.onNodeWithTag("recording-card").assertIsDisplayed()
            compose.onNodeWithTag("recording-card").captureToImage().asAndroidBitmap().let { image ->
                File(context.filesDir, "recording-card.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(20_000) { model.state.value.recording.elapsedMs > 2500 }
            assertEquals(generation, model.state.value.sessionGeneration)
            val capturedDuration = model.state.value.recording.elapsedMs
            scenario.onActivity { model.toggle() }
            compose.waitUntil(30_000) { !model.state.value.recording.active && model.state.value.recording.takes.any { it.id !in previous } }
            val take = model.state.value.recording.takes.first { it.id !in previous }
            assertEquals(TakeStatus.READY, take.status); assertEquals(song.id, take.songId)
            File(context.filesDir, "recording-midi-validation.txt").writeText("elapsed=$capturedDuration\n$take")
            assertTrue("elapsed=$capturedDuration; $take", take.durationMs in 1000..(capturedDuration + 2500))
            assertTrue(take.toString(), take.backingStartNs > 0 && take.vocalStartNs > 0)
            assertEquals(3, take.settings.gainDb); assertEquals(20, take.settings.vocalOffsetMs)
            assertEquals(35, take.settings.echoPercent); assertEquals(30, take.settings.reverbPercent)
            WaveReader(File(context.filesDir, "recordings/exports/${take.id}.wav")).use { wave ->
                assertEquals(2, wave.channels); assertEquals(48000, wave.rate)
                assertTrue((0 until minOf(wave.frames.toInt(), 48000)).any { kotlin.math.abs(wave.sample(it.toDouble(), 0)) > .001f })
            }
            compose.onNodeWithTag("karaoke-stage").performScrollToNode(hasText("My recordings (${previous.size + 1})"))
            compose.onNodeWithText("My recordings (${previous.size + 1})").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithText("My recordings", substring = false).assertIsDisplayed()
            UiDevice.getInstance(instrumentation).takeScreenshot(File(context.filesDir, "recordings-library.png"))
            compose.onNodeWithText("Replay take").performScrollTo().performClick()
            compose.waitUntil(10_000) { model.state.value.recording.playingId == take.id }
            compose.onNodeWithText("Stop replay").performScrollTo().performClick()
            compose.onNodeWithText("Delete", substring = false).performScrollTo().performClick()
            compose.onNodeWithText("Delete recording", substring = false).performClick()
            compose.waitUntil(15_000) { model.state.value.recording.takes.none { it.id == take.id } }
            assertFalse(File(context.filesDir, "recordings/exports/${take.id}.wav").exists())
            compose.onNodeWithText("Close", substring = false).performClick()
        } finally {
            scenario.onActivity { model.stopRecording(); model.stopRecordingPreview(); model.stop(); it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            compose.waitUntil(30_000) { !model.state.value.recording.active }
            model.state.value.recording.takes.filter { it.id !in previous }.forEach { take ->
                scenario.onActivity { model.deleteRecording(take.id) }
                compose.waitUntil(15_000) { model.state.value.recording.takes.none { it.id == take.id } }
            }
            scenario.onActivity { model.setRecordingSettings(previousSettings) }
        }
    }

    @Test fun decodedBackingSavesOnBackgroundAndDiscardLeavesNoTake() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        lateinit var model: SingAlongViewModel
        val scenario = compose.activityRule.scenario
        scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(20_000) { !model.state.value.loading && !model.state.value.recording.loading }
        val previous = model.state.value.recording.takes.map { it.id }.toSet()
        try {
            val song = model.state.value.library.songs.first { it.format == SongFormat.AUDIO }
            scenario.onActivity { model.play(song) }
            compose.waitUntil(20_000) { model.state.value.isPlaying }
            scenario.onActivity { model.startRecording(RecordingSettings()) }
            compose.waitUntil(20_000) { model.state.value.recording.elapsedMs > 2200 && model.state.value.isPlaying }
            scenario.onActivity { model.onBackground() }
            compose.waitUntil(30_000) { !model.state.value.recording.active && model.state.value.recording.takes.any { it.id !in previous } }
            val take = model.state.value.recording.takes.first { it.id !in previous }
            assertEquals(TakeStatus.READY, take.status); assertFalse(take.note.contains("Voice only"))
            assertTrue(take.durationMs in 1000..5000)
            WaveReader(File(context.filesDir, "recordings/exports/${take.id}.wav")).use { wave ->
                assertTrue((0 until minOf(wave.frames.toInt(), 48000)).any { kotlin.math.abs(wave.sample(it.toDouble(), 0)) > .001f })
            }
            scenario.onActivity { model.onForeground(); model.startRecording(RecordingSettings()) }
            compose.waitUntil(20_000) { model.state.value.recording.elapsedMs > 700 && model.state.value.isPlaying }
            scenario.onActivity { model.stopRecording(discard = true) }
            compose.waitUntil(30_000) { !model.state.value.recording.active }
            assertEquals(previous + take.id, model.state.value.recording.takes.map { it.id }.toSet())
        } finally {
            scenario.onActivity { model.onForeground(); model.stopRecording(); model.stop() }
            compose.waitUntil(30_000) { !model.state.value.recording.active }
            model.state.value.recording.takes.filter { it.id !in previous }.forEach { take ->
                scenario.onActivity { model.deleteRecording(take.id) }
                compose.waitUntil(15_000) { model.state.value.recording.takes.none { it.id == take.id } }
            }
        }
    }
}
