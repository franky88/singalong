package com.singalong.app.data

import com.singalong.core.Lyrics
import com.singalong.core.MidiSequence
import com.singalong.core.Song
import com.singalong.core.SongFormat
import java.util.UUID

internal fun localSongFormat(name: String): SongFormat? = when (name.substringAfterLast('.', "").lowercase()) {
    "mid", "midi", "kar" -> SongFormat.MIDI
    "mp3", "wav", "m4a", "aac", "flac", "ogg", "opus" -> SongFormat.AUDIO
    "mp4", "m4v", "mkv", "webm", "3gp" -> SongFormat.VIDEO
    else -> null
}

internal fun localSong(name: String, uri: String, format: SongFormat, midi: MidiSequence?) = Song(
    UUID.randomUUID().toString(), name.substringBeforeLast('.'),
    when (format) { SongFormat.MIDI -> "MIDI / KAR"; SongFormat.VIDEO -> "Local video"; SongFormat.AUDIO -> "Local audio" }, uri,
    format = format, embeddedLyrics = midi?.lyrics ?: Lyrics(emptyList()), lyricEncoding = midi?.lyricEncoding,
)
