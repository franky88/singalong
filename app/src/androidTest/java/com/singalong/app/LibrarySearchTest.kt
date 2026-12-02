package com.singalong.app

import android.database.sqlite.SQLiteDatabase
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.SystemClock
import com.singalong.app.remote.RoomServer
import com.singalong.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class LibrarySearchTest {
    @Test fun unicodeWordsFavoritesAndSqlCharactersMatchLiterally(): Unit = StoreFixture().use { fixture ->
        val songs = listOf(
            Song("unicode", "ÑANDÚ 音 %_\\'", "BJÖRK", "content://private/1", favorite = true,
                embeddedLyrics = Lyrics(listOf(LyricLine(0, "Private lyrics")))),
            Song("plain", "Another song", "Björk", "content://private/2", lyrics = "[00:00]Private LRC"),
        )
        fixture.store.save(Library(songs))
        fun ids(text: String, favorites: Boolean = false) = fixture.store.searchSongs(SongSearchRequest(text, favorites)).items.map { it.id }
        assertEquals(listOf("unicode"), ids("  ñandú   björk 音 "))
        assertEquals(listOf("unicode"), ids("%_\\'"))
        assertTrue(ids("' OR 1=1 --").isEmpty())
        assertEquals(listOf("unicode", "plain"), ids("BJÖRK"))
        assertEquals(listOf("unicode"), ids("björk", true))
        val items = fixture.store.searchSongs(SongSearchRequest()).items
        assertTrue(items[0].hasLyrics); assertFalse(items[0].hasLrc); assertTrue(items[1].hasLrc)
        assertThrows(OperationCanceledException::class.java) {
            fixture.store.searchSongs(SongSearchRequest(), CancellationSignal().apply { cancel() })
        }
    }

    @Test fun pagesPreserveOrderAndRejectChangedCatalogButAllowQueueUpdates() = StoreFixture().use { fixture ->
        val songs = (0 until 123).map { Song("song-$it", "Song $it", "Artist", "content://fixture/$it") }
        val library = Library(songs)
        fixture.store.save(library)
        val first = fixture.store.searchSongs(SongSearchRequest())
        assertEquals(50, first.items.size); assertEquals(50, first.nextOffset)
        fixture.store.save(library.copy(queue = listOf(QueueEntry("queue", "song-0"))))
        val second = fixture.store.searchSongs(SongSearchRequest(offset = first.nextOffset!!, revision = first.revision))
        val third = fixture.store.searchSongs(SongSearchRequest(offset = second.nextOffset!!, revision = second.revision))
        assertEquals(23, third.items.size); assertNull(third.nextOffset)
        assertEquals(songs.map { it.id }, (first.items + second.items + third.items).map { it.id })
        fixture.store.save(library.copy(songs = songs.map { if (it.id == "song-51") it.copy(favorite = true) else it }))
        assertThrows(CatalogChangedException::class.java) {
            fixture.store.searchSongs(SongSearchRequest(offset = 50, revision = first.revision))
        }
        assertEquals("song-51", fixture.store.searchSongs(SongSearchRequest(favoritesOnly = true)).items.single().id)
    }

    @Test fun schemasOneThroughEightKeepOldDataAndDefaultMediaSettings() {
        for (version in 1..8) StoreFixture().use { fixture ->
            seedOldDatabase(fixture, version)
            SQLiteDatabase.openDatabase(fixture.database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("UPDATE songs SET title=?,artist=?", arrayOf<Any>("ÉTOILE 音", "Björk"))
                if (version >= 3) {
                    db.execSQL("UPDATE queue_entries SET singer='Alex'")
                    db.execSQL("UPDATE library_state SET current_singer='Alex'")
                    db.execSQL("INSERT INTO reservation_receipts VALUES('request','old-song','Alex','old-queue',1234)")
                }
                if (version >= 4) db.execSQL("UPDATE songs SET search_title='étoile 音',search_artist='björk'")
                if (version >= 5) db.execSQL("UPDATE songs SET song_code='12345'")
                if (version >= 6) db.execSQL("UPDATE library_state SET stage_settings=?", arrayOf<Any>("""{"outline":true}"""))
                if (version >= 7) db.execSQL("UPDATE songs SET melody_channel=4,melody_muted=1")
            }
            val library = fixture.store.read()
            assertEquals("old-song", library.currentSongId); assertTrue(library.songs.single().favorite)
            assertEquals("old-queue", library.queue.single().id)
            if (version >= 2) assertEquals("old-session", library.history.single().id)
            if (version >= 3) { assertEquals("Alex", library.currentSinger); assertEquals("Alex", library.queue.single().singer) }
            assertEquals(if (version >= 5) "12345" else "00001", library.songs.single().code)
            assertEquals(com.singalong.core.StageSettings(outline = version >= 6), library.stageSettings)
            assertEquals(if (version >= 7) com.singalong.core.MelodySettings(4, true) else com.singalong.core.MelodySettings(),
                library.songs.single().melody)
            assertEquals(com.singalong.core.EqualizerSettings(), library.equalizer)
            assertEquals("old-song", fixture.store.searchSongs(SongSearchRequest("étoile BJÖRK 音")).items.single().id)
            fixture.sql { db ->
                assertEquals(9, db.version)
                assertEquals(5L, db.rawQuery("SELECT revision FROM library_state", null).use { it.moveToFirst(); it.getLong(0) })
                assertTrue(db.isDatabaseIntegrityOk)
                assertFalse(db.rawQuery("PRAGMA foreign_key_check", null).use { it.moveToFirst() })
                if (version >= 3) assertEquals(1L, fixture.count("reservation_receipts"))
            }
        }
    }

    @Test fun fiftyThousandRowCatalogReturnsBoundedPagesAndReportsQueryBudgets() = StoreFixture().use { fixture ->
        fixture.store.save(Library())
        fixture.sql { db ->
            db.beginTransaction()
            try {
                db.compileStatement("INSERT INTO songs(id,position,title,artist,uri,lrc,favorite,demo,format,lyric_offset_ms,midi_transpose,midi_tempo_percent,search_title,search_artist) VALUES(?,?,?,?,?,'',?,0,'AUDIO',0,0,100,?,?)").use { statement ->
                    repeat(50_000) { index ->
                        val title = "Synthetic song $index"; val artist = "Artist ${index % 100}"
                        statement.bindString(1, "s$index"); statement.bindLong(2, index.toLong())
                        statement.bindString(3, title); statement.bindString(4, artist); statement.bindString(5, "content://fixture/$index")
                        statement.bindLong(6, if (index % 10 == 0) 1 else 0)
                        statement.bindString(7, title.lowercase()); statement.bindString(8, artist.lowercase()); statement.executeInsert()
                    }
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        val requests = listOf(SongSearchRequest(), SongSearchRequest("song 49999"), SongSearchRequest("missing-title"),
            SongSearchRequest("synthetic artist 99"), SongSearchRequest(favoritesOnly = true))
        val samples = mutableListOf<Long>()
        repeat(3) { for (request in requests) {
            val started = SystemClock.elapsedRealtime()
            val page = fixture.store.searchSongs(request)
            samples += SystemClock.elapsedRealtime() - started
            assertTrue(page.items.size <= SEARCH_PAGE_SIZE)
            if (request.query == "song 49999") assertEquals("s49999", page.items.single().id)
            if (request.query == "missing-title") assertTrue(page.items.isEmpty())
        } }
        val p95 = samples.sorted()[(samples.size * .95).toInt().coerceAtMost(samples.lastIndex)]
        println("Search benchmark rows=50000 samples=${samples.size} p95Ms=$p95 maxMs=${samples.maxOrNull()}")
        assertTrue("Bounded query smoke budget exceeded: $samples", samples.all { it < 1500 })
    }

    @Test fun roomSearchPagesUseDatabaseAndNeverExposePrivateSongFields() = StoreFixture().use { fixture ->
        val songs = (0 until 61).map { Song("r$it", "Remote $it", "Artist", "content://private/$it", "[00:00]Private lyrics") }
        val library = Library(songs); fixture.store.save(library)
        val server = RoomServer(fixture.context, "127.0.0.1", 0, UUID.randomUUID().toString(), {},
            { fixture.store.searchSongs(it) }, { request -> ReservationReceipt(request, "entry", 1000) })
        try {
            server.publish(library, false, 0); server.start(5000, true)
            val port = server.listeningPort
            assertEquals(401, roomRequest(port, "/v1/songs").status)
            val cookie = roomRequest(port, "/v1/pair", JSONObject().put("code", server.access.code).put("singer", "Alex"))
                .headers.getValue("set-cookie").substringBefore(';')
            val first = roomRequest(port, "/v1/songs", cookie = cookie)
            assertEquals(200, first.status); assertFalse(first.body.contains("content://")); assertFalse(first.body.contains("Private lyrics"))
            val revision = first.json().getLong("revision")
            assertEquals(50, first.json().getJSONArray("songs").length())
            val last = roomRequest(port, "/v1/songs?offset=50&revision=$revision", cookie = cookie).json()
            assertEquals(11, last.getJSONArray("songs").length()); assertTrue(last.isNull("nextOffset"))
            assertEquals(400, roomRequest(port, "/v1/songs?offset=-1", cookie = cookie).status)
            assertEquals(400, roomRequest(port, "/v1/songs?offset=50", cookie = cookie).status)
            fixture.store.save(library.copy(songs = songs.drop(1)))
            assertEquals(409, roomRequest(port, "/v1/songs?offset=50&revision=$revision", cookie = cookie).status)
        } finally { server.closeRoom() }
    }
}
