-- Derived search fields are rebuilt from existing titles/artists during migration.
ALTER TABLE songs ADD COLUMN search_title TEXT NOT NULL DEFAULT '';
ALTER TABLE songs ADD COLUMN search_artist TEXT NOT NULL DEFAULT '';
ALTER TABLE library_state ADD COLUMN catalog_revision INTEGER NOT NULL DEFAULT 0 CHECK(catalog_revision >= 0);
CREATE INDEX songs_favorites_position ON songs(favorite, position, id);
