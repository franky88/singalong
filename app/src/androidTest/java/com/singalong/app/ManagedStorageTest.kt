package com.singalong.app

import android.content.ContextWrapper
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.*
import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class ManagedStorageFixture : Closeable {
    private val original = InstrumentationRegistry.getInstrumentation().targetContext
    val root = File(original.cacheDir, "cleanup-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
    val files = File(root, "files").apply { check(mkdirs()) }
    val cache = File(root, "cache").apply { check(mkdirs()) }
    val context = object : ContextWrapper(original) {
        override fun getFilesDir() = files
        override fun getCacheDir() = cache
    }
    val manager = ManagedStorage(files)
    fun media(name: String = UUID.randomUUID().toString(), number: Int = 0) = File(files, "restored/$name/media/$number.bin").apply {
        parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3, 4))
    }
    fun font() = File(files, "soundfonts/${UUID.randomUUID()}.sf2").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(5, 6, 7)) }
    override fun close() {
        check(root.canonicalFile.parentFile == original.cacheDir.canonicalFile)
        removeWithoutFollowingLinks(root)
    }
}

internal fun removeWithoutFollowingLinks(file: File) {
    val stat = try { Os.lstat(file.path) } catch (_: android.system.ErrnoException) { return }
    if (OsConstants.S_ISDIR(stat.st_mode)) file.listFiles().orEmpty().forEach(::removeWithoutFollowingLinks)
    check(file.delete()) { "Could not remove test file ${file.name}" }
}

class ManagedStorageTest {
    @Test fun reviewIsReadOnlyAndCollectionKeepsReferencesOriginalsAndUnknownFiles() = ManagedStorageFixture().use { f ->
        val live = f.media(); val unused = f.media(); val selected = f.font(); val oldFont = f.font()
        val original = File(f.root, "original.wav").apply { writeText("original") }
        val unknown = File(unused.parentFile, "notes.txt").apply { writeText("keep") }
        val basic = File(selected.parentFile, "singalong-basic-v1.sf2").apply { writeText("cached basic") }
        val staging = File(f.cache, "restore-${UUID.randomUUID()}/media/0.bin").apply { parentFile!!.mkdirs(); writeText("pending restore") }
        val library = Library(listOf(Song("live", "Live", "Singer", Uri.fromFile(live).toString()),
            Song("external", "Original", "Singer", Uri.fromFile(original).toString())),
            soundFont = SoundFont("Selected", selected.path))
        val plan = f.manager.scan(listOf(library))
        assertEquals(1, plan.preview.mediaFiles); assertEquals(1, plan.preview.soundFonts)
        assertEquals(7L, plan.preview.bytes); assertTrue(unused.exists()); assertTrue(oldFont.exists())
        val result = f.manager.collect(plan, listOf(library))
        assertEquals(StorageCleanupResult(2, 7, 0), result)
        assertFalse(unused.exists()); assertFalse(oldFont.exists())
        listOf(live, selected, original, unknown, basic, staging).forEach { assertTrue(it.path, it.exists()) }
        assertEquals("original", original.readText())
        assertTrue(unused.parentFile!!.exists()) // Unknown sibling prevents directory pruning.
        assertEquals(0, f.manager.scan(listOf(library)).preview.files)
    }

    @Test fun confirmationRechecksReferencesIdentityAndNeverAddsUnreviewedFiles() = ManagedStorageFixture().use { f ->
        val referencedLater = f.media(); val changed = f.media(); val gone = f.media(); val removed = f.media(); val replaced = f.media()
        val plan = f.manager.scan(listOf(Library()))
        changed.appendText("changed"); assertTrue(gone.delete())
        val previousTime = replaced.lastModified()
        val replacement = f.media().apply { writeBytes(byteArrayOf(9, 9, 9, 9)); setLastModified(previousTime) }
        assertTrue(replacement.renameTo(replaced))
        val fresh = f.media()
        val library = Library(listOf(Song("now-live", "Live", "Singer", Uri.fromFile(referencedLater).toString())))
        val result = f.manager.collect(plan, listOf(library))
        assertEquals(1, result.removedFiles); assertEquals(4, result.keptFiles)
        assertTrue(referencedLater.exists()); assertTrue(changed.exists()); assertTrue(fresh.exists()); assertFalse(removed.exists())
        assertArrayEquals(byteArrayOf(9, 9, 9, 9), replaced.readBytes())
        assertFalse(removed.parentFile!!.parentFile!!.exists()) // Empty recognized restore directories are pruned.
        assertEquals(0, f.manager.collect(plan, listOf(library)).removedFiles)
    }

