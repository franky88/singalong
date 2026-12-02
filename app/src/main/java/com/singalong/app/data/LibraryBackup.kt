package com.singalong.app.data

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.CRC32

data class BackupPreview(val songs: Int, val reservations: Int, val history: Int, val bytes: Long)

internal class PreparedBackup(val library: Library, val directory: File, val preview: BackupPreview) : Closeable {
    override fun close() { runCatching { directory.deleteRecursively() } }
}

/** Portable ZIP with a bounded manifest and SHA-256 verified payloads. All work is off the UI thread. */
internal class LibraryBackup(private val context: Context) {
    companion object {
        const val MAX_PAYLOAD_BYTES = 512L * 1024 * 1024
        const val MAX_MANIFEST_BYTES = 16 * 1024 * 1024
        private const val MAX_BACKUP_FONT_BYTES = 64L * 1024 * 1024
        private const val MAX_ARCHIVE_BYTES = MAX_PAYLOAD_BYTES + MAX_MANIFEST_BYTES + 1024 * 1024
        private val mediaName = Regex("media/[0-9]{1,5}\\.bin")
        private val hashPattern = Regex("[0-9a-f]{64}")
    }

    fun export(library: Library, check: () -> Unit = {}): File {
        library.validate()
        require(library.songs.size <= 10_000) { "Backups support up to 10,000 songs." }
        val target = File(context.cacheDir, "backup-${UUID.randomUUID()}.zip")
        val lease = ManagedFileLeases.acquire(ManagedFileLeases.libraryPaths(library))
        try {
            val font = MidiAssets.resolveFont(context, library.soundFont)
            require(font.length() <= MAX_BACKUP_FONT_BYTES) {
                "Portable backups support soundfonts up to 64 MiB. Select GeneralUser GS before exporting."
            }
            val paths = (library.songs.map { it.uri } + listOfNotNull(library.background?.uri)).distinct()
                .mapIndexed { index, uri -> uri to "media/$index.bin" }.toMap()
            val descriptors = mutableListOf<JSONObject>()
            var total = 0L
            FileOutputStream(target).use { file ->
                ZipOutputStream(BufferedOutputStream(file)).use { zip ->
                    fun add(path: String, input: InputStream, limit: Long) {
                        val digest = MessageDigest.getInstance("SHA-256")
                        val size = input.use {
                            zip.putNextEntry(ZipEntry(path))
                            copy(it, zip, minOf(limit, MAX_PAYLOAD_BYTES - total), check, digest)
                        }
                        total += size
                        require(size > 0) { "An empty song file cannot be backed up." }
                        zip.closeEntry()
                        descriptors += JSONObject().put("path", path).put("bytes", size).put("sha256", hex(digest.digest()))
                    }
                    paths.forEach { (uri, path) ->
                        check()
                        val midi = library.songs.any { it.uri == uri && it.format == SongFormat.MIDI }
                        val limit = if (midi) MidiParser.MAX_FILE_BYTES.toLong() else if (library.background?.uri == uri) StageBackgroundFiles.MAX_BYTES else 256L * 1024 * 1024
                        try { add(path, openSong(uri), limit) }
                        catch (error: IOException) { throw IOException("A song file is missing or unreadable. Reimport it before backing up.", error) }
                    }
                    add("soundfont.sf2", font.inputStream(), MAX_BACKUP_FONT_BYTES)
                    val portable = library.copy(songs = library.songs.map { it.copy(uri = paths.getValue(it.uri)) },
                        soundFont = library.soundFont.copy(path = "soundfont.sf2"),
                        background = library.background?.let { it.copy(uri = paths.getValue(it.uri)) })
                    val version = if (library.background != null || library.songs.any { it.format == SongFormat.VIDEO }) 3 else 2
                    val manifest = JSONObject().put("format", "SingAlong backup").put("version", version)
                        .put("createdAtMs", System.currentTimeMillis()).put("library", LibraryBackupCodec.encode(portable))
                        .put("files", JSONArray(descriptors)).toString().toByteArray(Charsets.UTF_8)
                    require(manifest.size <= MAX_MANIFEST_BYTES) { "Backup metadata exceeds 16 MB." }
                    zip.putNextEntry(ZipEntry("library.json")); zip.write(manifest); zip.closeEntry()
                    zip.finish(); zip.flush(); file.fd.sync()
                }
            }
            check()
            return target
        } catch (error: Throwable) { target.delete(); throw error }
        finally { lease.close() }
    }

