package com.singalong.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.singalong.app.data.LibraryStore
import com.singalong.core.PlaybackOutcome
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PlaybackHistorySmokeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun pauseSeekCompletionReplayAndClearHaveExactlyOneSessionPerPlay() {
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(15_000) { !model.state.value.loading }
        compose.activityRule.scenario.onActivity {
            model.stop(); model.clearFinishedHistory()
            model.state.value.library.queue.forEach { model.removeReservation(it.id) }
            model.play(model.state.value.library.songs.first { it.id == "demo-first-light" })
        }
        compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.library.history.isNotEmpty() }
        val session = model.state.value.library.history.first().id
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil { !model.state.value.isPlaying }
        compose.activityRule.scenario.recreate()
        assertEquals(session, model.state.value.library.history.single().id)
        assertEquals(PlaybackOutcome.IN_PROGRESS, model.state.value.library.history.single().outcome)
        compose.activityRule.scenario.onActivity { model.toggle() }
        compose.waitUntil { model.state.value.isPlaying }
        assertEquals(1, model.state.value.library.history.size)
        compose.activityRule.scenario.onActivity {
            model.reserve(model.state.value.library.songs.first { it.id == "demo-midi-first-light" })
            model.seek(model.state.value.durationMs - 600)
        }
        compose.waitUntil(15_000) { model.state.value.currentSong?.id == "demo-midi-first-light" && model.state.value.isPlaying }
        assertEquals(PlaybackOutcome.COMPLETED, model.state.value.library.history.single { it.id == session }.outcome)
        assertEquals(2, model.state.value.library.history.size)
        compose.onNodeWithText("History").performClick()
        compose.onNodeWithText("Completed").assertIsDisplayed()
        compose.onNodeWithText("Clear finished history").performClick()
        compose.onAllNodesWithText("Clear finished history").onLast().performClick()
        assertEquals(1, model.state.value.library.history.size)
        val current = model.state.value.library.history.single().id
        compose.onNodeWithTag("history-play-$current").performClick()
        compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.library.history.first().id != current }
        assertEquals(PlaybackOutcome.SKIPPED, model.state.value.library.history.single { it.id == current }.outcome)
        compose.activityRule.scenario.onActivity { model.stop() }
        assertEquals(PlaybackOutcome.STOPPED, model.state.value.library.history.first().outcome)
        compose.waitUntil(5000) { LibraryStore(compose.activity.applicationContext).read().history == model.state.value.library.history }
        compose.activityRule.scenario.onActivity { model.clearFinishedHistory() }
    }
}
