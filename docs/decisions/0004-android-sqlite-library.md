# Android SQLite library

Date: 4 November 2026. Android prototype 0.4.

## Boundary and implementation

Replace the prototype JSON persistence inside `LibraryStore` without changing the shared song/queue models or playback UI. Use Android's stable `SQLiteOpenHelper` API for this Android-first phase, with no new runtime dependencies. A shared Room/KMP database remains an option for Windows work; this implementation does not establish a cross-platform database driver.

The database is `databases/singalong-library.db`, schema version 1. The executable, version-controlled DDL is `app/src/main/assets/schema/library-1.sql`. Future database versions need explicit migrations; no destructive upgrade/downgrade fallback is permitted.

Tables separate songs, embedded lyric lines, timed spans, queue entries and singleton app state. Store source URI strings, external LRC, lyric metadata/encoding, favorite/demo flags, key, tempo and offsets. Preserve library/queue order using explicit positions and ordering indexes. Queue IDs remain independent of song IDs, allowing repeated reservations of one song. Foreign keys enforce references and cascade removal of lyric children; deleting a selected song clears its reference within the transaction.

## Migration and recovery

On first open, read the existing `files/library-v1.json` with the previous schema-1/2/3 compatibility rules. When an AtomicFile `.bak` exists, use that last committed source without renaming or deleting either file. Ignore uncommitted `.new` content. Seed demos only when no committed legacy file exists, not when an existing file is malformed or from an unsupported version. A valid empty library stays empty.

Import every row and the singleton state/migration marker in one transaction. A failure rolls everything back, leaving the source unchanged and initialization retryable. The database becomes authoritative after commit. Never reimport the retained JSON just because it later changes; it is not a current backup. New JSON export/backup is a separate phase.

Do not delete or silently rebuild damaged/newer databases, and do not fall back to stale JSON when opening one fails. The custom corruption handler preserves database files. The ViewModel disables library mutations on load failure and reports that the files are preserved. User-facing repair/export tooling remains future work.

## Commit and threading behavior

Retain the ViewModel's serialized, conflated snapshot writer on an I/O dispatcher. Each save uses a nonexclusive SQLite transaction with write-ahead logging, foreign keys enabled and synchronous FULL. Song, lyric, queue, selection and soundfont changes commit together. A failed save leaves the last committed library available.

Cache the last successfully committed snapshot and its database revision to calculate deltas. Update only changed song/queue rows and replace a song's lyric rows only when those lines/spans change. Before saving, check the stored revision and reload if another repository instance committed. Advance the cache only after a successful commit. Full snapshots remain authoritative; this is not a merge protocol for multiple independent editors.

Open/close database helpers per operation to bound connection lifetime, including temporary readers. Reads also run in a transaction to return a coherent multi-table snapshot. All application database work remains off the UI/audio thread. Writes queued in memory and not yet committed can still be lost if the process is killed immediately; successful commits are the recovery boundary.

Search still uses the in-memory library. This phase provides relational storage and incremental disk writes; it does not claim the 50,000-row search or two-hour-session acceptance gates. History, backup/restore, paged search and the Wi-Fi remote follow separately.

References: [SQLiteOpenHelper lifecycle/configuration](https://developer.android.com/reference/android/database/sqlite/SQLiteOpenHelper), [SQLiteDatabase transactions and foreign keys](https://developer.android.com/reference/android/database/sqlite/SQLiteDatabase).
