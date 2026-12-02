package com.singalong.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import com.singalong.core.Library
import com.singalong.core.LyricLine
import com.singalong.core.LyricSpan
import com.singalong.core.Lyrics
import com.singalong.core.QueueEntry
import com.singalong.core.Song
import com.singalong.core.SongCatalog
import com.singalong.core.SongFormat
import com.singalong.core.SoundFont
import com.singalong.core.PlaybackRecord
import com.singalong.core.PlaybackOutcome
import com.singalong.core.validate
import com.singalong.core.ReservationReceipt
import com.singalong.core.ReservationRequest
import com.singalong.core.RECEIPT_RETENTION_MS
import com.singalong.core.MAX_RESERVATION_RECEIPTS
import com.singalong.core.SongSearchRequest
import com.singalong.core.SongSearchItem
import com.singalong.core.SongSearchPage
import com.singalong.core.SEARCH_PAGE_SIZE
import com.singalong.core.CatalogChangedException
import com.singalong.core.FolderTrack
import com.singalong.core.Playlist
import com.singalong.core.PlaylistItem
import com.singalong.core.SongFolder
import com.singalong.core.songCode
import com.singalong.core.withSongCodes
import com.singalong.core.MelodySettings
import com.singalong.core.EqualizerSettings
import java.io.File
import org.json.JSONObject

