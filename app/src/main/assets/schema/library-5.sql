ALTER TABLE songs ADD COLUMN song_code TEXT;
UPDATE songs SET song_code=printf('%05d', rowid);
CREATE UNIQUE INDEX songs_code ON songs(song_code);
CREATE TABLE song_folders (
    id TEXT PRIMARY KEY NOT NULL,
    name TEXT NOT NULL,
    tree_uri TEXT NOT NULL UNIQUE
);
CREATE TABLE folder_tracks (
    song_id TEXT PRIMARY KEY NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
    folder_id TEXT NOT NULL REFERENCES song_folders(id) ON DELETE CASCADE,
    path TEXT NOT NULL,
    sha256 TEXT NOT NULL,
    missing INTEGER NOT NULL CHECK(missing IN (0, 1))
);
CREATE TABLE playlists (
    id TEXT PRIMARY KEY NOT NULL,
    position INTEGER NOT NULL CHECK(position >= 0),
    name TEXT NOT NULL
);
CREATE TABLE playlist_items (
    playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
    id TEXT NOT NULL,
    position INTEGER NOT NULL CHECK(position >= 0),
    song_id TEXT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
    PRIMARY KEY(playlist_id, id),
    UNIQUE(playlist_id, position),
    UNIQUE(playlist_id, song_id)
);
CREATE INDEX playlist_items_song ON playlist_items(song_id);
