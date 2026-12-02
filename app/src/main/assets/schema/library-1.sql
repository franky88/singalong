-- Android library schema 1. Preserve stable song and reservation IDs.
CREATE TABLE songs (
    id TEXT PRIMARY KEY NOT NULL,
    position INTEGER NOT NULL CHECK(position >= 0),
    title TEXT NOT NULL,
    artist TEXT NOT NULL,
    uri TEXT NOT NULL,
    lrc TEXT NOT NULL,
    favorite INTEGER NOT NULL CHECK(favorite IN (0, 1)),
    demo INTEGER NOT NULL CHECK(demo IN (0, 1)),
    format TEXT NOT NULL CHECK(format IN ('AUDIO', 'MIDI')),
    embedded_title TEXT,
    embedded_artist TEXT,
    lyric_encoding TEXT,
    lyric_offset_ms INTEGER NOT NULL CHECK(lyric_offset_ms BETWEEN -5000 AND 5000),
    midi_transpose INTEGER NOT NULL CHECK(midi_transpose BETWEEN -12 AND 12),
    midi_tempo_percent INTEGER NOT NULL CHECK(midi_tempo_percent BETWEEN 50 AND 150)
);
CREATE INDEX songs_position ON songs(position, id);
CREATE TABLE lyric_lines (
    song_id TEXT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
    position INTEGER NOT NULL CHECK(position >= 0),
    start_ms INTEGER NOT NULL CHECK(start_ms >= 0),
    text TEXT NOT NULL,
    PRIMARY KEY(song_id, position)
);
CREATE TABLE lyric_spans (
    song_id TEXT NOT NULL,
    line_position INTEGER NOT NULL,
    position INTEGER NOT NULL CHECK(position >= 0),
    start_ms INTEGER NOT NULL CHECK(start_ms >= 0),
    text TEXT NOT NULL,
    PRIMARY KEY(song_id, line_position, position),
    FOREIGN KEY(song_id, line_position) REFERENCES lyric_lines(song_id, position) ON DELETE CASCADE
);
CREATE TABLE queue_entries (
    id TEXT PRIMARY KEY NOT NULL,
    song_id TEXT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
    position INTEGER NOT NULL CHECK(position >= 0)
);
CREATE INDEX queue_position ON queue_entries(position, id);
CREATE INDEX queue_song ON queue_entries(song_id);
CREATE TABLE library_state (
    id INTEGER PRIMARY KEY CHECK(id = 1),
    current_song_id TEXT REFERENCES songs(id) ON DELETE SET NULL,
    font_name TEXT NOT NULL,
    font_path TEXT NOT NULL,
    font_presets INTEGER NOT NULL CHECK(font_presets > 0),
    revision INTEGER NOT NULL CHECK(revision >= 0)
);
