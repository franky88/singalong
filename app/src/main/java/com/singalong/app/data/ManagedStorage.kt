package com.singalong.app.data

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.singalong.core.Library
import com.singalong.core.validate
import java.io.File
import java.io.IOException

data class StorageCleanupPreview(val mediaFiles: Int, val soundFonts: Int, val bytes: Long) {
    val files get() = mediaFiles + soundFonts
}
data class StorageCleanupResult(val removedFiles: Int, val removedBytes: Long, val keptFiles: Int)

internal data class ManagedFileStamp(val path: String, val size: Long, val modified: Long, val device: Long, val inode: Long)
internal class StorageCleanupPlan internal constructor(internal val files: List<ManagedFileStamp>) {
    val preview = StorageCleanupPreview(files.count { "/restored/" in it.path }, files.count { "/soundfonts/" in it.path },
        files.fold(0L) { sum, file -> Math.addExact(sum, file.size) })
}

/** Only immutable, recognized app-owned leaf files are eligible. Never recursively delete. */
internal class ManagedStorage(private val filesDirectory: File) {
    private val uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    private val restoredName = Regex(uuid)
    private val fontName = Regex("$uuid\\.sf2")
    private val mediaName = Regex("[0-9]{1,5}\\.bin")

    fun scan(libraries: List<Library>, check: () -> Unit = {}): StorageCleanupPlan {
        libraries.forEach { it.validate() }
        val base = filesDirectory.canonicalFile
        val protected = libraries.flatMap(ManagedFileLeases::libraryPaths).map { File(it).canonicalFile }.toSet()
        val files = mutableListOf<ManagedFileStamp>()
        var visited = 0
        fun consider(file: File) {
            check()
            require(++visited <= 100_000) { "Too many managed files to review in one operation." }
            val stamp = stamp(base, file) ?: return
            if (!ManagedFileLeases.protected(file, protected) && ManagedFileLeases.guard { !ManagedFileLeases.protected(file, it) }) files += stamp
        }
        directory(File(base, "soundfonts"))?.let { root ->
            children(root).filter { fontName.matches(it.name) }.forEach(::consider)
        }
        directory(File(base, "restored"))?.let { root ->
            children(root).filter { restoredName.matches(it.name) }.forEach { folder ->
                check()
                // Unknown shapes and links are retained, never traversed.
                if (plainDirectory(folder)) directory(File(folder, "media"))?.let { media ->
                    children(media).filter { mediaName.matches(it.name) }.forEach(::consider)
                }
            }
        }
        return StorageCleanupPlan(files)
    }

    /** Revalidate the review against fresh library references; never add newly discovered files. */
    fun collect(plan: StorageCleanupPlan, libraries: List<Library>): StorageCleanupResult {
        val base = filesDirectory.canonicalFile
        val eligible = scan(libraries).files.toSet()
        var removed = 0
        var bytes = 0L
        plan.files.forEach { reviewed ->
            if (reviewed in eligible) try { ManagedFileLeases.guard { protected ->
                val file = File(reviewed.path)
                if (!ManagedFileLeases.protected(file, protected) && stamp(base, file) == reviewed && file.delete()) {
                    removed++; bytes += reviewed.size
                }
            } } catch (_: IOException) { /* A file that cannot be rechecked is kept. */ }
        }
        // Prune only empty, validated directories belonging to reviewed restore files.
        plan.files.filter { "/restored/" in it.path }.map { File(it.path).parentFile!! }.distinct().forEach { media ->
            listOf(media, media.parentFile!!).forEach { folder ->
                runCatching { ManagedFileLeases.guard { protected ->
                    if (safeRestoreDirectory(base, folder) && !ManagedFileLeases.protected(folder, protected) &&
                        protected.none { it.path.startsWith(folder.path + File.separator) } && children(folder).isEmpty()) folder.delete()
                } }
            }
        }
        return StorageCleanupResult(removed, bytes, plan.files.size - removed)
    }

    private fun stamp(base: File, file: File): ManagedFileStamp? {
        val relative = file.relativeTo(base).invariantSeparatorsPath
        val parts = relative.split('/')
        val allowed = (parts.size == 2 && parts[0] == "soundfonts" && fontName.matches(parts[1])) ||
            (parts.size == 4 && parts[0] == "restored" && restoredName.matches(parts[1]) && parts[2] == "media" && mediaName.matches(parts[3]))
        if (!allowed || file.canonicalFile != file.absoluteFile) return null
        var parent = file.parentFile
        while (parent != null && parent != base) {
            if (!plainDirectory(parent)) return null
            parent = parent.parentFile
        }
        if (parent != base) return null
        val stat = stat(file) ?: return null
        if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_nlink != 1L) return null
        return ManagedFileStamp(file.path, stat.st_size, file.lastModified(), stat.st_dev, stat.st_ino)
    }

    private fun safeRestoreDirectory(base: File, file: File): Boolean {
        val parts = file.relativeTo(base).invariantSeparatorsPath.split('/')
        return parts.size in 2..3 && parts[0] == "restored" && restoredName.matches(parts[1]) &&
            (parts.size == 2 || parts[2] == "media") && file.canonicalFile == file.absoluteFile &&
            plainDirectory(File(base, "restored")) && plainDirectory(File(base, "restored/${parts[1]}")) && plainDirectory(file)
    }

    private fun stat(file: File) = try { Os.lstat(file.path) } catch (error: ErrnoException) {
        if (error.errno == OsConstants.ENOENT) null else throw IOException("Managed storage could not be inspected.", error)
    }
    private fun plainDirectory(file: File) = stat(file)?.let { OsConstants.S_ISDIR(it.st_mode) } == true && file.canonicalFile == file.absoluteFile
    private fun directory(file: File): File? {
        if (stat(file) == null) return null
        if (!plainDirectory(file)) throw IOException("A managed storage directory could not be safely inspected.")
        return file
    }
    private fun children(file: File) = file.listFiles()?.toList() ?: throw IOException("Managed storage could not be listed.")
}
