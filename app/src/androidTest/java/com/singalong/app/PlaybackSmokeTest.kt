package com.singalong.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.singalong.app.data.LibraryStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Uses the real player/asset on the device, including natural completion. */
class PlaybackSmokeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun demoPlaybackQueueRotationAndBackgroundPause() {
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(15_000) { !model.state.value.loading }
        compose.onNodeWithText("Library").performClick()
        compose.onAllNodesWithText("First Light").onFirst().performClick()
        compose.waitUntil(15_000) { model.state.value.isPlaying && model.state.value.positionMs > 500 }
        compose.onNodeWithText("NOW SINGING").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.waitUntil { !model.state.value.isPlaying }
        val pausedPosition = model.state.value.positionMs
        val active = model.state.value.lyrics.activeIndex(pausedPosition)
        compose.onNodeWithText(model.state.value.lyrics.lines[active].text).assertIsDisplayed()
        Thread.sleep(400)
        assertTrue(kotlin.math.abs(model.state.value.positionMs - pausedPosition) < 150)

        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertFalse(model.state.value.isPlaying)
        assertEquals("demo-first-light", model.state.value.currentSong?.id)
        assertTrue(kotlin.math.abs(model.state.value.positionMs - pausedPosition) < 150)

        compose.onNodeWithText("Library").performClick()
        compose.onNodeWithContentDescription("Queue First Light").performClick()
        compose.waitUntil { model.state.value.library.queue.size == 1 }
        compose.activityRule.scenario.onActivity { model.dismissMessage() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Queue First Light").performClick()
        compose.waitUntil { model.state.value.library.queue.size == 2 }
        assertEquals(2, model.state.value.library.queue.size)
        assertEquals(2, model.state.value.library.queue.map { it.id }.distinct().size)
        compose.onNodeWithText("Queue", useUnmergedTree = true).performClick()
        compose.onNodeWithText("01").assertIsDisplayed()
        compose.onNodeWithText("02").assertIsDisplayed()

        compose.onNodeWithText("Stage").performClick()
        compose.activityRule.scenario.onActivity { model.seek(model.state.value.durationMs - 700) }
        compose.waitUntil { model.state.value.positionMs > 30_000 }
        compose.onNodeWithContentDescription("Play").performClick()
        compose.waitUntil(15_000) { model.state.value.library.queue.size == 1 && model.state.value.isPlaying }
        Thread.sleep(500)
        assertEquals(1, model.state.value.library.queue.size)
        assertTrue(model.state.value.positionMs < 5000)

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitUntil { !model.state.value.isPlaying }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertFalse(model.state.value.isPlaying)
        compose.waitUntil(5000) {
            LibraryStore(compose.activity.applicationContext).read().queue.size == 1
        }
        val saved = LibraryStore(compose.activity.applicationContext).read()
        assertEquals("demo-first-light", saved.currentSongId)
        assertEquals(1, saved.queue.size)
    }
}
