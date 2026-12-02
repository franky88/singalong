# Kara-okay 1.8.0 — Android architecture and features

Static inspection of the user-supplied APK on 4 November 2026. The application was not installed or launched, and its content servers were not contacted. This report describes shipped declarations, resources, and selected DEX instructions. Feature availability and quality on a device remain untested.

Later that day, a separate [download-link verification](kara-okay-download-verification.md) checked the catalog and three bounded asset requests. The original static findings below retain their original scope.

A [5 November soundfont follow-up](kara-okay-soundfont-compatibility.md) identifies the four live banks, tests Basic with SingAlong's validator/renderer and records size/engine limitations for the others.

Kara-okay is a Kotlin/Jetpack Compose karaoke application organized around a song library, a stage session, two playback engines, and local phone remotes. Its application class and method names remain descriptive, making the main architecture accessible without recovering the original source.

## Exact artifact

| Property | Observation |
|---|---|
| Input | `C:\Users\ramos\Downloads\Kara-okay-1.8.0.apk` |
| SHA-256 | `4ee5b5b9d42467bda4dc528c235a66641515cc51c80d76f2182c21fd4a5526cf` |
| File size | 20,514,586 bytes, approximately 19.6 MiB |
| Package / version | `okay.kara` / `1.8.0`, version code `9` |
| Android declarations | Minimum SDK 24; target and compile SDK 36 |
| Entry points | `KaraOkayApp` and `MainActivity`; regular and TV launcher declarations |
| Package contents | 260 ZIP entries; three DEX files; 18 native libraries across ARM64, ARMv7, and x86-64 |
| Defined classes | 24,443 including dependencies; 3,044 in `okay.kara`, all in `classes3.dex`; 358 of those names contain no `$` |

Counts describe static definitions and package entries, not execution coverage or original source-file counts. [R1, S1, S2, S3]

The earlier [reference investigation](reference-analysis.md) covers this exact APK and a separate Windows package. Every APK member's name, size, and SHA-256 matched that investigation's saved inventory. Its Android class/string inventory was reused; Windows behavior was not used to establish Android behavior in this report.

## Architecture

| Layer | Components and observed connections |
|---|---|
| UI | Compose screens under `ui/library`, `ui/perform`, `ui/remote`, `ui/download`, `ui/recordings`, and `ui/settings`; TV key/focus handling is also present. |
| Composition | `di.AppContainer` constructs the playback engines, settings, asset downloads, personal-library store, microphone components, and score keeper. It lazily supplies the stage session, recorder, and remote service. |
| Session | `stage.StageSession` exposes queue/reservation operations, playback, pause/stop/next, key/tempo changes, melody toggling, interlude skipping, and soundfont switching. It receives a `StageEngine` and publishes `StateFlow` state. |
| MIDI playback | `engine.BassKaraokeEngine` calls the BASS/BASSMIDI Java bindings. The APK includes `libbass.so`, `libbassmidi.so`, and `libbass_fx.so` for each supported ABI. Soundfont loading, MIDI scanning, melody control, transposition, and tempo methods are present. |
| Audio/video playback | `engine.AudioSongEngine` constructs Media3 `ExoPlayer`, configures media items and video surfaces, and applies `PlaybackParameters`, equalization, and a vocal-cut processor. `SwitchingEngine` delegates playback operations to the selected engine. |
| Library and persistence | Personal songs/soundfonts use `SqliteOwnStore` and Android `SQLiteOpenHelper`; settings use `SharedPreferences`; song marks use a `marks.json` file. Folder/tree import, bundled/packed-library readers, and lyric-fix storage are separate components. |
| Remote access | `RemoteService` connects session actions to `RemoteHost`, a `MiniHttpServer`, network discovery, and Bluetooth-related components. Bundled HTML/JavaScript provides a browser remote and an upload page. |
| Recording and scoring | `SongRecorder` receives both microphone and playback-output components. Its implementation uses mixdown/encoding components and publishes M4A recordings. `ScoreKeeper` routes between random scoring and microphone-based `SingScore`. |

