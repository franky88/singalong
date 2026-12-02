package com.singalong.app.data

import android.content.Context
import androidx.core.net.toUri
import com.singalong.core.Library
import com.singalong.core.MidiParser
import com.singalong.core.Song
import com.singalong.core.SongFormat
import com.singalong.core.withSongCodes
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

internal data class SongArchiveResult(val library: Library, val added: Int, val existing: Int)

internal class PreparedSongArchive(val file: File, val hash: String, val songs: List<Song>) : Closeable {
    override fun close() { file.delete() }
}

/** Append-only MIDI collection import. Keep archives compressed and lyrics loaded on demand. */
internal class SongArchive(private val context: Context) {
    companion object {
        const val MAX_ARCHIVE_BYTES = 1024L * 1024 * 1024
        const val MAX_SONGS = 50_000
        private const val MAX_UNPACKED_BYTES = 4L * 1024 * 1024 * 1024
        private val numberedName = Regex("^[0-9]{5} - (.*)$")
        private val extensions = setOf("mid", "midi", "kar")
    }

    fun prepare(input: InputStream, check: () -> Unit = {}, progress: (String) -> Unit = {}): PreparedSongArchive {
        val staged = File(context.cacheDir, "song-collection-${UUID.randomUUID()}.zip")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            input.use { source -> FileOutputStream(staged).use { output ->
                val buffer = ByteArray(256 * 1024)
                var copied = 0L
                var reported = -1L
                while (true) {
                    check()
                    val count = source.read(buffer)
                    if (count < 0) break
                    copied += count
                    require(copied <= MAX_ARCHIVE_BYTES) { "Choose a song ZIP smaller than 1 GB." }
                    output.write(buffer, 0, count); digest.update(buffer, 0, count)
                    if (copied / (8 * 1024 * 1024) != reported) {
                        reported = copied / (8 * 1024 * 1024)
                        progress("Copying song collection… ${copied / (1024 * 1024)} MB")
                    }
                }
                output.fd.sync()
            } }
            val hash = digest.digest().hex()
            val target = PackedSongFiles.archive(context, hash)
            val names = HashSet<String>()
            val songs = ArrayList<Song>()
            var total = 0L
            ZipFile(staged).use { zip ->
                require(zip.size() <= MAX_SONGS + 500) { "The song ZIP has too many entries." }
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    check()
                    val entry = entries.nextElement()
                    require(PackedSongFiles.validEntry(entry.name)) { "The song ZIP contains an unsafe file path." }
                    require(names.add(entry.name)) { "The song ZIP contains duplicate entries." }
                    if (entry.isDirectory) continue
                    val name = entry.name.substringAfterLast('/')
                    require(name.substringAfterLast('.', "").lowercase() in extensions) {
                        "Choose a collection ZIP containing MIDI or KAR song files."
                    }
                    require(entry.size in 14..MidiParser.MAX_FILE_BYTES.toLong() && entry.crc >= 0) { "A MIDI file exceeds its size limit." }
                    total += entry.size
                    require(total <= MAX_UNPACKED_BYTES && songs.size < MAX_SONGS) { "This collection exceeds the import limit." }
                    zip.getInputStream(entry).use { stream ->
                        val header = ByteArray(14)
                        var at = 0
                        while (at < header.size) { val count = stream.read(header, at, header.size - at); require(count > 0); at += count }
                        require(header.copyOfRange(0, 4).contentEquals(byteArrayOf(77, 84, 104, 100))) { "A song is not a standard MIDI file." }
                    }
                    val base = name.substringBeforeLast('.')
                    val numbered = numberedName.matchEntire(base)?.groupValues?.get(1) ?: base
                    val title = numbered.substringBeforeLast(" - ", numbered).trim().take(240).ifBlank { "Untitled MIDI" }
                    val artist = if (" - " in numbered) numbered.substringAfterLast(" - ").trim().take(240) else "MIDI / KAR"
                    // Stable across the original packs and a recombined collection. Never overwrite an existing ID.
                    val identity = "${entry.name}\u0000${entry.crc}\u0000${entry.size}"
                    val id = "packed-" + MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8)).hex()
                    songs += Song(id, title, artist, PackedSongFiles.uri(target, entry.name), format = SongFormat.MIDI)
                    if (songs.size % 500 == 0) progress("Indexing songs… ${songs.size}")
                }
            }
            require(songs.isNotEmpty()) { "The ZIP contains no MIDI songs." }
            check()
            return PreparedSongArchive(staged, hash, songs)
        } catch (error: Throwable) { staged.delete(); throw error }
    }

    /** Call through the serialized storage writer after earlier saves have completed. */
    fun install(prepared: PreparedSongArchive, store: LibraryStore): SongArchiveResult {
        val before = store.read()
        val ids = before.songs.mapTo(HashSet()) { it.id }
        val added = prepared.songs.filter { ids.add(it.id) }
        val target = PackedSongFiles.archive(context, prepared.hash)
        val referenced = added.isNotEmpty() || before.songs.any { song ->
            song.uri.toUri().let { it.scheme == PackedSongFiles.SCHEME && it.path == target.path }
        }
        if (!referenced) return SongArchiveResult(before, 0, prepared.songs.size)
        check(target.parentFile!!.mkdirs() || target.parentFile!!.isDirectory)
        val lease = ManagedFileLeases.acquire(listOf(target.path))
        var published = false
        try {
            if (target.exists()) {
                require(target.isFile && target.length() == prepared.file.length() &&
                    target.inputStream().use { stream ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        val block = ByteArray(256 * 1024)
                        while (true) { val count = stream.read(block); if (count < 0) break; digest.update(block, 0, count) }
                        digest.digest().hex() == prepared.hash
                    }) { "The stored song collection could not be verified." }
            } else {
                check(prepared.file.renameTo(target)) { "The song collection could not be stored. Check free space." }
                published = true
            }
            val library = before.copy(songs = (before.songs + added).withSongCodes())
            store.save(library)
            return SongArchiveResult(library, added.size, prepared.songs.size - added.size)
        } catch (error: Throwable) { if (published) target.delete(); throw error }
        finally { lease.close() }
    }
}

internal fun ByteArray.hex(): String = buildString(size * 2) {
    val digits = "0123456789abcdef"
    for (byte in this@hex) { val value = byte.toInt() and 255; append(digits[value shr 4]); append(digits[value and 15]) }
}
