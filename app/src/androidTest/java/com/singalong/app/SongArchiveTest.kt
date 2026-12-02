package com.singalong.app

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.singalong.app.data.*
import com.singalong.app.playback.MidiAssets
import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun songZip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bytes ->
    ZipOutputStream(bytes).use { zip -> entries.forEach { (name, content) ->
        zip.putNextEntry(ZipEntry(name)); zip.write(content); zip.closeEntry()
    } }
}.toByteArray()

class SongArchiveTest {
    @Test fun compressedSongsAppendAndRepeatImportPreservesExistingState(): Unit = ManagedStorageFixture().use { f ->
        val dbName = "archive-${UUID.randomUUID()}.db"
        val store = LibraryStore(f.context, dbName)
        try {
            val before = store.read().let { it.copy(songs = it.songs.map { song -> song.copy(favorite = true) },
                queue = listOf(QueueEntry("original-queue", it.songs[0].id, "Alex")), currentSongId = it.songs[0].id) }
            store.save(before)
            val midi = f.context.assets.open("first_light.mid").use { it.readBytes() }
            val bytes = songZip("OPM/10003 - Ikaw Ang Lahat - Singer.mid" to midi, "International/20000 - Café - Étoile.kar" to midi)
            val importer = SongArchive(f.context)
            importer.prepare(bytes.inputStream()).use { prepared ->
                val result = importer.install(prepared, store)
                assertEquals(2, result.added)
                assertEquals(before.songs, result.library.songs.take(before.songs.size))
                assertEquals(before.queue, result.library.queue)
                assertEquals(before.currentSongId, result.library.currentSongId)
                val songs = result.library.songs.takeLast(2)
                assertEquals(listOf("Ikaw Ang Lahat", "Café"), songs.map { it.title })
                assertEquals(listOf("Singer", "Étoile"), songs.map { it.artist })
                songs.forEach { song ->
                    assertArrayEquals(midi, MidiAssets.readMidi(f.context, song.uri))
                    assertTrue(MidiParser.parse(MidiAssets.readMidi(f.context, song.uri)).lyrics.lines.isNotEmpty())
                    assertTrue(ManagedFileLeases.libraryPaths(result.library).contains(Uri.parse(song.uri).path))
                }
                val edited = result.library.copy(songs = result.library.songs.map { it.copy(favorite = true, midiTranspose = 2) })
                store.save(edited)
                importer.prepare(bytes.inputStream()).use { again ->
                    val repeated = importer.install(again, store)
                    assertEquals(0, repeated.added); assertEquals(2, repeated.existing); assertEquals(edited, repeated.library)
                }
                importer.prepare(songZip("OPM/10003 - Ikaw Ang Lahat - Singer.mid" to midi).inputStream()).use { separatePack ->
                    val repeated = importer.install(separatePack, store)
                    assertEquals(0, repeated.added); assertEquals(1, repeated.existing); assertEquals(edited, repeated.library)
                }
                val privateArchive = java.io.File(Uri.parse(songs.first().uri).path!!)
                assertTrue(privateArchive.delete())
                importer.prepare(bytes.inputStream()).use { recovery ->
                    val recovered = importer.install(recovery, store)
                    assertEquals(0, recovered.added); assertEquals(edited, recovered.library)
                    assertArrayEquals(midi, MidiAssets.readMidi(f.context, songs.first().uri))
                }
                assertEquals(1, f.files.resolve("song-packs").listFiles()!!.size)
                assertEquals(0, f.cache.listFiles()!!.count { it.name.startsWith("song-collection-") })
            }
        } finally { f.context.deleteDatabase(dbName) }
    }

    @Test fun unsafeUnknownOversizedAndNonMidiMembersFailBeforePublication(): Unit = ManagedStorageFixture().use { f ->
        val midi = f.context.assets.open("first_light.mid").use { it.readBytes() }
        val importer = SongArchive(f.context)
        listOf("../outside.mid" to midi, "/absolute.mid" to midi, "folder\\escape.mid" to midi,
            "song.txt" to midi, "broken.mid" to ByteArray(20), "huge.mid" to ByteArray(MidiParser.MAX_FILE_BYTES + 1)).forEach { entry ->
            assertThrows(Exception::class.java) { importer.prepare(songZip(entry).inputStream()).close() }
            assertTrue(f.cache.listFiles()!!.isEmpty())
            assertFalse(f.files.resolve("song-packs").exists())
        }
        assertThrows(Exception::class.java) { importer.prepare(byteArrayOf(1, 2, 3).inputStream()).close() }
        assertTrue(f.cache.listFiles()!!.isEmpty())
    }

    @Test fun cancellationClosesInputAndRemovesStagingFile(): Unit = ManagedStorageFixture().use { f ->
        var closed = false
        val stream = object : java.io.ByteArrayInputStream(ByteArray(100)) {
            override fun close() { closed = true; super.close() }
        }
        assertThrows(CancellationException::class.java) { SongArchive(f.context).prepare(stream, { throw CancellationException() }) }
        assertTrue(closed); assertTrue(f.cache.listFiles()!!.isEmpty())
    }

    @Test fun failedDatabaseCommitRemovesNewArchiveAndKeepsOldLibrary(): Unit = ManagedStorageFixture().use { f ->
        val dbName = "archive-failure-${UUID.randomUUID()}.db"
        val store = LibraryStore(f.context, dbName)
        try {
            val before = store.read()
            SQLiteDatabase.openDatabase(f.context.getDatabasePath(dbName).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("CREATE TRIGGER reject_archive BEFORE INSERT ON songs BEGIN SELECT RAISE(ABORT, 'injected import failure'); END")
            }
            val midi = f.context.assets.open("first_light.mid").use { it.readBytes() }
            val importer = SongArchive(f.context)
            importer.prepare(songZip("New song.mid" to midi).inputStream()).use { prepared ->
                assertThrows(Exception::class.java) { importer.install(prepared, store) }
                assertTrue(f.files.resolve("song-packs").listFiles()!!.isEmpty())
                assertEquals(before, LibraryStore(f.context, dbName).read())
            }
        } finally { f.context.deleteDatabase(dbName) }
    }

    @Test fun packedSongsExportToExistingPortableBackupAndForeignArchivePathsAreRejected(): Unit = ManagedStorageFixture().use { f ->
        val dbName = "archive-backup-${UUID.randomUUID()}.db"
        val store = LibraryStore(f.context, dbName)
        try {
            store.read()
            val midi = f.context.assets.open("first_light.mid").use { it.readBytes() }
            val importer = SongArchive(f.context)
            val library = importer.prepare(songZip("Café.mid" to midi).inputStream()).use { importer.install(it, store).library }
            val backup = LibraryBackup(f.context)
            val archive = backup.export(library)
            try { backup.prepare(archive.inputStream()).use { assertEquals(library.songs.size, it.preview.songs) } }
            finally { archive.delete() }
            val forged = Uri.Builder().scheme(PackedSongFiles.SCHEME).path("/outside/${"a".repeat(64)}.zip").fragment("Café.mid").build().toString()
            assertThrows(Exception::class.java) { PackedSongFiles.open(f.context, forged).close() }
        } finally { f.context.deleteDatabase(dbName) }
    }
}
