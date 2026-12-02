# SingAlong: developer guide

Updated 17 November 2026. See the [roadmap](roadmap.md), [current work](STATUS.md), and [Android reference findings](research/kara-okay-1.8.0-android-overview.md). Future contracts describe planned SingAlong behavior.

**Current build is Android 0.19.** Stage records the microphone and backing to recoverable WAV takes, with gain/limiting, manual voice timing, replay and M4A sharing. Its recording store is separate from SQLite schema 9 and song backups; physical latency remains uncalibrated. Stage can maximize its lyrics, video or background and follow device rotation. Video songs use the existing Media3 transport, and Stage supports image and muted video backgrounds. SQLite schema 9 adds video presentation and background metadata. Schema 8 stores the library-wide equalizer. Schema 7 stores per-song MIDI melody channel and mute settings. Schema 6 stores stage appearance and count-in settings. Android MIDI uses FluidSynth/Oboe with bundled GeneralUser GS. The user confirmed SF2 playback, catalog performance, real-router Wi-Fi, and installation and upgrade on a physical phone for Android 0.11. Qualification of the signed alpha remains open, and the two-hour soak is deferred. [Session validation](android-session-hardening-validation.md)

## 1. Start with a reproducible project

Use the existing checkout, Gradle Wrapper, JDK 17 and pinned Android SDK/NDK/CMake versions. Dependency versions live in `gradle/libs.versions.toml`; build commands and supported ABIs are in the README. Windows needs its own later adapter/toolchain milestone. Preserve the working Android build while adding each capability.

Do not copy the reference package's dependency versions as a compatibility set. Record the exact Kotlin, Compose compiler, Compose UI, Android Gradle plugin, Gradle, KSP, JDK, NDK and native dependency versions that pass your own build matrix.

Current Android targets are API 24+, ARM64 physical devices and x86-64 emulators. Windows 10/11 x64 is a later target. Older Android and extra ABIs require their own packaging/device commitments; change the supported matrix only with evidence and an explicit decision.

Current layout and extension points:

```text
singalong/
  core/src/commonMain/    # Models, parsers, timing, history, reservation/search contracts
  core/src/commonTest/    # Deterministic parser/domain fixtures
  app/src/main/java/      # Android ViewModel, data, playback, remote and Compose UI
  app/src/main/assets/
    schema/              # Executable additive SQLite schemas 1–4
    remote/              # Original HTML/CSS/JS browser remote
  app/src/androidTest/    # Storage, migration, native playback, UI and HTTP checks
  native/audio/          # FluidSynth/Oboe, bounded scheduler and JNI ownership
  tools/                 # Original fixture generation, emulator/browser/upgrade checks
  docs/                  # Active roadmap, decisions, evidence and validation notes
  work/, artifacts/      # Ignored local tooling and generated validation outputs
```

Keep the first project small: these can initially be packages in a few modules. Enforce dependency direction: screens call use cases; use cases depend on interfaces; platform adapters implement them. Shared domain/format code must not import Android `Context`, desktop windows or file-picker APIs.

## 2. Build the vertical slice

The Android vertical slice already works: select SF2 → import MIDI/KAR → play with synchronized lyrics → stop/advance cleanly. Recorded audio uses Media3 through `AndroidAudioEngine`; native MIDI uses `MidiPlaybackEngine`/`NativeMidiBridge` and `native/audio/midi_engine.cpp`.

Android uses FluidSynth to render MIDI and Oboe to deliver audio. The application owns MIDI event scheduling, key and tempo controls, and playback lifecycle. The bundled GeneralUser GS bank is the default on new installs and upgrades from the old bundled tone.

Start with stereo floating-point PCM and negotiate the actual device sample rate. Record buffer size and underruns. Load soundfonts and parse files on worker threads. Send bounded commands to native audio; do not call Kotlin for each audio frame. An audio callback must avoid file access, blocking locks, logging, UI calls and unbounded memory allocation.

An interface sketch for application code:

```kotlin
interface PlaybackEngine {
    suspend fun prepare(song: PreparedSong)
    suspend fun play()
    suspend fun pause()
    suspend fun stop()
    suspend fun seekTo(songTimeUs: Long)
    suspend fun setMidiTranspose(semitones: Int)
    suspend fun setTempoRatio(ratio: Double)
    fun snapshot(): EngineSnapshot
    suspend fun release()
}
```

