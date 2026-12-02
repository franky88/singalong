package com.singalong.app

import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LibraryStore
import com.singalong.core.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.io.File

class SessionHardeningFlowTest {
    private val compose = createEmptyComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun imminentOldEndsCannotConsumeTwoEntriesAcrossMixedLoadsAndManualNext() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore(context)
        val original = store.read()
        val audio = original.songs.first { it.format == SongFormat.AUDIO }
        val midi = original.songs.first { it.format == SongFormat.MIDI }
        val secondAudio = audio.copy(id = "session-second-audio", title = "Second audio identity")
        store.save(original.copy(songs = original.songs + secondAudio, queue = emptyList(), currentSongId = null))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: SingAlongViewModel
            scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            compose.waitUntil(30_000) { !model.state.value.loading }
            scenario.onActivity { model.reserve(secondAudio); model.reserve(midi); model.play(audio) }
            compose.waitUntil(30_000) { model.state.value.isPlaying && model.state.value.positionMs > 200 }
            val entries = model.state.value.library.queue.map { it.id }
            val firstGeneration = model.state.value.sessionGeneration
            scenario.onActivity { model.seek(model.state.value.durationMs - 100); model.play(midi) }
            compose.waitUntil(30_000) { model.state.value.currentSong?.id == midi.id && model.state.value.isPlaying }
            assertTrue(model.state.value.sessionGeneration > firstGeneration)
            assertEquals(entries, model.state.value.library.queue.map { it.id })
            scenario.onActivity { model.seek(model.state.value.durationMs - 100); model.next() }
            compose.waitUntil(30_000) { model.state.value.currentSong?.id == secondAudio.id && model.state.value.isPlaying }
            Thread.sleep(700)
            assertEquals(secondAudio.id, model.state.value.currentSong?.id)
            assertEquals(listOf(entries.last()), model.state.value.library.queue.map { it.id })
            scenario.onActivity { model.seek(model.state.value.durationMs - 180) }
            compose.waitUntil(30_000) { model.state.value.currentSong?.id == midi.id && model.state.value.isPlaying }
            assertTrue(model.state.value.library.queue.isEmpty())
            val records = model.state.value.library.history
            assertEquals(1, records.count { it.songId == secondAudio.id && it.outcome == PlaybackOutcome.COMPLETED })
            assertEquals(1, records.count { it.songId == midi.id && it.outcome == PlaybackOutcome.SKIPPED })
            assertEquals(1, records.count { it.songId == midi.id && it.outcome == PlaybackOutcome.IN_PROGRESS })
            scenario.onActivity { model.stop() }
        }
    }

    @Test fun failedMediaHoldsTheQueueAndAValidSelectionRecoversWithoutAnAutomaticSkipLoop() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "session-invalid-audio.wav").apply { writeText("An original invalid audio fixture") }
        try {
            val store = LibraryStore(context)
            val before = store.read()
            val bad = Song("session-broken", "Unavailable audio", "Test", Uri.fromFile(file).toString())
            val midi = before.songs.first { it.format == SongFormat.MIDI }
            store.save(before.copy(songs = before.songs + bad, queue = emptyList(), currentSongId = null))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model: SingAlongViewModel
                scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
                compose.waitUntil(30_000) { !model.state.value.loading }
                scenario.onActivity { model.reserve(midi); model.play(bad) }
                compose.waitUntil(30_000) { model.state.value.sessionPhase == PlaybackPhase.ERROR && !model.state.value.isPreparing }
                val queue = model.state.value.library.queue
                Thread.sleep(500)
                assertEquals(bad.id, model.state.value.currentSong?.id)
                assertEquals(queue, model.state.value.library.queue)
                scenario.onActivity { model.play(midi) }
                compose.waitUntil(30_000) { model.state.value.isPlaying && model.state.value.sessionPhase == PlaybackPhase.PLAYING }
                assertEquals(queue, model.state.value.library.queue)
                scenario.onActivity { model.stop() }
                assertEquals(queue, model.state.value.library.queue)
            }
        } finally { file.delete() }
    }

    @Test fun pausedSeekRotationAndNewViewModelRecoverOneInterruptedSessionWithoutConsumingQueue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var sessionId = ""
        var queued = emptyList<QueueEntry>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: SingAlongViewModel
            scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            compose.waitUntil(30_000) { !model.state.value.loading }
            val midi = model.state.value.library.songs.first { it.format == SongFormat.MIDI }
            scenario.onActivity { model.play(midi); model.reserve(midi) }
            compose.waitUntil(30_000) { model.state.value.isPlaying && model.state.value.positionMs > 200 }
            sessionId = model.state.value.library.history.first { it.outcome == PlaybackOutcome.IN_PROGRESS }.id
            queued = model.state.value.library.queue
            scenario.onActivity { model.toggle(); model.seek(31_500) }
            compose.waitUntil(15_000) { !model.state.value.isPreparing }
            assertFalse(model.state.value.isPlaying)
            scenario.recreate()
            assertEquals(queued, model.state.value.library.queue)
            assertEquals(sessionId, model.state.value.library.history.single { it.outcome == PlaybackOutcome.IN_PROGRESS }.id)
            runBlocking { withTimeout(15_000) { model.awaitStorageWrites() } }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: SingAlongViewModel
            scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            compose.waitUntil(30_000) { !model.state.value.loading && !model.state.value.isPreparing }
            assertFalse(model.state.value.isPlaying)
            assertEquals(queued, model.state.value.library.queue)
            assertEquals(PlaybackOutcome.INTERRUPTED, model.state.value.library.history.single { it.id == sessionId }.outcome)
            assertEquals(queued, LibraryStore(context).read().queue)
            scenario.onActivity { model.stop() }
        }
    }
}
