package com.singalong.app

import com.singalong.app.data.LibraryBackupCodec
import com.singalong.app.data.reviewFolder
import com.singalong.core.FolderTrack
import com.singalong.core.Library
import com.singalong.core.PlaybackOutcome
import com.singalong.core.PlaybackRecord
import com.singalong.core.Playlist
import com.singalong.core.PlaylistItem
import com.singalong.core.QueueEntry
import com.singalong.core.Song
import com.singalong.core.SongFolder
import com.singalong.core.SongSearchRequest
import org.junit.Assert.*
import org.junit.Test

class LibraryWorkflowTest {
    @Test fun renumberingKeepsPlaylistQueueAndHistoryAndCanBeBackedUp() = StoreFixture().use { fixture ->
        val first = Song("first", "First", "Singer", "asset:///first_light.mid", favorite = true, code = "00001")
        val second = Song("second", "Second", "Singer", "asset:///first_light.wav", code = "00002")
        val playlist = Playlist("set", "Weekend", listOf(PlaylistItem("i1", second.id), PlaylistItem("i2", first.id)))
        val library = Library(songs = listOf(first, second), queue = listOf(QueueEntry("q", first.id)), playlists = listOf(playlist),
            history = listOf(PlaybackRecord("h", first.id, first.title, first.artist, 1L, 2L, 1L, PlaybackOutcome.COMPLETED)))
        fixture.store.save(library)
        val swapped = library.copy(songs = listOf(first.copy(code = second.code), second.copy(code = first.code)))
        fixture.store.save(swapped)
        val loaded = fixture.newStore().read()
        assertEquals(swapped, loaded)
        assertEquals(first.id, fixture.store.searchSongs(SongSearchRequest("2")).items.single().id)
        assertEquals(swapped, LibraryBackupCodec.decode(LibraryBackupCodec.encode(loaded)))
        assertThrows(IllegalArgumentException::class.java) {
            fixture.store.save(swapped.copy(songs = listOf(first, second.copy(code = first.code))))
        }
        assertEquals(swapped, fixture.newStore().read())
    }

    @Test fun rescanReviewsDuplicatesAndRecoversMissingSongByHashAcrossRemount() = StoreFixture().use { fixture ->
        val folder = SongFolder("root", "Songs", "content://docs/tree/old")
        val found = Song("original", "A song", "Artist", "content://docs/tree/old/document/a",
            folderTrack = FolderTrack(folder.id, "/a.mid", "a".repeat(64)))
        val duplicate = found.copy(id = "copy", uri = "content://docs/tree/old/document/b",
            folderTrack = found.folderTrack!!.copy(path = "/b.mid"))
        val first = reviewFolder(Library(), folder, listOf(duplicate, found), 0)
        assertEquals(1, first.review.added)
        assertEquals(1, first.review.duplicates)
        val imported = first.apply(Library()).songs.single()
        assertEquals(found.id, imported.id)
        val saved = Library(listOf(imported.copy(favorite = true, lyricOffsetMs = 750)), listOf(QueueEntry("q", imported.id)),
            playlists = listOf(Playlist("set", "My set", listOf(PlaylistItem("p", imported.id)))), folders = listOf(folder))
        fixture.store.save(saved)
        val missingPlan = reviewFolder(saved, folder, emptyList(), 0)
        assertEquals(listOf(found.title), missingPlan.review.missingTitles)
        assertEquals(saved, fixture.newStore().read()) // Review can be cancelled without touching the library.
        fixture.store.save(missingPlan.apply(saved))
        val missing = fixture.newStore().read()
        assertTrue(missing.songs.single().folderTrack!!.missing)
        assertTrue(fixture.store.searchSongs(SongSearchRequest()).items.single().missing)

        val remount = folder.copy(treeUri = "content://docs/tree/new")
        val moved = found.copy(id = "fresh", uri = "content://docs/tree/new/document/renamed",
            folderTrack = found.folderTrack!!.copy(path = "/renamed.mid"))
        val reconnect = reviewFolder(missing, remount, listOf(moved), 0)
        assertEquals(1, reconnect.review.updated)
        assertEquals(0, reconnect.review.missing)
        fixture.store.save(reconnect.apply(missing))
        val restored = fixture.newStore().read()
        val song = restored.songs.single()
        assertEquals(imported.id, song.id)
        assertEquals(imported.code, song.code)
        assertEquals(moved.uri, song.uri)
        assertTrue(song.favorite)
        assertEquals(750, song.lyricOffsetMs)
        assertFalse(song.folderTrack!!.missing)
        assertEquals(saved.playlists, restored.playlists)
        assertEquals(saved.queue, restored.queue)
        assertEquals(listOf(remount), restored.folders)
    }
}
