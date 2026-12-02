package com.singalong.app

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.*
import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class StageMediaStorageTest {
    @Test fun videoAndBackgroundSurviveSearchSqliteBackupAndRestore(): Unit = StoreFixture().use { fixture ->
        val context = fixture.context
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val inputs = listOf("stage-test.png", "stage-test.webm").map { name ->
            File.createTempFile("media-", name.substringAfterLast('.'), context.cacheDir).apply {
                assets.open(name).use { source -> outputStream().use { source.copyTo(it) } }
            }
        }
        val published = mutableListOf<File>()
        var archive: File? = null
        try {
            val image = StageBackgroundFiles.import(context, Uri.fromFile(inputs[0]), "Original backdrop") {}
            val video = StageBackgroundFiles.import(context, Uri.fromFile(inputs[1]), "Original video") {}
            published += File(Uri.parse(image.uri).path!!).parentFile!!.parentFile!!
            published += File(Uri.parse(video.uri).path!!).parentFile!!.parentFile!!
            assertEquals(BackgroundKind.IMAGE, image.kind)
            assertEquals(BackgroundKind.VIDEO, video.kind)
            val song = Song("video", "Video sample", "SingAlong", video.uri, format = SongFormat.VIDEO, code = "12345")
            val library = Library(songs = listOf(song), queue = listOf(QueueEntry("q", song.id)), currentSongId = song.id,
                soundFont = SoundFont("SingAlong Basic", SoundFont.LEGACY_BASIC_PATH, 1), background = image.copy(scale = BackgroundScale.FIT))
            fixture.store.save(library)
            assertEquals(library, fixture.newStore().read())
            assertEquals(SongFormat.VIDEO, fixture.store.searchSongs(SongSearchRequest("12345")).items.single().format)
            val backup = LibraryBackup(context)
            archive = backup.export(library)
            val restored = backup.prepare(archive.inputStream()).use { backup.restore(it, fixture.store) }
            val restoredBackground = requireNotNull(restored.background)
            published += File(Uri.parse(restored.songs.single().uri).path!!).parentFile!!.parentFile!!
            assertEquals(SongFormat.VIDEO, restored.songs.single().format)
            assertEquals(BackgroundScale.FIT, restoredBackground.scale)
            assertArrayEquals(inputs[0].readBytes(), File(Uri.parse(restoredBackground.uri).path!!).readBytes())
            assertArrayEquals(inputs[1].readBytes(), File(Uri.parse(restored.songs.single().uri).path!!).readBytes())
            assertEquals(restored, fixture.newStore().read())
            assertTrue(ManagedFileLeases.libraryPaths(restored).contains(Uri.parse(restoredBackground.uri).path))
            assertFalse(ManagedStorage(context.filesDir).scan(listOf(restored)).files.any { it.path == Uri.parse(restoredBackground.uri).path })
            File(restored.soundFont.path).delete()
        } finally {
            inputs.forEach(File::delete); archive?.delete()
            published.distinct().forEach { directory ->
                check(directory.canonicalFile.parentFile == File(context.filesDir, "restored").canonicalFile)
                directory.deleteRecursively()
            }
        }
    }

    @Test fun failedBackgroundImportPublishesNothingAndVideoNamesAreRecognized(): Unit = StoreFixture().use { fixture ->
        val root = File(fixture.context.filesDir, "restored")
        val before = root.list()?.toSet().orEmpty()
        val broken = File.createTempFile("broken-", ".webm", fixture.context.cacheDir).apply { writeText("invalid media") }
        try {
            assertThrows(Exception::class.java) { StageBackgroundFiles.import(fixture.context, Uri.fromFile(broken), "Broken") {} }
            assertEquals(before, root.list()?.toSet().orEmpty())
            assertEquals(SongFormat.VIDEO, localSongFormat("My song.MP4"))
            assertEquals(SongFormat.VIDEO, localSongFormat("My song.webm"))
        } finally { broken.delete() }
    }
}
