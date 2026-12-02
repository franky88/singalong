# SingAlong: current work

Updated 24 November 2026.

## Android 0.21 / Saved vocal effects

- [x] Add Off, Room, Hall and Echo presets plus bounded echo/reverb controls to Settings → Sound & microphone.
- [x] Render effects into new saved takes on the mixing worker, with unchanged backing, a bounded decay tail and the existing peak limiter.
- [x] Persist settings per take, retain dry defaults for legacy manifests/preferences and recover interrupted takes with their chosen effects.
- [x] Pass all 56 core checks, including echo onset, reverb decay, dry bypass and processor isolation.
- [x] Pass Android build/lint, all 21 targeted file/export/recovery and regression checks, and the Settings → recording flow.

The debug build is **0.21.0 (22)** for ARM64/x86_64. All **56 core tests** and **21 Android checks** pass; lint reports zero errors and eight existing warnings. The isolated Android 10/API 29 emulator accepted an in-place debug upgrade from 0.20.0. Checks cover old manifests, unchanged backing, offset alignment, recovery, AAC decode, the ten-minute rendered-output cap, active-take control locking, rotation, replay and deletion. A UI-created MIDI take saved +3 dB, +20 ms, echo 35% and reverb 30%, with its 1.5-second effect tail. No SingAlong crash entries were found.

Physical recording timing/route/storage/drift acceptance remains open; this slice adds offline saved-take effects and no live microphone monitoring. [Design and limits](decisions/0013-saved-vocal-effects.md).

[Debug APK](../artifacts/SingAlong-0.21.0-debug.apk) · [Effects preview](../artifacts/vocal-effects-settings.png) · [Core checks](../artifacts/vocal-effects-0.21-core.txt) · [Android checks](../artifacts/vocal-effects-0.21-android.txt) · [Qualification summary](../artifacts/vocal-effects-0.21-summary.json)

## Android 0.20 / Settings and lyric transitions

- [x] Add Settings to the bottom navigation, with Sound & microphone, Stage & lyrics, Library & storage, Wi-Fi room and About sections.
- [x] Move soundfont selection, equalizer, microphone gain/timing, stage appearance/backgrounds, backup/restore, cleanup and licenses into Settings.
- [x] Keep song discovery/import in Library and per-song key, tempo, melody and lyric timing on Stage, with shortcuts to the relevant Settings section.
- [x] Add a gentle fade/upward slide between lyric lines on normal and maximized Stage; seeks, song/source changes and lyric offsets reset to the current cue.
- [x] Pass build, lint and emulator checks for the relocated controls, saved navigation, recording preferences and lyric progression.

This is a UI organization change. SQLite stays at schema 9 and existing backup/settings formats remain unchanged. The signed 0.19 alpha remains a separate artifact; the debug build is now 0.20.0 (21).

The final ARM64/x86_64 build and lint pass with zero errors and eight existing warnings. All 11 targeted Android checks pass on an isolated Android 10/API 29 x86_64 emulator: appearance/count-in and Activity recreation, EQ/interlude controls, SF2 import, backup review/cancel/restore, cleanup, MIDI/decoded recording, history and full-screen Stage. Playback naturally crosses a lyric cue with a single current/next lyric exposed to accessibility. The initial run found float truncation in the microphone timing slider; rounding to the nearest step fixed it, and the final run verifies a saved +3 dB / +20 ms take through the actual Settings and recording UI. The emulator crash buffer contains a Launcher3 boot crash, with no SingAlong crash entries.

[Debug APK](../artifacts/SingAlong-0.20.0-debug.apk) · [Settings preview](../artifacts/settings-overview.png) · [Lyric transition preview](../artifacts/lyrics-transition-preview.mp4) · [Build/lint](../artifacts/settings-0.20-build.txt) · [Android checks](../artifacts/settings-0.20-android.txt) · [Summary](../artifacts/settings-0.20-summary.json)

## Android 0.19.0-alpha.1 / signed package

- [x] Build an R8-minified, non-debuggable release, version code 20, for ARM64 and x86_64.
- [x] Create a dedicated RSA-3072 alpha identity, protect its local keystore/password, and sign with APK signature schemes v2/v3.
- [x] Verify the final signature, 16 KiB ZIP/ELF alignment, all ten native libraries and all 26 bundled assets/notices.
- [x] Pass 52 core tests and release lint with zero errors / eight existing warnings.
- [x] Verify clean installation and decoded/MIDI recording on the signed release in an isolated Android 10/API 29 x86_64 emulator.
- [x] Verify a same-key signed 0.11-to-alpha upgrade from schema 4 to 9 with 47,907 songs, 172 lyric lines, 671 spans and four history entries preserved.
- [ ] Complete physical-phone signed install/upgrade qualification and review migration from earlier debug-signed installations.
- [ ] Export a portable passphrase-protected signing-key backup onto separate secure storage before wider distribution.

