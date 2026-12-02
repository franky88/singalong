ALTER TABLE songs ADD COLUMN melody_channel INTEGER CHECK(melody_channel BETWEEN 0 AND 15 AND melody_channel <> 9);
ALTER TABLE songs ADD COLUMN melody_muted INTEGER NOT NULL DEFAULT 0 CHECK(melody_muted IN (0, 1));
