package com.singalong.core

import kotlin.test.*

class SongCatalogTest {
    private fun song(id: String) = Song(id, "Title $id", "Artist", "content://$id")
    @Test fun indexedSnapshotPreservesOrderAndIsSharedAcrossStateChanges() {
        val source = mutableListOf(song("b"), song("a"))
        val catalog = SongCatalog.of(source)
        val library = Library(catalog)
        source.clear()
        assertEquals(listOf("b", "a"), catalog.map { it.id })
        assertEquals("a", catalog.findSong("a")!!.id)
        assertNull(catalog.findSong("missing")); assertNull(catalog.findSong(null))
        assertSame(catalog, SongCatalog.of(catalog))
        assertSame(catalog, library.copy(queue = listOf(QueueEntry("q", "a"))).songs)
        library.copy(queue = listOf(QueueEntry("q", "a"))).validate()
    }
    @Test fun nestedLyricsCannotBeMutatedThroughRetainedInputCollections() {
        val spans = mutableListOf(LyricSpan(0, "Go"))
        val lines = mutableListOf(LyricLine(0, "Go", spans))
        val catalog = SongCatalog.of(listOf(song("a").copy(embeddedLyrics = Lyrics(lines))))
        spans.clear(); lines.clear()
        assertEquals("Go", catalog.single().embeddedLyrics.lines.single().spans.single().text)
        val empty = mutableListOf<LyricLine>()
        val emptySnapshot = SongCatalog.of(listOf(song("b").copy(embeddedLyrics = Lyrics(empty))))
        empty += LyricLine(0, "Injected")
        assertTrue(emptySnapshot.single().embeddedLyrics.lines.isEmpty())
    }
    @Test fun duplicatesAndMissingStateReferencesRemainRejected() {
        assertFailsWith<IllegalArgumentException> { SongCatalog.of(listOf(song("a"), song("a"))) }
        val library = Library(SongCatalog.of(listOf(song("a"))))
        assertFailsWith<IllegalArgumentException> { library.copy(queue = listOf(QueueEntry("q", "missing"))).validate() }
        assertFailsWith<IllegalArgumentException> { library.copy(currentSongId = "missing").validate() }
    }
    @Test fun ordinaryListsKeepValidationAndLookupCompatibility() {
        val songs = listOf(song("a"), song("b"))
        assertEquals(songs.last(), songs.findSong("b"))
        assertEquals(songs, SongCatalog.of(songs))
        assertEquals(SongCatalog.of(songs), songs)
        assertFailsWith<IllegalArgumentException> { Library(listOf(song("a"), song("a"))).validate() }
    }
}