The release APK is **37,249,724 bytes**, SHA-256 `046b49da4b7c191f0f694c5901dce48b1e129bfd2c6d9ef4ecddde09b2209413`. Decoded and MIDI release captures produced nonzero backing in stereo 48 kHz WAVs (5.699 and 4.639 seconds). The crash buffer is clear. The upgrade comparison permits only existing startup maintenance: promoting the old bundled Basic bank to GeneralUser GS with one revision increment, and removing nine retry receipts older than their 24-hour retention. The source queue was empty; this fixture does not demonstrate nonempty-queue retention or full-catalog media playback. Captured database/WAV assertions were rerun after those expected maintenance rules were added to the verifier. Original library checkpoints and emulators were not changed.

[Signed APK](../artifacts/SingAlong-0.19.0-alpha.1.apk) · [Checksum](../artifacts/SingAlong-0.19.0-alpha.1.apk.sha256) · [Release/signing notes](android-alpha-release.md) · [Final qualification report](../artifacts/alpha-0.19.0-qualification/report.json) · [Package inspection](../artifacts/alpha-0.19.0-package.json)

Earlier debug builds have a different certificate and cannot be upgraded in place with this APK. Their full compressed catalog exceeds portable-backup limits; review migration before uninstalling a phone's existing app. Physical recording acceptance and the deferred two-hour soak remain open.

## Android 0.19 / P2-B recordings

- [x] User-activated microphone capture and MIDI/decoded-media backing taps, bounded buffers and a file worker.
- [x] Saved gain, peak limiting and manual voice timing; recoverable WAV captures and stereo 48 kHz mixing.
- [x] Recording library with replay, confirmed deletion, scoped WAV sharing and AAC/M4A export.
- [x] Pause/seek/key/tempo/Stop/Next/background save boundaries, rotation retention, interrupted-process rescue and failed-save retry.
- [ ] Measure latency, input/output route loss, actual disk exhaustion and ten-minute behavior on a named physical phone before live monitoring or calibrated scoring. Offline saved-take effects are implemented in 0.21.

All 52 core tests and 37 distinct Android checks passed across the recording, regression and focused UI runs. The initial regression passed 27 of 28 checks; Android's first-use immersive tutorial consumed Back in the remaining check. After acknowledging that system tutorial, the focused full-screen check passed. The recording library's landscape test also now scrolls its buttons into view and passes replay and confirmed deletion through the UI. Lint has zero errors and eight existing warnings. ARM64/x86_64 builds and 16 KiB ZIP/ELF alignment pass.

An actual 0.11/schema-4 upgrade preserved every old column across 47,907 songs, lyrics, settings, history and receipts. Recordings use their own atomic manifests; SQLite stays at schema 9 and portable song backups remain unchanged. Physical latency is explicitly uncalibrated. [Recording validation](android-recording-validation.md) · [Decision](decisions/0012-recording-and-export.md) · [APK](../artifacts/SingAlong-0.19.0-debug.apk)

Android 0.21 adds saved-take echo/reverb, tracked above. Physical recording timing/route/storage validation remains open before calibrated P2-C microphone scoring. Physical signed-alpha qualification and the deferred two-hour soak remain separate open gates.

## Android 0.18 / maximized Stage

- [x] **Maximize Stage** expands lyrics, video and backgrounds across the window and hides app navigation and Android system bars.
- [x] Portrait and landscape layouts with fitted lyrics and visible Play/Pause, Stop, Next and Exit controls.
- [x] Exit, Android Back and Stop restore the normal Stage. Rotation and view changes preserve the playback session.

Android 0.18 upgraded from 0.17 on the Android 10 emulator. All 50 core tests and 11 distinct Android checks passed across the regression run and focused reruns. The initial run passed ten checks. The full-screen test required the emulator’s Android tutorial to be acknowledged and its legacy visibility check to use native window flags. It then passed count-in, multilingual layout, rotation, pause/resume and exit checks. Video and background checks covered the mixed queue and a paused video retaining its position while changing views. Physical-phone validation for 0.18 remains open. [Upgrade log](../artifacts/fullscreen-0.18-upgrade.txt) · [Regression checks](../artifacts/fullscreen-0.18-validation.txt) · [Focused checks](../artifacts/fullscreen-0.18-validation-rerun.txt)

