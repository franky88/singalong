package com.singalong.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LibraryStore
import com.singalong.app.data.ManagedFileLeases
import com.singalong.app.data.ManagedStorage
import com.singalong.core.SoundFont
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class StorageCleanupFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun reviewCancelThenConfirmKeepsChangedFilesSelectedBankAndPlayback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore(context)
        val original = store.read()
        // Protect every pre-existing orphan too: this test only removes its own new copies.
        val otherFiles = ManagedStorage(context.filesDir).scan(listOf(original)).files.map { it.path }
        val otherLease = ManagedFileLeases.acquire(otherFiles)
        val fonts = File(context.filesDir, "soundfonts").apply { mkdirs() }
        val selected = File(fonts, "${UUID.randomUUID()}.sf2").apply { writeBytes(context.assets.open("singalong_basic.sf2").use { it.readBytes() }) }
        val unused = File(fonts, "${UUID.randomUUID()}.sf2").apply { writeBytes(selected.readBytes()) }
        val folder = File(context.filesDir, "restored/${UUID.randomUUID()}")
        val media = File(folder, "media/0.bin").apply { parentFile!!.mkdirs(); writeText("unused media") }
        val later = File(folder, "media/1.bin")
        store.save(original.copy(soundFont = SoundFont("Cleanup test bank", selected.path)))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model: SingAlongViewModel
                scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
                compose.waitUntil(15000) { !model.state.value.loading }
                scenario.onActivity { model.play(model.state.value.library.songs.first { it.id == "demo-midi-first-light" }) }
                compose.waitUntil(15000) { model.state.value.isPlaying }
                compose.onNodeWithTag("nav-settings").performClick()
                compose.onNodeWithText("Library & storage", substring = false).performClick()
                compose.onNodeWithTag("app-settings").performScrollToNode(hasTestTag("review-storage-cleanup"))
                compose.onNodeWithTag("review-storage-cleanup").performClick()
                compose.waitUntil(15000) { model.state.value.cleanupPreview?.files == 2 }
                assertTrue(media.exists()); assertTrue(unused.exists())
                compose.onNodeWithTag("confirm-storage-cleanup").assertIsDisplayed()
                compose.waitForIdle()
                File(context.getExternalFilesDir(null), "cleanup-review-0.8.png").outputStream().use { output ->
                    InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, output)
                }
                compose.onNodeWithText("Cancel").performClick()
                assertNull(model.state.value.cleanupPreview); assertTrue(media.exists()); assertTrue(unused.exists())
                scenario.onActivity {
                    model.reviewStorageCleanup()
                    // Asset mutations are rejected synchronously while review work is queued.
                    model.chooseSoundFont(Uri.fromFile(unused)); model.useDefaultSoundFont(); model.prepareRestore(Uri.fromFile(media))
                    assertFalse(model.state.value.importingFont); assertFalse(model.state.value.backupBusy)
                    assertEquals(selected.path, model.state.value.library.soundFont.path)
                }
                compose.waitUntil(15000) { model.state.value.cleanupPreview?.files == 2 }
                media.appendText(" changed after review")
                later.writeText("not reviewed")
                val before = model.state.value.positionMs
                compose.onNodeWithTag("confirm-storage-cleanup").performClick()
                compose.waitUntil(15000) { !model.state.value.cleanupBusy && model.state.value.cleanupPreview == null && !unused.exists() }
                assertTrue(media.exists()); assertEquals("not reviewed", later.readText()); assertTrue(selected.exists())
                assertTrue(model.state.value.isPlaying)
                compose.waitUntil(5000) { model.state.value.positionMs > before }
                assertEquals(selected.path, LibraryStore(context).read().soundFont.path)
                scenario.onActivity { model.stop() }
            }
        } finally {
            store.save(original)
            otherLease.close()
            check(folder.canonicalFile.parentFile == File(context.filesDir, "restored").canonicalFile)
            removeWithoutFollowingLinks(folder)
            check(selected.canonicalFile.parentFile == fonts.canonicalFile)
            selected.delete(); unused.delete()
        }
    }
}
