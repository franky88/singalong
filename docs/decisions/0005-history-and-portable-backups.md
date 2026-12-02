# Playback history and portable backups

Date: 4 November 2026. Android prototype 0.5.

## Playback sessions

Add shared history records with stable session IDs, a song reference, title/artist snapshot, start/finish timestamps, final source-song position and outcome. Record playback when transport reports Playing. Preparation that never starts is not a history session. Pause, focus loss, background pause and seeking retain the same session; replay, manual song changes and queue advancement create new sessions. Completion, skip, stop and playback error finish an active session at most once.

Persist unfinished sessions and pause-position checkpoints. On a fresh ViewModel/process load, close saved unfinished sessions as Interrupted and restore the selected song paused. Rotation retains the active ViewModel/session. Keep the latest 1,000 records; clearing finished history retains any active session. Replay uses the current library song with that stable ID. Historical titles remain snapshots even if metadata changes later.

SQLite schema 2 adds `play_history` with ordered records and optional song references. The additive 1-to-2 migration runs through SQLiteOpenHelper's transaction without replacing existing tables. Keep both executable schema assets in source.

## Portable backup format

The user selected backups that include files. Export a ZIP containing `library.json`, numbered `media/*.bin` payloads and the selected `soundfont.sf2`. Metadata includes songs, favorites, external LRC, embedded lines/spans, per-song controls, queue IDs/order, selected song, soundfont name/presets and history. Deduplicate identical source URIs. Include bundled demo media and the selected bank so restore is independent of another installation's assets or document grants.

The manifest has its own version 1, separate from SQLite versions, plus file lengths and SHA-256 digests. Limits: 10,000 songs, 1,000 history records, 512 MB total uncompressed file payload, 256 MB per recorded-audio file, 8 MB per MIDI, 64 MB SF2 and 16 MB metadata. Stream payloads with cancellation checks. Export fails if any required source is missing or unreadable; it does not label an incomplete library as a successful portable backup.

Build a complete archive in private cache before writing the user-selected destination. Android CreateDocument lets the user choose a new ZIP; OpenDocument selects an archive to restore. No broad storage permission is needed. A cancelled/failed destination write can leave an incomplete provider document; it is not a successful backup and restore validation rejects it.

## Restore and commit boundary

Copy the selected archive into a bounded private cache folder. Validate its central directory, unique entry names, fixed path patterns, manifest version/UTF-8/depth, model references/ranges, payload sizes, ZIP CRC and SHA-256. Parse MIDI payloads and validate/load the SF2 bank before presenting a review. Digests detect corruption; the archive is not signed or an authentication mechanism.

Show song/reservation/history counts and the total payload before asking the user to replace the library. Cancellation removes staged files and leaves the library intact. Confirmed restore publishes media under a new private UUID folder and copies the bank to the managed soundfont directory. Rewrite all paths to those private files; no original provider grants are needed. Restore unfinished history as Interrupted and load the selected song paused.

Commit the complete library through one SQLite save. Published files exist before the transaction commits. On failed commit, roll back metadata and remove that attempt's new files. A process death before commit may leave unreferenced published files, while the prior library remains valid; after commit the new files are already present. Older managed media/fonts are retained rather than deleting files during replacement. Automatic collection of unreferenced files remains future work.

Use a serialized persistence queue for snapshot saves and archive operations so queued old snapshots cannot overwrite a completed restore. Pause playback during export/restore and prevent library edits while an archive operation/review is active. Temporary restore files are never exposed as live song paths. Source media and the selected backup are read-only throughout restore.

## Remaining gates

Update for Android 0.8: [reviewed managed-copy cleanup](0008-managed-storage-cleanup.md) now provides an explicit way to remove eligible unreferenced published media/fonts. Automatic cache/background collection remains deferred. The restore commit/recovery guarantees above are unchanged.

Backup/restore is a replacement workflow, not a multi-library merge. Corrupt-database repair, encryption, selective media export, large-catalog paging, and managed-file garbage collection remain separate work. Physical phone audio, storage-provider variation, disk/power failure and long sessions still need hardware validation.

References: [Android document access](https://developer.android.com/training/data-storage/shared/documents-files), [SQLiteOpenHelper migrations](https://developer.android.com/reference/android/database/sqlite/SQLiteOpenHelper).
