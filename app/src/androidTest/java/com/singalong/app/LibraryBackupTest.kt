package com.singalong.app

import android.net.Uri
import android.database.sqlite.SQLiteConstraintException
import com.singalong.app.data.LibraryBackup
import com.singalong.app.data.LibraryBackupCodec
import com.singalong.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class LibraryBackupTest {
    private val legacyFont = SoundFont("SingAlong Basic", SoundFont.LEGACY_BASIC_PATH, 1)

    @Test fun portableRoundTripIncludesFilesFontLyricsQueueSettingsAndHistory(): Unit = StoreFixture().use { fixture ->
        val base = fixture.store.read()
        val expected = base.copy(songs = base.songs.map {
            it.copy(favorite = true, midiTranspose = -2, midiTempoPercent = 115, lyricOffsetMs = 150,
                melody = if (it.format == SongFormat.MIDI) MelodySettings(4, muted = true) else MelodySettings())
        },
            queue = listOf(QueueEntry("q1", base.songs[1].id, "Alex"), QueueEntry("q2", base.songs[1].id, "Sam")), currentSongId = base.songs[1].id, currentSinger = "Alex",
            stageSettings = StageSettings(LyricFont.SERIF, LyricSize.LARGE, LyricPalette.HIGH_CONTRAST, LyricPosition.BOTTOM,
                outline = true, countIn = LyricCountIn.FIVE),
            equalizer = EqualizerSettings(-3, 4, -2),
            history = listOf(PlaybackRecord("session", base.songs[0].id, "Historical title", "Artist", 1000, 2000, 500, PlaybackOutcome.STOPPED)))
        val manager = LibraryBackup(fixture.context)
        val archive = manager.export(expected)
        var restored: Library? = null
        try {
            manager.prepare(archive.inputStream()).use { prepared ->
                assertEquals(2, prepared.preview.songs)
                assertEquals(2, prepared.preview.reservations)
                restored = manager.restore(prepared, fixture.store)
            }
            val actual = restored!!
            assertEquals(expected, actual.copy(songs = actual.songs.mapIndexed { index, song -> song.copy(uri = expected.songs[index].uri) },
                soundFont = actual.soundFont.copy(path = expected.soundFont.path)))
            expected.songs.zip(actual.songs).forEach { (old, new) ->
                assertTrue(new.uri.startsWith("file://"))
                assertArrayEquals(fixture.context.assets.open(old.uri.removePrefix("asset:///")).use { it.readBytes() }, File(Uri.parse(new.uri).path!!).readBytes())
            }
            val expectedFont = fixture.context.assets.open(expected.soundFont.path.removePrefix("asset:///")).use(::sha256)
            val restoredFont = File(actual.soundFont.path).inputStream().use(::sha256)
            assertArrayEquals(expectedFont, restoredFont)
            assertEquals(actual, fixture.newStore().read())
            val secondArchive = manager.export(actual)
            try { manager.prepare(secondArchive.inputStream()).use { assertEquals(actual.history, it.library.history) } }
            finally { secondArchive.delete() }
        } finally { archive.delete(); restored?.let { cleanupRestored(fixture, it) } }
    }

    @Test fun validationRejectsCorruptionUnknownVersionPathsAndMissingFilesBeforeCommit(): Unit = StoreFixture().use { fixture ->
        val baseline = fixture.store.read()
        val manager = LibraryBackup(fixture.context)
        val good = manager.export(baseline.copy(soundFont = legacyFont))
        fun rejected(edit: (String, ByteArray) -> ByteArray, extra: String? = null) {
            val bad = File(fixture.context.cacheDir, "${fixture.name}-bad.zip")
            try {
                ZipFile(good).use { zip -> ZipOutputStream(bad.outputStream()).use { out ->
                    zip.entries().toList().forEach { entry ->
                        out.putNextEntry(ZipEntry(entry.name)); out.write(edit(entry.name, zip.getInputStream(entry).use { it.readBytes() })); out.closeEntry()
                    }
                    if (extra != null) { out.putNextEntry(ZipEntry(extra)); out.write(byteArrayOf(1)); out.closeEntry() }
                } }
                assertThrows(Exception::class.java) { manager.prepare(bad.inputStream()).use { } }
                assertEquals(baseline, fixture.newStore().read())
            } finally { bad.delete() }
        }
        try {
            rejected({ name, bytes -> if (name.startsWith("media/")) bytes.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() } else bytes })
            rejected({ name, bytes -> if (name == "library.json") JSONObject(bytes.toString(Charsets.UTF_8)).put("version", 99).toString().toByteArray() else bytes })
            rejected({ name, bytes -> if (name == "library.json") ("{\"nested\":" + "[".repeat(1000) + "0" + "]".repeat(1000) + "}").toByteArray() else bytes })
            rejected({ _, bytes -> bytes }, "../outside.bin")
            rejected({ name, bytes -> if (name == "library.json") JSONObject(bytes.toString(Charsets.UTF_8)).apply {
                getJSONObject("library").getJSONArray("songs").getJSONObject(0).put("uri", "media/99999.bin")
            }.toString().toByteArray() else bytes })
            rejected({ name, bytes -> if (name == "library.json") JSONObject(bytes.toString(Charsets.UTF_8)).apply {
                getJSONArray("files").getJSONObject(0).put("bytes", LibraryBackup.MAX_PAYLOAD_BYTES + 1)
            }.toString().toByteArray() else bytes })
            assertThrows(Exception::class.java) { manager.prepare(byteArrayOf(1,2,3).inputStream()) }
        } finally { good.delete() }
    }

    @Test fun cancelledPreparationAndFailedRestoreLeaveLibraryAndPublishedFilesUnchanged(): Unit = StoreFixture().use { fixture ->
        val baseline = fixture.store.read()
        val manager = LibraryBackup(fixture.context)
        val archive = manager.export(baseline)
        val restoredRoot = File(fixture.context.filesDir, "restored")
        val fontRoot = File(fixture.context.filesDir, "soundfonts")
        try {
            assertThrows(CancellationException::class.java) { manager.prepare(archive.inputStream()) { throw CancellationException("cancelled") } }
            val prepared = manager.prepare(archive.inputStream())
            val staged = prepared.directory
            prepared.close()
            assertFalse(staged.exists())
            assertEquals(baseline, fixture.newStore().read())
            val beforeMedia = restoredRoot.list()?.toSet().orEmpty()
            val beforeFonts = fontRoot.list()?.toSet().orEmpty()
            fixture.sql { it.execSQL("CREATE TRIGGER reject_restore BEFORE UPDATE ON library_state BEGIN SELECT RAISE(ABORT, 'injected restore failure'); END") }
            val retry = manager.prepare(archive.inputStream())
            assertThrows(SQLiteConstraintException::class.java) { manager.restore(retry, fixture.store) }
            assertEquals(baseline, fixture.newStore().read())
            assertEquals(beforeMedia, restoredRoot.list()?.toSet().orEmpty())
            assertEquals(beforeFonts, fontRoot.list()?.toSet().orEmpty())
        } finally { archive.delete() }
    }

    @Test fun manifestCodecPreservesNullMetadataAndRejectsInvalidHistoryOrControls(): Unit = StoreFixture().use { fixture ->
        val baseline = fixture.store.read()
        assertEquals(baseline, LibraryBackupCodec.decode(LibraryBackupCodec.encode(baseline)))
        val bad = LibraryBackupCodec.encode(baseline)
        bad.getJSONArray("songs").getJSONObject(0).put("midiTranspose", 99)
        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode(bad) }
        val badQueue = LibraryBackupCodec.encode(baseline)
        badQueue.getJSONArray("queue").put(JSONObject().put("id", "q").put("songId", "missing"))
        assertThrows(IllegalArgumentException::class.java) { LibraryBackupCodec.decode(badQueue) }
        val unfinished = baseline.copy(history = listOf(PlaybackRecord("active", baseline.songs[0].id, "Title", "Artist", 1000)))
        val manager = LibraryBackup(fixture.context)
        val archive = manager.export(unfinished)
        try { manager.prepare(archive.inputStream()).use { assertEquals(PlaybackOutcome.INTERRUPTED, it.library.history.single().outcome) } }
        finally { archive.delete() }
    }

    @Test fun sqliteOneUpgradeAddsHistoryAndPreservesTheEntireLibrary(): Unit = StoreFixture().use { fixture ->
        seedOldDatabase(fixture, 1)
        val before = fixture.store.read()
        assertEquals("old-song", before.currentSongId)
        assertEquals(listOf(QueueEntry("old-queue", "old-song")), before.queue)
        assertTrue(before.history.isEmpty())
        fixture.sql { assertEquals(9, it.version) }
        val withHistory = before.copy(history = listOf(PlaybackRecord("session", before.songs[0].id, "Old title", "Artist", 1000, 2000, 500, PlaybackOutcome.COMPLETED)))
        fixture.store.save(withHistory)
        assertEquals(withHistory, fixture.newStore().read())
    }

    @Test fun originalVersionOneBackupStillRestoresWithUnnamedSingers(): Unit = StoreFixture().use { fixture ->
        val manager = LibraryBackup(fixture.context)
        val source = manager.export(fixture.store.read().copy(soundFont = legacyFont))
        val old = File(fixture.context.cacheDir, "${fixture.name}-v1.zip")
        try {
            ZipFile(source).use { zip -> ZipOutputStream(old.outputStream()).use { out ->
                zip.entries().toList().forEach { entry ->
                    out.putNextEntry(ZipEntry(entry.name))
                    val data = zip.getInputStream(entry).use { it.readBytes() }
                    out.write(if (entry.name == "library.json") JSONObject(data.toString(Charsets.UTF_8)).apply {
                        put("version", 1); getJSONObject("library").remove("currentSinger")
                    }.toString().toByteArray() else data)
                    out.closeEntry()
                }
            } }
            manager.prepare(old.inputStream()).use {
                assertEquals("", it.library.currentSinger)
                assertEquals(legacyFont, it.library.soundFont.copy(path = legacyFont.path))
            }
        } finally { source.delete(); old.delete() }
    }

    private fun sha256(input: InputStream): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return digest.digest()
            digest.update(buffer, 0, count)
        }
    }

    private fun cleanupRestored(fixture: StoreFixture, library: Library) {
        val root = File(fixture.context.filesDir, "restored").canonicalFile
        library.songs.map { File(Uri.parse(it.uri).path!!).parentFile!!.parentFile!! }.distinct().forEach { folder ->
            check(folder.canonicalFile.parentFile == root); folder.deleteRecursively()
        }
        val font = File(library.soundFont.path)
        check(font.canonicalFile.parentFile == File(fixture.context.filesDir, "soundfonts").canonicalFile)
        font.delete()
    }
}