`PreparedSong` contains resolved assets and a normalized event/lyric timeline. `EngineSnapshot` contains a generation ID, playback status, authoritative song position, duration, playback rate and recoverable error. These are control-thread APIs, never audio-callback entry points. Validate commands and serialize mutations inside a playback coordinator.

The native frame scheduler and its source-song clock are already implemented. Preserve one authoritative schedule when adding count-in, melody control, recording or remote lyrics. Windows must implement the same timing/command semantics after Android validation; its synthesis/output choice remains open.

## 3. Model time before lyrics

Keep these distinct:

- **MIDI tick:** location in the file's musical sequence.
- **Song time:** source timeline position after converting ticks using the tempo map.
- **Output time:** device playback progress, including buffers and processing latency.

For a PPQ file, a tempo segment converts a tick delta using:

```text
segmentDurationUs = deltaTicks × microsecondsPerQuarterNote / ticksPerQuarterNote
```

Integrate across all tempo segments in tick order. For simultaneous events, use a documented stable order. Detect SMPTE time division and either implement its conversion or reject it clearly in v1. Preserve the original file and encoding information.

At a constant user tempo ratio, song time advances by output duration multiplied by that ratio. For rate changes, create piecewise transport segments anchored at the change; multiplying all elapsed wall time by the newest ratio produces jumps.

Drive lyrics from the same position used by audio scheduling. Prefer a device playback timestamp/frame count; otherwise estimate submitted frames minus queued frames and processing latency, and calibrate the remaining error. A count of rendered frames alone can run ahead of what a singer hears. Freeze position on pause and create a new generation after seek so stale UI/remote events are ignored.

Seeking must flush obsolete buffered audio/events, silence old notes, restore programs/controllers/pitch bend and select the correct tempo segment. Define how notes already in progress at the seek target are handled. Include sustain-pedal and all-notes-off cases in tests.

Suggested initial acceptance budget: no cumulative lyric drift exceeding 100 ms over a 10-minute test, after separately measuring output/display latency. This is your proposed target, not a guarantee for all hardware.

## 4. Support formats deliberately

| Format | v1 implementation | Important boundary |
|---|---|---|
| MIDI | Parse SMF types 0/1, tracks, tempo, note/program/controller events | Reject unsupported type/time-division cases with a useful message |
| KAR | MIDI plus lyric/text metadata and common separators | Text and syllable timing vary between collections |
| SF2 | Load a selected soundfont; validate failure and memory behavior | A large bank may exceed a phone's practical budget |
| LRC | Timestamped lines, repeated timestamps, offset tag | Line timing cannot promise accurate word-level filling |
| MP3 + LRC | Select matching audio and lyrics; normal-speed playback | Independent key/time changes arrive later |
| Video | Media3 song transport and fitted TextureView output | Container recognition does not guarantee codec support; unsupported or missing media enters the existing recoverable error state |

Normalize lyric output as `LyricLine(startUs, endUs, spans)`; spans may have their own timestamps when the source supports them. Preserve line breaks and source metadata. Infer missing end times cautiously from the next timestamp and mark derived timing. Let users adjust a per-song offset.

