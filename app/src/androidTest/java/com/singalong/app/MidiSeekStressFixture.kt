package com.singalong.app

import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.io.File

/** Opt-in compressed repetition of the pause/seek/resume/natural-advance sequence. */
class MidiSeekStressFixture {
    private val compose = createEmptyComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun repeatedSeeksReachTheReleaseTailAndAdvanceToAudio() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("seekStress") == "true")
        val cycles = (args.getString("seekCycles") ?: "300").toInt().also { require(it in 1..1000) }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val reportFile = File(context.getExternalFilesDir(null), "midi-seek-stress.json")
        val report = JSONObject().put("status", "running").put("completed_cycles", 0)
        val started = SystemClock.elapsedRealtime()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: SingAlongViewModel
            scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
            compose.waitUntil(30_000) { !model.state.value.loading }
            val midi = model.state.value.library.songs.first { it.id == "demo-midi-first-light" }
            val audio = model.state.value.library.songs.first { it.id == "demo-first-light" }
            fun command(action: () -> Unit) = scenario.onActivity { action() }
            fun awaitPlaying(id: String, step: String) {
                val initial = model.state.value.midiDiagnostics
                try {
                    compose.waitUntil(8000) {
                        val state = model.state.value
                        state.currentSong?.id == id && state.isPlaying && state.positionMs > 150
                    }
                } catch (error: ComposeTimeoutException) {
                    val state = model.state.value
                    report.put("step", step).put("current_song", state.currentSong?.id)
                        .put("expected_song", id).put("phase", state.sessionPhase.name)
                        .put("playing", state.isPlaying).put("preparing", state.isPreparing)
                        .put("position_ms", state.positionMs).put("duration_ms", state.durationMs)
                        .put("midi", state.midiDiagnostics?.toString())
                        .put("initial_midi", initial?.toString())
                        .put("main_thread", Looper.getMainLooper().thread.stackTrace.joinToString("\n"))
                        .put("midi_thread", Thread.getAllStackTraces().entries
                            .filter { it.key.name == "SingAlong-MIDI-control" }
                            .joinToString("\n") { it.value.joinToString("\n") })
                    throw error
                }
            }
            try {
                command { model.useDefaultSoundFont() }
                repeat(cycles) { cycle ->
                    report.put("cycle", cycle)
                    command {
                        model.clearQueue()
                        model.reserve(audio)
                        model.reserve(midi)
                        model.play(midi)
                        model.setMidiTempo(if (cycle % 2 == 0) 75 else 125)
                    }
                    awaitPlaying(midi.id, "initial_play")
                    command { model.toggle(); model.seek(600) }
                    compose.waitUntil(8000) { !model.state.value.isPreparing }
                    assertFalse(model.state.value.isPlaying)
                    command { model.toggle() }
                    awaitPlaying(midi.id, "resume")
                    command { model.seek(model.state.value.durationMs - 180) }
                    awaitPlaying(audio.id, "natural_advance_after_seek")
                    assertEquals(1, model.state.value.library.queue.size)
                    command { model.next() }
                    awaitPlaying(midi.id, "manual_next")
                    command { model.stop() }
                    report.put("completed_cycles", cycle + 1)
                    if (cycle % 10 == 0) {
                        reportFile.writeText(report.toString(2))
                        println("MIDI seek stress completed ${cycle + 1}/$cycles")
                    }
                }
                report.put("status", "passed")
            } catch (error: Throwable) {
                report.put("status", "failed").put("error", error.toString())
                throw error
            } finally {
                report.put("elapsed_ms", SystemClock.elapsedRealtime() - started)
                reportFile.writeText(report.toString(2))
                command { model.stop() }
            }
        }
    }
}
