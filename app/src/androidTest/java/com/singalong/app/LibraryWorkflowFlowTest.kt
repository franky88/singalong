package com.singalong.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.singalong.app.data.LibraryStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LibraryWorkflowFlowTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun songOptionsKeypadAndPlaylistsUseTheSameStableSong() {
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(15_000) { !model.state.value.loading && !model.state.value.search.loading }
        val original = model.state.value.library.songs.first { it.id == "demo-midi-first-light" }
        val options = hasContentDescription("Options for ${original.title}")
        fun openOptions() {
            compose.onNodeWithTag("song-library").performScrollToNode(options)
            compose.onNode(options).performClick()
        }
        openOptions()
        compose.onNodeWithText("Edit song number").performClick()
        compose.onNodeWithTag("song-code-input").performTextReplacement("42")
        compose.onNodeWithText("Save number").performClick()
        compose.waitUntil(10_000) { model.state.value.search.items.any { it.id == original.id && it.code == "00042" } }

        openOptions()
        compose.onNodeWithText("Add to playlist").performClick()
        compose.onNodeWithText("New playlist").performClick()
        compose.onNodeWithTag("playlist-name-input").performTextInput("Weekend set")
        compose.onNodeWithText("Save playlist").performClick()
        compose.onNodeWithText("Weekend set").performClick()
        compose.onNodeWithTag("song-library").performScrollToNode(hasText("Playlists"))
        compose.onNodeWithText("Playlists").performClick()
        compose.onNodeWithText("Weekend set · 1 songs").performClick()
        compose.onNodeWithText("Queue playlist").performClick()

        compose.onNodeWithTag("song-library").performScrollToNode(hasText("Keypad"))
        compose.onNodeWithText("Keypad").performClick()
        compose.onNodeWithText("4", substring = false).performClick()
        compose.onNodeWithText("2", substring = false).performClick()
        compose.onNodeWithTag("song-keypad-number").assertTextEquals("42")
        compose.onNode(hasText("Queue") and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(10_000) { LibraryStore(compose.activity.applicationContext).read().queue.size == 2 }
        val saved = LibraryStore(compose.activity.applicationContext).read()
        assertEquals(listOf(original.id, original.id), saved.queue.map { it.songId })
        assertEquals(original.id, saved.playlists.single().items.single().songId)
        assertEquals("00042", saved.songs.first { it.id == original.id }.code)
    }
}
