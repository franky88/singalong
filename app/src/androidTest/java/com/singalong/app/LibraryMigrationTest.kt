package com.singalong.app

import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Test

class LibraryMigrationTest {
    @Test fun versionOnePreservesFavoritesQueueAndSelectionAndAddsMidiDemoOnce() = StoreFixture().use { fixture ->
        val source = """{"version":1,"songs":[{"id":"legacy","title":"Old favourite","artist":"Singer","uri":"content://fixture/song.mp3","favorite":true}],"queue":[{"id":"reservation","songId":"legacy"}],"currentSongId":"legacy"}"""
        fixture.legacy.writeText(source)
        val upgraded = fixture.store.read()
        assertTrue(upgraded.songs.first { it.id == "legacy" }.favorite)
        assertEquals(SongFormat.AUDIO, upgraded.songs.first { it.id == "legacy" }.format)
        assertEquals("reservation", upgraded.queue.single().id)
        assertEquals("legacy", upgraded.currentSongId)
        assertEquals(1, upgraded.songs.count { it.id == "demo-midi-first-light" })
        assertTrue(upgraded.songs.first { it.id == "demo-midi-first-light" }.embeddedLyrics.lines.isNotEmpty())
        assertEquals(upgraded, fixture.newStore().read())
        assertEquals(source, fixture.legacy.readText())
    }

    @Test fun versionTwoDefaultsAndSettingsRoundTrip() = StoreFixture().use { fixture ->
        val source = """{"version":2,"songs":[{"id":"legacy-midi","title":"Old MIDI","artist":"Singer","uri":"content://fixture/song.kar","format":"MIDI","lyrics":"[00:00]My LRC","favorite":true}],"queue":[{"id":"r2","songId":"legacy-midi"}],"currentSongId":"legacy-midi"}"""
        fixture.legacy.writeText(source)
        val upgraded = fixture.store.read()
        val song = upgraded.songs.single()
        assertEquals(0, song.midiTranspose); assertEquals(100, song.midiTempoPercent); assertEquals(0, song.lyricOffsetMs)
        assertEquals("My LRC", song.resolvedLyrics().lines.single().text)
        val saved = upgraded.copy(songs = listOf(song.copy(midiTranspose = -5, midiTempoPercent = 125, lyricOffsetMs = 350)))
        fixture.store.save(saved)
        assertEquals(saved, fixture.newStore().read())
        assertEquals("r2", fixture.newStore().read().queue.single().id)
        assertEquals(source, fixture.legacy.readText())
    }

    @Test fun versionThreePreservesAllFieldsAndDatabaseBecomesAuthoritative() = StoreFixture().use { fixture ->
        val source = """{"version":3,"songs":[{"id":"midi","title":"你好 café","artist":"Artist","uri":"content://fixture/42","lyrics":"[00:01]Override","favorite":true,"demo":false,"format":"MIDI","lyricOffsetMs":-250,"midiTranspose":7,"midiTempoPercent":85,"lyricEncoding":"Windows-1252","embeddedLyrics":{"title":"Embedded title","artist":"Embedded artist","lines":[{"startMs":1000,"text":"Hello world","spans":[{"startMs":1000,"text":"Hello "},{"startMs":1500,"text":"world"}]},{"startMs":2000,"text":"Next","spans":[]}]}},{"id":"audio","title":"Audio","artist":"Singer","uri":"content://fixture/99","lyrics":"[00:00]Audio line","favorite":false,"demo":true,"format":"AUDIO","lyricOffsetMs":200,"midiTranspose":0,"midiTempoPercent":100}],"queue":[{"id":"q2","songId":"midi"},{"id":"q1","songId":"audio"},{"id":"q3","songId":"midi"}],"currentSongId":"midi","soundFont":{"name":"My SF2","path":"/private/font.sf2","presets":128}}"""
        fixture.legacy.writeText(source)
        val expected = Library(listOf(
            Song("midi", "你好 café", "Artist", "content://fixture/42", "[00:01]Override", true, false, SongFormat.MIDI,
                Lyrics(listOf(LyricLine(1000, "Hello world", listOf(LyricSpan(1000, "Hello "), LyricSpan(1500, "world"))),
                    LyricLine(2000, "Next")), "Embedded title", "Embedded artist"), "Windows-1252", -250, 7, 85, code = "00001"),
            Song("audio", "Audio", "Singer", "content://fixture/99", "[00:00]Audio line", demo = true, lyricOffsetMs = 200, code = "00002")),
            listOf(QueueEntry("q2", "midi"), QueueEntry("q1", "audio"), QueueEntry("q3", "midi")),
            "midi", SoundFont("My SF2", "/private/font.sf2", 128))
        assertEquals(expected, fixture.store.read())
        assertEquals(expected, fixture.newStore().read())
        assertEquals(2L, fixture.count("lyric_lines"))
        assertEquals(2L, fixture.count("lyric_spans"))
        assertEquals(source, fixture.legacy.readText())
        val changed = expected.copy(queue = expected.queue.reversed(), currentSongId = "audio")
        fixture.store.save(changed)
        fixture.legacy.writeText("old file is now irrelevant")
        assertEquals(changed, fixture.newStore().read())
    }
}