These connections are observed in constructor and method invocation instructions, rather than inferred solely from dependency names. Overall layering and intended responsibilities are an architectural interpretation of those observations. [S3, S4]

## Feature map

**Songs and library.** The format enum includes MIDI, KAR, MP3, and VIDEO. The shipped upload page recognizes `.mid`, `.midi`, `.kar`, `.rmi`, `.mp3`, `.sf2`, `.lrc`, common image types, and several video-container extensions. Its handling also pairs a `.txt` lyric file with an MP3 of the same base name. These are observed acceptance rules, not a guarantee that every codec or file variant plays. Library classes and methods cover folder import, personal songs, favorites, playlists, song codes, search, and PDF songbooks. [S3, S4, S5]

**Karaoke presentation.** Code exists for MIDI/SMF lyric extraction, LRC and ID3 lyrics, syllable timing, countdowns, lyric layout and styling, interlude handling, image/video backdrops, camera backdrops, and picture-in-picture. These modules establish implementation presence; visual appearance and synchronization accuracy were not evaluated. [S2, S3, S4]

**Playback controls.** Session and engine methods cover pause/resume, seek, stop, next, reservations and queue reordering, key changes, tempo changes, melody muting/level, and soundfont selection. The audio-media engine contains equalizer and vocal-cut processing. The browser remote exposes many of these controls through explicit event handlers. [S3, S4, S5]

**Browser remote.** The readable shipped JavaScript implements this flow:

1. Read `/api/info` and its advertised features.
2. Pair using `/api/pair` and a PIN; save the returned token in browser local storage.
3. Send JSON requests with an `Authorization: Bearer ...` header.
4. Subscribe to `/api/events?t=...` using `EventSource` for state events.
5. Use `/api/search`, `/api/song`, `/api/reserve`, `/api/play`, and queue/control routes to select and manage songs.
6. Fetch `/api/clock` and `/api/lyrics` to render synchronized lyrics on the remote.

Additional handlers change key, tempo, melody level and lyric size, skip interludes, and download a songbook. The separate `add.html` page sends files to `/api/upload`. Android `RemoteHost` contains corresponding route handling. Bluetooth transport and discovery code is also present, but Bluetooth operation was not tested. [S3, S4, S5]

**Content downloads and updates.** Android instructions/strings reference `https://assets.psanguan.com/api/manifest`; `AssetDownloads`, `AssetStore`, and WorkManager workers handle content-related state and jobs. `HttpFetch.download` sets a `Range` header, handles HTTP responses, and includes a SHA-256 comparison path with a damaged-download error. `ApkVerifier.problem` inspects package identity, version, and signer information. This establishes those checks' presence, not enforcement on every caller or successful updates in practice. LRCLIB get/search URLs and `LyricsLookup` are also present. None of these endpoints was fetched. [S3, S4, S6]

**Recording.** `SongRecorder` uses microphone and output taps, a recording index, mixdown, and M4A publishing. `M4aPublisher` contains Android media-store publication paths and the MIME type `audio/mp4`; a recordings screen contains sharing-related calls. This supports a recording/save/share feature. Mix quality, latency, interruption recovery, and device compatibility remain untested. [S3, S4]

## Scoring has two distinct implementations

The Android `ScoreMode` enum contains `RANDOM`, `MIC`, and `OFF`. `ScoreKeeper.ended` includes calls to both `RandomScore.next` and `SingScore.verdict`; `follow` constructs the microphone scorer and starts microphone input. [S3, S4]

In random mode, the Android instructions implement:

```text
if the first uniform pseudorandom draw is below 0.12:
    score = 100
otherwise:
    score = 70 + clamp(floor(30 * U^0.55), 0, 29)
```

Here `U` is a second pseudorandom draw. The range is 70–100, with a 12% branch returning 100. This mode does not measure singing. This formula was checked against the supplied Android DEX, independently of the prior Windows analysis. [S4: `score.RandomScore.txt`, lines 84–110]

