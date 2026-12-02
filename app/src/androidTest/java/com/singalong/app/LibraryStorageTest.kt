package com.singalong.app

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LibraryStorageTest {
    private val emptyLegacy = """{"version":3,"songs":[],"queue":[],"currentSongId":""}"""
    private val oldLibrary = """{"version":2,"songs":[{"id":"old","title":"Old","artist":"Singer","uri":"content://fixture/old.mp3","favorite":true}],"queue":[{"id":"q","songId":"old"}],"currentSongId":"old"}"""

    @Test fun realSqliteFullRollsBackAndTheSameStoreCanRetryAfterCapacityReturns() = StoreFixture().use { fixture ->
        val before = fixture.store.read()
        var pageLimit = fixture.sql { db -> db.rawQuery("PRAGMA page_count", null).use { it.moveToFirst(); it.getLong(0) } } + 2
        val limited = com.singalong.app.data.LibraryStore(fixture.context, fixture.name, fixture.legacy) { db ->
            db.rawQuery("PRAGMA max_page_count=$pageLimit", null).use { it.moveToFirst(); assertEquals(pageLimit, it.getLong(0)) }
        }
        assertEquals(before, limited.read())
        val huge = Song("full-fixture", "Long title ".repeat(30_000), "Test", "content://fixture/full")
        val changed = before.copy(songs = before.songs.map { it.copy(favorite = true) } + huge,
            queue = before.queue + QueueEntry("full-queue", huge.id), currentSongId = huge.id)
        assertThrows(android.database.sqlite.SQLiteFullException::class.java) { limited.save(changed) }
        assertEquals(before, fixture.newStore().read())
        pageLimit += 1000
        limited.save(changed)
        assertEquals(changed, fixture.newStore().read())
        fixture.sql { assertTrue(it.isDatabaseIntegrityOk) }
    }

    @Test fun stateOnlySnapshotsNeverTouchSongOrLyricTablesAndMutableInputsAreFrozen() = StoreFixture().use { fixture ->
        val spans = mutableListOf(LyricSpan(0, "Original"))
        val lines = mutableListOf(LyricLine(0, "Original", spans))
        val songs = mutableListOf(Song("stable", "Stable", "Singer", "content://fixture/stable", embeddedLyrics = Lyrics(lines)))
        fixture.store.save(Library(songs))
        songs.clear(); spans.clear(); lines.clear()
        val stable = fixture.store.read()
        assertEquals("Original", stable.songs.single().embeddedLyrics.lines.single().spans.single().text)
        fixture.sql { db ->
            listOf("INSERT", "UPDATE", "DELETE").forEach { action ->
                listOf("songs", "lyric_lines", "lyric_spans").forEach { table ->
                    db.execSQL("CREATE TRIGGER forbid_${action}_$table BEFORE $action ON $table BEGIN SELECT RAISE(ABORT, 'state write touched catalog'); END")
                }
            }
        }
        val changed = stable.copy(queue = listOf(QueueEntry("state-queue", "stable")), currentSongId = "stable")
        fixture.store.save(changed)
        fixture.store.save(changed.copy(history = listOf(PlaybackRecord("state-history", "stable", "Stable", "Singer", 1))))
        assertEquals("state-history", fixture.newStore().read().history.single().id)
    }

    @Test fun failedMigrationRollsBackAndRetriesWithoutChangingSource() = StoreFixture().use { fixture ->
        fixture.legacy.writeText(oldLibrary)
        fixture.sql { it.execSQL("CREATE TRIGGER reject_migration BEFORE INSERT ON library_state BEGIN SELECT RAISE(ABORT, 'injected migration failure'); END") }
        assertThrows(SQLiteConstraintException::class.java) { fixture.store.read() }
        listOf("songs", "lyric_lines", "lyric_spans", "queue_entries", "library_state").forEach {
            assertEquals("No partial $it", 0L, fixture.count(it))
        }
        assertEquals(oldLibrary, fixture.legacy.readText())
        fixture.sql { it.execSQL("DROP TRIGGER reject_migration") }
        val recovered = fixture.store.read()
        assertEquals("old", recovered.currentSongId)
        assertEquals("q", recovered.queue.single().id)
        assertTrue(recovered.songs.single().favorite)
        assertEquals(recovered, fixture.newStore().read())
    }

    @Test fun failedSaveRollsBackSongsQueueAndSelectionThenSameStoreCanRetry() = StoreFixture().use { fixture ->
        val before = fixture.store.read()
        val changed = before.copy(songs = before.songs.map { it.copy(favorite = true, midiTranspose = 4) },
            queue = listOf(QueueEntry("queued", before.songs.last().id)), currentSongId = before.songs.last().id,
            soundFont = SoundFont("New bank", "/private/new.sf2", 4))
        fixture.sql { it.execSQL("CREATE TRIGGER reject_save BEFORE UPDATE ON library_state BEGIN SELECT RAISE(ABORT, 'injected save failure'); END") }
        assertThrows(SQLiteConstraintException::class.java) { fixture.store.save(changed) }
        assertEquals(before, fixture.newStore().read())
        fixture.sql { it.execSQL("DROP TRIGGER reject_save") }
        fixture.store.save(changed)
        assertEquals(changed, fixture.newStore().read())
    }

    @Test fun malformedAndFutureJsonRemainUntouchedAndCanBeRepaired() {
        listOf("{partial", """{"version":99,"songs":[],"queue":[]}""").forEach { source ->
            StoreFixture().use { fixture ->
                fixture.legacy.writeText(source)
                assertThrows(Exception::class.java) { fixture.store.read() }
                assertEquals(source, fixture.legacy.readText())
                assertEquals(0L, fixture.count("library_state"))
                assertEquals(0L, fixture.count("songs"))
                fixture.legacy.writeText(emptyLegacy)
                assertEquals(Library(), fixture.store.read())
                fixture.legacy.writeText(source)
                assertEquals(Library(), fixture.newStore().read())
            }
        }
    }

    @Test fun interruptedAtomicJsonUsesCommittedBackupWithoutTouchingEitherFile() = StoreFixture().use { fixture ->
        fixture.legacy.writeText("partial base")
        val backup = File(fixture.legacy.path + ".bak").apply { writeText(oldLibrary) }
        val pending = File(fixture.legacy.path + ".new").apply { writeText("partial pending") }
        val recovered = fixture.store.read()
        assertEquals("old", recovered.currentSongId)
        assertTrue(recovered.songs.single().favorite)
        assertEquals("partial base", fixture.legacy.readText())
        assertEquals(oldLibrary, backup.readText())
        assertEquals("partial pending", pending.readText())
    }

    @Test fun corruptOrNewerDatabaseIsPreservedWithoutFallingBackToOldJson() {
        StoreFixture().use { fixture ->
            fixture.legacy.writeText(oldLibrary)
            fixture.database.parentFile!!.mkdirs()
            val damaged = "This is a damaged database fixture.\n".repeat(200).toByteArray()
            fixture.database.writeBytes(damaged)
            assertThrows(SQLiteException::class.java) { fixture.store.read() }
            assertArrayEquals(damaged, fixture.database.readBytes())
            assertEquals(oldLibrary, fixture.legacy.readText())
        }
        StoreFixture().use { fixture ->
            fixture.legacy.writeText(oldLibrary)
            val before = fixture.store.read()
            fixture.sql { it.version = 99 }
            assertThrows(SQLiteException::class.java) { fixture.newStore().read() }
            SQLiteDatabase.openDatabase(fixture.database.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                assertEquals(99, db.version)
                assertEquals(before.songs.size.toLong(), db.rawQuery("SELECT count(*) FROM songs", null).use { it.moveToFirst(); it.getLong(0) })
            }
            assertEquals(oldLibrary, fixture.legacy.readText())
        }
    }

    @Test fun twoThousandSongLibraryRoundTripsAndSingleFavoriteDoesNotRewriteLyrics() = StoreFixture().use { fixture ->
        val lines = Lyrics(listOf(LyricLine(1000, "Hello world", listOf(LyricSpan(1000, "Hello "), LyricSpan(1500, "world")))))
        val songs = (0 until 2000).map { Song("s$it", "Song $it", "Artist ${it % 20}", "content://fixture/$it.kar",
            format = SongFormat.MIDI, embeddedLyrics = lines, lyricEncoding = "UTF-8") }
        val library = Library(songs, listOf(QueueEntry("r1", "s1999"), QueueEntry("r2", "s0"), QueueEntry("r3", "s1999")), "s1999")
        val started = SystemClock.elapsedRealtime()
        fixture.store.save(library)
        assertEquals(library, fixture.newStore().read())
        val importedMs = SystemClock.elapsedRealtime() - started
        fixture.sql {
            it.execSQL("CREATE TABLE update_audit (song_id TEXT)")
            it.execSQL("CREATE TRIGGER audit_song AFTER UPDATE ON songs BEGIN INSERT INTO update_audit VALUES (NEW.id); END")
            it.execSQL("CREATE TRIGGER protect_lyrics BEFORE DELETE ON lyric_lines BEGIN SELECT RAISE(ABORT, 'unchanged lyrics rewritten'); END")
        }
        val changed = library.copy(songs = songs.map { if (it.id == "s1000") it.copy(favorite = true) else it })
        val updateStarted = SystemClock.elapsedRealtime()
        fixture.store.save(changed)
        val updateMs = SystemClock.elapsedRealtime() - updateStarted
        assertEquals(changed, fixture.newStore().read())
        assertEquals(1L, fixture.count("update_audit"))
        fixture.sql { db ->
            db.rawQuery("SELECT song_id FROM update_audit", null).use { it.moveToFirst(); assertEquals("s1000", it.getString(0)) }
            assertFalse(db.rawQuery("PRAGMA foreign_key_check", null).use { it.moveToFirst() })
            assertTrue(db.isDatabaseIntegrityOk)
        }
        println("SQLite fixture songs=2000 insertAndReadMs=$importedMs singleFavoriteMs=$updateMs")
    }

    @Test fun orderingDeletionForeignKeysAndAnotherWriterRevisionRemainConsistent() = StoreFixture().use { fixture ->
        val embedded = Lyrics(listOf(LyricLine(0, "Hi", listOf(LyricSpan(0, "Hi")))))
        val a = Song("a", "A", "Artist", "content://a", embeddedLyrics = embedded)
        val b = a.copy(id = "b", title = "B", uri = "content://b")
        val original = Library(listOf(b, a), listOf(QueueEntry("r2", "a"), QueueEntry("r1", "b"), QueueEntry("r3", "a")), "b")
        fixture.store.save(original)
        val otherWriter = fixture.newStore()
        otherWriter.save(original.copy(songs = listOf(a.copy(favorite = true), b), queue = original.queue.reversed()))
        // Original store's cache is stale. Saving its original snapshot must still restore all fields/order.
        fixture.store.save(original)
        assertEquals(original, fixture.newStore().read())
        val remaining = original.copy(songs = listOf(a), queue = original.queue.filter { it.songId == "a" }, currentSongId = "a")
        fixture.store.save(remaining)
        assertEquals(remaining, fixture.newStore().read())
        assertEquals(1L, fixture.count("lyric_lines")); assertEquals(1L, fixture.count("lyric_spans"))
        assertThrows(IllegalArgumentException::class.java) { fixture.store.save(remaining.copy(queue = listOf(QueueEntry("bad", "missing")))) }
        assertThrows(IllegalArgumentException::class.java) { fixture.store.save(remaining.copy(songs = listOf(a, a))) }
        fixture.sql { db ->
            assertThrows(SQLiteConstraintException::class.java) { db.execSQL("INSERT INTO queue_entries(id,song_id,position) VALUES ('bad','missing',0)") }
            assertFalse(db.rawQuery("PRAGMA foreign_key_check", null).use { it.moveToFirst() })
            assertEquals("wal", db.rawQuery("PRAGMA journal_mode", null).use { it.moveToFirst(); it.getString(0) })
        }
        assertEquals(remaining, fixture.newStore().read())
    }
}
