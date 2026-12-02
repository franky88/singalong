package com.singalong.app

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import com.singalong.app.data.LibraryStore
import com.singalong.core.SongFormat
import com.singalong.core.SoundFont
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

@SdkSuppress(minSdkVersion = 29)
class MidiImportSmokeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)
    @Test fun selectSoundFontImportMidiAndPersistSelection() {
        val context = compose.activity.applicationContext
        val resolver = context.contentResolver
        val suffix = UUID.randomUUID().toString().take(8)
        fun download(name: String, mime: String, asset: String): Pair<Uri,String> {
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME,name); put(MediaStore.MediaColumns.MIME_TYPE,mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/"); put(MediaStore.MediaColumns.IS_PENDING,1)
            })!!
            resolver.openOutputStream(uri)!!.use { output ->
                context.assets.open(asset).use { it.copyTo(output) }
            }
            resolver.update(uri,ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) },null,null)
            val actual = resolver.query(uri,arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),null,null,null)!!.use {
                it.moveToFirst(); it.getString(0)
            }
            return uri to actual
        }
        val sf = download("SingAlong-$suffix.sf2","application/octet-stream",
            SoundFont.DEFAULT_PATH.removePrefix("asset:///"))
        val midi = download("SingAlong-$suffix.kar","audio/midi", "first_light.kar")
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        try {
            compose.waitUntil(15_000) { !model.state.value.loading }
            compose.onNodeWithTag("nav-settings").performClick()
            compose.onNodeWithText("Sound & microphone", substring = false).performClick()
            compose.onNodeWithTag("app-settings").performScrollToNode(hasText("Choose soundfont"))
            compose.onNodeWithText("Choose soundfont").performScrollTo().performClick()
            pick(device,sf.second)
            compose.waitUntil(15_000) { !model.state.value.importingFont && model.state.value.library.soundFont.name == sf.second }
            val font = model.state.value.library.soundFont
            assertEquals(SoundFont().presets,font.presets)
            assertTrue(File(font.path).isFile)
            compose.onNodeWithTag("nav-library").performClick()
            compose.onNodeWithTag("song-library").performScrollToNode(hasText("Import songs"))
            compose.onNodeWithText("Import songs").performClick()
            pick(device,midi.second)
            val title = midi.second.substringBeforeLast('.')
            compose.waitUntil(15_000) { model.state.value.library.songs.any { it.title == title } }
            val song = model.state.value.library.songs.first { it.title == title }
            assertEquals(SongFormat.MIDI,song.format)
            assertEquals(9,song.embeddedLyrics.lines.size)
            assertTrue(song.embeddedLyrics.lines.first().spans.size > 1)
            assertEquals("Take a breath, let the day go",song.resolvedLyrics().lines.first().text)
            assertTrue(resolver.persistedUriPermissions.any { it.uri.toString() == song.uri && it.isReadPermission })
            compose.activityRule.scenario.onActivity { model.dismissMessage() }
            compose.waitForIdle()
            compose.onNodeWithTag("song-library").performScrollToNode(hasText(title))
            compose.onNodeWithText(title).performClick()
            compose.waitUntil(15_000) { model.state.value.isPlaying && (model.state.value.midiDiagnostics?.peak ?: 0) > 100 }
            compose.waitUntil(5000) { LibraryStore(context).read().soundFont.path == font.path }
            resolver.delete(sf.first,null,null) // App-private copy must survive deletion of the selected original.
            assertTrue(File(font.path).isFile)
        } finally {
            compose.activityRule.scenario.onActivity { model.stop() }
            resolver.delete(sf.first,null,null); resolver.delete(midi.first,null,null)
        }
    }
    private fun pick(device: UiDevice, name: String) {
        fun tap(selector: BySelector) {
            val deadline = SystemClock.uptimeMillis()+10_000
            do {
                device.waitForIdle(1000)
                try { device.wait(Until.findObject(selector),1000)?.let { it.click(); return } }
                catch (_: StaleObjectException) { }
            } while (SystemClock.uptimeMillis()<deadline)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            device.takeScreenshot(File(context.filesDir, "midi-picker-failure.png"))
            device.dumpWindowHierarchy(File(context.filesDir, "midi-picker-failure.xml"))
            error("Picker could not find $selector")
        }
        tap(By.desc("Show roots")); tap(By.res("android:id/title").text("Downloads")); tap(By.text(name))
        device.waitForIdle()
        device.findObject(By.res("com.android.documentsui","action_menu_select"))?.click()
        device.findObject(By.res("com.google.android.documentsui","action_menu_select"))?.click()
        device.findObject(By.text("OPEN"))?.click(); device.findObject(By.text("Open"))?.click()
    }
}
