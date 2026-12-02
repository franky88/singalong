package com.singalong.app

import android.content.ContentValues
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.*
import com.singalong.app.data.LibraryStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

@SdkSuppress(minSdkVersion = 29)
class SongArchiveFlowTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun pickerImportsCollectionThenSearchPlayRepeatAndRestartKeepIt(): Unit {
        val context = compose.activity.applicationContext
        val resolver = context.contentResolver
        val suffix = UUID.randomUUID().toString().take(8)
        val name = "SingAlong-collection-$suffix.zip"
        val midi = context.assets.open("first_light.mid").use { it.readBytes() }
        val bytes = songZip("OPM/10001 - Collection $suffix - Étoile.mid" to midi, "OPM/10002 - Second $suffix - Singer.mid" to midi)
        val source = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/"); put(MediaStore.MediaColumns.IS_PENDING, 1)
        })!!
        resolver.openOutputStream(source)!!.use { it.write(bytes) }
        resolver.update(source, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        lateinit var model: SingAlongViewModel
        var archive: File? = null
        try {
            compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            compose.waitUntil(15000) { !model.state.value.loading }
            compose.onNodeWithTag("song-library").performScrollToNode(hasTestTag("import-song-collection"))
            compose.onNodeWithTag("import-song-collection").performClick()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun tap(selector: BySelector) {
                val deadline = SystemClock.uptimeMillis() + 10000
                do {
                    try { device.wait(Until.findObject(selector), 1000)?.let { it.click(); return } }
                    catch (_: StaleObjectException) { }
                } while (SystemClock.uptimeMillis() < deadline)
                error("Document picker missing $selector")
            }
            tap(By.desc("Show roots")); tap(By.res("android:id/title").text("Downloads")); tap(By.text(name))
            device.waitForIdle()
            device.findObject(By.text("OPEN"))?.click()
            compose.waitUntil(30000) { !model.state.value.collectionBusy && model.state.value.library.songs.size == 4 }
            val song = model.state.value.library.songs.first { it.title == "Collection $suffix" }
            archive = File(Uri.parse(song.uri).path!!)
            assertTrue(archive!!.isFile)
            compose.activityRule.scenario.onActivity { model.dismissMessage(); model.searchSongs("Collection $suffix", false) }
            compose.waitUntil(15000) { !model.state.value.search.loading && model.state.value.search.items.singleOrNull()?.id == song.id }
            compose.onNodeWithTag("song-library").performScrollToNode(hasContentDescription("Play ${song.title}"))
            compose.onNodeWithContentDescription("Play ${song.title}").performClick()
            compose.waitUntil(15000) { model.state.value.isPlaying && model.state.value.positionMs > 500 && (model.state.value.midiDiagnostics?.peak ?: 0) > 100 }
            assertTrue(model.state.value.lyrics.lines.isNotEmpty())
            compose.activityRule.scenario.onActivity { model.favorite(song); model.importSongCollection(source) }
            compose.waitUntil(30000) { !model.state.value.collectionBusy && model.state.value.message?.contains("already in your library") == true }
            assertEquals(4, model.state.value.library.songs.size)
            assertTrue(model.state.value.library.songs.first { it.id == song.id }.favorite)
            compose.activityRule.scenario.recreate()
            assertEquals(4, LibraryStore(context).read().songs.size)
            compose.activityRule.scenario.onActivity { model.stop() }
        } finally {
            resolver.delete(source, null, null)
            compose.activityRule.scenario.onActivity { model.stop() }
            archive?.delete()
        }
    }
}
