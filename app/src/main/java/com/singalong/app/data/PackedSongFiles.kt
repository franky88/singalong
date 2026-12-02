package com.singalong.app.data

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.singalong.core.MidiParser
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

internal object PackedSongFiles {
    const val SCHEME = "singalong-zip"

    fun validEntry(name: String): Boolean {
        val parts = name.removeSuffix("/").split('/')
        return name.length in 1..512 && '\\' !in name && name.none { it.code < 32 || it.code in 127..159 } &&
            parts.all { it.isNotBlank() && it != "." && it != ".." && ':' !in it }
    }

    fun archive(context: Context, hash: String): File {
        require(hash.matches(Regex("[0-9a-f]{64}")))
        val root = File(context.filesDir.canonicalFile, "song-packs")
        require(root.canonicalFile == root.absoluteFile) { "The song collection directory could not be opened safely." }
        val file = File(root, "$hash.zip")
        require(file.canonicalFile == file.absoluteFile) { "The song collection could not be opened safely." }
        return file
    }

    fun uri(archive: File, entry: String): String = Uri.Builder().scheme(SCHEME).path(archive.path).fragment(entry).build().toString()

    fun open(context: Context, value: String): InputStream {
        val uri = value.toUri()
        require(uri.scheme == SCHEME && uri.authority.isNullOrEmpty() && uri.query == null)
        val path = File(requireNotNull(uri.path))
        val hash = path.name.removeSuffix(".zip")
        val expected = archive(context, hash)
        require(path == expected && path.isFile) { "The song collection is missing. Import its ZIP again." }
        val name = requireNotNull(uri.fragment)
        require(validEntry(name))
        val zip = ZipFile(path)
        try {
            val entry = requireNotNull(zip.getEntry(name)) { "The song is missing from its collection." }
            require(!entry.isDirectory && entry.size in 14..MidiParser.MAX_FILE_BYTES.toLong())
            val checked = CheckedInputStream(zip.getInputStream(entry), CRC32())
            return object : FilterInputStream(checked) {
                private var count = 0L
                private fun checkedResult(result: Int): Int {
                    if (result < 0) check(count == entry.size && checked.checksum.value == entry.crc) { "This song failed its file integrity check." }
                    else { count += result; check(count <= entry.size) { "The song exceeds its declared size." } }
                    return result
                }
                override fun read(): Int { val value = checked.read(); checkedResult(if (value < 0) -1 else 1); return value }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = checkedResult(checked.read(buffer, offset, length))
                override fun close() { try { super.close() } finally { zip.close() } }
            }
        } catch (error: Throwable) { zip.close(); throw error }
    }
}