Android 0.19 follows this milestone with the first P2-B recording flow, tracked above.

## Android 0.17 / P2-A video songs and backgrounds

- [x] Video songs in the existing mixed queue, with full-frame fit, pause, seek, rotation and recovery after damaged or missing media.
- [x] Saved image and muted looping video backgrounds, with Fit/Fill controls and bounded private copies.
- [x] SQLite schema 9 migrations, portable backups with backgrounds, and cleanup protection for selected media.

Android 0.17 upgraded from 0.16 on the Android 10 emulator. All 50 core tests passed. There were 31 distinct successful Android checks across the regression run and focused media rerun. The initial run passed 29 checks and found a test method returning a value, which prevented the two new storage checks from starting. After correction, the three media checks passed on the final APK. They verified actual VP9 video frames, preserved aspect ratio, a video/MIDI/audio queue, audio progression during a video background, image display, backup restore and failure recovery. Physical-phone codec and background-performance validation for 0.17 remains open. [Upgrade log](../artifacts/stage-media-0.17-upgrade.txt) · [Regression checks](../artifacts/stage-media-0.17-validation.txt) · [Final media checks](../artifacts/stage-media-0.17-media-validation.txt)

Next is P2-B, recording and microphone effects.

## Android 0.16 / P1-C synchronized phone lyrics

- [x] Paired browsers follow the current and next timed lyrics, including embedded MIDI/KAR syllable highlighting.
- [x] Host pause, seek, tempo, lyric offset and song changes refresh the timeline. Reconnecting guests receive a fresh view.
- [x] A room-scoped **Share live lyrics** switch controls access to the active song’s lyrics.

Android 0.16 upgraded from 0.15 on the Android 10 emulator. All 50 core tests, 14 targeted Android checks and seven two-browser checks passed. The browsers followed the chorus, discarded a delayed pre-seek response, reconnected after an offset change and tracked MIDI at 150% tempo. Both could still reserve songs. Physical-phone validation for 0.16 remains open. [Upgrade log](../artifacts/room-lyrics-0.16-upgrade.txt) · [Android checks](../artifacts/room-lyrics-0.16-android.txt) · [Browser checks](../artifacts/room-lyrics-0.16-browser.json)

## Android 0.15 / P1-B stage controls

- [x] Saved lyric appearance with Classic, Large print and High contrast presets, plus font, size, colors, outline and placement controls.
- [x] Optional visual count-in to the first sung line using the playback clock and lyric offset.
- [x] MIDI melody guide and mute with explicit track labels, a manual channel selector, and saved per-song choices.
- [x] Interlude skip for explicitly marked MIDI/KAR or LRC breaks, with a two-source-second lead-in.
- [x] Saved bass, mid and treble EQ for synthesized MIDI and supported decoded audio.

Android 0.15 upgraded in place from 0.14 on the Android 10 emulator. The SQLite schema 7-to-8 migration preserved song IDs, titles and numbers and initialized the EQ to flat. All 47 core tests passed. [Upgrade log](../artifacts/stage-audio-0.15-upgrade.txt)

All 68 standard Android checks passed across the full regression run and a focused rerun. The original run passed 67 checks. A legacy migration test passed on rerun after its expected song numbers were updated to match the numbered catalog. The Stage tests verified the paused skip, all three EQ bands on decoded PCM, EQ on synthesized MIDI, and persistence. Physical-phone validation for 0.15 remains open. [Regression run](../artifacts/stage-audio-0.15-validation.txt) · [Focused rerun](../artifacts/stage-audio-0.15-validation-rerun.txt)

The Android 10 emulator upgraded from 0.12.0 to 0.13.0. All 41 core tests and 21 targeted Android tests passed. The Stage test checked the paused count-in, resume at 125% tempo, seeking across the first vocal cue, and a multilingual line in the large high-contrast preset. The backup round trip preserved the appearance settings. [Upgrade log](../artifacts/stage-0.13-upgrade.txt) · [Android validation log](../artifacts/stage-0.13-validation.txt)

The 0.14 parser found an automatic melody channel in 167 of 241 evenly sampled files from the existing song pack. The other 74 offered manual channel selection. [Catalog sample](../artifacts/melody-0.14-catalog-sample.txt)

Android 0.14 upgraded in place from 0.13 on the Android 10 emulator. All 43 core tests and 23 targeted Android tests passed. The native audio test verified that live mute cuts a held melody note and leaves the backing and percussion audible. The Stage test verified per-song settings, live changes without restarting, and retention across a paused seek. The backup round trip preserved the melody settings. [Upgrade log](../artifacts/melody-0.14-upgrade.txt) · [Android validation log](../artifacts/melody-0.14-validation.txt)

