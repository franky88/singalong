-- The existing format column records the audio/MIDI playback backend.
-- Keep its foreign-key-linked song table and add video presentation explicitly.
ALTER TABLE songs ADD COLUMN video INTEGER NOT NULL DEFAULT 0 CHECK(video IN (0, 1));
ALTER TABLE library_state ADD COLUMN background TEXT;