    fun prepare(input: InputStream, check: () -> Unit = {}): PreparedBackup {
        val directory = File(context.cacheDir, "restore-${UUID.randomUUID()}").apply { kotlin.check(mkdirs()) }
        try {
            val archive = File(directory, "source.zip")
            input.use { source -> FileOutputStream(archive).use { output -> copy(source, output, MAX_ARCHIVE_BYTES, check); output.fd.sync() } }
            ZipFile(archive).use { zip ->
                val entries = zip.entries().toList()
                require(entries.size <= 10_003 && entries.map { it.name }.toSet().size == entries.size) { "Backup contains duplicate or excessive entries." }
                require(entries.all { !it.isDirectory && (it.name == "library.json" || it.name == "soundfont.sf2" || mediaName.matches(it.name)) }) { "Backup contains an unsupported file path." }
                val metadata = zip.getEntry("library.json") ?: error("This file has no SingAlong backup manifest.")
                val metadataBytes = zip.getInputStream(metadata).use { MidiAssets.readBounded(it, MAX_MANIFEST_BYTES) }
                require(CRC32().apply { update(metadataBytes) }.value == metadata.crc) { "Backup metadata failed its integrity check." }
                val text = metadataBytes.decodeToString(throwOnInvalidSequence = true)
                checkJsonDepth(text)
                val manifest = JSONObject(text)
                require(manifest.getString("format") == "SingAlong backup" && manifest.getInt("version") in 1..3) { "This backup needs a different SingAlong version." }
                val library = LibraryBackupCodec.decode(manifest.getJSONObject("library"))
                require(library.soundFont.path == "soundfont.sf2" && library.songs.all { mediaName.matches(it.uri) }) { "Invalid media references in backup." }
                require(library.background?.let { mediaName.matches(it.uri) } != false) { "Invalid background reference in backup." }
                val expectedPaths = (library.songs.map { it.uri } + listOfNotNull(library.background?.uri)).toSet() + "soundfont.sf2"
                val files = manifest.getJSONArray("files")
                require(files.length() == expectedPaths.size && entries.map { it.name }.toSet() == expectedPaths + "library.json") { "Backup files do not match the library." }
                val seen = mutableSetOf<String>()
                var total = 0L
                repeat(files.length()) { index ->
                    check()
                    val descriptor = files.getJSONObject(index)
                    val path = descriptor.getString("path")
                    val size = descriptor.getLong("bytes")
                    val hash = descriptor.getString("sha256")
                    require(path in expectedPaths && seen.add(path) && size > 0 && hashPattern.matches(hash)) { "Invalid backup file descriptor." }
                    val midi = library.songs.any { it.uri == path && it.format == SongFormat.MIDI }
                    val limit = if (path == "soundfont.sf2") MAX_BACKUP_FONT_BYTES else if (midi) MidiParser.MAX_FILE_BYTES.toLong()
                        else if (library.background?.uri == path) StageBackgroundFiles.MAX_BYTES else 256L * 1024 * 1024
                    require(size <= limit && size <= MAX_PAYLOAD_BYTES - total) { "Backup exceeds the 512 MB portable backup limit." }
                    val entry = zip.getEntry(path) ?: error("Backup is missing $path.")
                    require(entry.size == size) { "A backup file has the wrong size." }
                    val destination = File(directory, path)
                    kotlin.check(destination.parentFile!!.mkdirs() || destination.parentFile!!.isDirectory)
                    val digest = MessageDigest.getInstance("SHA-256")
                    val crc = CRC32()
                    val actual = zip.getInputStream(entry).use { source -> FileOutputStream(destination).use { output ->
                        val count = copy(source, output, size, check, digest, crc); output.fd.sync(); count
                    } }
                    require(actual == size && hex(digest.digest()) == hash && crc.value == entry.crc) { "A backup file failed its integrity check." }
                    total += actual
                    if (midi) MidiParser.parse(destination.readBytes())
                }
                library.background?.let { StageBackgroundFiles.validate(File(directory, it.uri), it.kind) }
                val fontFile = File(directory, "soundfont.sf2")
                MidiAssets.validateFont(fontFile)
                val presets = NativeMidiBridge.inspectFont(fontFile.path)
                require(presets > 0) { "The backup soundfont has no playable presets." }
                archive.delete()
                check()
                val recovered = library.copy(soundFont = library.soundFont.copy(presets = presets),
                    history = library.history.interruptUnfinished(System.currentTimeMillis()))
                return PreparedBackup(recovered, directory, BackupPreview(library.songs.size, library.queue.size, library.history.size, total))
            }
        } catch (error: Throwable) { directory.deleteRecursively(); throw error }
    }

