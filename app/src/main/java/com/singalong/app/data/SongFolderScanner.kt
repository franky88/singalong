package com.singalong.app.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.singalong.core.FolderTrack
import com.singalong.core.Library
import com.singalong.core.MelodySettings
import com.singalong.core.MidiParser
import com.singalong.core.Song
import com.singalong.core.SongFolder
import com.singalong.core.SongFormat
import com.singalong.core.withSongCodes
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

data class FolderReview(
    val name: String,
    val added: Int,
    val updated: Int,
    val duplicates: Int,
    val unreadable: Int,
    val missing: Int,
    val missingTitles: List<String>,
)

internal class FolderPlan(
    val folder: SongFolder,
    val review: FolderReview,
    private val matches: Map<String, Song>,
    private val added: List<Song>,
) {
    fun apply(library: Library): Library {
        val songs = library.songs.map { song ->
            val track = song.folderTrack
            if (track?.folderId != folder.id) song else {
                val found = matches[song.id]
                if (found == null) song.copy(folderTrack = track.copy(missing = true)) else {
                    val changed = track.sha256 != found.folderTrack!!.sha256
                    song.copy(uri = found.uri, format = found.format, folderTrack = found.folderTrack,
                        embeddedLyrics = if (changed) found.embeddedLyrics else song.embeddedLyrics,
                        lyricEncoding = if (changed) found.lyricEncoding else song.lyricEncoding,
                        melody = if (changed) MelodySettings() else song.melody)
                }
            }
        }
        val folders = if (library.folders.any { it.id == folder.id })
            library.folders.map { if (it.id == folder.id) folder else it } else library.folders + folder
        return library.copy(songs = (songs + added).withSongCodes(), folders = folders)
    }
}

/** Use provider document IDs for identity, with hashes and relative paths for moves or remounts. */
internal fun documentKey(value: String): String {
    val uri = Uri.parse(value)
    return if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
        runCatching { "${uri.authority}/${DocumentsContract.getDocumentId(uri)}" }.getOrDefault(value)
    } else value
}

internal fun reviewFolder(library: Library, folder: SongFolder, files: List<Song>, unreadable: Int): FolderPlan {
    val previous = library.songs.filter { it.folderTrack?.folderId == folder.id }
    val available = files.sortedBy { it.folderTrack!!.path }.associateByTo(LinkedHashMap()) { it.uri }
    val matches = mutableMapOf<String, Song>()
    fun match(previousKey: (Song) -> String) {
        val groups = available.values.groupBy(previousKey)
        for (song in previous) {
            if (song.id in matches) continue
            val file = groups[previousKey(song)]?.singleOrNull() ?: continue
            if (available.remove(file.uri) != null) matches[song.id] = file
        }
    }
    match { documentKey(it.uri) }
    // If a document moved and more than one byte-identical copy exists, use the first path.
    val byHash = available.values.groupBy { it.folderTrack!!.sha256 }.mapValues { ArrayDeque(it.value) }
    for (song in previous) {
        if (song.id in matches) continue
        val file = byHash[song.folderTrack!!.sha256]?.removeFirstOrNull() ?: continue
        available.remove(file.uri)
        matches[song.id] = file
    }
    match { it.folderTrack!!.path }
    val otherSongs = library.songs.filter { it.folderTrack?.folderId != folder.id }
    val seenDocuments = (otherSongs.asSequence() + matches.values.asSequence()).map { documentKey(it.uri) }.toHashSet()
    val seenHashes = (otherSongs.asSequence() + matches.values.asSequence())
        .mapNotNull { it.folderTrack?.takeUnless(FolderTrack::missing)?.sha256 }.toHashSet()
    val added = available.values.filter { file ->
        val document = documentKey(file.uri)
        val hash = file.folderTrack!!.sha256
        if (document in seenDocuments || hash in seenHashes) false else {
            seenDocuments.add(document); seenHashes.add(hash); true
        }
    }
    val missing = previous.filterNot { it.id in matches }
    val updated = previous.count { song -> matches[song.id]?.let { it.uri != song.uri || it.folderTrack != song.folderTrack } == true }
    return FolderPlan(folder, FolderReview(folder.name, added.size, updated, available.size - added.size, unreadable,
        missing.size, missing.take(5).map { it.title }), matches, added)
}

