package com.singalong.app.data

import android.content.Context
import com.singalong.core.Library
import com.singalong.core.LyricLine
import com.singalong.core.LyricSpan
import com.singalong.core.Lyrics
import com.singalong.core.MidiParser
import com.singalong.core.QueueEntry
import com.singalong.core.Song
import com.singalong.core.SongFormat
import com.singalong.core.SoundFont
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Read-only compatibility for JSON schemas 1/2/3. Never rewrites or removes the source. */
internal class LegacyLibraryImporter(private val context: Context, private val file: File) {
    fun read(): Library {
        // AtomicFile's .bak is the last committed version if an older write was interrupted.
        val source = File(file.path + ".bak").takeIf(File::exists) ?: file
        if (!source.exists()) return demos()
        val root = JSONObject(source.readText(Charsets.UTF_8))
        val version = root.getInt("version")
        check(version in 1..3) { "This library needs a newer version of SingAlong." }
        val songs = root.getJSONArray("songs").objects().map { song ->
            Song(song.getString("id"), song.getString("title"), song.getString("artist"),
                song.getString("uri"), song.optString("lyrics"), song.optBoolean("favorite"),
                song.optBoolean("demo"), SongFormat.valueOf(song.optString("format", "AUDIO")),
                embeddedLyrics = readEmbedded(song.optJSONObject("embeddedLyrics")),
                lyricEncoding = song.optString("lyricEncoding").ifBlank { null },
                lyricOffsetMs = song.optInt("lyricOffsetMs", 0), midiTranspose = song.optInt("midiTranspose", 0),
                midiTempoPercent = song.optInt("midiTempoPercent", 100))
        }.toMutableList()
        if (version == 1 && songs.none { it.id == "demo-midi-first-light" }) songs += midiDemo()
        if (version < 3) {
            val bundledLrc = bundledLrc()
            val index = songs.indexOfFirst { it.id == "demo-midi-first-light" }
            if (index >= 0) {
                val embedded = midiDemo()
                val old = songs[index]
                songs[index] = old.copy(lyrics = if (old.lyrics == bundledLrc) "" else old.lyrics,
                    embeddedLyrics = embedded.embeddedLyrics, lyricEncoding = embedded.lyricEncoding)
            }
        }
        val validIds = songs.map { it.id }.toSet()
        val queue = root.getJSONArray("queue").objects().map {
            QueueEntry(it.getString("id"), it.getString("songId"))
        }.filter { it.songId in validIds }
        val font = root.optJSONObject("soundFont")?.let {
            SoundFont(it.getString("name"), it.getString("path"), it.getInt("presets"))
        } ?: SoundFont()
        return Library(songs, queue, root.optString("currentSongId").takeIf { it in validIds }, font)
    }

    private fun demos() = Library(songs = listOf(Song(
        id = "demo-first-light", title = "First Light", artist = "SingAlong · original demo",
        uri = "asset:///first_light.wav", lyrics = bundledLrc(), demo = true,
    ), midiDemo()))

    private fun bundledLrc() = context.assets.open("first_light.lrc").bufferedReader().use { it.readText() }

    private fun midiDemo(): Song {
        val sequence = MidiParser.parse(context.assets.open("first_light.mid").use { it.readBytes() })
        return Song("demo-midi-first-light", "First Light (MIDI)", "SingAlong · original MIDI",
            "asset:///first_light.mid", demo = true, format = SongFormat.MIDI,
            embeddedLyrics = sequence.lyrics, lyricEncoding = sequence.lyricEncoding)
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private fun readEmbedded(value: JSONObject?): Lyrics {
        if (value == null) return Lyrics(emptyList())
        return Lyrics(value.getJSONArray("lines").objects().map { line ->
            LyricLine(line.getLong("startMs"), line.getString("text"), line.getJSONArray("spans").objects().map {
                LyricSpan(it.getLong("startMs"), it.getString("text"))
            })
        }, value.optString("title").ifBlank { null }, value.optString("artist").ifBlank { null })
    }
}
