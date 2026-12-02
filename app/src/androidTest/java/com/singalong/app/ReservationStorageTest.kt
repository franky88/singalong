package com.singalong.app

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteConstraintException
import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Test

/** Genuine old DDL, rather than relabeling a current database. */
internal fun seedOldDatabase(fixture: StoreFixture, version: Int) {
    fixture.database.parentFile!!.mkdirs()
    SQLiteDatabase.openOrCreateDatabase(fixture.database, null).use { db ->
        for (v in 1..version) fixture.context.assets.open("schema/library-$v.sql").bufferedReader().use { it.readText() }
            .split(';').map(String::trim).filter(String::isNotEmpty).forEach(db::execSQL)
        db.execSQL("INSERT INTO songs(id,position,title,artist,uri,lrc,favorite,demo,format,lyric_offset_ms,midi_transpose,midi_tempo_percent) VALUES('old-song',0,'Old song','Artist','asset:///first_light.wav','',1,0,'AUDIO',0,0,100)")
        db.execSQL("INSERT INTO queue_entries(id,song_id,position) VALUES('old-queue','old-song',0)")
        db.execSQL("INSERT INTO library_state(id,current_song_id,font_name,font_path,font_presets,revision) VALUES(1,'old-song','Basic','',1,5)")
        if (version >= 2) db.execSQL("INSERT INTO play_history VALUES('old-session',0,'old-song','Old title','Artist',1000,2000,500,'STOPPED')")
        db.version = version
    }
}

class ReservationStorageTest {
    @Test fun schemaTwoUpgradePreservesQueueHistoryAndAddsSingers(): Unit = StoreFixture().use { fixture ->
        seedOldDatabase(fixture, 2)
        val old = fixture.store.read()
        assertEquals("old-queue", old.queue.single().id); assertEquals("", old.queue.single().singer)
        assertEquals("old-session", old.history.single().id); assertTrue(old.songs.single().favorite)
        val named = old.copy(queue = old.queue.map { it.copy(singer = "Taylor") }, currentSinger = "Ari")
        fixture.store.save(named)
        assertEquals(named, fixture.newStore().read()); fixture.sql { assertEquals(9, it.version) }
    }

    @Test fun durableReceiptsSurviveQueueRemovalRestartAndRejectPayloadReuse(): Unit = StoreFixture().use { fixture ->
        val old = fixture.store.read(); val now = System.currentTimeMillis()
        val request = ReservationRequest("a".repeat(32), old.songs[0].id, "Alex")
        val receipt = ReservationReceipt(request, "remote-entry", now)
        val queued = old.copy(queue = old.queue + QueueEntry(receipt.entryId, request.songId, request.singer))
        fixture.store.saveReservation(queued, receipt)
        assertEquals(queued, fixture.newStore().read())
        fixture.store.save(old)
        assertEquals(old, fixture.newStore().saveReservation(queued, receipt))
        assertEquals(old, fixture.newStore().read())
        assertEquals(listOf(receipt), fixture.newStore().readReservationReceipts(now))
        assertThrows(IllegalArgumentException::class.java) { fixture.store.saveReservation(queued, receipt.copy(request = request.copy(singer = "Other"))) }
        assertEquals(emptyList<ReservationReceipt>(), fixture.store.readReservationReceipts(now + RECEIPT_RETENTION_MS + 1))
    }

    @Test fun failedReservationRollsBackReceiptAndQueueTogether(): Unit = StoreFixture().use { fixture ->
        val old = fixture.store.read()
        val receipt = ReservationReceipt(ReservationRequest("b".repeat(32), old.songs[0].id, "Sam"), "failed-entry", System.currentTimeMillis())
        val queued = old.copy(queue = listOf(QueueEntry(receipt.entryId, receipt.request.songId, "Sam")))
        fixture.sql { it.execSQL("CREATE TRIGGER reject_reservation BEFORE UPDATE ON library_state BEGIN SELECT RAISE(ABORT, 'injected failure'); END") }
        assertThrows(SQLiteConstraintException::class.java) { fixture.store.saveReservation(queued, receipt) }
        assertEquals(old, fixture.newStore().read()); assertTrue(fixture.store.readReservationReceipts().isEmpty())
        fixture.sql { it.execSQL("DROP TRIGGER reject_reservation") }
        fixture.store.saveReservation(queued, receipt)
        assertEquals(queued, fixture.newStore().read()); assertEquals(listOf(receipt), fixture.store.readReservationReceipts())
    }
}