The microphone path uses melody notes, pitch-related input, and `Yin` frequency-to-MIDI conversion. `SingScore.verdict` produces pitch, timing, and steadiness result components and has no-score branches including `NO_TUNE`, `TOO_MUCH_MUSIC`, `TOO_QUIET`, `SANG_LITTLE`, and `HEARD_NOTHING`. The full weighting, thresholds, and latency behavior were not reconstructed. Neither default score mode nor device-level accuracy is claimed. [S4: `score.SingScore.txt`, `score.ScoreKeeper.txt`]

## Local storage and Android access

The personal-library database is named `mine.db`. Its helper creates `songs`, `sounds`, and `meta` tables plus song indexes. Song fields include code, origin, volume/directory/name, kind, title/artist, duplicate key, lyrics, size/modification time, and status flags. The helper enables write-ahead logging and sets `PRAGMA synchronous=NORMAL`. This is schema code, not access to a user's database. Room libraries are bundled, but the observed personal-library store directly uses Android SQLite APIs. [S4: `library.SqliteOwnStore$helper$1.txt`, `library.SqliteOwnStore.txt`]

The manifest requests file/storage, network, microphone, camera, Bluetooth, notification, foreground data-sync, and package-install access, among other framework permissions. Several legacy storage/Bluetooth declarations have SDK limits. Camera, microphone, Bluetooth, touchscreen, and TV features are declared optional. Requested permissions do not establish that access was granted or used. [S2]

## Evidence and boundaries

The [evidence archive](kara-okay-1.8.0-android-evidence.zip) contains the following records and derived files. Labels beginning with `S` are shell observations, not REA Evidence IDs.

| Reference | Evidence |
|---|---|
| R1 | REA 6.7.0 `inspect-artifact`: `ev_75cb0aae204759f5a71e8d63d07b90ccc209ca9882f3f4f425e9ead7ab966702`; nested inventory `ev_2c23c6e502237287684b8e8e66010b8b5831b79d79eca3e0748b35c507624a09`; complete record in `rea-artifact.json`. |
| S1 | Python ZIP member names, sizes and SHA-256 values in `apk-members.json`; matching prior-inventory check in `metadata.json`. |
| S2 | Android SDK build-tools 36.0.0 `aapt2` outputs: `android-badging.txt`, `android-manifest.txt`. |
| S3 | Defined DEX classes from the matching prior inventory; fresh SDK `dexdump -d -n` of `classes3.dex`; method/call/string index in `app-code-index.json`. The index is a convenience projection, not a decompiler or complete call graph. |
| S4 | Complete SDK disassembly blocks for 29 selected classes in `selected-disassembly/`; original full-dump line offsets in `selected-disassembly-index.json`; reproducible extraction/indexing logic in `index_disassembly.py`. |
| S5 | Directly readable shipped `assets/remote/index.html` and `assets/remote/add.html`; their member hashes are in S1. |
| S6 | Shipped Kotlin and dependency version metadata, native-library inventory, content/lyrics URL strings, and provenance in `metadata.json`. |

Identity, packaging, application wiring, the dual playback engines, personal-library schema, browser protocol, and scoring-mode separation are answered statically. The feature map is sufficient for an architecture overview; it is not a complete behavioral reconstruction.

The original Kotlin source was not recovered. JADX and native decompilation providers were unavailable; existing SDK disassembly and readable assets supplied the focused code evidence. BASS/native DSP implementations, dynamic/reflection-driven behavior, every coroutine branch, runtime permissions, live network behavior, and playback/recording performance remain outside coverage. No client/REA configuration changes or software installations were made.

REA's archive inspection reports static inventory limits and case-folding name collisions; its ZIP inventory does not cover APK signing-block or other non-entry bytes. Its evidence supports package inventory, while Android semantics in this report come from the separately identified SDK and resource observations.
