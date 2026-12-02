# 0007: Database-backed, paged library search

Date: 4 November 2026. Status: implemented in Android 0.7; evidence is recorded in [search validation](../android-search-validation.md).

## Context

Android 0.6 filters the full song list on the UI thread and the browser remote returns only the first 50 matches. Guests cannot browse later matches. The [Android reference investigation](../research/kara-okay-1.8.0-android-overview.md) identifies search/library and remote workflows as important features; SingAlong's next existing backlog item is larger-catalog search.

This slice changes search and presentation. Playback, queue actions and portable backups continue to use the complete `Library` snapshot. Fully lazy startup/hydration, cleanup and coordinator hardening remain separate work.

## Decision

- `core/SongSearch.kt` defines metadata-only items, requests, pages and a catalog-changed error. A page contains at most 50 items and an optional next offset; query text is limited to 128 characters and offset to 0–1,000,000.
- `LibraryStore.searchSongs` runs on worker threads and serializes against existing writes. SQL matches every whitespace-delimited word across title/artist using `instr` and bound parameters. Search fields and query words use Kotlin locale-independent Unicode lowercase; SQL wildcard characters, quotes and backslashes stay literal. Accent removal/transliteration are not part of this contract.
- Results are ordered by `(position,id)`. Fetch 51 lightweight rows to determine whether another 50-row page exists. Result objects omit media locators, lyric text and embedded lyric collections; flags preserve lyric badges/menu labels.
- Subsequent pages supply a catalog revision. Every persisted change to the song list increments that revision in the same transaction; queue, history and singer-only updates do not. A stale revision forces a fresh first page so offset shifts cannot create an unnoticed mixed catalog.
- Native search debounces 200 ms, cancels the prior job/SQLite signal and rejects old completions using a generation. Criteria changes clear results immediately. Successful song writes and restore refresh the first page. Loading, no matches, error/retry and Load more are separate states; the ViewModel retains criteria across rotation.
- Browser search debounces 250 ms and invalidates outstanding results immediately on input. Load more appends metadata using offset/revision. HTTP 409 restarts search; a failed query can be retried without leaving the room. Existing reservation idempotency, guest roles and SSE remain unchanged.

## Migration and backups

SQLite schema 4 adds `search_title` and `search_artist` to `songs`, `catalog_revision` to `library_state`, and a favorites/order index. Opening schemas 1–3 runs all missing additive migrations and rebuilds lowercase fields from stored title/artist inside the helper's upgrade transaction. IDs, positions, lyrics, URI grants/locators, settings, history, singer labels and receipts are preserved. A newer/damaged database still follows the existing preserve-and-disable behavior.

All normal song inserts/updates populate the derived fields. Backup format 2 is unchanged: it already stores source title/artist, and restore rebuilds search data through `LibraryStore`. No second exported index can drift from its source metadata.

## Browser protocol

`GET /v1/songs?q=...` remains paired, metadata-only and backward compatible for first-page clients. Responses retain `songs` and `limit`, adding `nextOffset` (integer or null) and catalog `revision`.

For later pages send `/v1/songs?q=...&offset=50&revision=...` with the same query. Missing/invalid page metadata returns 400; a catalog mismatch returns 409. The search revision is independent of the SSE state revision and does not change merely because playback advances.

## Consequences and validation

Substring search still scans candidate fields; it is not FTS and does not promise indexed substring lookup. Ordering/favorites indexes support browsing. Measure first results, late/no matches and favorites against 50,000 rows before deciding whether to change matching semantics or introduce FTS.

Validation covers literal/Unicode word matching, favorites, bounded page order, catalog invalidation versus queue writes, canceled queries, genuine old schemas, real HTTP metadata boundaries and native/browser integration. Record actual device/timing evidence separately from the 150 ms physical-device target; a generous automated smoke timeout is not that target. Full-library startup/memory, complete snapshot saves and long-session audio contention remain P0-B gates.
