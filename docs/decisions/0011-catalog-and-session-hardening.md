# 0011: Catalog snapshots and playback/session hardening

Android 0.11, P0-B. Companion: [validation](../android-session-hardening-validation.md).

## Measured problem

The installed collection has 47,907 rows, including 47,904 packed MIDI sources. The 0.10 baseline measures fresh store reads at 784–893 ms, queue-only saves at 122–207 ms and individual favorite changes at 131–178 ms. Fifteen queries take 6–46 ms on the API 29 x86_64 emulator. Instrumented activity/catalog readiness is 3,709 ms. These are emulator samples, not physical-phone acceptance.

Every snapshot save previously validated all song IDs and allocated complete song/position/deletion maps, including when only the queue or history changed. Current-song lookup also scanned the catalog on repeated transport updates. The native and recorded-audio adapters independently guarded terminal events, while Media3 callbacks could observe transient state during a command batch.

## Immutable indexed catalog

`SongCatalog` is a read-only ordered song list with a private reusable ID index. It copies incoming lists and mutable nested lyric collections, rejects duplicate IDs and exposes no mutable backing collection. Existing ordinary lists retain validation/lookup compatibility. State-only `Library.copy` operations share the same catalog; metadata changes create a new immutable catalog.

`LibraryStore.read` returns an indexed catalog and projects only the song columns needed by the library, using fixed projection ordinals. Saves normalize incoming song lists before validation and publish the cache only after commit. Queue/history/selection-only saves validate their bounded references using the existing index and skip song/lyric-table work. Metadata changes reuse old ID lookup and build position maps only when needed. Revision checks against another writer, transactional rollback, IDs, ordering and derived search invalidation are retained.

This keeps the full metadata snapshot. It does not claim fully lazy song/lyric hydration, constant-cost metadata changes or a solution to full-catalog backup limits. A reusable index has a memory cost; measurements must report that tradeoff instead of describing paging as fully lazy startup.

## Playback coordinator

`PlaybackSessionCoordinator` gives both backends one selection generation, operation token, play intent and explicit phase. Load/stop invalidate an old generation; pause, seek, resume and retry revise the operation. A terminal event is consumed at most once and only for the current requested playback. Old, paused, stopped and already failed/completed sessions cannot advance the queue.

The Android adapter batches commands, suppresses intermediate notifications, reads coherent Media3 state/item identity in `onEvents`, and defers terminal consumption until the callback batch finishes. MIDI terminal/error callbacks capture their listener before posting; a later operation cannot reinterpret a queued callback using a new listener. Existing internal native generation/operation guards remain.

Play/pause, stop, next, singer labels, reservation receipts and history semantics stay intact. Errors keep the failed selection and pending queue without an automatic skip/retry loop. Pause/seek/rotation keep a history session; a newly constructed ViewModel recovers committed unfinished history as Interrupted. Only successful SQLite commits are a process-recovery boundary.

The [official Media3 event guide](https://developer.android.com/media/media3/exoplayer/listening-to-player-events) explains why combined state/item decisions belong in `onEvents`. [ReportDrawnWhen](https://developer.android.com/reference/kotlin/androidx/activity/compose/ReportDrawnWhen.composable) waits for library loading and the first search page before Android reports the activity fully drawn; first draw and catalog readiness are separate measurements.

## Fault and session validation

An internal transaction-configuration dependency allows a private test database to set `PRAGMA max_page_count` on the active writer connection. A real `SQLiteFullException` after attempted changes must leave the committed library/cache unchanged; increasing the test capacity must let the same store retry. The test never fills the emulator's shared partition. Transaction cleanup preserves the original exception if rollback also fails. Existing corrupt/newer-source and other-writer tests remain required. The [SQLite PRAGMA reference](https://www.sqlite.org/pragma.html#pragma_max_page_count) defines the page-cap mechanism.

The opt-in soak fixture exercises full-catalog recorded/MIDI playback, natural and manual queue advancement, pause/seek/key/tempo, backgrounding/rotation, new ViewModels, search, Wi-Fi guest retries, reviewed cleanup of test-owned files, small collection imports and private SQLite-full failures. It reports real elapsed time and completed cycles; an accelerated or short rehearsal is not a two-hour acceptance run.

`tools/run-session-soak.py` restricts the run to the named project emulator, takes a stopped-process database/WAL checkpoint, and restores/verifies it after the test. The fixture also restores its original metadata and removes only its own generated files/archives. Original song payloads and user-owned orphan files are protected. Hardware audio/latency, real router/phone behavior and physical storage remain separate gates.
