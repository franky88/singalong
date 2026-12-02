# KARA-OKAY: Windows and Android static analysis

Inspected on 3 November 2026. This report covers Android 1.8.0 and Windows PC 1.2.0 from the public release repository. It provides an architecture and feature map from shipped files, selected Windows bytecode, and documentation. It is not a recovered source repository or a runtime security audit.

Follow-up: [4 November download-link verification](kara-okay-download-verification.md) records the Android catalog's live status and three bounded asset checks. The original static investigation below did not contact those endpoints.

## Main findings

KARA-OKAY is a Kotlin karaoke application with separate Android and Windows audio integrations. Android 1.8.0 ships BASS, BASSMIDI and BASS_FX. Windows ships a Compose desktop/JVM application, its own native audio bridge, FluidSynth, and FFmpeg. Neither inspected package is an Electron application.

The two platforms share substantial application structure and exactly matching browser remote assets. Shared source is a strong inference from matching namespaces, types and assets; source provenance cannot be proved from these packages alone.

The main application code is accessible for further analysis: Android preserves descriptive `okay.kara` class names, and Windows includes 1,413 JVM classes in its application JAR. Selected Windows classes can be inspected with `javap` without running the application.

## Targets and provenance

| Target | Size in bytes | SHA-256 |
|---|---:|---|
| Android `Kara-okay-1.8.0.apk` | 20,514,586 | `4ee5b5b9d42467bda4dc528c235a66641515cc51c80d76f2182c21fd4a5526cf` |
| Windows `Kara-okay-PC-Setup-1.2.0.exe` | 123,546,491 | `1e60fcd63bf4297b7bfdf2f1f4aaee1ddc7580f4b5ce3a778eefa14d53200cde` |

Both downloaded hashes match the SHA-256 values returned by GitHub release metadata. This establishes agreement with those published files, not a safety guarantee or independent publisher authentication.

