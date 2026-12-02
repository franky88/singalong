-- Add playback history without changing any schema-1 data.
CREATE TABLE play_history (
    id TEXT PRIMARY KEY NOT NULL,
    position INTEGER NOT NULL CHECK(position >= 0),
    song_id TEXT REFERENCES songs(id) ON DELETE SET NULL,
    title TEXT NOT NULL,
    artist TEXT NOT NULL,
    started_at_ms INTEGER NOT NULL CHECK(started_at_ms >= 0),
    finished_at_ms INTEGER,
    position_ms INTEGER NOT NULL CHECK(position_ms >= 0),
    outcome TEXT NOT NULL CHECK(outcome IN ('IN_PROGRESS','COMPLETED','SKIPPED','STOPPED','ERROR','INTERRUPTED')),
    CHECK((outcome = 'IN_PROGRESS' AND finished_at_ms IS NULL) OR
          (outcome <> 'IN_PROGRESS' AND finished_at_ms IS NOT NULL AND finished_at_ms >= started_at_ms))
);
CREATE INDEX history_position ON play_history(position, id);
CREATE INDEX history_song ON play_history(song_id);
