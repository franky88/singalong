package com.singalong.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.singalong.app.data.LibraryStore
import com.singalong.core.BackgroundScale
import com.singalong.core.PlaybackPhase
import com.singalong.core.SongFormat
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

@SdkSuppress(minSdkVersion = 29)
class StageMediaFlowTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun importsVideoRendersFramesSeeksAndUsesBackgroundsAcrossAMixedQueue() {
        val context = compose.activity.applicationContext
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val resolver = context.contentResolver
        val name = "SingAlong-video-${UUID.randomUUID().toString().take(8)}.webm"
        val source = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "video/webm")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/"); put(MediaStore.MediaColumns.IS_PENDING, 1)
        })!!
        resolver.openOutputStream(source)!!.use { output -> testAssets.open("stage-test.webm").use { it.copyTo(output) } }
        resolver.update(source, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        val backgroundFiles = listOf("stage-test.png", "stage-test.webm").map { asset ->
            File.createTempFile("stage-background-", ".bin", context.cacheDir).apply {
                testAssets.open(asset).use { input -> outputStream().use { input.copyTo(it) } }
            }
        }
        val imported = mutableListOf<String>()
        lateinit var model: SingAlongViewModel
        var scenario = compose.activityRule.scenario
        scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        fun texture(view: View): TextureView? = when {
            view is TextureView -> view
            view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { texture(view.getChildAt(it)) }
            else -> null
        }
        fun frame(): Bitmap? {
            var result: Bitmap? = null
            scenario.onActivity { result = texture(it.window.decorView)?.bitmap }
            return result
        }
        try {
            compose.waitUntil(15_000) { !model.state.value.loading }
            compose.onNodeWithText("Import songs").performClick()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            for (selector in listOf(By.desc("Show roots"), By.res("android:id/title").text("Downloads"), By.text(name))) {
                requireNotNull(device.wait(Until.findObject(selector), 10_000)).click()
                device.waitForIdle()
            }
            device.findObject(By.res("com.android.documentsui", "action_menu_select"))?.click()
            device.findObject(By.res("com.google.android.documentsui", "action_menu_select"))?.click()
            device.findObject(By.text("OPEN"))?.click()
            compose.waitUntil(15_000) { model.state.value.library.songs.any { it.format == SongFormat.VIDEO } }
            val video = model.state.value.library.songs.first { it.format == SongFormat.VIDEO }
            scenario.onActivity { model.play(video) }
            compose.onNodeWithText("Stage", substring = false).performClick()
            compose.waitUntil(15_000) { model.state.value.isPlaying }
            compose.waitUntil(10_000) { frame()?.let {
                val pixel = it.getPixel(it.width / 2, it.height / 3)
                Color.alpha(pixel) > 200 && Color.blue(pixel) > 40
            } == true }
            scenario.onActivity {
                val surface = requireNotNull(texture(it.window.decorView))
                val matrix = FloatArray(9)
                surface.getTransform(Matrix()).getValues(matrix)
                val aspect = surface.width * matrix[Matrix.MSCALE_X] / (surface.height * matrix[Matrix.MSCALE_Y])
                assertEquals(480f / 270, aspect, .02f)
            }
            device.takeScreenshot(File(context.filesDir, "stage-video-validation.png"))
            compose.onNodeWithTag("stage-current-lyric").assertDoesNotExist()
            scenario.onActivity { model.toggle(); model.seek(2_000) }
            compose.waitUntil(10_000) { model.state.value.sessionPhase == PlaybackPhase.PAUSED && model.state.value.positionMs in 1_975..2_025 }
            val videoGeneration = model.state.value.sessionGeneration
            compose.onNodeWithText("Maximize Stage").performClick()
            device.wait(Until.findObject(By.text("GOT IT")), 2_500)?.click()
            device.waitForIdle()
            compose.onNodeWithTag("maximized-stage").assertExists()
            compose.waitUntil(10_000) { frame()?.let {
                val pixel = it.getPixel(it.width / 2, it.height / 2)
                Color.alpha(pixel) > 200 && Color.blue(pixel) > 40
            } == true }
            assertEquals(videoGeneration, model.state.value.sessionGeneration)
            assertTrue(model.state.value.positionMs in 1_975..2_025)
            compose.waitForIdle()
            val maximizedVideo = compose.onNodeWithTag("maximized-stage").captureToImage().asAndroidBitmap()
            File(context.filesDir, "fullscreen-video.png").outputStream().use { maximizedVideo.compress(Bitmap.CompressFormat.PNG, 100, it) }
            compose.onNodeWithText("Exit full screen").performClick()
            scenario.recreate()
            scenario = compose.activityRule.scenario
            compose.waitUntil(10_000) { frame() != null }
            assertFalse(model.state.value.isPlaying)

            val midi = model.state.value.library.songs.first { it.format == SongFormat.MIDI }
            val audio = model.state.value.library.songs.first { it.format == SongFormat.AUDIO }
            scenario.onActivity { model.reserve(midi); model.reserve(audio); model.seek(5_600); model.toggle() }
            compose.waitUntil(15_000) { model.state.value.currentSong?.id == midi.id && model.state.value.isPlaying }
            scenario.onActivity { model.chooseStageBackground(Uri.fromFile(backgroundFiles[1])) }
            compose.waitUntil(15_000) { !model.state.value.backgroundBusy && model.state.value.library.background != null }
            imported += model.state.value.library.background!!.uri
            compose.onNodeWithText("Maximize Stage").performClick()
            device.wait(Until.findObject(By.text("GOT IT")), 2_500)?.click()
            device.waitForIdle()
            compose.onNodeWithTag("maximized-stage").assertExists()
            compose.waitUntil(10_000) { frame() != null }
            val before = model.state.value.positionMs
            Thread.sleep(900)
            assertTrue(model.state.value.positionMs > before + 500)
            assertTrue((model.state.value.midiDiagnostics?.peak ?: 0) > 100)

            compose.onNodeWithContentDescription("Next song", useUnmergedTree = true).performClick()
            scenario.onActivity { model.chooseStageBackground(Uri.fromFile(backgroundFiles[0])) }
            compose.waitUntil(15_000) { model.state.value.currentSong?.id == audio.id && model.state.value.isPlaying &&
                !model.state.value.backgroundBusy && model.state.value.library.background?.kind == com.singalong.core.BackgroundKind.IMAGE }
            imported += model.state.value.library.background!!.uri
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("stage-backdrop-image").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("maximized-stage").assertExists()
            device.takeScreenshot(File(context.filesDir, "stage-background-validation.png"))
            compose.onNodeWithText("Exit full screen").performClick()
            scenario.onActivity { model.setBackgroundScale(BackgroundScale.FIT) }
            compose.waitUntil(10_000) { LibraryStore(context).read().background?.scale == BackgroundScale.FIT }
            scenario.onActivity { model.clearStageBackground() }
            compose.waitUntil(10_000) { model.state.value.library.background == null }
            scenario.onActivity { model.stop(); model.reserve(midi) }
            val queue = model.state.value.library.queue
            resolver.openOutputStream(source, "wt")!!.use { it.write("unsupported video data".toByteArray()) }
            scenario.onActivity { model.play(video) }
            compose.waitUntil(15_000) { model.state.value.sessionPhase == PlaybackPhase.ERROR }
            compose.onNodeWithText("Video unavailable. Choose another song.").assertExists()
            assertEquals(queue, model.state.value.library.queue)
            resolver.delete(source, null, null)
            scenario.onActivity { model.play(video) }
            compose.waitUntil(15_000) { model.state.value.sessionPhase == PlaybackPhase.ERROR }
            scenario.onActivity { model.play(audio) }
            compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.currentSong?.id == audio.id }
        } finally {
            scenario.onActivity { model.stop(); model.clearStageBackground() }
            backgroundFiles.forEach(File::delete)
            resolver.delete(source, null, null)
            imported.forEach { uri ->
                val directory = File(Uri.parse(uri).path!!).parentFile!!.parentFile!!
                check(directory.canonicalFile.parentFile == File(context.filesDir, "restored").canonicalFile)
                directory.deleteRecursively()
            }
        }
    }
}