internal class SongFolderScanner(private val resolver: ContentResolver) {
    private data class Directory(val id: String, val path: String, val depth: Int)
    private data class FileEntry(val uri: Uri, val name: String, val path: String, val format: SongFormat)

    fun scan(library: Library, tree: Uri, reconnectId: String?, checkActive: () -> Unit): FolderPlan {
        require(DocumentsContract.isTreeUri(tree)) { "Choose a folder with Android's folder picker." }
        val known = library.folders.firstOrNull { it.treeUri == tree.toString() }
        require(reconnectId == null || known == null || reconnectId == known.id) { "That folder is already linked to a different source." }
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val name = resolver.query(rootUri, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)
            ?.use { rows ->
                require(rows.moveToFirst() && rows.getString(1) == Document.MIME_TYPE_DIR) { "The folder is unavailable. Reconnect it in Android's folder picker." }
                rows.getString(0)
            } ?: error("The folder is unavailable.")
        val folder = SongFolder(reconnectId ?: known?.id ?: UUID.randomUUID().toString(), name.ifBlank { "Song folder" }, tree.toString())
        val files = listFiles(tree, rootId, checkActive)
        val buffer = ByteArray(64 * 1024)
        var remaining = 8L * 1024 * 1024 * 1024
        var unreadable = 0
        val songs = files.mapNotNull { file ->
            checkActive()
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val input = resolver.openInputStream(file.uri) ?: throw IOException("Document could not be read.")
                val midiBytes = if (file.format == SongFormat.MIDI) ByteArrayOutputStream() else null
                val fileLimit = if (midiBytes != null) MidiParser.MAX_FILE_BYTES.toLong() else 256L * 1024 * 1024
                input.use { stream ->
                    var size = 0L
                    while (true) {
                        checkActive()
                        val count = stream.read(buffer)
                        if (count < 0) break
                        remaining -= count
                        check(remaining >= 0) { "Folder scan exceeds 8 GiB of file data." }
                        size += count
                        require(size <= fileLimit) { "File exceeds its size limit." }
                        digest.update(buffer, 0, count)
                        midiBytes?.write(buffer, 0, count)
                    }
                    require(size > 0) { "Empty song file." }
                }
                // Validate MIDI now. Like ZIP imports, load its lyrics when the song is played.
                midiBytes?.let { MidiParser.parse(it.toByteArray()) }
                localSong(file.name, file.uri.toString(), file.format, null)
                    .copy(folderTrack = FolderTrack(folder.id, file.path, digest.digest().hex()))
            } catch (_: IOException) { unreadable++; null }
            catch (_: IllegalArgumentException) { unreadable++; null }
        }
        return reviewFolder(library, folder, songs, unreadable)
    }

    private fun listFiles(tree: Uri, rootId: String, checkActive: () -> Unit): List<FileEntry> {
        val pending = ArrayDeque<Directory>()
        pending.add(Directory(rootId, "", 0))
        val visited = hashSetOf(rootId)
        val files = mutableListOf<FileEntry>()
        var entries = 0
        while (pending.isNotEmpty()) {
            checkActive()
            val directory = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory.id)
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS)
            val cursor = resolver.query(children, columns, null, null, null) ?: error("The folder could not be read. Reconnect it and try again.")
            cursor.use { rows ->
                while (rows.moveToNext()) {
                    checkActive()
                    check(++entries <= 10_000) { "A folder scan supports up to 10,000 entries." }
                    val id = rows.getString(0)
                    if (!visited.add(id)) continue
                    val name = rows.getString(1)
                    val path = directory.path + "/" + Uri.encode(name)
                    if (rows.getString(2) == Document.MIME_TYPE_DIR) {
                        check(directory.depth < 16) { "Folder nesting exceeds 16 levels." }
                        pending.add(Directory(id, path, directory.depth + 1))
                    } else if (rows.getInt(3) and Document.FLAG_VIRTUAL_DOCUMENT == 0) {
                        val format = localSongFormat(name) ?: continue
                        files.add(FileEntry(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, path, format))
                    }
                }
                requireComplete(rows)
            }
        }
        return files
    }

    private fun requireComplete(rows: Cursor) {
        check(!rows.extras.getBoolean(DocumentsContract.EXTRA_LOADING) && rows.extras.getString(DocumentsContract.EXTRA_ERROR).isNullOrEmpty()) {
            "The provider could not finish listing this folder. Reconnect it and try again."
        }
    }
}