    @Test fun fileAndDirectoryLeasesProtectWorkAcrossReviewAndRelease() = ManagedStorageFixture().use { f ->
        val file = f.media(); val plan = f.manager.scan(listOf(Library()))
        val one = ManagedFileLeases.acquire(listOf(file.path))
        val two = ManagedFileLeases.acquire(listOf(file.path))
        one.close(); one.close()
        assertEquals(0, f.manager.scan(listOf(Library())).preview.files)
        assertEquals(1, f.manager.collect(plan, listOf(Library())).keptFiles)
        two.close()
        ManagedFileLeases.acquire(listOf(file.parentFile!!.parentFile!!.path)).use {
            assertEquals(0, f.manager.scan(listOf(Library())).preview.files)
        }
        assertEquals(1, f.manager.collect(plan, listOf(Library())).removedFiles)
    }

    @Test fun symlinksAndLinkedRootsAreNeverFollowed() = ManagedStorageFixture().use { f ->
        val outside = File(f.root, "outside").apply { mkdirs() }
        val original = File(outside, "original.sf2").apply { writeText("keep outside") }
        val fonts = File(f.files, "soundfonts").apply { mkdirs() }
        val link = File(fonts, "${UUID.randomUUID()}.sf2")
        Os.symlink(original.path, link.path)
        val hard = File(fonts, "${UUID.randomUUID()}.sf2")
        val hardCreated = try { Os.link(original.path, hard.path); true } catch (error: android.system.ErrnoException) {
            if (error.errno != OsConstants.EACCES && error.errno != OsConstants.EPERM) throw error
            println("Managed cleanup hardlink fixture unavailable errno=${error.errno}; Android denied app hard-link creation")
            false
        }
        val linkedRestore = File(f.files, "restored/${UUID.randomUUID()}").apply { parentFile!!.mkdirs() }
        Os.symlink(outside.path, linkedRestore.path)
        val plan = f.manager.scan(listOf(Library()))
        assertEquals(0, plan.preview.files)
        assertEquals(0, f.manager.collect(plan, listOf(Library())).removedFiles)
        assertEquals("keep outside", original.readText()); assertTrue(link.exists())
        if (hardCreated) assertTrue(hard.exists())
        assertTrue(link.delete()); if (hardCreated) assertTrue(hard.delete()); assertTrue(fonts.delete())
        Os.symlink(outside.path, fonts.path)
        assertThrows(IOException::class.java) { f.manager.scan(listOf(Library())) }
        assertEquals("keep outside", original.readText())
    }

    @Test fun freshStoredAndUnsavedReferencesAreProtectedAndUnreadableDatabaseFailsClosed() {
        StoreFixture().use { db -> ManagedStorageFixture().use { f ->
            val file = f.media(); val font = f.font()
            db.store.save(Library())
            val plan = db.store.withLibrarySnapshot { f.manager.scan(listOf(it)) }
            val library = Library(listOf(Song("live", "Live", "Singer", Uri.fromFile(file).toString())))
            db.newStore().save(library)
            val unsaved = library.copy(soundFont = SoundFont("Pending selection", font.path))
            val result = db.store.withLibrarySnapshot { f.manager.collect(plan, listOf(it, unsaved)) }
            assertEquals(0, result.removedFiles); assertEquals(library, db.newStore().read())
            db.sql { it.version = 99 }
            assertThrows(SQLiteException::class.java) { db.store.withLibrarySnapshot { f.manager.collect(plan, listOf(it)) } }
            assertTrue(file.exists()); assertTrue(font.exists())
        } }
    }

    @Test fun backupPinsItsSourcesAndPendingRestoreCacheIsOutsideCollection() = ManagedStorageFixture().use { f ->
        val media = f.media().apply { writeBytes(f.context.assets.open("first_light.wav").use { it.readBytes() }) }
        val library = Library(listOf(Song("backup", "Backup", "Singer", Uri.fromFile(media).toString())))
        val started = CountDownLatch(1); val release = CountDownLatch(1); val first = AtomicBoolean(true)
        val pool = Executors.newSingleThreadExecutor()
        var archive: File? = null
        try {
            val task = pool.submit<File> { LibraryBackup(f.context).export(library) {
                if (first.compareAndSet(true, false)) { started.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
            } }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            assertEquals(0, f.manager.scan(listOf(Library())).preview.files)
            release.countDown(); val complete = task.get(20, TimeUnit.SECONDS); archive = complete
            LibraryBackup(f.context).prepare(complete.inputStream()).use { prepared ->
                assertTrue(prepared.directory.exists())
                val pendingFile = File(prepared.directory, "media/0.bin")
                val plan = f.manager.scan(listOf(library))
                assertEquals(0, plan.preview.files)
                f.manager.collect(plan, listOf(library))
                assertTrue(pendingFile.exists())
            }
        } finally { release.countDown(); archive?.delete(); pool.shutdownNow() }
    }
}
