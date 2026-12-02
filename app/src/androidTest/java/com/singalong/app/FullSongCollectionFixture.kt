package com.singalong.app

import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.singalong.app.data.LibraryStore
import com.singalong.app.data.PackedSongFiles
import com.singalong.app.data.hex
import java.security.MessageDigest
import com.singalong.core.SongSearchRequest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Opt in explicitly; installs the user's complete collection and leaves it in the app. */
class FullSongCollectionFixture {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun importEntireCollectionPlayRealSongsAndKeepLibraryAfterActivityRestart() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fullCollection") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val external = context.getExternalFilesDir(null)!!
        val source = File(external, "SingAlong-47904-songs.zip")
        assertTrue("Copy the prepared collection to the app's external files directory first", source.isFile)
        val sourceDigest = MessageDigest.getInstance("SHA-256")
        source.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; sourceDigest.update(buffer, 0, count) }
        }
        val expectedArchiveName = sourceDigest.digest().hex() + ".zip"
        val metrics = JSONObject()
        var expectedTotal = 0
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: SingAlongViewModel
            scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            compose.waitUntil(60000) { !model.state.value.loading }
            val before = model.state.value.library
            expectedTotal = before.songs.count { Uri.parse(it.uri).scheme != PackedSongFiles.SCHEME } + 47904
            compose.onNodeWithTag("song-library").performScrollToNode(hasTestTag("import-song-collection"))
            val started = SystemClock.elapsedRealtime()
            scenario.onActivity { model.importSongCollection(Uri.fromFile(source)) }
            Thread.sleep(700)
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).takeScreenshot(File(external, "collection-progress-0.9.png"))
            compose.waitUntil(240000) { !model.state.value.collectionBusy }
            metrics.put("import_ms", SystemClock.elapsedRealtime() - started)
            assertEquals(model.state.value.message, expectedTotal, model.state.value.library.songs.size)
            val packed = model.state.value.library.songs.filter { Uri.parse(it.uri).scheme == PackedSongFiles.SCHEME }
            assertEquals(47904, packed.size)
            assertEquals(47904, packed.map { it.id }.toSet().size)
            assertTrue(packed.all { File(Uri.parse(it.uri).path!!).name == expectedArchiveName })
            assertTrue(model.state.value.library.songs.containsAll(before.songs))
            assertEquals(before.queue, model.state.value.library.queue)
            assertEquals(before.soundFont, model.state.value.library.soundFont)
            val samples = listOf(packed.first(), packed.first { it.title == "Dream On" && it.artist == "Depeche Mode" }, packed.last())
            val played = org.json.JSONArray()
            for (song in samples) {
                scenario.onActivity { model.play(song) }
                compose.waitUntil(30000) { model.state.value.isPlaying && model.state.value.positionMs > 500 && (model.state.value.midiDiagnostics?.peak ?: 0) > 100 }
                assertTrue("Embedded lyrics for ${song.title}", model.state.value.lyrics.lines.isNotEmpty())
                played.put(JSONObject().put("title", song.title).put("artist", song.artist).put("peak", model.state.value.midiDiagnostics!!.peak)
                    .put("lyric_lines", model.state.value.lyrics.lines.size))
                scenario.onActivity { model.stop() }
            }
            metrics.put("played_samples", played).put("catalog_songs", packed.size).put("total_songs", expectedTotal)
            val searchStart = SystemClock.elapsedRealtime()
            val page = LibraryStore(context).searchSongs(SongSearchRequest("Dream On Depeche Mode"))
            metrics.put("sample_query_ms", SystemClock.elapsedRealtime() - searchStart)
            assertTrue(page.items.any { it.title == "Dream On" && it.artist == "Depeche Mode" })
            metrics.put("java_used_bytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())
            Thread.sleep(1000)
        }
        val restarted = SystemClock.elapsedRealtime()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: SingAlongViewModel
            scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            compose.waitUntil(60000) { !model.state.value.loading }
            metrics.put("activity_restart_load_ms", SystemClock.elapsedRealtime() - restarted)
            assertEquals(expectedTotal, model.state.value.library.songs.size)
            assertFalse(model.state.value.isPlaying)
            scenario.onActivity { model.dismissMessage(); model.searchSongs("Ikaw Ang Lahat Sa Aking Buhay", false) }
            compose.waitUntil(30000) { !model.state.value.search.loading && model.state.value.search.items.any { it.title == "Ikaw Ang Lahat Sa Aking Buhay" } }
            compose.onNodeWithTag("song-library").performScrollToIndex(0)
            compose.waitForIdle()
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).takeScreenshot(File(external, "collection-library-0.9.png"))
        }
        File(external, "collection-validation-0.9.json").writeText(metrics.toString(2))
        println("FULL COLLECTION: $metrics")
    }
}
