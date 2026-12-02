package com.singalong.core

import kotlin.test.*

class PlaybackHistoryTest {
    private val song = Song("song", "Title", "Artist", "asset:///demo.wav")

    @Test fun repeatedPlayingAndResumeStayInOneSessionAndFinishOnlyOnce() {
        var ids = 0
        val tracker = PlaybackHistoryTracker { "session-${++ids}" }
        val first = tracker.playing(song, 1000)!!
        assertNull(tracker.playing(song, 2000))
        assertNull(tracker.playing(song, 3000))
        val ended = tracker.finish(PlaybackOutcome.COMPLETED, 4000, 32000)!!
        assertEquals(first.id, ended.id)
        assertEquals(PlaybackOutcome.COMPLETED, ended.outcome)
        assertEquals(32000L, ended.positionMs)
        assertNull(tracker.finish(PlaybackOutcome.COMPLETED, 5000, 32000))
        assertNotEquals(first.id, tracker.playing(song, 6000)!!.id)
    }

    @Test fun clockChangesAndRestartRecoveryPreserveFinishedRecords() {
        val tracker = PlaybackHistoryTracker { "id" }
        val active = tracker.playing(song, 2000)!!
        val stopped = tracker.finish(PlaybackOutcome.STOPPED, 1000, -1)!!
        assertEquals(2000L, stopped.finishedAtMs)
        assertEquals(0L, stopped.positionMs)
        val recovered = listOf(active, stopped).interruptUnfinished(1000)
        assertEquals(PlaybackOutcome.INTERRUPTED, recovered.first().outcome)
        assertEquals(2000L, recovered.first().finishedAtMs)
        assertEquals(stopped, recovered.last())
    }

    @Test fun invalidRecordsAndDanglingReferencesAreRejected() {
        assertFailsWith<IllegalArgumentException> { PlaybackRecord("id", null, "Title", "Artist", 1, 2) }
        assertFailsWith<IllegalArgumentException> { PlaybackRecord("id", null, "Title", "Artist", 2, 1, outcome = PlaybackOutcome.ERROR) }
        val entry = PlaybackRecord("id", "missing", "Title", "Artist", 1)
        assertFailsWith<IllegalArgumentException> { Library(history = listOf(entry)).validate() }
        assertFailsWith<IllegalArgumentException> { Library(listOf(song), history = listOf(entry.copy(songId = song.id), entry.copy(songId = song.id))).validate() }
    }
}
