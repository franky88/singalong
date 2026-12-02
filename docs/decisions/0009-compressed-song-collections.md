# 0009: Append compressed MIDI song collections

Date: 4 November 2026. Android 0.9. Companion: [validation](../android-song-collection-validation.md).

## Problem and behavior

The user's downloaded collection contains 47,904 MIDI files across 57 verified ZIP packs. Five filenames need a text-encoding repair before they pass the importer's path guard; the preparation tool normalizes those names without changing MIDI content. Existing individual-document import requires opening/parsing each song and eagerly storing lyrics; portable restore replaces library state and is limited to 10,000 songs/512 MB. Neither is the right entry point for this collection.

Library now offers **Import song collection (ZIP)**. A local preparation tool combines the verified packs into one ordinary MIDI ZIP. Import appends metadata while preserving existing songs, favorites, queue, history, selected song and soundfont. Reimported entries are skipped. The Android app contains neither the music payload nor third-party API credentials; the collection is transferred separately and works offline after import.

## Storage and playback

`SongArchive.prepare` copies the chosen ZIP into a bounded cache file while hashing, then reads its directory and MIDI headers. Limits are 1 GiB compressed, 50,000 songs, 4 GiB total declared unpacked bytes and the existing 8 MiB per MIDI limit. Paths, duplicate entries, unsupported members, missing headers and size budgets are checked. It does not extract 47,904 files or hydrate every lyric body.

Titles/artists come from numbered `code - title - artist.mid` names, with a filename fallback for ordinary collections. The song ID hashes entry path, CRC and uncompressed size, so the same entry in an original pack or the combined ZIP is skipped without changing user settings. This is duplicate identity, not an authenticity mechanism; CRC alone is not a cryptographic content hash. Different metadata/content revisions may be new songs. Printed-code search and catalog-update reconciliation remain separate features.

The published archive is `files/song-packs/<archive SHA-256>.zip`. Song URIs use `singalong-zip` with its private absolute archive path and encoded entry fragment. `PackedSongFiles` admits only the recognized private root/name, opens the entry and verifies size/CRC while reading. `MidiAssets` parses that one song on the existing MIDI worker; lyrics are cached through the established playback path. Active/preparation/backup leases protect the containing archive.

`LibraryBackup` can read packed songs for small exports. Its existing 10,000-song/512 MB export limits remain explicit in the UI; a complete collection is not a portable metadata/history backup. Schema 4, backup format 2 and the remote protocol remain unchanged.

## Commit and lifecycle

Collection import stops the current playback session and closes the guest room. Library-mutating commands and conflicting asset operations wait while import runs. The UI remains responsive and shows copy/index/add progress. Cancellation checks apply before publication; cancel is hidden during the short append commit.

Earlier writer-queue saves drain before the commit. Publication and `LibraryStore.save` then run off the UI thread in a non-cancellable section. Existing identical archive files are rehashed before reuse. Reimporting the same ZIP republishes a missing private archive even when every song already exists, preserving settings; a different ZIP containing only already-available entries is not stored unnecessarily. A failed database save removes only a newly published archive; the previous library remains intact. Process death between publication and database commit may retain an unreferenced ZIP. There is no automatic retry or orphan deletion. Restart reads the committed database and restores playback paused.

The 0.8 collector recognizes restored leaf media and UUID soundfonts only. It never enumerates/deletes `song-packs`; collection removal/pruning needs its own future ownership decision. Source ZIPs may be removed after a successful import because playback uses the private copy.

## Compatibility boundary

All 47,904 source files have standard type-1/PPQ headers. A complete audit using SingAlong's compiled shared parser accepts 47,894 with embedded lyrics; ten hit existing malformed-value, one-hour-duration or event-count limits. All entries are imported, and the existing playback error explains unsupported files when selected. Their names/reasons are recorded in the validation report. This slice does not silently alter music or widen native scheduler limits.

Whole-archive source hashes and ZIP CRCs were checked by the preparation tool. Generic Android ZIP import checks headers/budgets before commit and performs full parsing/entry CRC verification when played. Broad audible/SF2 quality, physical-device memory and two-hour session gates remain open.