    fun restore(prepared: PreparedBackup, store: LibraryStore): Library {
        val restoredRoot = File(context.filesDir, "restored").apply { check(mkdirs() || isDirectory) }
        val published = File(restoredRoot, UUID.randomUUID().toString())
        val fontRoot = File(context.filesDir, "soundfonts").apply { check(mkdirs() || isDirectory) }
        val font = File(fontRoot, "${UUID.randomUUID()}.sf2")
        val lease = ManagedFileLeases.acquire(listOf(published.path, font.path))
        try {
            check(published.mkdirs())
            val media = File(prepared.directory, "media")
            if (media.exists()) check(media.renameTo(File(published, "media"))) { "Could not publish restored song files." }
            File(prepared.directory, "soundfont.sf2").inputStream().use { source -> FileOutputStream(font).use { output ->
                copy(source, output, MAX_BACKUP_FONT_BYTES, {}); output.fd.sync()
            } }
            val library = prepared.library.copy(songs = prepared.library.songs.map {
                it.copy(uri = Uri.fromFile(File(published, it.uri)).toString())
            }.withSongCodes(),
                soundFont = prepared.library.soundFont.copy(path = font.path),
                background = prepared.library.background?.let { it.copy(uri = Uri.fromFile(File(published, it.uri)).toString()) })
            store.save(library)
            return library
        } catch (error: Throwable) { published.deleteRecursively(); font.delete(); throw error }
        finally { prepared.close(); lease.close() }
    }

    private fun openSong(value: String): InputStream {
        val uri = value.toUri()
        if (uri.scheme == PackedSongFiles.SCHEME) return PackedSongFiles.open(context, value)
        if (value.startsWith("asset:///")) return context.assets.open(value.removePrefix("asset:///"))
        if (uri.scheme == "file") {
            val candidate = File(requireNotNull(uri.path)).canonicalFile
            val root = File(context.filesDir, "restored").canonicalFile
            require(candidate.path.startsWith(root.path + File.separator)) { "Only imported or restored media can be backed up." }
            return candidate.inputStream()
        }
        require(uri.scheme == "content") { "Unsupported song source in backup." }
        return context.contentResolver.openInputStream(uri) ?: throw IOException("Song file could not be opened.")
    }

    private fun copy(input: InputStream, output: OutputStream, limit: Long, check: () -> Unit, digest: MessageDigest? = null, crc: CRC32? = null): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            check()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "File or backup exceeds its size limit (512 MB total, 256 MB per audio file)." }
            output.write(buffer, 0, count); digest?.update(buffer, 0, count); crc?.update(buffer, 0, count)
        }
        return total
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun checkJsonDepth(text: String) {
        var depth = 0
        var quoted = false
        var escaped = false
        text.forEach { character ->
            if (quoted) {
                if (escaped) escaped = false else if (character == '\\') escaped = true else if (character == '"') quoted = false
            } else when (character) {
                '"' -> quoted = true
                '{', '[' -> { depth++; require(depth <= 32) { "Backup metadata is nested too deeply." } }
                '}', ']' -> { depth--; require(depth >= 0) { "Invalid backup metadata." } }
            }
        }
        require(depth == 0 && !quoted) { "Truncated backup metadata." }
    }
}
