-- Queue labels and durable idempotency receipts. Receipts survive queue removal/clear.
ALTER TABLE queue_entries ADD COLUMN singer TEXT NOT NULL DEFAULT '' CHECK(length(singer) <= 40);
ALTER TABLE library_state ADD COLUMN current_singer TEXT NOT NULL DEFAULT '' CHECK(length(current_singer) <= 40);
CREATE TABLE reservation_receipts (
    request_id TEXT PRIMARY KEY NOT NULL,
    song_id TEXT NOT NULL,
    singer TEXT NOT NULL,
    entry_id TEXT NOT NULL,
    accepted_at_ms INTEGER NOT NULL
);
CREATE INDEX receipts_time ON reservation_receipts(accepted_at_ms);
