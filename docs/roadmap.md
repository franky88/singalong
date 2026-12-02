# SingAlong: developer roadmap

Updated 24 November 2026. See the [developer guide](developer-guide.md), [current work](STATUS.md), and [Kara-okay Android investigation](research/kara-okay-1.8.0-android-overview.md).

## 1. Direction and current baseline

Build an original, offline-first karaoke app for **Android first, Windows afterward**. Use the reference application's observed behavior to identify useful features; keep SingAlong's own UI, audio implementation, data model and `/v1` protocol. Its bundled assets, BASS libraries and content endpoints are not SingAlong dependencies.

Android 0.1–0.6 implement recorded-audio/LRC playback, native TinySoundFont/Oboe MIDI + SF2, embedded MIDI/KAR lyrics, timed syllables, per-song MIDI key/tempo and lyric offsets, favorites, persistent queue, SQLite, history, portable backups, and Wi-Fi reservations with singer names and host queue controls. On 9 November the user reported that SF2 playback, catalog performance and Wi-Fi worked on their phone and router. [Physical-device results](android-session-hardening-validation.md#physical-device-checks)

Android 0.7 added paged search, 0.8 added reviewed storage cleanup, and 0.9 added compressed MIDI collection import. Search uses Unicode-aware SQL matching, favorites and 50-result pages in both UIs. Cleanup protects library references and active assets. ZIP collections keep media compressed and load lyrics on playback. Android 0.11 added immutable indexes and measured full-library startup and memory use. Android 0.12 adds schema 5 for playlists, song numbers and linked folders. Portable backup format 2 now carries playlists and numbers. [Search decision](decisions/0007-paged-library-search.md) · [Storage decision](decisions/0008-managed-storage-cleanup.md) · [Collection decision](decisions/0009-compressed-song-collections.md)

The active audio adapters are FluidSynth/Oboe through JNI for Android MIDI and Media3 for recorded audio. GeneralUser GS is the bundled bank. Physical-device measurements and broader SF2 compatibility remain validation targets.

Android 0.20 groups app-wide configuration under Settings: soundfont, EQ, microphone preferences, stage appearance/backgrounds, backups, cleanup, Wi-Fi and licenses. Library retains discovery/import; Stage retains playback and per-song adjustments. This changes navigation without changing schema 9 or portable backup formats.

Android 0.10 adds [bounded MIDI compatibility](decisions/0010-bounded-midi-compatibility.md): eight previous source exceptions have recovery or a larger bounded event budget. Two files with actual notes beyond one hour still require corrected sources; five recovered files have incomplete embedded lyric suffixes. Stage notices make recovery visible. Catalog-wide playback fidelity remains unclaimed.

Success for alpha is a dependable session: import, find, reserve, sing with synchronized lyrics, change MIDI key/tempo, advance once to the next song, and accept browser reservations without losing saved data.

## 2. Important reference features and priorities

The investigation is static evidence of shipped code/assets, not a runtime quality guarantee. Status below describes SingAlong's implementation.

| Feature | SingAlong status | Priority / milestone |
|---|---|---|
| MIDI/KAR + SF2 and recorded audio + LRC | Implemented; recorded audio stays at normal pitch/speed | P0: physical audio/format validation |
| Queue, singers, history, favorites, backups, unused-copy cleanup | Implemented, including reviewed cleanup in 0.8 | P0: session/recovery stress and physical storage testing |
| Search across the catalog | SQL paging implemented in 0.7; full-library query/startup/memory profiling recorded in 0.11 | P0: physical-device timing and memory validation |
| Saved playlists, display song codes, numeric keypad | Implemented in Android 0.12 | P1-A: library workflow |
| Folder import/rescan, duplicates, missing-file recovery | Implemented in Android 0.12 with a review before applying changes | P1-A: library workflow |
| Lyric fonts, size, colors, outline, position and count-in | Implemented in Android 0.13 with saved presets and a cue tied to the first sung line | P1-B: stage experience |
| Melody guide and mute | Implemented in Android 0.14 for MIDI/KAR with labeled tracks or a manual channel choice | P1-B: stage experience |
| Interlude skip and EQ | Implemented in Android 0.15 with marked breaks and saved three-band EQ | P1-B: stage experience |
| Lyrics on the phone remote | Implemented in Android 0.16 with synchronized current and upcoming lyrics and a host sharing switch | P1-C: remote lyrics and clock synchronization |
| Video songs and image/video backgrounds | Implemented in Android 0.17 with fitted song video and saved image or muted looping backgrounds | P2-A: media and visuals |
| Maximized Stage | Implemented in Android 0.18 with portrait/landscape lyrics, video and backgrounds, plus playback and exit controls | Stage follow-up before P2-B |
| Recording, microphone gain/limiter, M4A export | Android 0.19 capture/export plus Android 0.21 offline saved-take echo/reverb; physical latency/route/storage validation remains open | P2-B: recording and effects |
| Real microphone scoring and calibration | Planned | P2-C: honest results/no-score states |
| Remote transport controls and uploads | Guests currently reserve only | P2-D: host-approved roles and bounded uploads |
| Android TV, picture-in-picture, camera backdrop | Planned | P3: device-specific work |
| Optional catalog delivery and app updates | Planned when SingAlong has its own release/content pipeline | P3: verified downloads and separate executable signing |
| Bluetooth, remote microphone, advanced vocal processing | Deferred | Separate feasibility and latency gates |
| Windows application | Deferred until Android validation | Desktop adapter and packaging milestone |

Random entertainment scoring is optional and low priority. If added, label it explicitly and keep it separate from measured microphone scoring; never present a generated number as singing accuracy.

## 3. Delivery order and acceptance gates

Use one active milestone. Search, reviewed cleanup, startup/memory profiling and coordinator changes are implemented. The user deferred the two-hour session gate on 8 November. Android 0.19.0-alpha.1 is packaged and signed, with isolated-emulator installation, recording and same-key upgrade checks. Physical signed-package qualification, debug-to-alpha migration review and an off-machine key backup remain open. [Alpha release notes](android-alpha-release.md). Re-estimate each slice after measurements and a bounded design.

| Order | Work | Completion demonstration |
|---|---|---|
| P0-A: search, Android 0.7 | SQL title/artist/favorites search; pages in both UIs; cancellation/stale-result guards; additive migration | 50,000 rows; at most 50 items per page without duplicates; Unicode/literal characters work; old data survives; catalog changes restart paging |
| P0-B: storage/session hardening | Implemented indexed catalogs, coordinator guards, recovery checks and full-library profiling; suspended MIDI output reopens on resume; two-hour gate deferred | 300 targeted MIDI cycles and all 58 Android regressions pass; two-hour mixed-session acceptance remains unchecked |
| P0-C: Android alpha | User confirmed SF2 playback, catalog performance, real-router Wi-Fi, and earlier test-build installation/upgrade on their phone. The signed 0.19.0-alpha.1 passes isolated-emulator install, recording and same-key legacy upgrade checks. | Finish named-device measurements, revoked/removable-file and real Wi-Fi reconnect checks, physical signed install/upgrade, debug-to-alpha migration review and an off-machine signing-key backup |
| P1-A: library workflow, Android 0.12 | Saved playlists, stable song number lookup, keypad and linked folder review | Renumber without losing favorites and history. Queue a playlist in order within capacity. Preserve song IDs and settings through rescan and reconnect. |
| P1-B: stage experience | Android 0.13 adds saved lyric styles and a visual count-in. Android 0.14 adds MIDI melody guide and mute. Android 0.15 adds marked interlude skip and basic EQ. | Check lyric layout, saved settings and cues after pause, seek and tempo changes. Verify melody mute, the skip lead-in and EQ on MIDI and decoded audio. |
| P1-C: remote lyrics | Read-only timed lyrics, clock sampling, fresh snapshots after reconnect | Two phones follow one generation/timeline; seek/tempo recover without stale lyrics; existing reservations remain reliable |
| P2-A: video/backdrops | Video-song adapter, image/video backgrounds, aspect handling, bounded copies | Mixed MIDI/audio/video queue; unsupported/missing media recovers; background decoding does not stall audio |
| P2-B: recording | Explicit mic activation, timestamped capture/output taps, WAV then M4A, recording library/share, gain/limiter and offline saved-take echo/reverb | Measured input/output offset; bounded memory; disk-full/interruption/device-loss recovery; exported duration/content checked |
| P2-C: microphone scoring | Melody-reference model, pitch detection, calibration, confidence/coverage gates, explained results | Known-tone/singing fixtures are repeatable; silence/leakage/absent melody produce useful no-score reasons |
| P2-D: expanded remotes | Host-granted controller permissions; transport commands; import/upload review and staging | Guests cannot gain controller/upload access; retries do not duplicate commands/files; responses omit private paths/credentials |
| P3: delivery/devices | TV focus/D-pad, PiP, optional camera; catalog sync; Windows; later Bluetooth | Separate hardware, lifecycle, migration and distribution evidence for each capability |

Initial query target: first 50 results within 150 ms on a documented reference device with 50,000 rows. Record actual timings and cold/warm conditions; an emulator smoke timeout is not proof of the physical-device target. Full-library startup, mutation cost and memory are separate P0-B measurements.

## 4. Release boundaries

| Release | Required scope | Kept for later |
|---|---|---|
| Android alpha | Existing 0.1–0.11 workflows plus P0 reliability/physical-device gates | Microphone, scoring, video, controller roles, catalog server |
| Core v1 | Dependable Android core, P1 library/stage workflow and remote lyrics, supported-format matrix and recoverable upgrades | Features whose capture/DSP/hardware gates have not passed |
| Recording release | P2-B with measured sync and export/recovery evidence | Scoring and live effects until independently validated |
| Scoring release | P2-C with calibrated fixtures and honest no-score states | Entertainment scores remain optional and labeled |
| Device/desktop releases | Individually accepted P3 slices | No blanket parity promise |

Do not block alpha on every reference feature. Preserve import-only offline playback throughout later catalog, microphone and network additions. Keep normal-speed recorded media until a separate pitch/time-processing milestone accounts for latency and quality.

## 5. Workflow requirements

**Library** supports title, artist and number search, keypad lookup, playlists and folder rescan. Reserve or play a result with an available file. Search state survives rotation. Renumbering and folder recovery retain internal song IDs.

**Stage** shows current and next lyrics, timed syllables, progress and playback controls. It supports per-song MIDI key, tempo and lyric offset, plus global lyric appearance. The same song clock drives Stage, the count-in and the paired phone’s live lyrics. Recording and scoring will use that timeline.

**Queue:** preserve singer labels and order. Pause holds the song; Next starts the next reservation; Stop ends playback and preserves reservations; Clear queue removes pending reservations and keeps the current song. Natural completion advances once. Future controller remotes use these same meanings.

**Phone remote:** retain pairing and guest reservation permissions. Add read-only lyrics before optional controllers. Paged search reaches beyond the first 50, restarts on catalog changes and preserves reservation retry receipts.

**Settings/diagnostics:** expose supported controls only. Record backend/device versions, formats, latency/dropouts and recoverable storage errors without session secrets.

## 6. Risks and dependencies

| Risk | Mitigation / required evidence |
|---|---|
| Expansion disrupts playback | Finish P0; add one capability through adapters/commands with regression coverage |
| Paged results hide eager startup costs | Measure query, startup, memory and snapshot writes separately; later hydrate songs/lyrics on demand |
| Lyrics/count-in/remote/scoring drift | Source timeline, generation IDs, tempo/seek fixtures and device latency measurements |
| Melody choice is wrong | Explicit melody evidence/override and unavailable states; never assume channel 1 is melody |
| Rescan/cleanup removes content | Distinguish managed copies/external URIs; protect referenced files; review destructive changes |
| Schema/backup changes lose data | Additive migrations, stable IDs, derived-index rebuilds and actual old-APK upgrade checks |
| Microphone feedback or unreliable scores | User activation, bounded buffers, calibration, leakage/no-signal fixtures, separate monitoring decision |
| Delivery becomes a core dependency | Keep offline imports; use owned/permitted content, verified staging and separate executable signing |
| Reference observations are overstated | Link the investigation; separate observed code, SingAlong choices and untested behavior |

## 7. Working rhythm

For each issue record behavior, module ownership, dependencies, migration impact and a completion demonstration. Update [STATUS](STATUS.md) and decision/validation notes with each installable build. Keep emulator evidence separate from physical-device acceptance. The developer guide's next issues follow this active Android-first order.
