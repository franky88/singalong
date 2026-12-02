package com.singalong.app

import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import org.json.JSONObject
import com.singalong.app.data.LibraryStore
import com.singalong.core.Song

/** Explicitly opt in with -e browserFixture true; not part of the regular suite. */
class RoomBrowserFixture {
    @Test fun hostForBrowserValidation() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("browserFixture") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stop = File(context.filesDir, "stop-room-fixture"); stop.delete()
        val info = File(context.filesDir, "room-fixture.json"); info.delete()
        val reverse = File(context.filesDir, "room-fixture-reverse"); reverse.delete()
        val clear = File(context.filesDir, "room-fixture-clear"); clear.delete()
        val refresh = File(context.filesDir, "room-fixture-search-change"); refresh.delete()
        val searchFixture = InstrumentationRegistry.getArguments().getString("searchFixture") == "true"
        val lyricsFixture = InstrumentationRegistry.getArguments().getString("lyricsFixture") == "true"
        val commands = if (lyricsFixture) listOf("near-chorus", "resume", "bridge", "offset", "midi", "midi-pause",
            "tempo", "share-off", "share-on", "stop").associateWith { File(context.filesDir, "room-fixture-$it").apply { delete() } }
            else emptyMap()
        val lyricFile = if (lyricsFixture) File.createTempFile("room-lyrics-", ".lrc", context.cacheDir).apply {
            writeText("[00:00]Intro line\n[00:04]First chorus\n[00:08]Bridge <img src=x>\n[00:12]Final chorus")
        } else null
        val store = LibraryStore(context)
        val original = if (searchFixture || lyricsFixture) store.read() else null
        if (searchFixture && original != null) store.save(original.copy(songs = original.songs + (0 until 123).map {
            Song("browser-paging-$it", "Paging sample $it", "Étoile", "asset:///first_light.wav")
        }))
        try {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: SingAlongViewModel
            scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            val loadingDeadline = System.currentTimeMillis() + 15000
            while (model.state.value.loading && System.currentTimeMillis() < loadingDeadline) Thread.sleep(100)
            scenario.onActivity {
                val audio = model.state.value.library.songs.first { it.id == "demo-first-light" }
                model.clearQueue(); model.startTestRoom(); model.play(audio)
                if (lyricFile != null) { model.setLyricOffset(0); model.attachLyrics(audio.id, Uri.fromFile(lyricFile)) }
            }
            while (!model.state.value.room.active && System.currentTimeMillis() < loadingDeadline + 15000) Thread.sleep(100)
            assertTrue(model.state.value.room.active)
            if (lyricsFixture) {
                val lyricDeadline = System.currentTimeMillis() + 15_000
                while ((!model.state.value.isPlaying || model.state.value.lyrics.lines.none { it.text == "Intro line" }) &&
                    System.currentTimeMillis() < lyricDeadline) Thread.sleep(100)
                assertTrue(model.state.value.isPlaying)
                assertTrue(model.state.value.lyrics.lines.any { it.text == "Intro line" })
                scenario.onActivity { model.toggle(); model.seek(1_000) }
            }
            info.writeText(JSONObject().put("code", model.state.value.room.code).put("url", model.state.value.room.url).toString())
            val deadline = System.currentTimeMillis() + 240000
            while (!stop.exists() && System.currentTimeMillis() < deadline) {
                if (reverse.exists() || clear.exists() || refresh.exists()) {
                    scenario.onActivity {
                        if (reverse.exists()) model.state.value.library.queue.lastOrNull()?.let { model.moveReservation(it.id, -1) }
                        if (clear.exists()) model.clearQueue()
                        if (refresh.exists()) model.state.value.library.songs.firstOrNull { it.id == "browser-paging-0" }?.let(model::favorite)
                    }
                    reverse.delete(); clear.delete(); refresh.delete()
                }
                commands.entries.firstOrNull { it.value.exists() }?.let { (command, file) ->
                    scenario.onActivity {
                        when (command) {
                            "near-chorus" -> model.seek(3_200)
                            "resume" -> if (!model.state.value.isPlaying) model.toggle()
                            "bridge" -> { if (model.state.value.isPlaying) model.toggle(); model.seek(8_500) }
                            "offset" -> model.setLyricOffset(1_000)
                            "midi" -> {
                                model.play(model.state.value.library.songs.first { it.id == "demo-midi-first-light" })
                                model.setMidiTempo(100); model.setLyricOffset(0); model.useEmbeddedLyrics()
                            }
                            "midi-pause" -> { if (model.state.value.isPlaying) model.toggle(); model.seek(2_000) }
                            "tempo" -> model.setMidiTempo(150)
                            "share-off" -> model.shareRoomLyrics(false)
                            "share-on" -> model.shareRoomLyrics(true)
                            "stop" -> model.stop()
                        }
                    }
                    file.delete()
                }
                if (!lyricsFixture && model.state.value.positionMs > 25000) scenario.onActivity { model.seek(1000); if (!model.state.value.isPlaying) model.toggle() }
                Thread.sleep(200)
            }
            assertTrue("Browser runner must signal completion", stop.exists())
            scenario.onActivity { model.stopRoom(); model.stop(); model.clearQueue() }
        }
        } finally {
            if (original != null) store.save(original)
            lyricFile?.delete(); commands.values.forEach { it.delete() }
        }
        stop.delete()
        info.delete(); reverse.delete(); clear.delete(); refresh.delete()
    }
}
