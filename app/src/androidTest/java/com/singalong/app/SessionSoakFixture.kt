package com.singalong.app

import android.net.Uri
import android.os.Debug
import android.os.SystemClock
import android.os.Looper
import android.util.AtomicFile
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LibraryStore
import com.singalong.app.data.ManagedFileLeases
import com.singalong.app.data.ManagedStorage
import com.singalong.core.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.URI
import java.util.UUID

/** Run with tools/run-session-soak.py so an external SQLite checkpoint also protects user data. */
class SessionSoakFixture {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun realTimeMixedSessionKeepsPlaybackQueueStorageAndRoomContracts() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("sessionSoak") == "true")
        val minutes = (args.getString("soakMinutes") ?: "120").toInt().also { require(it in 1..180) }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore(context)
        val original = store.read()
        assertTrue("The real collection must already be installed", original.songs.size >= 47_904)
        val testFont = SoundFont()
        val sourceLease = ManagedFileLeases.acquire(ManagedFileLeases.libraryPaths(original))
        val preexisting = ManagedStorage(context.filesDir).scan(listOf(original)).files.map { it.path }
        val orphanLease = ManagedFileLeases.acquire(preexisting)
        val ownArchives = mutableSetOf<File>()
        val ownFiles = mutableSetOf<File>()
        val reportFile = File(context.getExternalFilesDir(null), "session-soak-$minutes-minutes.json")
        val report = JSONObject().put("run_id", args.getString("soakRun") ?: "manual")
            .put("requested_minutes", minutes).put("initial_catalog_rows", original.songs.size)
            .put("soundfont", testFont.name)
            .put("status", "running").put("cycles", 0).put("natural_advances", 0).put("manual_advances", 0)
            .put("imports", 0).put("cleanups", 0).put("room_retries", 0).put("activity_restarts", 0).put("sqlite_full_checks", 0)
        fun publish() {
            val output = AtomicFile(reportFile)
            val stream = output.startWrite()
            try { stream.write(report.toString(2).toByteArray()); output.finishWrite(stream) }
            catch (error: Throwable) { output.failWrite(stream); throw error }
        }
        fun bump(name: String) { report.put(name, report.getInt(name) + 1) }
        var scenario: ActivityScenario<MainActivity>? = null
        lateinit var model: SingAlongViewModel
        fun launch() {
            scenario = ActivityScenario.launch(MainActivity::class.java)
            scenario!!.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            compose.waitUntil(90_000) { !model.state.value.loading && !model.state.value.isPreparing }
        }
        fun command(action: () -> Unit) = scenario!!.onActivity { action() }
        fun flush() = runBlocking { withTimeout(30_000) { model.awaitStorageWrites() } }
        fun awaitPlaying(id: String, step: String) {
            val initial = model.state.value.midiDiagnostics
            try {
                compose.waitUntil(30_000) {
                    val state = model.state.value
                    state.currentSong?.id == id && state.isPlaying && state.positionMs > 150
                }
            } catch (error: ComposeTimeoutException) {
                val state = model.state.value
                report.put("playback_failure", JSONObject()
                    .put("step", step).put("expected_song_id", id)
                    .put("current_song_id", state.currentSong?.id ?: JSONObject.NULL)
                    .put("generation", state.sessionGeneration).put("phase", state.sessionPhase.name)
                    .put("is_playing", state.isPlaying).put("is_preparing", state.isPreparing)
                    .put("position_ms", state.positionMs).put("duration_ms", state.durationMs)
                    .put("midi", state.midiDiagnostics?.toString() ?: JSONObject.NULL)
                    .put("initial_midi", initial?.toString() ?: JSONObject.NULL)
                    .put("main_thread", Looper.getMainLooper().thread.stackTrace.joinToString("\n"))
                    .put("queue_song_ids", JSONArray(state.library.queue.map { it.songId }))
                    .put("message", state.message ?: JSONObject.NULL))
                throw error
            }
        }
        var peakJava = 0L; var peakNative = 0L; var peakPss = 0L; var maxXruns = 0
        val started = SystemClock.elapsedRealtime()
        try {
            store.save(original.copy(queue = emptyList(), currentSongId = null, currentSinger = "", soundFont = testFont))
            launch()
            val audio = original.songs.first { it.id == "demo-first-light" }
            val midi = original.songs.first { it.id == "demo-midi-first-light" }
            val real = original.songs.first { it.title == "Dream On" && it.artist == "Depeche Mode" }
            publish()
            var cycles = 0
            while (SystemClock.elapsedRealtime() - started < minutes * 60_000L) {
                report.put("cycle_index", cycles)
                val cycleStart = SystemClock.elapsedRealtime()
                val a = listOf(real, midi, audio)[cycles % 3]
                val b = if (a.format == SongFormat.AUDIO) midi else audio
                val c = if (a.id == real.id || b.id == real.id) midi else real
                command {
                    model.clearQueue(); model.reserve(b); model.reserve(c); model.reserve(a)
                    model.play(model.state.value.library.songs.findSong(a.id)!!)
                }
                awaitPlaying(a.id, "start")
                val session = model.state.value.library.history.first { it.outcome == PlaybackOutcome.IN_PROGRESS }.id
                val queue = model.state.value.library.queue.map { it.id }
                command { model.toggle(); model.seek(600) }
                compose.waitUntil(20_000) { !model.state.value.isPreparing }
                assertFalse(model.state.value.isPlaying)
                assertEquals(session, model.state.value.library.history.single { it.outcome == PlaybackOutcome.IN_PROGRESS }.id)
                if (cycles % 4 == 0) {
                    scenario!!.moveToState(Lifecycle.State.CREATED)
                    assertFalse(model.state.value.isPlaying)
                    scenario!!.moveToState(Lifecycle.State.RESUMED)
                }
                command { model.toggle() }
                awaitPlaying(a.id, "resume")
                command { model.seek(model.state.value.durationMs - 180) }
                awaitPlaying(b.id, "natural_advance_after_seek")
                assertEquals(queue.drop(1), model.state.value.library.queue.map { it.id })
                assertEquals(PlaybackOutcome.COMPLETED, model.state.value.library.history.single { it.id == session }.outcome)
                bump("natural_advances")
                command { model.seek(model.state.value.durationMs - 100); model.next() }
                awaitPlaying(c.id, "manual_advance")
                Thread.sleep(350)
                assertEquals(c.id, model.state.value.currentSong?.id)
                assertEquals(queue.takeLast(1), model.state.value.library.queue.map { it.id })
                bump("manual_advances")
                command {
                    if (c.format == SongFormat.MIDI) { model.setMidiTranspose(cycles % 5 - 2); model.setMidiTempo(if (cycles % 2 == 0) 75 else 125) }
                    model.setLyricOffset(if (cycles % 2 == 0) 50 else -50)
                    model.searchSongs("Dream On Depeche Mode", false)
                }
                compose.waitUntil(30_000) { !model.state.value.search.loading && model.state.value.search.items.any { it.id == real.id } }

                if (cycles % 2 == 0) {
                    command { model.startTestRoom(0) }
                    compose.waitUntil(20_000) { model.state.value.room.active }
                    val port = URI(model.state.value.room.url).port
                    val pair = roomRequest(port, "/v1/pair", JSONObject().put("code", model.state.value.room.code).put("singer", "Soak guest"))
                    assertEquals(200, pair.status)
                    val cookie = pair.headers.getValue("set-cookie").substringBefore(';')
                    assertEquals(200, roomRequest(port, "/v1/songs?q=Dream", cookie = cookie).status)
                    val request = JSONObject().put("requestId", UUID.randomUUID().toString().replace("-", ""))
                        .put("songId", b.id).put("singer", "Soak guest")
                    val accepted = roomRequest(port, "/v1/queue", request, cookie)
                    assertEquals(200, accepted.status)
                    assertEquals(accepted.json().getString("entryId"), roomRequest(port, "/v1/queue", request, cookie).json().getString("entryId"))
                    command { model.removeReservation(accepted.json().getString("entryId")); model.stopRoom() }
                    assertEquals(queue.takeLast(1), model.state.value.library.queue.map { it.id })
                    bump("room_retries")
                }
                if (cycles % 5 == 0) {
                    val unused = File(context.filesDir, "soundfonts/${UUID.randomUUID()}.sf2")
                    unused.parentFile!!.mkdirs()
                    unused.writeBytes(context.assets.open("singalong_basic.sf2").use { it.readBytes() })
                    ownFiles += unused
                    command { model.reviewStorageCleanup() }
                    compose.waitUntil(20_000) { model.state.value.cleanupPreview != null && !model.state.value.cleanupBusy }
                    assertEquals(1, model.state.value.cleanupPreview!!.files)
                    command { model.cancelStorageCleanup(); model.reviewStorageCleanup() }
                    compose.waitUntil(20_000) { model.state.value.cleanupPreview != null && !model.state.value.cleanupBusy }
                    command { model.confirmStorageCleanup() }
                    compose.waitUntil(20_000) { !model.state.value.cleanupBusy && model.state.value.cleanupPreview == null }
                    assertFalse(unused.exists())
                    assertTrue(model.state.value.isPlaying)
                    bump("cleanups")
                }
                if (cycles % 10 == 0) {
                    LibraryStorageTest().realSqliteFullRollsBackAndTheSameStoreCanRetryAfterCapacityReturns()
                    bump("sqlite_full_checks")
                }
                if (cycles % 3 == 0) scenario!!.recreate()
                if (cycles > 0 && cycles % 20 == 0) {
                    val activeId = model.state.value.library.history.single { it.outcome == PlaybackOutcome.IN_PROGRESS }.id
                    flush(); scenario!!.close(); scenario = null
                    launch()
                    assertFalse(model.state.value.isPlaying)
                    assertEquals(PlaybackOutcome.INTERRUPTED, model.state.value.library.history.single { it.id == activeId }.outcome)
                    assertEquals(queue.takeLast(1), model.state.value.library.queue.map { it.id })
                    bump("activity_restarts")
                }
                val runtime = Runtime.getRuntime()
                peakJava = maxOf(peakJava, runtime.totalMemory() - runtime.freeMemory())
                peakNative = maxOf(peakNative, Debug.getNativeHeapAllocatedSize())
                val memory = Debug.MemoryInfo(); Debug.getMemoryInfo(memory)
                peakPss = maxOf(peakPss, memory.totalPss.toLong() * 1024)
                maxXruns = maxOf(maxXruns, model.state.value.midiDiagnostics?.xruns ?: 0)
                val remaining = (20_000 - (SystemClock.elapsedRealtime() - cycleStart)).coerceIn(0, 10_000)
                if (remaining > 0) Thread.sleep(remaining)
                command { model.stop(); model.clearQueue() }
                flush()
                assertTrue(model.state.value.library.history.none { it.outcome == PlaybackOutcome.IN_PROGRESS })
                if (cycles % 10 == 0) {
                    val source = File(context.cacheDir, "soak-${UUID.randomUUID()}.zip")
                    ownFiles += source
                    source.writeBytes(songZip("Soak/Soak original $cycles.mid" to context.assets.open("first_light.mid").use { it.readBytes() }))
                    val beforeCount = model.state.value.library.songs.size
                    command { model.importSongCollection(Uri.fromFile(source)) }
                    compose.waitUntil(45_000) { !model.state.value.collectionBusy && model.state.value.library.songs.size == beforeCount + 1 }
                    val imported = model.state.value.library.songs.first { it.title == "Soak original $cycles" }
                    ownArchives += File(Uri.parse(imported.uri).path!!)
                    bump("imports")
                }
                cycles++
                report.put("cycles", cycles).put("elapsed_ms", SystemClock.elapsedRealtime() - started)
                    .put("catalog_rows", model.state.value.library.songs.size).put("history_rows", model.state.value.library.history.size)
                    .put("sampled_peak_java_bytes", peakJava).put("sampled_peak_native_bytes", peakNative)
                    .put("sampled_peak_pss_bytes", peakPss).put("max_observed_midi_xruns", maxXruns)
                publish()
            }
            assertTrue("At least one completed mixed cycle per requested minute", cycles >= minutes)
            report.put("status", "passed"); publish()
        } catch (error: Throwable) {
            report.put("status", "failed").put("elapsed_ms", SystemClock.elapsedRealtime() - started)
                .put("error", error.toString())
            publish()
            throw error
        } finally {
            scenario?.close()
            try { store.save(original) } finally {
                sourceLease.close(); orphanLease.close()
                ownFiles.forEach { it.delete() }
                val packRoot = File(context.filesDir, "song-packs").canonicalFile
                ownArchives.forEach { archive ->
                    check(archive.canonicalFile.parentFile == packRoot && archive.name.matches(Regex("[a-f0-9]{64}\\.zip")))
                    check(original.songs.none { Uri.parse(it.uri).path == archive.path })
                    archive.delete()
                }
            }
        }
    }
}
