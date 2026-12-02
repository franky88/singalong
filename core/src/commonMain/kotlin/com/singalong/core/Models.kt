package com.singalong.core

enum class SongFormat { AUDIO, MIDI, VIDEO }
enum class BackgroundKind { IMAGE, VIDEO }
enum class BackgroundScale { FIT, FILL }
data class StageBackground(val uri: String, val name: String, val kind: BackgroundKind,
    val scale: BackgroundScale = BackgroundScale.FILL) {
    init { require(uri.isNotBlank() && name.length in 1..200) { "Invalid Stage background." } }
}
data class SoundFont(val name: String = "GeneralUser GS", val path: String = DEFAULT_PATH, val presets: Int = 287) {
    companion object {
        const val DEFAULT_PATH = "asset:///generaluser_gs.sf2"
        const val LEGACY_BASIC_PATH = "asset:///singalong_basic.sf2"
    }
}

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val uri: String,
    val lyrics: String = "",
    val favorite: Boolean = false,
    val demo: Boolean = false,
    val format: SongFormat = SongFormat.AUDIO,
    val embeddedLyrics: Lyrics = Lyrics(emptyList()),
    val lyricEncoding: String? = null,
    val lyricOffsetMs: Int = 0,
    val midiTranspose: Int = 0,
    val midiTempoPercent: Int = 100,
    val code: String? = null,
    val folderTrack: FolderTrack? = null,
    val melody: MelodySettings = MelodySettings(),
) {
    init {
        require(lyricOffsetMs in -5000..5000)
        require(midiTranspose in -12..12)
        require(midiTempoPercent in 50..150)
        require(code == null || code == songCode(code)) { "Invalid song number." }
    }
    fun resolvedLyrics() = if (lyrics.isNotBlank()) LrcParser.parse(lyrics) else embeddedLyrics
}

data class QueueEntry(val id: String, val songId: String, val singer: String = "") {
    init { require(singer.length <= 40 && singer.none { it.code < 32 || it.code in 127..159 }) { "Singer names must be at most 40 characters on one line." } }
}

data class Library(
    val songs: List<Song> = emptyList(),
    val queue: List<QueueEntry> = emptyList(),
    val currentSongId: String? = null,
    val soundFont: SoundFont = SoundFont(),
    val history: List<PlaybackRecord> = emptyList(),
    val currentSinger: String = "",
    val playlists: List<Playlist> = emptyList(),
    val folders: List<SongFolder> = emptyList(),
    val stageSettings: StageSettings = StageSettings(),
    val equalizer: EqualizerSettings = EqualizerSettings(),
    val background: StageBackground? = null,
)

fun List<Song>.search(query: String, favoritesOnly: Boolean = false): List<Song> {
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return filter { song ->
        (!favoritesOnly || song.favorite) && words.all { word ->
            song.title.contains(word, ignoreCase = true) ||
                song.artist.contains(word, ignoreCase = true)
        }
    }
}