A separate Android regression passed with the full 1.32 GB DreamSAM bank. It covered import, playback, seek, resume, and bank changes on 0.14. [DreamSAM regression log](../artifacts/melody-0.14-dreamsam.txt)

## Android 0.12 / P1-A library workflow

- [x] Saved playlists with reorder, removal and ordered reservation within the 200-song queue limit.
- [x] Stable song numbers, editable labels, numeric search and a native keypad.
- [x] Linked folders with review before import or rescan, duplicate detection and recovery of missing songs.
- [x] SQLite schema 5 migration and portable backups for song numbers and playlists.

The Android 10 emulator upgraded in place from 0.11.0 to 0.12.0. The final build passed 39 core tests and 36 targeted Android tests. The folder picker test exercised duplicate review, a cancelled rescan, and recovery after the source file returned under a new name. The recovered song kept its original ID and number. [Android validation log](../artifacts/p1a-android-validation-final.txt)

Android alpha signing and the two-hour soak are tracked separately below.

## Android 0.11 and earlier milestones

Build Android first. Local audio and lyrics work in the emulator, and the user verified SF2 playback on a physical Android phone. Windows implementation follows Android validation.

### Implemented in the starter

- Android Compose app, API 24+, with pinned Gradle/tool versions and an included wrapper.
- Kotlin Multiplatform core with Android-independent models and tested LRC parsing.
- Library search, favorites, system document import, and persisted read permissions.
- Media3 recorded-audio playback, play/pause, seeking, stop, and next.
- Stage with timed LRC lines driven by the player's position.
- Persistent queue, automatic next-song playback, and queue removal.
- Original generated WAV/LRC demo; no catalog or network access needed.
- Atomic JSON persistence for the prototype; selected song restores paused at the beginning.
- Playback pauses in the background; rotation retains the ViewModel/player.

### Implemented in Android 0.2

- Native FluidSynth/Oboe synthesis with GeneralUser GS through C++/JNI, packaged for ARM64 and x86_64.
- Bounded type-0/1 MIDI/KAR event parsing, merged tracks, tempo-map timing, and a native frame scheduler.
- SF2 validation, file selection, app-private copies, saved selection, and a bundled original basic bank.
- Native play/pause/stop/seek, audio focus/noisy-output handling, background pause, and mixed MIDI/audio queue advancement.
- Generation/operation guards for stale preparation and end events; bounded native handle lifetime and serialized control work.
- Library schema-1 to schema-2 migration preserving favorites, reservations, and the selected song.
- Original MIDI/SF2 fixtures and packaged audio-library notices.

### Immediate next work

