package com.singalong.app.data

import androidx.core.net.toUri
import com.singalong.core.Library
import java.io.Closeable
import java.io.File

/** Short bookkeeping locks; a lease can cover a file or a newly published directory. */
internal object ManagedFileLeases {
    private val lock = Any()
    private val paths = mutableMapOf<String, Int>()

    fun libraryPaths(library: Library): List<String> = library.songs.mapNotNull { songPath(it.uri) } +
        listOfNotNull(fontPath(library.soundFont.path), library.background?.uri?.let(::songPath))

    fun songPath(uri: String): String? = uri.toUri().takeIf { it.scheme == "file" || it.scheme == PackedSongFiles.SCHEME }?.path
    fun fontPath(path: String): String? = path.takeUnless { it.startsWith("asset:///") }

    fun acquire(values: Collection<String>): Closeable {
        val keys = values.distinct()
        synchronized(lock) { keys.forEach { paths[it] = (paths[it] ?: 0) + 1 } }
        var closed = false
        return Closeable { synchronized(lock) {
            if (!closed) {
                keys.forEach { key -> if (paths.getValue(key) == 1) paths.remove(key) else paths[key] = paths.getValue(key) - 1 }
                closed = true
            }
        } }
    }

    /** Check and unlink one file together so a newly acquired lease cannot race deletion. */
    fun <T> guard(action: (Set<File>) -> T): T = synchronized(lock) {
        action(paths.keys.map { File(it).canonicalFile }.toSet())
    }

    fun protected(file: File, roots: Set<File>): Boolean = roots.any { root ->
        file == root || file.path.startsWith(root.path + File.separator)
    }
}
