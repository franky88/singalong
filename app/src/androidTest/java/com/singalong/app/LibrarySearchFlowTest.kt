package com.singalong.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LibraryStore
import com.singalong.core.Song
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LibrarySearchFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun nativeSearchPagesCancelOldQueriesKeepFavoritesAndSurviveRotationWhilePlaying() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore(context)
        val original = store.read()
        val fixtures = (0 until 123).map { Song("paging-$it", "Paging sample $it", "Étoile", "asset:///first_light.wav", favorite = it == 122) }
        store.save(original.copy(songs = original.songs + fixtures))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model: SingAlongViewModel
                scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
                compose.waitUntil(15000) { !model.state.value.loading && !model.state.value.search.loading }
                scenario.onActivity { model.play(model.state.value.library.songs.first { it.id == "demo-first-light" }) }
                compose.waitUntil(15000) { model.state.value.isPlaying }
                compose.onNodeWithTag("library-search").performTextReplacement("ÉTOILE")
                compose.waitUntil(15000) { !model.state.value.search.loading && model.state.value.search.items.size == 50 }
                compose.onNodeWithTag("song-library").performScrollToNode(hasTestTag("load-more-songs"))
                compose.onNodeWithTag("load-more-songs").performClick()
                compose.waitUntil(15000) { model.state.value.search.items.size == 100 }
                scenario.onActivity { model.searchSongs("no such fixture", false); model.searchSongs("Paging sample 122", false) }
                compose.waitUntil(15000) { !model.state.value.search.loading && model.state.value.search.items.singleOrNull()?.id == "paging-122" }
                assertTrue(model.state.value.isPlaying)
                scenario.onActivity { model.searchSongs("Paging sample", true) }
                compose.waitUntil(15000) { !model.state.value.search.loading && model.state.value.search.items.size == 1 }
                scenario.recreate()
                compose.waitUntil(15000) { model.state.value.search.favoritesOnly && model.state.value.search.items.singleOrNull()?.id == "paging-122" }
                scenario.onActivity { model.searchSongs("no such fixture", false) }
                compose.waitUntil(15000) { !model.state.value.search.loading && model.state.value.search.items.isEmpty() }
                compose.onNodeWithTag("song-library").performScrollToNode(hasText("No songs here yet"))
                compose.onNodeWithText("No songs here yet").assertIsDisplayed()
                scenario.onActivity { model.stop() }
            }
        } finally { store.save(original) }
    }
}
