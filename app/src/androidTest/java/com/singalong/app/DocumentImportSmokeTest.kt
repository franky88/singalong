package com.singalong.app

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasContentDescription
import androidx.lifecycle.ViewModelProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.io.File

/** Verifies URI grants and picker results using real Android document providers. */
@SdkSuppress(minSdkVersion = 29)
class DocumentImportSmokeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun importsAudioAndLyricsThroughSystemPicker() {
        val context = compose.activity.applicationContext
        val resolver = context.contentResolver
        val suffix = UUID.randomUUID().toString().take(8)
        val audioName = "SingAlong-$suffix.wav"
        val lyricsName = "SingAlong-$suffix.lrc"
        val importedTitle = "Imported sound check $suffix"
        fun createDownload(name: String, type: String, bytes: ByteArray): Uri {
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, type)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }) ?: error("Could not create the test fixture")
            resolver.openOutputStream(uri)!!.use { it.write(bytes) }
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null)
            return uri
        }
        val audio = createDownload(audioName, "audio/wav", context.assets.open("first_light.wav").use { it.readBytes() })
        val audioPickerName = resolver.query(audio, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            null, null, null)!!.use { cursor -> cursor.moveToFirst(); cursor.getString(0) }
        val expectedAudioTitle = audioPickerName.substringBeforeLast('.')
        val lyrics = createDownload(lyricsName, "text/plain",
            "[ti:$importedTitle]\n[ar:Test fixture]\n[00:00]Ready to sing\n[00:01]Second line".toByteArray())
        // MediaStore may append .txt for text/plain even when a .lrc name was supplied.
        val lyricsPickerName = resolver.query(lyrics, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            null, null, null)!!.use { cursor -> cursor.moveToFirst(); cursor.getString(0) }
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        try {
            compose.waitUntil(15_000) { !model.state.value.loading }
            compose.onNodeWithText("Library").performClick()
            compose.onNodeWithText("Import songs").performClick()
            pickDownload(device, audioPickerName)
            compose.waitUntil(15_000) { model.state.value.library.songs.any { it.title == expectedAudioTitle } }
            val song = model.state.value.library.songs.first { it.title == expectedAudioTitle }
            assertTrue(resolver.persistedUriPermissions.any { it.uri.toString() == song.uri && it.isReadPermission })

            // An import snackbar can cover the last row after other tests have populated the library.
            compose.activityRule.scenario.onActivity { model.dismissMessage() }
            compose.waitForIdle()
            compose.onNodeWithTag("song-library").performScrollToNode(hasContentDescription("Options for ${song.title}"))
            compose.onNodeWithContentDescription("Options for ${song.title}").performScrollTo().performClick()
            try { compose.onNodeWithText("Add LRC lyrics").performClick() }
            catch (error: AssertionError) {
                device.takeScreenshot(File(context.filesDir, "picker-failure.png"))
                device.dumpWindowHierarchy(File(context.filesDir, "picker-failure.xml"))
                throw error
            }
            pickDownload(device, lyricsPickerName)
            compose.waitUntil(15_000) { model.state.value.library.songs.any { it.id == song.id && it.title == importedTitle } }
            compose.activityRule.scenario.onActivity { model.dismissMessage() }
            compose.waitForIdle()
            compose.onNodeWithText(importedTitle).performScrollTo().performClick()
            assertEquals(song.id, model.state.value.currentSong?.id)
            compose.waitUntil(15_000) { model.state.value.isPlaying }
            compose.onNodeWithText("NOW SINGING").assertIsDisplayed()
            assertEquals("Test fixture", model.state.value.currentSong?.artist)
            assertEquals(2, model.state.value.lyrics.lines.size)
        } finally {
            resolver.delete(audio, null, null)
            resolver.delete(lyrics, null, null)
        }
    }

    private fun pickDownload(device: UiDevice, name: String) {
        tapFresh(device, By.desc("Show roots"))
        // The page title and breadcrumb may also say Downloads. Target the drawer row.
        tapFresh(device, By.res("android:id/title").text("Downloads"))
        tapFresh(device, By.text(name))
        device.waitForIdle()
        device.findObject(By.res("com.google.android.documentsui", "action_menu_select"))?.click()
        device.findObject(By.res("com.android.documentsui", "action_menu_select"))?.click()
        device.findObject(By.text("OPEN"))?.click()
        device.findObject(By.text("Open"))?.click()
    }

    private fun tapFresh(device: UiDevice, selector: BySelector) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        do {
            device.waitForIdle(1000)
            try {
                val node = device.wait(Until.findObject(selector), 1000)
                if (node != null) { node.click(); return }
            } catch (_: StaleObjectException) {
                // The picker refreshes its roots while the drawer animates. Requery it.
            }
        } while (SystemClock.uptimeMillis() < deadline)
        val hierarchy = java.io.ByteArrayOutputStream()
        device.dumpWindowHierarchy(hierarchy)
        val visibleText = Regex("text=\"([^\"]+)\"").findAll(hierarchy.toString("UTF-8"))
            .map { it.groupValues[1] }.distinct().take(25).joinToString()
        error("Couldn't tap $selector. Visible text: $visibleText")
    }
}