/** Synchronous storage boundary; callers perform reads/writes off the playback/UI thread. */
class LibraryStore internal constructor(
    private val context: Context,
    private val databaseName: String = DATABASE_NAME,
    private val legacyFile: File = File(context.filesDir, "library-v1.json"),
    private val configureTransaction: (SQLiteDatabase) -> Unit = {},
) {
    private var cached: Library? = null
    private var cachedRevision = -1L

    @Synchronized
    fun read(): Library {
        val (library, revision) = transaction { db ->
            initialize(db)
            readLibrary(db) to revision(db)
        }
        cached = library
        cachedRevision = revision
        return library
    }

    /** Hold the same write boundary as saves while checking/deleting unreferenced managed files. */
    @Synchronized
    internal fun <T> withLibrarySnapshot(action: (Library) -> T): T = transaction { db ->
        initialize(db)
        action(readLibrary(db).also { it.validate() })
    }

    /** Bounded SQL search; callers run this off the UI/audio thread. */
    @Synchronized
    fun searchSongs(request: SongSearchRequest, cancellation: CancellationSignal? = null): SongSearchPage = transaction { db ->
        cancellation?.throwIfCanceled()
        initialize(db)
        val catalogRevision = db.rawQuery("SELECT catalog_revision FROM library_state WHERE id=1", null)
            .use { check(it.moveToFirst()); it.getLong(0) }
        if (request.revision != null && request.revision != catalogRevision) throw CatalogChangedException()
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (request.favoritesOnly) clauses += "favorite=1"
        val words = request.words
        val code = words.singleOrNull()?.let(::songCode)
        words.forEach { word ->
            clauses += if (code == null) "(instr(search_title,?)>0 OR instr(search_artist,?)>0)"
                else "(instr(search_title,?)>0 OR instr(search_artist,?)>0 OR song_code=?)"
            args += word; args += word
            if (code != null) args += code
        }
        val where = if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")
        args += (SEARCH_PAGE_SIZE + 1).toString(); args += request.offset.toString()
        val sql = "SELECT id,title,artist,CASE WHEN video=1 THEN 'VIDEO' ELSE format END AS format,favorite,demo,song_code,(lrc<>'') AS has_lrc," +
            "(lrc<>'' OR EXISTS(SELECT 1 FROM lyric_lines WHERE song_id=songs.id)) AS has_lyrics," +
            "COALESCE(folder_tracks.missing,0) AS missing FROM songs " +
            "LEFT JOIN folder_tracks ON folder_tracks.song_id=songs.id$where ORDER BY position,id LIMIT ? OFFSET ?"
        val rows = db.rawQuery(sql, args.toTypedArray(), cancellation).use { cursor ->
            buildList { while (cursor.moveToNext()) add(SongSearchItem(cursor.text("id"), cursor.text("title"),
                cursor.text("artist"), SongFormat.valueOf(cursor.text("format")), cursor.int("favorite") != 0,
                cursor.int("demo") != 0, cursor.int("has_lrc") != 0, cursor.int("has_lyrics") != 0,
                cursor.optional("song_code"), cursor.int("missing") != 0)) }
        }
        SongSearchPage(rows.take(SEARCH_PAGE_SIZE), if (rows.size > SEARCH_PAGE_SIZE) request.offset + SEARCH_PAGE_SIZE else null, catalogRevision)
    }

    /** Commit each snapshot atomically, updating only changed records and lyric collections. */
    @Synchronized
    fun save(library: Library) { persist(library, null) }

    @Synchronized
    fun saveReservation(library: Library, receipt: ReservationReceipt) = persist(library, receipt)

    private fun persist(requested: Library, receipt: ReservationReceipt?): Library {
        val library = requested.copy(songs = SongCatalog.of(requested.songs))
        library.validate()
        val (committedLibrary, committedRevision) = transaction { db ->
            initialize(db)
            val beforeRevision = revision(db)
            val before = if (beforeRevision == cachedRevision) cached ?: readLibrary(db) else readLibrary(db)
            if (receipt != null) {
                db.delete("reservation_receipts", "accepted_at_ms<?", arrayOf((receipt.acceptedAtMs - RECEIPT_RETENTION_MS).toString()))
                val existing = db.rawQuery("SELECT song_id,singer,entry_id FROM reservation_receipts WHERE request_id=?", arrayOf(receipt.request.requestId)).use {
                    if (!it.moveToFirst()) null else Triple(it.getString(0), it.getString(1), it.getString(2))
                }
                if (existing != null) {
                    require(existing == Triple(receipt.request.songId, receipt.request.singer, receipt.entryId)) { "Reservation request was already used." }
                    return@transaction before to beforeRevision
                } else {
                    val count = db.rawQuery("SELECT count(*) FROM reservation_receipts", null).use { it.moveToFirst(); it.getLong(0) }
                    require(count < MAX_RESERVATION_RECEIPTS) { "Reservation history is full. Try again after older requests expire." }
                    require(library.queue.any { it.id == receipt.entryId && it.songId == receipt.request.songId && it.singer == receipt.request.singer })
                    db.insertOrThrow("reservation_receipts", null, ContentValues().apply {
                        put("request_id", receipt.request.requestId); put("song_id", receipt.request.songId); put("singer", receipt.request.singer)
                        put("entry_id", receipt.entryId); put("accepted_at_ms", receipt.acceptedAtMs)
                    })
                }
            }
            if (before == library) return@transaction before to beforeRevision
            val catalogChanged = before.songs !== library.songs && before.songs != library.songs
            writeChanges(db, before, library, catalogChanged)
            if (catalogChanged) db.execSQL("UPDATE library_state SET catalog_revision=catalog_revision+1 WHERE id=1")
            val nextRevision = beforeRevision + 1
            db.update("library_state", stateValues(library, nextRevision), "id=1", null)
            library to nextRevision
        }
        // Never advance the cache after a failed/rolled-back commit.
        cached = committedLibrary
        cachedRevision = committedRevision
        return committedLibrary
    }

    @Synchronized
    fun readReservationReceipts(nowMs: Long = System.currentTimeMillis()): List<ReservationReceipt> = transaction { db ->
        initialize(db)
        db.delete("reservation_receipts", "accepted_at_ms<?", arrayOf((nowMs - RECEIPT_RETENTION_MS).toString()))
        db.query("reservation_receipts", null, null, null, null, null, "accepted_at_ms DESC", MAX_RESERVATION_RECEIPTS.toString()).use { rows ->
            buildList { while (rows.moveToNext()) add(ReservationReceipt(ReservationRequest(rows.text("request_id"), rows.text("song_id"), rows.text("singer")), rows.text("entry_id"), rows.long("accepted_at_ms"))) }
        }
    }

    private fun <T> transaction(block: (SQLiteDatabase) -> T): T =
        LibraryDatabase(context.applicationContext, databaseName).use { helper ->
            val db = helper.writableDatabase
            db.beginTransactionNonExclusive()
            var failure: Throwable? = null
            try {
                configureTransaction(db)
                val result = block(db)
                db.setTransactionSuccessful()
                result
            } catch (error: Throwable) { failure = error; throw error }
            finally {
                try { db.endTransaction() }
                catch (error: Throwable) { if (failure != null) failure.addSuppressed(error) else throw error }
            }
        }

    private fun initialize(db: SQLiteDatabase) {
        db.rawQuery("SELECT 1 FROM library_state WHERE id=1", null).use { if (it.moveToFirst()) return }
        val legacy = LegacyLibraryImporter(context, legacyFile).read()
        val imported = legacy.copy(songs = legacy.songs.withSongCodes())
        imported.validate()
        writeChanges(db, Library(), imported)
        // This row marks migration complete and commits with all imported data.
        db.insertOrThrow("library_state", null, stateValues(imported, 0).apply { put("id", 1) })
    }

    private fun revision(db: SQLiteDatabase) = db.rawQuery("SELECT revision FROM library_state WHERE id=1", null)
        .use { check(it.moveToFirst()); it.getLong(0) }

    private fun readLibrary(db: SQLiteDatabase): Library {
        val spans = mutableMapOf<Pair<String, Int>, MutableList<LyricSpan>>()
        db.query("lyric_spans", null, null, null, null, null, "song_id,line_position,position").use { rows ->
            while (rows.moveToNext()) spans.getOrPut(rows.text("song_id") to rows.int("line_position")) { mutableListOf() }
                .add(LyricSpan(rows.long("start_ms"), rows.text("text")))
        }
        val lines = mutableMapOf<String, MutableList<LyricLine>>()
        db.query("lyric_lines", null, null, null, null, null, "song_id,position").use { rows ->
            while (rows.moveToNext()) {
                val id = rows.text("song_id")
                lines.getOrPut(id) { mutableListOf() }.add(LyricLine(rows.long("start_ms"), rows.text("text"),
                    spans[id to rows.int("position")] ?: emptyList()))
            }
        }
        val folderTracks = mutableMapOf<String, FolderTrack>()
        db.query("folder_tracks", null, null, null, null, null, null).use { rows ->
            while (rows.moveToNext()) folderTracks[rows.text("song_id")] = FolderTrack(rows.text("folder_id"),
                rows.text("path"), rows.text("sha256"), rows.int("missing") != 0)
        }
        val songs = mutableListOf<Song>()
        val songColumns = arrayOf("id", "title", "artist", "uri", "lrc", "favorite", "demo", "format",
            "embedded_title", "embedded_artist", "lyric_encoding", "lyric_offset_ms", "midi_transpose", "midi_tempo_percent", "song_code",
            "melody_channel", "melody_muted", "video")
        db.query("songs", songColumns, null, null, null, null, "position,id").use { rows ->
            while (rows.moveToNext()) {
                val id = rows.getString(0)
                songs += Song(id, rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4),
                    rows.getInt(5) != 0, rows.getInt(6) != 0, if (rows.getInt(17) != 0) SongFormat.VIDEO else SongFormat.valueOf(rows.getString(7)),
                    Lyrics(lines[id] ?: emptyList(), rows.getString(8), rows.getString(9)),
                    rows.getString(10), rows.getInt(11), rows.getInt(12), rows.getInt(13), rows.getString(14), folderTracks[id],
                    MelodySettings(if (rows.isNull(15)) null else rows.getInt(15), rows.getInt(16) != 0))
            }
        }
        val queue = mutableListOf<QueueEntry>()
        db.query("queue_entries", null, null, null, null, null, "position,id").use { rows ->
            while (rows.moveToNext()) queue += QueueEntry(rows.text("id"), rows.text("song_id"), rows.text("singer"))
        }
        val history = mutableListOf<PlaybackRecord>()
        db.query("play_history", null, null, null, null, null, "position,id").use { rows ->
            while (rows.moveToNext()) history += PlaybackRecord(rows.text("id"), rows.optional("song_id"),
                rows.text("title"), rows.text("artist"), rows.long("started_at_ms"),
                rows.getColumnIndexOrThrow("finished_at_ms").let { if (rows.isNull(it)) null else rows.getLong(it) },
                rows.long("position_ms"), PlaybackOutcome.valueOf(rows.text("outcome")))
        }
        val folders = db.query("song_folders", null, null, null, null, null, "rowid").use { rows ->
            buildList { while (rows.moveToNext()) add(SongFolder(rows.text("id"), rows.text("name"), rows.text("tree_uri"))) }
        }
        val items = mutableMapOf<String, MutableList<PlaylistItem>>()
        db.query("playlist_items", null, null, null, null, null, "playlist_id,position").use { rows ->
            while (rows.moveToNext()) items.getOrPut(rows.text("playlist_id")) { mutableListOf() }
                .add(PlaylistItem(rows.text("id"), rows.text("song_id")))
        }
        val playlists = db.query("playlists", null, null, null, null, null, "position").use { rows ->
            buildList { while (rows.moveToNext()) add(Playlist(rows.text("id"), rows.text("name"), items[rows.text("id")].orEmpty())) }
        }
        return db.rawQuery("SELECT * FROM library_state WHERE id=1", null).use { row ->
            check(row.moveToFirst())
            Library(SongCatalog.of(songs), queue, row.optional("current_song_id"),
                SoundFont(row.text("font_name"), row.text("font_path"), row.int("font_presets")), history, row.text("current_singer"),
                playlists, folders, StageSettingsCodec.decode(runCatching { JSONObject(row.text("stage_settings")) }.getOrNull()),
                EqualizerSettings(row.int("eq_bass"), row.int("eq_mid"), row.int("eq_treble")),
                StageBackgroundCodec.decode(row.optional("background")?.let(::JSONObject)))
        }
    }

    private fun writeChanges(db: SQLiteDatabase, before: Library, after: Library,
        catalogChanged: Boolean = before.songs != after.songs) {
        writeFolders(db, before.folders, after.folders)
        if (catalogChanged) {
            val oldCatalog = SongCatalog.of(before.songs)
            val newCatalog = SongCatalog.of(after.songs)
            // Release changed numbers before a restore or other snapshot can reassign them.
            oldCatalog.forEach { song ->
                if (song.code != null && newCatalog.findById(song.id)?.code != song.code)
                    db.update("songs", ContentValues().apply { putNull("song_code") }, "id=?", arrayOf(song.id))
            }
            val oldPositions by lazy { before.songs.mapIndexed { index, song -> song.id to index }.toMap() }
            after.songs.forEachIndexed { index, song ->
                val previous = oldCatalog.findById(song.id)
                if (previous == null) db.insertOrThrow("songs", null, songValues(song, index))
                else if (previous != song) db.update("songs", songValues(song, index), "id=?", arrayOf(song.id))
                else if (before.songs.getOrNull(index)?.id != song.id && oldPositions[song.id] != index)
                    db.update("songs", ContentValues().apply { put("position", index) }, "id=?", arrayOf(song.id))
                if (previous?.folderTrack != song.folderTrack) writeFolderTrack(db, song)
                if (previous == null || previous.embeddedLyrics.lines != song.embeddedLyrics.lines) {
                    db.delete("lyric_lines", "song_id=?", arrayOf(song.id))
                    song.embeddedLyrics.lines.forEachIndexed { lineIndex, line ->
                        db.insertOrThrow("lyric_lines", null, ContentValues().apply {
                            put("song_id", song.id); put("position", lineIndex); put("start_ms", line.startMs); put("text", line.text)
                        })
                        line.spans.forEachIndexed { spanIndex, span ->
                            db.insertOrThrow("lyric_spans", null, ContentValues().apply {
                                put("song_id", song.id); put("line_position", lineIndex); put("position", spanIndex)
                                put("start_ms", span.startMs); put("text", span.text)
                            })
                        }
                    }
                }
            }
        }
        val oldQueue = before.queue.mapIndexed { index, entry -> entry.id to (index to entry) }.toMap()
        val remainingQueue = after.queue.map { it.id }.toSet()
        before.queue.filterNot { it.id in remainingQueue }.forEach { db.delete("queue_entries", "id=?", arrayOf(it.id)) }
        after.queue.forEachIndexed { index, entry ->
            val previous = oldQueue[entry.id]
            if (previous == null || previous != (index to entry)) {
                val values = ContentValues().apply { put("id", entry.id); put("song_id", entry.songId); put("position", index); put("singer", entry.singer) }
                if (previous == null) db.insertOrThrow("queue_entries", null, values)
                else db.update("queue_entries", values, "id=?", arrayOf(entry.id))
            }
        }
        if (catalogChanged) {
            val remainingSongs = SongCatalog.of(after.songs)
            before.songs.filterNot { remainingSongs.containsId(it.id) }.forEach { db.delete("songs", "id=?", arrayOf(it.id)) }
        }
        if (before.playlists != after.playlists) writePlaylists(db, before.playlists, after.playlists)
        val oldHistory = before.history.mapIndexed { index, record -> record.id to (index to record) }.toMap()
        val remainingHistory = after.history.map { it.id }.toSet()
        before.history.filterNot { it.id in remainingHistory }.forEach { db.delete("play_history", "id=?", arrayOf(it.id)) }
        after.history.forEachIndexed { index, record ->
            val previous = oldHistory[record.id]
            if (previous != (index to record)) {
                val values = ContentValues().apply {
                    put("id", record.id); put("position", index); put("song_id", record.songId)
                    put("title", record.title); put("artist", record.artist); put("started_at_ms", record.startedAtMs)
                    put("finished_at_ms", record.finishedAtMs); put("position_ms", record.positionMs); put("outcome", record.outcome.name)
                }
                if (previous == null) db.insertOrThrow("play_history", null, values)
                else db.update("play_history", values, "id=?", arrayOf(record.id))
            }
        }
    }

    private fun songValues(song: Song, index: Int) = ContentValues().apply {
        put("id", song.id); put("position", index); put("title", song.title); put("artist", song.artist); put("uri", song.uri)
        put("search_title", song.title.lowercase()); put("search_artist", song.artist.lowercase())
        put("lrc", song.lyrics); put("favorite", if (song.favorite) 1 else 0); put("demo", if (song.demo) 1 else 0)
        put("format", if (song.format == SongFormat.VIDEO) "AUDIO" else song.format.name)
        put("video", if (song.format == SongFormat.VIDEO) 1 else 0)
        put("embedded_title", song.embeddedLyrics.title); put("embedded_artist", song.embeddedLyrics.artist)
        put("lyric_encoding", song.lyricEncoding); put("lyric_offset_ms", song.lyricOffsetMs)
        put("midi_transpose", song.midiTranspose); put("midi_tempo_percent", song.midiTempoPercent)
        put("song_code", song.code)
        put("melody_channel", song.melody.channel); put("melody_muted", if (song.melody.muted) 1 else 0)
    }

    private fun writeFolders(db: SQLiteDatabase, before: List<SongFolder>, after: List<SongFolder>) {
        if (before == after) return
        val old = before.associateBy { it.id }
        val retained = after.mapTo(HashSet()) { it.id }
        before.filterNot { it.id in retained }.forEach { db.delete("song_folders", "id=?", arrayOf(it.id)) }
        after.filter { old[it.id] != it }.forEach { folder ->
            val values = ContentValues().apply { put("id", folder.id); put("name", folder.name); put("tree_uri", folder.treeUri) }
            if (old[folder.id] == null) db.insertOrThrow("song_folders", null, values)
            else db.update("song_folders", values, "id=?", arrayOf(folder.id))
        }
    }

    private fun writeFolderTrack(db: SQLiteDatabase, song: Song) {
        val track = song.folderTrack
        if (track == null) db.delete("folder_tracks", "song_id=?", arrayOf(song.id))
        else db.replaceOrThrow("folder_tracks", null, ContentValues().apply {
            put("song_id", song.id); put("folder_id", track.folderId); put("path", track.path)
            put("sha256", track.sha256); put("missing", if (track.missing) 1 else 0)
        })
    }

    private fun writePlaylists(db: SQLiteDatabase, before: List<Playlist>, after: List<Playlist>) {
        val old = before.associateBy { it.id }
        val retained = after.mapTo(HashSet()) { it.id }
        before.filterNot { it.id in retained }.forEach { db.delete("playlists", "id=?", arrayOf(it.id)) }
        after.forEachIndexed { position, playlist ->
            val previous = old[playlist.id]
            if (previous != playlist || before.getOrNull(position)?.id != playlist.id) {
                val values = ContentValues().apply { put("id", playlist.id); put("name", playlist.name); put("position", position) }
                if (previous == null) db.insertOrThrow("playlists", null, values)
                else db.update("playlists", values, "id=?", arrayOf(playlist.id))
            }
            if (previous?.items != playlist.items) {
                db.delete("playlist_items", "playlist_id=?", arrayOf(playlist.id))
                playlist.items.forEachIndexed { itemPosition, item ->
                    db.insertOrThrow("playlist_items", null, ContentValues().apply {
                        put("playlist_id", playlist.id); put("id", item.id); put("song_id", item.songId); put("position", itemPosition)
                    })
                }
            }
        }
    }

    private fun stateValues(library: Library, revision: Long) = ContentValues().apply {
        put("current_song_id", library.currentSongId); put("font_name", library.soundFont.name)
        put("current_singer", library.currentSinger)
        put("font_path", library.soundFont.path); put("font_presets", library.soundFont.presets); put("revision", revision)
        put("stage_settings", StageSettingsCodec.encode(library.stageSettings).toString())
        put("eq_bass", library.equalizer.bassDb); put("eq_mid", library.equalizer.midDb); put("eq_treble", library.equalizer.trebleDb)
        put("background", library.background?.let { StageBackgroundCodec.encode(it).toString() })
    }

    fun displayName(uri: Uri): String = context.contentResolver.query(
        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
    )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: "Imported song"

    fun readLyrics(uri: Uri): String {
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var count: Int
            while (stream.read(chunk).also { count = it } != -1) {
                require(buffer.size() + count <= 1_048_576) { "Choose an LRC file smaller than 1 MB." }
                buffer.write(chunk, 0, count)
            }
            buffer.toByteArray()
        } ?: error("The lyrics file could not be opened.")
        return bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private fun Cursor.text(name: String): String = getString(getColumnIndexOrThrow(name))
    private fun Cursor.optional(name: String): String? = getString(getColumnIndexOrThrow(name))
    private fun Cursor.int(name: String) = getInt(getColumnIndexOrThrow(name))
    private fun Cursor.long(name: String) = getLong(getColumnIndexOrThrow(name))

    companion object { const val DATABASE_NAME = "singalong-library.db" }
}