Media3 implements Android recorded-media playback through a platform adapter. It provides player and renderer extension points. Desktop media needs a separate decoder/packaging decision during the later Windows milestone. [Media3 customization](https://developer.android.com/media/media3/exoplayer/customization)

Later, evaluate an independent pitch/time processor such as Signalsmith Stretch. Account for its processing latency in lyrics and recordings. Changing a MIDI note/tempo map and stretching recorded PCM are separate operations. [Signalsmith Stretch](https://github.com/Signalsmith-Audio/signalsmith-stretch)

## 5. Own the application state

Use a state machine: `Idle → Preparing → Ready → Playing ↔ Paused → Ended`, with explicit `Error` and cancellation transitions. A preparation completion must carry its generation ID so it cannot replace a newer requested song.

All inputs—touch, keyboard, natural end, remote and later MIDI controller—dispatch commands to one coordinator. Avoid letting each screen call the engine independently. At natural end, record history and advance the queue exactly once. Load failure should show the failed entry and a clear recovery action; prevent an endless retry/skip loop.

Persist queue changes transactionally. Decide whether restart restores the current song as paused or returns it to the queue. Keep “reserve,” “play now,” “next,” “stop” and “clear queue” semantics explicit and consistent with the roadmap.

## 6. Store stable song identities

Use an internal stable song ID; a printed song number is an editable lookup label. Favorites, history, playlists and queue entries reference the stable ID. A catalog update can then change a number without losing user data.

Android currently uses `SQLiteOpenHelper`, `LibraryStore`, and executable `app/src/main/assets/schema/library-1.sql` through `library-4.sql`. Implemented tables are `songs`, `lyric_lines`, `lyric_spans`, `queue_entries`, `library_state`, `play_history`, and `reservation_receipts`. Favorites and per-song playback settings are columns on `songs`; selected SF2 and current singer are in `library_state`. Backup format 2 stays unchanged for 0.7 because search fields are derived from existing metadata.

Future normalized tables, to be added only with their feature and migration:

| Table | Key fields |
|---|---|
| `songs` extensions | Optional duration/source/availability fields on existing stable song records |
| `song_codes` | catalog ID, printed code, song ID; unique code within catalog |
| `assets` | ID, song ID, role, platform locator/URI, size, content hash, availability |
| `playlists` / `playlist_items` | playlist ID; item ID, song ID, position |
| `lyric_overrides` | song ID, offset, edited text/timing, revision |

Use explicit additive migrations and keep executable schema versions in source control. Preserve the current Android storage adapter; a future desktop/shared database choice must keep repository behavior and migration guarantees. Rebuild derived search fields from titles/artists during migration or restore rather than exporting them as another source of truth.

**Implemented search contract (0.7):** `core/SongSearch.kt` defines requests, metadata-only results and a catalog-changed error. `LibraryStore.searchSongs` matches every whitespace-delimited query word in either title or artist using locale-independent Unicode lowercase fields and bound `instr` parameters. `%`, `_`, quotes and backslashes are literal text. Search text is capped at 128 characters. SQL orders by `(position,id)` and fetches 51 rows to return at most 50 plus a next offset; it does not load lyric text, spans or media into result objects.

Subsequent pages carry the first page's catalog revision. Song changes increment it transactionally; queue/history-only writes do not. A mismatch discards pagination and restarts at page one. Native searches debounce 200 ms, cancel previous jobs/SQLite work, and reject stale completions using a generation. Browser searches debounce 250 ms and reject stale responses even during that delay. Both UIs expose loading, empty, retry and Load more states. Import, favorite/metadata changes and restore refresh native results after a successful commit.

Substring matching still scans candidate search fields; this is not FTS. Existing ordering and favorites-order indexes support browsing. Record 50,000-row query timings before changing matching semantics or adding another index engine. Playback/backup still use a full `Library` snapshot, so startup, memory, action lookup and snapshot-write costs remain P0-B work rather than being claimed solved by paging.

Android file references can be content URIs, not ordinary paths. Use the system document/folder picker, retain permitted URI grants, and handle revoked permissions or missing USB media. If a native decoder needs a seekable local file and the provider cannot supply one, copy that selected asset into a bounded app cache. Never assume every provider offers a seekable descriptor. [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)

## 7. Build the Wi-Fi phone remote

**Android 0.6/0.7 implementation.** NanoHTTPD serves `app/src/main/assets/remote/`, and the ViewModel serializes reservations with SQLite receipts. The QR code encodes the address. Rooms close on background or network loss, allow eight guests and cap pending reservations at 200. The user confirmed operation on a real LAN. [Room/queue decision](decisions/0006-android-wifi-reservations.md) · [Search decision](decisions/0007-paged-library-search.md)

Serve the original remote page and API from the host app. Keep the host authoritative; ordinary JSON requests carry commands and SSE carries state. Use the implemented NanoHTTPD adapter on Android; evaluate a desktop adapter when Windows work starts.

Current API, intentionally independent of the reference implementation:

| Method/path | Purpose |
|---|---|
| `GET /v1/info` | Protocol version, room identity, paired status/name |
| `POST /v1/pair` | Exchange a short-lived pairing code for a session |
| `GET /v1/state` | Complete current state plus revision |
| `GET /v1/stage` | Paired read of the active lyric window, source playback anchor and monotonic clock timestamps |
| `GET /v1/songs?q=...&offset=...&revision=...` | SQL search; 50 metadata results, `nextOffset` and catalog `revision` |
| `POST /v1/queue` | Reserve a song with singer name and idempotency key |
| `GET /v1/events` | State changes with revision and event IDs |
| `POST /v1/logout` | Revoke the guest session |

For `/v1/songs`, omit offset/revision for page one; send returned `nextOffset` and `revision` for later pages. Invalid/missing paging metadata returns 400; a changed catalog returns 409 and the browser restarts at page one. Responses omit URI, lyric text and internal file paths. The search catalog revision is distinct from the SSE state revision, which changes during playback. This is an additive protocol-1 extension; older clients can still use the first page.

The version-1 `/v1/stage` response is scoped to the current song and holds at most 16 distinct lyric timestamps. The room-wide `stageRevision` in SSE advances when the playback generation, operation, phase, tempo, lyric offset, lyric source or sharing switch changes. Position samples between those changes keep the same stage revision. The host can revoke sharing from the room dialog. P2-D may add `POST /v1/transport`, role-limited queue edits and uploads after explicit host grants.

Guests initially receive reservation permission; the host retains transport control. Pairing needs expiry, attempt limits, revocation and random session tokens. For the same-origin browser, an HttpOnly, SameSite session cookie allows native `EventSource` authentication without a token in the URL. Add the Secure cookie attribute when serving HTTPS; it is unsuitable for an ordinary LAN HTTP origin. Native clients can use bearer headers.

LAN HTTP exposes traffic to the local network; make that deployment choice explicit and keep the server off public interfaces. Validate request origins/hosts, cap request sizes and validate every input. QR codes can contain the host address and a short-lived bootstrap value; they should not contain a permanent control token. Device discovery comes after manual-address pairing works.

SSE reconnects start with a fresh room snapshot. The browser samples `/v1/stage` about every two seconds, estimates the monotonic offset from four timestamps, and uses the lowest round trip of the last six samples. It projects source position only while playback is running. Disconnects clear the display, and replies older than the announced stage revision are discarded. [RFC 5905 clock offset](https://www.rfc-editor.org/rfc/rfc5905.html#section-8) · [W3C High Resolution Time](https://www.w3.org/TR/hr-time-3/)

## 8. Add recording and scoring after transport is stable

Capture microphone PCM into a ring buffer with timestamps; align it to playback using measured input/output latency. Start recording as WAV, move file writes to a worker, and define disk-full/device-loss behavior. Add a limiter before enabling live effects. Keep the microphone off until the user activates a feature requiring it.

Android 0.19 implements the initial P2-B recording flow. `core/Recording.kt` supplies settings, take identity and alignment. `app/recording` owns bounded AudioRecord capture, playback taps, checkpointed WAVs, streaming resampling/mixing, recovery and AAC export. MIDI uses a native SPSC ring; Media3 copies decoded PCM after EQ. Completed exports share through a scoped FileProvider URI. Recordings use individual atomic manifests outside SQLite and portable song backups. Pausing, transport changes and backgrounding finish the take; rotation retains it. Android 0.21 adds offline saved-take echo/reverb through `core/VocalEffects.kt`, with controls in Settings and per-take effect snapshots. Hardware timing remains uncalibrated. Measure physical input/output timing, route loss and storage exhaustion before live monitoring or calibrated scoring. [Recording decision](decisions/0012-recording-and-export.md) · [Saved-effects decision](decisions/0013-saved-vocal-effects.md)

For real scoring, the pipeline is: microphone samples → voiced/silent classification → pitch detector → frequency-to-note conversion → latency-aligned melody comparison → confidence/coverage filtering → score explanation. Build a known reference melody for each supported song or mark scoring unavailable. MIDI channel choice alone does not reliably identify every song's melody.

Test recorded tones and singing samples at known offsets and pitch errors. Handle octave ambiguity, backing-track leakage and songs with little melody evidence. Return explicit unavailable/no-melody/no-signal/insufficient-coverage results rather than inventing scores. Explain pitch, timing and steadiness only when supported by the measured algorithm. Optional entertainment scoring is a separate, visibly labeled mode, never a substitute for microphone accuracy. The reference's random-score formula is an observation, not a SingAlong implementation requirement.

Two microphones, preview devices and Bluetooth introduce separate clocks and extra latency. Budget drift correction/resampling and hardware tests for those milestones.

## 9. Add catalog delivery only when needed

Keep import-only playback functional offline. For a managed catalog, produce a versioned manifest with stable song IDs, asset IDs, HTTPS URLs, byte lengths and hashes. Track provenance and distribution permissions for songs, lyrics, soundfonts and artwork in the content pipeline.

Download to `.part`, resume only when server range/validator behavior permits it, verify bytes and hash, then atomically publish the file and update the database. Support cancellation, disk-full recovery and interrupted restart. Keep app-managed content separate from user imports so pruning cannot delete user files.

Hashes obtained from a manifest detect file mismatches; they do not independently authenticate a maliciously replaced manifest. Plan a manifest-signing trust model and rollback policy if catalog updates require stronger provenance. Application upgrades have a separate release/signing path; content sync must not silently replace executables.

## 10. Test and release by subsystem

| Area | Meaningful checks |
|---|---|
| MIDI/lyrics | Tempo changes across tracks, running status, malformed lengths, encodings, repeated LRC timestamps, offsets |
| Transport | Pause/seek/rate changes, stale prepare completion, sustained notes, device removal, exactly-once queue advance |
| Storage | Duplicate import, migration, missing URI/file, stable-ID renumbering, backup restore |
| Audio | 44.1/48 kHz devices, large soundfont, long run, simultaneous search/import, underrun counters |
| Remote | Pair expiry, role permissions, duplicate POST, concurrent requests, Wi-Fi loss and reconnect |
| Android | Permission refusal, focus interruption, rotation, background transition, process restart, removable storage |
| Distribution | Clean-machine install, native DLL/ABI loading, bundled runtime, upgrade and uninstall behavior |

Prefer deterministic parser/state-machine checks and physical audio measurements over broad screenshot tests. Initial targets are first results under 150 ms on a documented device with 50,000 rows; the 100 ms/10-minute lyric drift budget described above; and a two-hour session without a crash or stuck transport. Measure and revise against named devices.

For Android background playback, plan lifecycle ownership and current foreground-service requirements. Media3 documents keeping the player/media session in a service; a native MIDI engine needs an appropriate player/session adapter rather than assuming an Activity will survive. [Background playback](https://developer.android.com/media/media3/session/background-playback)

Package Windows with the Compose distribution tooling and a bundled runtime; test on a machine without a developer JDK. Windows distributions should be built/tested on Windows with the required packaging tools. Keep release secrets outside source control. Sign Android releases with a backed-up key and test upgrades using that identity. [Compose distributions](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html)

Release checklist: versioned build; migration test; clean install/upgrade; supported device matrix; asset/dependency notices; local diagnostics without session secrets; backup/restore; microphone/privacy controls; documented known format limits; reproducible build instructions.

## 11. Next implementation issues

1. Preserve the 0.7–0.11 search, cleanup, collection, MIDI compatibility and session regression gates when changing storage, playback or backup ownership.
2. Use the recorded full-library startup, memory, query and snapshot-save measurements in the session validation note. Add further hydration changes only when new measurements justify them.
3. Validate implemented cleanup on physical storage and under long-session contention; cache/unknown-file deletion stays out of scope without a separate ownership decision.
4. The two-hour mixed-session gate on the suspended-output reopen build is deferred by the user on 8 November. Resume it only when requested; preserve the implemented coordinator generations, command meanings and reservation receipts.
5. Record physical-device performance and results for document-provider and router reconnect scenarios. The [0.19.0-alpha.1 release](android-alpha-release.md) is signed and passes isolated-emulator clean-install, recording and same-key upgrade checks. Finish physical signed-package acceptance, debug-to-alpha migration review and an off-machine key backup.
6. P1-B adds saved lyric appearance and a count-in to the first sung line in Android 0.13. The cue follows the transport position and the song’s lyric offset.
7. Android 0.14 adds MIDI melody guide and mute. The parser resolves an explicitly labeled Type 1 note track when its channel is exclusive to melody. The singer can also choose a channel. The renderer applies the channel mask at an audio block boundary and keeps MIDI controllers and program changes current while muted.
8. Android 0.15 adds interlude skip with explicit MIDI or LRC evidence. The core resolves intervals on the source clock, and the skip command validates the current generation before seeking. A shared three-band DSP processes native MIDI and Media3 PCM16 with precomputed coefficients, per-channel filter state and a short crossfade for live changes.
9. Android 0.16 adds the P1-C clock and lyric remote contracts, a host sharing switch, and a generation-aware read-only display.
10. Android 0.17 adds video songs and Stage backgrounds. The song surface belongs to the existing Media3 transport. A decorative video uses a separate looping player with its audio track disabled. Stage disposal and activity lifecycle stop its output. Images decode on a worker with a 2,048-pixel side bound.
    SQLite schema 9 keeps the existing song table and foreign keys. Its `format` column continues to store AUDIO/MIDI, and the additive `video` flag maps audio-backed video songs to the public VIDEO format. The background is saved with its owned media path. Portable backup manifests with video or backgrounds use version 3, and the reader accepts versions 1–3.
11. Android 0.18 reuses `StagePresentation` in a maximized view with playback controls and Android Back handling. Saved UI state preserves the mode through rotation. The native playback engine retains its session, and system bars are restored on exit. [Android immersive mode](https://developer.android.com/develop/ui/views/layout/immersive)
    Full-screen automation temporarily acknowledges the emulator’s system tutorial and restores its prior setting afterward, following the Android CTS setup. The API 29 checks use native window flags because its stable root insets persisted after the bars were hidden. Settled Stage captures verify the layout in both orientations. [Android CTS tutorial setup](https://android.googlesource.com/platform/cts.git/+/0c55e5e18e604b0b890dc73e2d63a0cd6f2b1159%5E%21/)
12. Android 0.19 adds P2-B capture, WAV/M4A takes, gain/limiting and recording management; Android 0.21 adds offline saved-take echo/reverb. Physical latency/route/storage validation remains open before live monitoring or calibrated scoring.
10. P2-C/D and P3: calibrated scoring, optional host-granted remote controls/uploads, then device/catalog/desktop work after their prerequisites pass.

## 12. Feature contracts for the roadmap

All entries here are planned unless explicitly marked implemented. Each slice needs a behavior decision, schema/backup impact and acceptance evidence; adding a screen alone does not complete a feature.

| Slice | Ownership / data and commands | Implementation boundary |
|---|---|---|
| P1-A playlists/codes | Core playlist/code models; `LibraryStore` tables; ViewModel commands; library/keypad UI; future code search | Playlist IDs/item IDs and internal song IDs remain stable; display codes are editable labels. Define duplicates/order and atomic bulk reservation under the 200-song cap. Export/import new metadata with backward-compatible readers. |
| P1-A folder workflow | Android document-tree adapter, import job state, source/asset records, review UI | Retain grants; bound size/count; cancel safely; identify duplicate content/location; show missing files and regrant/remount actions. Never prune an externally owned file. |
| P1-B lyrics/count-in | Core lyric-style/cue settings, native session clock, stage UI, persistent settings | Clamp font/size/outline/position; support long multilingual lines and accessible contrast. Compute cues in source song time; reset on seek/generation change; do not infer beats from arbitrary LRC line spacing. |
| P1-B melody/interlude/EQ | Core melody/interlude evidence; native adapter commands; per-song/audio settings | Track/channel evidence and user override precede muting; percussion keeps its pitch. Skip only a known interval and resync all consumers. Prepare EQ settings off the callback; process PCM with bounded, allocation-free work. |
| P1-C remote lyrics | Versioned core clock/lyrics messages; `RoomServer`; browser canvas/text; native host settings | Read-only capability; bounded lyric payload; generation/revision validation, tempo anchors, reconnect snapshots and clock-offset tests. No reference `/api` routes or tokens are copied. |
| P2-A video/backdrops | Explicit media kind, Media3/surface adapter, backdrop asset ownership, stage settings | Migrate `SongFormat` deliberately; preserve existing AUDIO/MIDI libraries/backups. Separate song video from decorative background video. Keep audio authoritative and provide missing/codec fallback. |
| P2-B recording/effects | Core recording session/index; Android microphone capture; native/media output tap; writer/export worker; recordings screen | User activation/permission, bounded timestamped buffers, gain/limiter, latency calibration, interruption/disk-full handling, WAV then M4A, share/delete ownership and retention. |
| P2-C scoring | Core melody reference, confidence/no-score/result models; capture/timeline adapters; calibration/result UI | Known test signals and melody provenance; no automatic assumption that one MIDI channel is always melody. Keep scoring independent of recording and visibly separate from optional random entertainment. |
| P2-D controller/upload | Capability/role models; host grant/revoke UI; validated coordinator commands; staged imports | Default guests remain reservation-only. Request IDs, bounded bodies/files, quota/disk checks and review before commit. Reuse importer validation and stable song IDs; never accept arbitrary local paths. |
| P3 TV/PiP/camera | Android focus/key/surface/lifecycle adapters; stage settings | D-pad reachability without touch; PiP reuses one engine; camera permission/capture starts only on activation; unavailable hardware has a useful fallback. |
| P3 catalog/updates/Windows | Optional manifest/store/downloader and separate release updater; later desktop adapters | Offline imports remain usable; own/permitted assets and endpoints; stable IDs, verified staging and rollback. Package/version/signer checks govern app updates separately. Windows follows accepted Android domain/timing semantics. |

Dependency order: stable transport/storage → library and stage settings → remote clocks/video → capture/output taps → recording/calibration → microphone scoring. Bluetooth/phone microphone, independent recorded-audio pitch/time processing, advanced separation and multi-device mixing require their own feasibility/latency work.

## 13. Managed-file ownership and cleanup (implemented 0.8)

`ManagedStorage` in the Android data adapter owns review and collection. Recognized candidates are regular, singly linked `files/restored/<UUID>/media/<number>.bin` and `files/soundfonts/<UUID>.sf2` leaves. Keep user paths, cache, atomic sidecars, generated basic banks and arbitrary directories outside this allowlist. Validate canonical containment and types with `lstat`; delete individual leaves only. Prune only empty validated directories associated with reviewed files, never recursively.

`LibraryStore.withLibrarySnapshot` holds the SQLite write boundary for fresh references and cleanup. The ViewModel drains earlier saves through `storageOperation`, then protects both committed and in-memory libraries. Reviews record device/inode, length and modification time; confirmation rescans, intersects with the review and rechecks before each unlink. New, changed, replaced, referenced or leased files are kept. Failed reference reads/incomplete inventories stop deletion before it starts.

Use `ManagedFileLeases` for consumers outside the current library snapshot: active/paused media, native preparation, import, backup sources and pre-commit restore publication. Acquire before use, close in `finally`/`use`, and keep bookkeeping off real-time callbacks. A short guard coordinates unlink with lease acquisition. New file-producing features must join this ownership contract.

`reviewStorageCleanup`, `cancelStorageCleanup` and `confirmStorageCleanup` drive the Settings → Library & storage card/dialog. Asset import/font/backup/restore actions are gated during review/work; playback and queue commands continue with protected assets. No schema, backup or remote-permission changes are required. Deletion is approved per review and per-file, not an all-or-nothing transaction; a new review determines remaining work after interruption. No automatic startup/background cleanup is enabled.

Native MIDI shutdown also has a 0.8 regression gate: `MidiShutdownTest` exercises 30 rapid start/pause/close cycles and natural completion. Keep stream stop/close outside the data callback. The callback returns `Continue` and silence while inactive; pause/end polling request stop, and worker destruction waits for stop then closes before renderer release. Oboe 1.9.3 can turn callback `Stop` into a detached raw-pointer stop thread on Android R and earlier ([versioned source](https://raw.githubusercontent.com/google/oboe/1.9.3/src/aaudio/AudioStreamAAudio.cpp)); the observed teardown crash and diagnosis are recorded in [ADR 0008](decisions/0008-managed-storage-cleanup.md). This does not replace device-disconnect or two-hour session testing.

## 14. Compressed song collections (implemented 0.9)

`SongArchive` stages a selected MIDI/KAR ZIP, hashes it, checks paths/entry counts/sizes/headers and creates metadata without parsing every timeline. Limits: 1 GiB archive, 50,000 songs, 4 GiB declared unpacked bytes and 8 MiB per MIDI. Title/artist are read from numbered filenames with an ordinary filename fallback. Keep full parsing on the MIDI worker when a song is selected; a valid header does not establish full compatibility.

Publication stores `files/song-packs/<SHA-256>.zip`; `PackedSongFiles` validates this private path, resolves the encoded entry fragment in `singalong-zip` URIs and checks entry size/CRC while reading. IDs hash entry path/CRC/length for duplicate detection across packs/recombined ZIPs. That identity is not cryptographic authenticity, and import never overwrites an existing song/settings record. This is append-only local import, not a catalog-update reconciler.

`importSongCollection` stops playback/closes the room and gates mutations. It copies/indexes with cancellation checks, drains earlier saves through `storageOperation`, then runs publication plus `LibraryStore.save` in non-cancellable IO work. The writer queue must drain before publication, and no library-mutating command may race that commit. Failed database writes remove only a newly published ZIP. Interrupted publication may leave an orphan archive; the 0.8 collector deliberately does not own `song-packs`.

`ManagedFileLeases.songPath` maps packed URIs to their containing archive so playback/preparation and backup readers hold it. Reimporting the same ZIP can republish a missing private archive without replacing song settings or adding duplicate rows. Small portable exports expand individual entries through `LibraryBackup.openSong`; format 2 and its 10,000-song/512 MB budgets remain unchanged. A full collection ZIP is media, not a backup of favorites/history/settings. Do not silently lift backup budgets to fit it.

Reproduce a local combined package with `tools/prepare-song-collection.py`; it verifies source archive hashes and every source ZIP entry CRC without extracting files. `tools/CatalogMidiAudit.java` audits every file with the compiled shared parser and bounded per-song memory, reports compatibility notices, and optionally writes event/lyric fingerprints as a third argument. `SongArchiveTest` and `SongArchiveFlowTest` cover storage/rollback/cancel/ownership, deduplication and the real picker/playback flow. `FullSongCollectionFixture` is explicitly opt-in and leaves the requested collection installed; the 0.9 validation note records its original ten exceptions. Android APK/source contain no reference-server credentials or song payloads.

## 15. Bounded MIDI compatibility (implemented 0.10)

`MidiParser` retains strict ordinary VLQs and adds a verifier for an entire malformed FF05-only suffix. It drops that suffix only after validating every length, aggregate lyric budget and exact EOT/chunk boundary. Do not broaden this to arbitrary resynchronization or reinterpret wrapped values as musical timestamps. Out-of-range final note-offs are removable only for keys never played anywhere in the file and an immediate zero-delta EOT; real notes and ordinary declared silence retain the one-hour gate.

The shared timeline and JNI channel budgets are 150,000. JNI also checks 512 events/10 ms independently. `MidiWarning` travels in `TransportSnapshot`/`AppState`, remains visible while paused and across rotation, and clears with the prepared generation. Existing LRC overrides and source bytes are preserved. No durable schema or remote contract changes are needed.

`MidiCompatibilityTest` covers positive/refusal boundaries; `MidiCompatibilityFlowTest` checks native admission/density and stage notice lifecycle. Opt into `CatalogMidiCompatibilityFixture` with `-e catalogCompatibility true` to read the installed collection and exercise the eight recovered sources with native output, seek and natural completion. The fixture leaves library state unchanged and verifies the two remaining duration refusals. Exclude all six opt-in fixtures from ordinary full-suite qualification using the command in [session validation](android-session-hardening-validation.md#reproduction).

## 16. Configuration navigation (Android 0.20)

The bottom navigation contains Library, Stage, Queue, History and Settings. `SettingsScreen` groups app-wide preferences into Sound & microphone, Stage & lyrics, Library & storage, Wi-Fi room and About. Settings sections and the selected tab survive Activity recreation; Back returns from a section to the Settings overview. The mini player remains available while configuring the app.

Keep discovery, import, folders and playlists in Library. Keep key, tempo, melody guide, lyric timing and recording actions on Stage because they apply to the current song or performance. Stage provides shortcuts into Stage & lyrics and Sound & microphone; Queue provides a Wi-Fi room shortcut. The Settings screen reuses the existing ViewModel commands, activity-result launchers, validation, confirmation dialogs and busy-state guards. Recording preferences cannot change during an active take. This navigation change requires no SQLite or backup migration.

`StageLyricsCard` animates the current/next line block with a 240 ms fade and 12 dp upward entrance, a shorter outgoing fade, and a smooth size change. The target is the active line index, so syllable updates retain the existing source clock and do not restart the transition. Song/session operation, lyric-source and offset changes reset to the current cue. Outgoing text is hidden from accessibility while the incoming line keeps the current/next test tags. Both Stage sizes use the same presentation. Compose honors the system animation duration scale, including disabled animations.

