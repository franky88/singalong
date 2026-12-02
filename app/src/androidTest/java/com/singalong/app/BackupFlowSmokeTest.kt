package com.singalong.app

import android.content.ContentValues
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import com.singalong.app.data.LibraryStore
import com.singalong.core.SoundFont
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

@SdkSuppress(minSdkVersion = 29)
class BackupFlowSmokeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)
    @Test fun saveArchiveReviewCancelThenRestoreAndPlayWithoutOriginalFiles() {
        val context = compose.activity.applicationContext
        val resolver = context.contentResolver
        val suffix = UUID.randomUUID().toString().take(8)
        fun download(name: String, mime: String, asset: String): Pair<Uri,String> {
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/"); put(MediaStore.MediaColumns.IS_PENDING, 1)
            })!!
            resolver.openOutputStream(uri)!!.use { output ->
                context.assets.open(asset).use { it.copyTo(output) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri to resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)!!.use { it.moveToFirst(); it.getString(0) }
        }
        val audio = download("Portable-$suffix.wav", "audio/wav", "first_light.wav")
        val sf = download("Portable-$suffix.sf2", "application/octet-stream", SoundFont.DEFAULT_PATH.removePrefix("asset:///"))
        val backupName = "SingAlong-$suffix.zip"
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        try {
            compose.waitUntil(15_000) { !model.state.value.loading }
            compose.activityRule.scenario.onActivity {
                model.stop(); model.clearFinishedHistory()
                model.state.value.library.queue.forEach { model.removeReservation(it.id) }
            }
            compose.onNodeWithText("Library").performClick()
            compose.onNodeWithText("Import songs").performClick()
            pick(device, audio.second)
            compose.waitUntil(15_000) { model.state.value.library.songs.any { it.uri.contains("document") && it.title == audio.second.substringBeforeLast('.') } }
            val imported = model.state.value.library.songs.first { it.title == audio.second.substringBeforeLast('.') }
            compose.activityRule.scenario.onActivity {
                model.favorite(imported); model.chooseSoundFont(sf.first)
            }
            compose.waitUntil(15_000) { !model.state.value.importingFont && model.state.value.library.soundFont.name == sf.second }
            val copiedFont = model.state.value.library.soundFont.path
            compose.activityRule.scenario.onActivity {
                model.reserve(imported); model.reserve(imported); model.play(imported)
            }
            compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.library.history.isNotEmpty() }
            compose.activityRule.scenario.onActivity { model.toggle() }
            compose.activityRule.scenario.onActivity { model.dismissMessage() }
            compose.waitForIdle()
            compose.onNodeWithText("Library").performClick()
            compose.onNodeWithTag("nav-settings").performClick()
            compose.onNodeWithText("Library & storage", substring = false).performClick()
            compose.onNodeWithTag("app-settings").performScrollToNode(hasText("Export backup"))
            compose.onNodeWithText("Export backup").performClick()
            tap(device, By.desc("Show roots")); tap(device, By.res("android:id/title").text("Downloads"))
            val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000)!!
            field.text = backupName
            tap(device, By.text("SAVE"))
            compose.waitUntil(30_000) { !model.state.value.backupBusy && model.state.value.message?.contains("Portable backup saved") == true }
            val exported = model.state.value.library
            compose.activityRule.scenario.onActivity { model.stop(); model.favorite(imported) }
            resolver.delete(audio.first, null, null); resolver.delete(sf.first, null, null)
            assertTrue(File(copiedFont).delete())
            val beforeRestore = model.state.value.library
            compose.activityRule.scenario.onActivity { model.dismissMessage() }
            compose.waitForIdle()
            compose.onNodeWithTag("app-settings").performScrollToNode(hasText("Restore backup"))
            compose.onNodeWithText("Restore backup").performClick()
            pick(device, backupName)
            compose.waitUntil(30_000) { model.state.value.restorePreview != null }
            compose.onNodeWithText("Restore this backup?").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            assertEquals(beforeRestore, model.state.value.library)
            compose.onNodeWithText("Restore backup").performClick()
            pick(device, backupName)
            compose.waitUntil(30_000) { model.state.value.restorePreview != null }
            compose.onNodeWithText("Replace library").performClick()
            compose.waitUntil(30_000) { !model.state.value.backupBusy && model.state.value.library.songs.all { it.uri.startsWith("file://") } }
            val restored = model.state.value.library
            assertEquals(exported.songs.map { it.id }, restored.songs.map { it.id })
            assertEquals(exported.queue, restored.queue)
            assertTrue(restored.songs.first { it.id == imported.id }.favorite)
            assertEquals(exported.history.map { it.id }, restored.history.map { it.id })
            assertNotEquals(copiedFont, restored.soundFont.path)
            assertTrue(File(restored.soundFont.path).isFile)
            assertFalse(model.state.value.isPlaying)
            compose.activityRule.scenario.onActivity { model.play(model.state.value.library.songs.first { it.id == imported.id }) }
            compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.durationMs > 30_000 }
            compose.activityRule.scenario.onActivity { model.play(model.state.value.library.songs.first { it.id == "demo-midi-first-light" }) }
            compose.waitUntil(15_000) { model.state.value.isPlaying && (model.state.value.midiDiagnostics?.peak ?: 0) > 100 }
            compose.waitUntil(5000) { LibraryStore(context).read().soundFont.path == restored.soundFont.path }
        } finally {
            compose.activityRule.scenario.onActivity {
                model.stop(); model.state.value.library.queue.forEach { model.removeReservation(it.id) }
                model.useDefaultSoundFont(); model.clearFinishedHistory()
            }
            resolver.delete(audio.first, null, null); resolver.delete(sf.first, null, null)
            device.executeShellCommand("rm -f /sdcard/Download/$backupName")
        }
    }

    private fun pick(device: UiDevice, name: String) {
        tap(device, By.desc("Show roots")); tap(device, By.res("android:id/title").text("Downloads")); tap(device, By.text(name))
        device.waitForIdle()
        device.findObject(By.res("com.android.documentsui", "action_menu_select"))?.click()
        device.findObject(By.text("OPEN"))?.click(); device.findObject(By.text("Open"))?.click()
    }

    private fun tap(device: UiDevice, selector: BySelector) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        do {
            device.waitForIdle(1000)
            try { device.wait(Until.findObject(selector), 1000)?.let { it.click(); return } }
            catch (_: StaleObjectException) { }
        } while (SystemClock.uptimeMillis() < deadline)
        error("Picker could not find $selector")
    }
}
