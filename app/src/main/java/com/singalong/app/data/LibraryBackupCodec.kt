package com.singalong.app.data

import com.singalong.core.*
import org.json.JSONArray
import org.json.JSONObject

/** Versioned backup metadata, independent of the on-device SQLite schema. */
internal object LibraryBackupCodec {
    fun encode(library: Library): JSONObject = JSONObject()
        .put("songs", JSONArray(library.songs.map { song -> JSONObject()
            .put("id", song.id).put("title", song.title).put("artist", song.artist).put("uri", song.uri)
            .put("code", song.code)
            .put("lyrics", song.lyrics).put("favorite", song.favorite).put("demo", song.demo).put("format", song.format.name)
            .put("lyricEncoding", song.lyricEncoding).put("lyricOffsetMs", song.lyricOffsetMs)
            .put("midiTranspose", song.midiTranspose).put("midiTempoPercent", song.midiTempoPercent)
            .put("melodyChannel", song.melody.channel).put("melodyMuted", song.melody.muted)
            .put("embeddedLyrics", JSONObject().put("title", song.embeddedLyrics.title).put("artist", song.embeddedLyrics.artist)
                .put("lines", JSONArray(song.embeddedLyrics.lines.map { line -> JSONObject()
                    .put("startMs", line.startMs).put("text", line.text)
                    .put("spans", JSONArray(line.spans.map { JSONObject().put("startMs", it.startMs).put("text", it.text) })) }))) }))
        .put("queue", JSONArray(library.queue.map { JSONObject().put("id", it.id).put("songId", it.songId).put("singer", it.singer) }))
        .put("currentSongId", library.currentSongId)
        .put("playlists", JSONArray(library.playlists.map { playlist -> JSONObject()
            .put("id", playlist.id).put("name", playlist.name)
            .put("items", JSONArray(playlist.items.map { JSONObject().put("id", it.id).put("songId", it.songId) })) }))
        .put("currentSinger", library.currentSinger)
        .put("stageSettings", StageSettingsCodec.encode(library.stageSettings))
        .put("equalizer", JSONObject().put("bass", library.equalizer.bassDb).put("mid", library.equalizer.midDb)
            .put("treble", library.equalizer.trebleDb))
        .put("background", library.background?.let(StageBackgroundCodec::encode))
        .put("soundFont", JSONObject().put("name", library.soundFont.name).put("path", library.soundFont.path).put("presets", library.soundFont.presets))
        .put("history", JSONArray(library.history.map { record -> JSONObject()
            .put("id", record.id).put("songId", record.songId).put("title", record.title).put("artist", record.artist)
            .put("startedAtMs", record.startedAtMs).put("finishedAtMs", record.finishedAtMs)
            .put("positionMs", record.positionMs).put("outcome", record.outcome.name) }))

    fun decode(root: JSONObject): Library {
        val songs = root.getJSONArray("songs").objects(10_000).map { song ->
            val embedded = song.getJSONObject("embeddedLyrics")
            val lines = embedded.getJSONArray("lines").objects(20_000).map { line ->
                val spans = line.getJSONArray("spans").objects(20_000).map { LyricSpan(it.getLong("startMs"), it.getString("text")) }
                val start = line.getLong("startMs")
                require(start >= 0 && spans.all { it.startMs >= start } && spans.zipWithNext().all { (a,b) -> a.startMs <= b.startMs }) { "Invalid lyric timing in backup." }
                LyricLine(start, line.getString("text"), spans)
            }
            require(lines.zipWithNext().all { (a,b) -> a.startMs <= b.startMs }) { "Unsorted lyric lines in backup." }
            val lrc = song.getString("lyrics")
            require(lrc.length <= 1_048_576) { "LRC text in backup is too large." }
            if (lrc.isNotBlank()) LrcParser.parse(lrc)
            Song(song.getString("id"), song.getString("title"), song.getString("artist"), song.getString("uri"), lrc,
                song.getBoolean("favorite"), song.getBoolean("demo"), SongFormat.valueOf(song.getString("format")),
                Lyrics(lines, embedded.optional("title"), embedded.optional("artist")), song.optional("lyricEncoding"),
                song.getInt("lyricOffsetMs"), song.getInt("midiTranspose"), song.getInt("midiTempoPercent"), song.optional("code"),
                melody = MelodySettings(if (song.isNull("melodyChannel")) null else song.getInt("melodyChannel"), song.optBoolean("melodyMuted")))
        }
        val queue = root.getJSONArray("queue").objects(50_000).map { QueueEntry(it.getString("id"), it.getString("songId"), it.optString("singer", "")) }
        val font = root.getJSONObject("soundFont")
        val history = root.getJSONArray("history").objects(MAX_HISTORY_RECORDS).map {
            PlaybackRecord(it.getString("id"), it.optional("songId"), it.getString("title"), it.getString("artist"),
                it.getLong("startedAtMs"), if (it.isNull("finishedAtMs")) null else it.getLong("finishedAtMs"),
                it.getLong("positionMs"), PlaybackOutcome.valueOf(it.getString("outcome")))
        }
        val playlists = if (root.has("playlists")) root.getJSONArray("playlists").objects(PLAYLIST_LIMIT).map { playlist ->
            Playlist(playlist.getString("id"), playlist.getString("name"), playlist.getJSONArray("items").objects(ROOM_QUEUE_LIMIT)
                .map { PlaylistItem(it.getString("id"), it.getString("songId")) })
        } else emptyList()
        val eq = root.optJSONObject("equalizer")
        return Library(songs, queue, root.optional("currentSongId"),
            SoundFont(font.getString("name"), font.getString("path"), font.getInt("presets")), history,
            root.optString("currentSinger", ""), playlists,
            stageSettings = StageSettingsCodec.decode(root.optJSONObject("stageSettings")),
            equalizer = EqualizerSettings(eq?.optInt("bass") ?: 0, eq?.optInt("mid") ?: 0, eq?.optInt("treble") ?: 0),
            background = StageBackgroundCodec.decode(root.optJSONObject("background")))
            .also { it.validate() }
    }

    private fun JSONArray.objects(limit: Int): List<JSONObject> {
        require(length() <= limit) { "Backup metadata exceeds the supported item count." }
        return (0 until length()).map(::getJSONObject)
    }
    private fun JSONObject.optional(name: String): String? = if (isNull(name)) null else getString(name)
}