Sources: [Android release](https://github.com/PrinceSanguan/KARA-OKAY/releases/tag/v1.8.0), [Windows release](https://github.com/PrinceSanguan/KARA-OKAY/releases/tag/pc-v1.2.0). Repository tree inspected at `3eeb563407f85b43d10a3e272d345739498d4630`: README, images and `.gitignore`; application source is not present. The [README](https://github.com/PrinceSanguan/KARA-OKAY#credits-and-notices) explicitly says source code is private.

## Architecture map

| Layer | Android observations | Windows observations |
|---|---|---|
| Packaging | APK; `okay.kara`; version code 9 | Inno Setup 6.7.0 installer; 298 extracted files |
| UI/runtime | AndroidX/Compose classes; `MainActivity`, `KaraOkayApp` | Compose desktop 1.12.2 artifacts, Kotlin stdlib 2.3.20, Skiko; bundled Java release metadata says 21.0.12.1 |
| MIDI/audio | `BassKaraokeEngine`; native `libbass.so`, `libbassmidi.so`, `libbass_fx.so` | `PcAudio`, `PcDeck`, `OnAirEngine`, native methods in `PcNative`; `karaoke_pc.dll`, `libfluidsynth-3.dll` |
| Media | Media3 classes; separate audio/video processing classes | FFmpeg `avcodec-62`, `avformat-62`, `avutil-60`, `swresample-6`, `swscale-9` DLLs |
| Storage | Room components, asset download workers, folder import classes | SQLite JDBC 3.53.4.0, `JdbcOwnStore`, JSON preferences/settings |
| Remote | Wi-Fi discovery, Bluetooth transport, HTTP server/client classes; browser remote assets | `PcRemoteService`, `PcBluetoothStage`, JmDNS 3.6.4, shared HTTP protocol classes/assets |
| Extras | Camera, picture-in-picture, count-in and microphone classes | DJ UI, MIDI controller mapping/output, recording/replay classes, PDFBox 3.0.6 |

Android bundles ARM64, ARMv7 and x86-64 native libraries. Its manifest declares minimum SDK 24 and target/compile SDK 36. The DEX inventory contains 24,443 defined classes including libraries, of which 358 are top-level `okay.kara` classes excluding nested/synthetic `$` classes. Counts describe this inventory, not execution coverage.

Evidence: REA APK inventory plus shell-generated APK/JAR/file inventories; selected `javap` output. Dependency versions above are shipped filenames or metadata, not runtime measurements.

## Content download and updates

Both packages contain `https://assets.psanguan.com`; the Android DEX string table contains the complete `/api/manifest` URL. Windows `PcDownloads` contains the same base and a manifest URL recipe. These endpoints were identified statically and were not contacted during analysis.

Windows bytecode establishes the following components:

- `AssetManifest`: manifest data model with items, app release, renumbering and sponsor-related fields.
- `AssetItem`: asset identity, key/kind, size, SHA-256, URL and optional/default/base/layered fields.
- `AssetStore`: persists `manifest.json`, tracks available packs, soundfonts and videos, and contains pruning logic.
- `HttpFetch`: uses HTTP range requests for partial downloads, handles 200/206/416 responses, and compares a downloaded file hash when a hash is supplied.
- `PcDownloads`: reads a `pc` object from manifest JSON and retains PC release information.

This supports a manifest-driven, resumable content system. It does not establish that every downloaded asset has a hash, that the manifest has an independent cryptographic signature, or that all update branches enforce identical checks. Those require further focused tracing. Android has corresponding download classes and WorkManager workers, but its method bodies were not decompiled here.

Lyrics lookup on Windows embeds LRCLIB `/api/get` and `/api/search` requests with title, artist and duration parameters. Android contains matching endpoint strings. No lyrics lookup was performed.

## Phone remote protocol

The browser remote files are byte-for-byte identical between the packages:

| File pair | SHA-256 |
|---|---|
| Android `assets/remote/index.html` and PC `remote/index.html` | `f2785696615ac81eefd7ecaa1dc459eb2cad326207160f430070c3f3c439f2a9` |
| Android `assets/remote/add.html` and PC `remote/add.html` | `d0961cbdb6afc98423603583f9eab5777d360c4aa276385a0eddf42132928a36` |

The browser code pairs through `/api/pair`, saves a returned token in local storage, sends JSON requests with `Authorization: Bearer ...`, and opens an `EventSource` at `/api/events?t=...` for server-sent events. This is directly readable shipped JavaScript, not inferred from feature names.

Other observed routes include `/api/info`, `/api/state`, `/api/search`, `/api/song`, `/api/reserve`, `/api/play`, `/api/control`, `/api/key`, `/api/tempo`, `/api/lyrics`, `/api/clock`, `/api/songbook`, and microphone/upload routes. Windows `RemoteHost` bytecode contains corresponding dispatch paths. `MiniHttpServer` uses Java `ServerSocket`.

Windows `Pairing` bytecode uses `SecureRandom`, generates 16 random bytes for a token, and contains attempt tracking and lock-related state. These facts do not constitute a complete authentication or transport-security review. No local remote server was started or probed.

## Scoring

Windows `ScoreKeeper` explicitly routes between a microphone scorer and a random-score path. The `RandomScore.next` method returns 100 with probability 0.12; otherwise it returns:

`70 + clamp(floor(30 * U^0.55), 0, 29)`

where `U` is another pseudorandom draw. Thus this implementation's entertainment score is 70–100 and does not measure microphone performance.

The microphone path constructs `SingScore` from melody notes. It consumes pitch/timing samples, converts detected frequencies to MIDI pitch through the `Yin` companion, and returns pitch, timing and steadiness components. It also has no-score outcomes for conditions such as no tune, silence, insufficient singing and excessive music. Exact weighting, pitch tolerance and latency compensation were not fully reconstructed.

Android contains `RandomScore`, `SingScore`, `ScoreKeeper` and `Yin` classes with the same namespace. Their presence supports a related design; this pass does not prove identical Android arithmetic.

Evidence: `pc-focused-bytecode.txt`, `pc-score-remote-bytecode.txt`, and `pc-score-routing-paths.txt` in the evidence archive.

## Local data and Android declarations

Windows `JdbcOwnStore` contains SQL to create `songs`, `sounds` and `meta` tables. `songs` includes code, origin/location, file name/kind, title/artist, lyrics, size/mtime and status fields. These are observed schema definitions, not rows from a user's database. `PcPaths` includes local application-data resolution, a Documents-based Kara-okay folder, and `pc-settings.json`.

Android requests internet/network status, notifications, data-sync foreground service, install-package permission, microphone, camera, broad file-management access, and Bluetooth permissions. Legacy storage and Bluetooth declarations have version limits. Camera/microphone/Bluetooth hardware is not assumed mandatory merely from permission names.

The exported launcher activity supports both regular and TV launchers. The file provider and app-specific update receivers are declared non-exported. Some framework services/receivers are exported with accompanying framework permission declarations; export flags alone do not prove unauthorized accessibility. Runtime permission prompts and privacy claims were not verified.

## Coverage and unresolved questions

| Investigation question | Status |
|---|---|
| Identify current inspected releases and match download hashes | Answered for the two named releases |
| Identify packaging, runtime and audio engines | Answered from shipped members/metadata |
| Identify shared remote assets and browser protocol | Answered statically; live behavior untested |
| Map downloads, content model and updates | Partially answered; Windows focused bytecode and Android symbols/strings |
| Explain scoring | Windows routing/random path answered; microphone details and Android arithmetic partial |
| Identify persistence and permissions | Windows own-library schema and Android manifest answered; full persistence model partial |
| Recover full source or native DSP implementation | Unresolved; not claimed |
| Verify playback, Bluetooth, latency, privacy and update enforcement at runtime | Unresolved; targets were not installed or launched |

## Evidence ledger and reproduction

REA CLI 6.7.0 supplied complete artifact Evidence records:

- APK: `ev_ccef3713df1fd4e87a3f25bfd9790cac1bb82595405016cc48a7648cd94c8dcb`.
- PC installer: `ev_cf78fb2613d3d36f3c91b76bec0176fd12b28f6d659ded7dcd1eb828ae920246`.

The installer REA record covers the outer PE only; its statement that no child entries were inventoried is not proof that the installer has no payload. The payload was separately extracted using publisher-hosted portable InnoUnp 2.67. Extraction, SDK `aapt`, Python ZIP/DEX/class-table inspection and JDK `javap` are **shell observations**, not additional REA Evidence IDs.

REA's native decompilation and Android JADX providers were unavailable. Existing tools were used without changing REA/client configuration. Android DEX analysis enumerated definitions and strings; it did not reconstruct method control flow. Native DSP DLLs/SOs were inventoried but not decompiled. Static presence does not establish execution.

The companion ZIP includes the two full REA records, release/tree metadata, hashes, manifests, inventories, selected bytecode output and analysis scripts. It excludes the installers, APK, extracted application, and browser asset copies. The scripts expect the named packages and extracted PC tree under their original `work/kara-okay` layout. GitHub and extractor acquisition used network access; no target executable, APK, bundled JVM, app service or content endpoint was run.