1. The two-hour full-library session gate is deferred at the user's request on 8 November. Preserve the suspended-output reopen build: startup, memory, query and save profiling are recorded, and it passed 300 targeted MIDI cycles and all 58 Android regressions. Earlier soak progress reached 104 minutes / 339 cycles; the retry reached 23.7 minutes / 85 cycles before Modern Standby. Both original library checkpoints are restored and verified.
2. Finish physical qualification of the signed alpha and back up its signing identity off-machine. Android 0.19.0-alpha.1 is signed and passes isolated-emulator installation, recording and same-key upgrade checks; the earlier physical test build used a different certificate. See the current signed-package section above.
3. Record physical-device catalog timings and memory use, audio latency and dropout measurements, and results for storage-provider and Wi-Fi reconnect scenarios. The user confirmed the basic workflows on their phone and router. [Physical-device results](android-session-hardening-validation.md#physical-device-checks)
4. Obtain corrected MIDI sources for the two songs with notes beyond one hour.

### Active Android 0.11 / P0-B

- [x] Record the 47,907-row emulator baseline for startup, sampled memory, queries and writes.
- [x] Implement immutable indexed catalogs and shared playback/session generation guards.
- [x] Pass 39 shared tests and the initial 15 focused Android checks, including real SQLite-full rollback/retry.
- [x] Qualify the final build, all 58 Android regressions, mixed-session tests and isolated performance comparison; queue-save median improves from 158 to 14 ms, with about 4.9 MiB more sampled startup PSS.
- [x] Install the FluidSynth build on a clean validation emulator, import the full collection, and measure startup and query performance.
- [x] Rehearse the checkpoint-protected soak with GeneralUser GS and verify the database restore.
- [x] Pass all 58 standard Android regressions on the FluidSynth build.
- [x] Reopen suspended MIDI output on resume and pass 300 targeted pause/resume/seek/queue cycles.
- [x] Pass final lint with zero errors / two warnings; build the unsigned minified release APK and verify both ABIs, bundled font/notices, non-debuggable metadata and 16 KiB ZIP/ELF alignment.
- [ ] Complete a real two-hour mixed session on the FluidSynth build — deferred by the user on 8 November after host standby interrupted the retry.
- [x] Confirm SF2 playback on a physical Android phone. User reported a pass on 9 November.
- [x] Confirm catalog performance in use on a physical Android phone. User reported a pass on 9 November.
- [x] Confirm Wi-Fi operation with a real phone and router. User reported a pass on 9 November.
- [x] Confirm installation and upgrade on a physical Android phone. User reported a pass for their test build on 9 November.
- [x] Sign the Android alpha and verify clean installation and an upgrade with the release signing identity on an isolated emulator (0.19.0-alpha.1). Physical signed-package acceptance remains open.

### Implemented in Android 0.3

- Embedded FF05 MIDI lyrics and common FF01 KAR text, normalized into timed lines and syllables on the merged tempo map.
- UTF-8 and Windows-1252 decoding, headers/line markers, deterministic track selection, and bounded metadata handling.
- Stage syllable highlighting, LRC overrides and a switch back to embedded lyrics.
- Live MIDI key (±12 semitones, excluding drums) and tempo (50–150%) controls, with a source clock that follows tempo changes.
- Per-song lyric offset (±5 seconds), key and tempo saved in atomic schema 3; upgrades preserve old libraries.
- Original MIDI and KAR fixtures with embedded lyrics. See the [0.3 decision](decisions/0003-embedded-lyrics-and-midi-controls.md).

### Implemented in Android 0.4

- SQLite schema 1 with songs, lyric lines/spans, ordered reservations and singleton selection/soundfont state.
- Transactional import from JSON schemas 1–3, preserving source files, IDs, favorites, queue order, lyrics and per-song settings.
- Incremental saves with revision-aware snapshot comparison; unchanged lyric collections are not rewritten.
- Foreign-key constraints, WAL and atomic commit/rollback; damaged/newer sources are preserved instead of replaced.
- Executable schema and Android storage decision checked into source. See the [SQLite decision](decisions/0004-android-sqlite-library.md).

### Implemented in Android 0.5

- Playback history with per-session identity, outcomes, replay, pause/seek continuity and unfinished-session recovery.
- SQLite schema 2 with an additive schema-1 migration and a 1,000-session retention limit.
- Portable ZIP export including song media, selected SF2, metadata, lyrics, queue, history and settings.
- Bounded archive/CRC/SHA-256 validation, staged restore review, private media copies and transactional replacement.
- Serialized snapshot/archive operations, cancellation before commit and failed-restore cleanup. See the [history/backup decision](decisions/0005-history-and-portable-backups.md).

### Implemented in Android 0.6

- Bundled Wi-Fi browser page with search, singer reservations, live lineup and now-playing updates.
- Private IPv4 binding, address QR, ten-minute pairing codes, eight guest sessions, revocation and bounded HTTP handling.
- Host singer editing, up/down ordering, individual removal and confirmed clear queue; queued singers follow songs onto the stage.
- SQLite schema 3, durable request receipts, concurrent guest serialization and duplicate retry recovery after queue consumption/clear.
- Backup format 2 preserves singers and accepts format 1; foreground/network lifecycle closes rooms while rotation retains them.
- See the [room/queue decision](decisions/0006-android-wifi-reservations.md) for the protocol, limits and validation boundary.

### Implemented in Android 0.7

- Database-backed title/artist search with locale-independent Unicode lowercase matching and literal query parameters.
- Fifty metadata results per page, favorites filtering, native/browser Load more and visible loading/retry/empty states.
- Catalog revision checks prevent appending stale pages; queue/history-only writes retain valid search pages.
- Native debounce/cancellation and browser stale-response guards; import/metadata changes and restore refresh results.
- Additive SQLite schema 4, Unicode search-field backfill for schemas 1–3 and unchanged portable-backup format 2.
- [Search decision](decisions/0007-paged-library-search.md), [validation](android-search-validation.md), and the updated [roadmap](roadmap.md) / [developer guide](developer-guide.md) cover implementation and the prioritized reference-feature backlog.

### Implemented in Android 0.8

- Library storage review with media/soundfont counts, reclaimable size, cancel and explicit removal confirmation.
- Strict ownership rules for private UUID-restored media and imported/restored SF2 copies; originals, unknown paths, links, cache and basic-bank files are retained.
- Fresh committed/in-memory reference checks and identity revalidation; changed/replaced/newly referenced or in-use files are kept.
- Playback/preparation/import/backup/restore leases; asset operations are gated during maintenance while playback and queue commands continue.
- Native MIDI stop requests moved out of the audio callback, with worker-side stop/close ordering and a rapid shutdown regression test.
- SQLite schema 4, backup format 2 and remote protocol unchanged; no automatic deletion. See the [storage decision](decisions/0008-managed-storage-cleanup.md) and [validation](android-storage-cleanup-validation.md).

### Implemented in Android 0.9

- Local ZIP collection import appends MIDI/KAR metadata while preserving existing library state; duplicate entries keep their existing settings.
- Private hash-addressed compressed archives, bounded staging/indexing and on-demand MIDI/lyric loading avoid extracting the full collection or eagerly storing every lyric body.
- Progress/cancellation before commit, serialized-save draining, atomic database append and failed-publication cleanup; active archive leases and small-backup compatibility.
- Prepared one 505 MB collection of all 47,904 downloaded MIDI files. A complete shared-parser audit accepts 47,894 with lyrics; ten known exceptions retain their entries and require compatibility work.
- Schema 4, backup format 2 and the Wi-Fi protocol remain unchanged. Full collection export exceeds the existing portable-backup limits. See the [collection decision](decisions/0009-compressed-song-collections.md) and [validation](android-song-collection-validation.md).

### Implemented in Android 0.10

- Bounded recovery of malformed lyric-only suffixes and out-of-range trailing note-offs for keys never played, with persistent stage notices and unchanged source files.
- Shared/native event budgets of 150,000; native density validation matches the existing 512-channel-events/10 ms limit. One-hour and 8 MiB limits remain.
- Generated recovery/refusal regressions and an opt-in real-catalog native playback/completion fixture. See the [compatibility decision](decisions/0010-bounded-midi-compatibility.md) and [validation](android-midi-compatibility-validation.md).

### Next phase checklist

- [x] Add compressed MIDI collection import for the downloaded song packs (Android 0.9).
- [x] Investigate all ten source MIDI parser exceptions and add bounded compatibility for eight (Android 0.10).
- [ ] Obtain corrected sources for Ride and Up out on My Face; their actual late notes still exceed one hour. Complete-catalog playback compatibility is not claimed.
- [x] Local Wi-Fi reservation page and host queue controls.
- [x] Database-backed paged search in the native library and browser remote.
- [x] Confirm catalog performance in use on a physical phone.
- [ ] Measure catalog query time, cold startup and memory use on a named physical device.
- [x] Reviewed cleanup of unused restored media and imported soundfonts.
- [ ] Finish long-session acceptance; coordinator hardening, 300 targeted MIDI cycles and 58 Android regressions are complete. The two-hour soak is deferred.
- [x] Confirm SF2 playback and real-router Wi-Fi on a physical phone.
- [x] Android alpha packaging and signing, with isolated-emulator clean-install and same-key upgrade qualification (0.19.0-alpha.1).
- [ ] Alpha distribution preparation: physical signed-package qualification, debug-to-alpha migration review and an off-machine signing-key backup.
- [ ] Windows application after the Android foundation is validated.
- [x] P1-A library workflow with playlists, song numbers and folder recovery.
- [x] P1-B stage controls with lyric styles, count-in, melody guide and mute, interlude skip and EQ.
- [x] P1-C synchronized, read-only lyrics on the phone remote.
- [x] P2-A video songs and image/video backgrounds.
- [x] Initial P2-B recording flow: microphone/backing WAVs, gain/limiting, saved takes and M4A sharing (Android 0.19).
- [x] P2-B offline saved-take echo/reverb (Android 0.21).
- [ ] P2-B physical timing/route/storage qualification before calibrated scoring or live microphone processing.
- [ ] P2-C through P2-D calibrated scoring and optional host-granted controller/upload roles.
- [ ] P3: TV/PiP/camera, optional catalog/update delivery and later Bluetooth/device work.

### Verified starter build

- Debug APK and Android test APK build successfully.
- Five shared LRC parser tests pass.
- Two device smoke tests pass on a stable Android 10/API 29 x86_64 emulator: real document-picker audio/LRC import and persisted read grants; demo playback, seeking, natural queue advancement, rotation, background pause, and saved queue state.
- Android lint passes with no errors and ten dependency-update warnings.
- A Windows emulator launcher is included in `tools/run-android.ps1`.

The entries above record the 0.1 starter checks. See [0.1 validation notes](android-validation.md) and the [0.2 native-backend decision](decisions/0002-android-midi-sf2-prototype.md).

### Verified Android 0.2 build

- Eleven shared tests and all five emulator tests pass.
- Native PCM probe and live callback output are nonzero; the emulator negotiated 44.1 kHz and a 1,322-frame buffer, with zero observed xruns in the short check.
- ARM64/x86_64 native builds and APK alignment pass; Android lint reports zero errors and twelve dependency-update warnings.
- [MIDI validation report](android-midi-validation.md) records measurements, artifact hash, commands, and remaining hardware gates.

### Verified Android 0.3 build

- Sixteen shared tests and all eight emulator tests pass.
- Native PCM confirms pitch transposition, tempo-independent pitch, and unchanged drum pitch. Source-clock progression follows 50/100/150% tempo.
- Stage controls, paused changes, offset/seek behavior, saved settings, KAR/SF2 document import, migrations and queue completion pass.
- ARM64/x86_64 builds, native/APK alignment and lint pass (zero errors, twelve dependency-update warnings).
- [Lyrics and controls validation](android-lyrics-controls-validation.md) records the artifact hash, measured results and remaining hardware gates.

### Verified Android 0.4 build

- Sixteen shared tests and all sixteen emulator tests pass; lint has zero errors and twelve dependency-update warnings.
- Real 0.3-to-0.4 APK upgrade preserves every tested field and leaves the original JSON byte-for-byte unchanged.
- Full process restart restores the SQLite library and selected song paused, including an installation with no legacy JSON source.
- Schemas 1/2/3, rollback/retry, backup-source handling, corrupt/future data preservation, foreign keys and revision-aware saves pass.
- A 2,000-song fixture saves/reloads exactly in 3,122 ms; a single favorite update takes 30 ms without rewriting lyrics.
- [SQLite validation report](android-sqlite-validation.md) records the APK hash, evidence and remaining limits. History and backup/export/restore are the next software phase.

### Verified Android 0.5 build

- Nineteen shared tests and the complete twenty-three-test emulator suite pass; lint has zero errors and thirteen warnings.
- Actual 0.4-to-0.5 database upgrade preserves all previous tables; a force-stopped session retains its ID and becomes Interrupted on paused restart.
- Portable backup export/restore passes through real document pickers and plays recorded audio/MIDI after deleting original source files and the previous private bank.
- Full media/metadata round trip, archive validation, cancellation, restore rollback and history lifecycle/clear/replay checks pass.
- [History and backup validation](android-history-backup-validation.md) records the final APK hash, screenshots, evidence and remaining limits.

### Verified Android 0.6 build

- Twenty-two shared tests and all thirty-one emulator tests pass; lint has zero errors and fourteen warnings.
- Eleven checks pass in two real Chromium contexts: pairing, search, simultaneous reservations, host reorder, offline reconnect, lost-response/reload retry, retry after clear, continued playback, text rendering and logout.
- Actual 0.5-to-0.6 APK upgrade preserves all old database columns, queue IDs, favorites and history; schema-1/2 migrations and original portable backups also pass.
- Native room QR and mobile/desktop browser layouts were visually inspected; ARM64/x86_64 builds and 16 KB APK alignment pass.
- Normal host startup binds the emulator's private Wi-Fi address; disabling Wi-Fi closes the room. Phone-to-phone Wi-Fi validation remains open.
- [Wi-Fi validation report](android-wifi-validation.md) records the APK hash, evidence, reproduction steps and real-phone/network limits.

### Initial backlog

- [x] Generate an Android Compose project and lock compatible build-tool versions.
- [ ] Add the Windows application after the Android foundation is validated.
- [x] Assemble a small generated MIDI, KAR, LRC and SF2 fixture set; representative third-party coverage remains open.
- [ ] Build a minimal FluidSynth C++/JNI bridge for Windows.
- [x] Run the same synthesis approach on physical Android hardware.
- [ ] Measure sample rate, buffers, memory, dropouts and timing on both platforms.
- [ ] Decide audio backend, output adapters, minimum Android version and supported ABIs.
- [x] Implement PPQ MIDI tempo-map conversion with deterministic tests; explicitly reject SMPTE division.
- [x] Define normalized lyric lines/syllables and per-song timing offset.
- [x] Implement a playback coordinator with generation IDs and explicit state transitions.
- [x] Persist an imported song and queue entry, then demonstrate restart recovery.

### Verified Android 0.7 build

- Twenty-two shared tests and all 37 Android regression tests pass; the opt-in browser fixture passes separately.
- Seven real Chromium checks pass: Unicode paging through 123 results, reservation beyond page one, catalog invalidation, late-response rejection, query retry and continued playback/mobile layout.
- Fifty-thousand-row SQL benchmark: 15 query samples, p95/max 61 ms on the API 29 x86_64 emulator. Physical-device, startup/memory and long-session targets remain open.
- Genuine SQLite schemas 1–3 upgrade to schema 4 with Unicode backfill and old state/IDs/history/singers/receipts preserved.
- ARM64/x86_64 APK/test builds and 16 KB alignment pass; lint has zero errors/fatal issues and 14 existing warnings.
- [Search validation](android-search-validation.md) records the APK hash, commands, evidence and remaining gates.

### Verified Android 0.8 build

- Twenty-two shared tests and all 45 Android regression tests pass; eight focused cleanup/shutdown tests also pass separately.
- Review/cancel/confirm, ownership/reference protection, changed/replaced/new files, active leases, backup/staged restore and symbolic-link checks pass. Android denied hard-link fixture creation; that branch remains unexercised on this host.
- Cleanup preserves the selected SF2 and active MIDI playback. The confirmation dialog was visually inspected.
- Thirty rapid native start/pause/close cycles and natural completion pass after moving stop requests out of the audio callback.
- ARM64/x86_64 app/test builds and 16 KB APK alignment pass; lint has zero errors/fatal issues and 14 existing warnings.
- [Cleanup validation](android-storage-cleanup-validation.md) records the final APK hash, full-suite evidence, shutdown diagnosis and remaining physical/long-session gates.

### Verified Android 0.9 collection

- All 47,904 packed MIDI entries were added to the emulator, preserving three previous entries (47,907 total), the queue and soundfont; activity restart and final APK update retain the library.
- Full-collection fixture passes: three real songs play with embedded lyrics and nonzero PCM; title/artist search reaches imported songs. Import took 99.069 seconds; activity reload took 2.907 seconds.
- Twenty-two shared tests and eight final focused import/recovery/HTTP checks pass. Latest full suite is 50/51; the older search/playback timeout passes alone and remains an intermittent hardening issue.
- A complete shared-parser audit accepts 47,894 entries with lyrics; ten known exceptions remain indexed but unsupported. Five source filename encoding errors were repaired without altering MIDI payloads.
- ARM64/x86_64 APK/test builds and 16 KB alignment pass; lint has zero errors/fatal issues and 12 warnings. A single actual-catalog query took 232 ms; physical/peak-memory/long-session goals remain open.
- [Collection validation](android-song-collection-validation.md) records delivered hashes, source-name repairs, measured limits and exact passing/failing evidence.

### Verified Android 0.10 build

- Thirty shared tests and all 53 Android regression tests pass; both focused compatibility tests pass separately. The previously intermittent search/playback test passes in the full run, but its cause remains undiagnosed.
- Complete shared-parser audit accepts 47,902 of 47,904 source files, with no new parser refusals: five incomplete-lyric notices, two harmless-tail notices and one newly admitted 136,492-event song.
- Ride and Up out on My Face remain rejected because actual late percussion notes exceed one hour; their entries/settings and original bytes are preserved.
- Persistent stage notice, pause/rotation, next-song clearing, source preservation, maximum native timeline and density boundaries pass. The notice screenshot was visually inspected.
- Separate installed-catalog fixture passes: all eight newly supported sources produce native PCM and complete after end seek; both remaining source refusals are confirmed. This is not full-length listening or long-session evidence.
- ARM64/x86_64 app/test builds and 16 KB APK ZIP alignment pass; lint reports zero errors/fatal issues and 12 warnings. See the [compatibility validation](android-midi-compatibility-validation.md) for artifacts, evidence and remaining gates.

## Decisions already recorded

- Product name: **SingAlong**.
- Platforms: **Windows and Android**.
- Offline-first; user-imported songs are sufficient for the initial player.
- Android implementation first, per the user's 3 November request; Windows follows.
- Shared Kotlin core with platform-specific audio/storage/lifecycle adapters.
- The earlier reverse engineering is reference material; implementation choices require our own validation.

## Not yet established

Final branding, native MIDI backend choice, content catalog, distribution channel, and release schedule. Development application ID: `com.singalong.app`. Current build versions are in `gradle/libs.versions.toml`; minimum API 24 and target/compile API 35 apply to this starter, not a store release commitment.

## Completed project preparation

- [x] Name and scope documented.
- [x] Roadmap and developer guide included.
- [x] Reference analysis and supporting evidence preserved.
- [x] Git ignore rules added.
