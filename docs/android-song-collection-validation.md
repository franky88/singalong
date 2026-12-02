# Android 0.9 song-collection validation

Started 4 November 2026; continued validation on 5 November. Environment: isolated Android 10/API 29 x86_64 SingAlong emulator on Windows. See [ADR 0009](decisions/0009-compressed-song-collections.md), [roadmap](roadmap.md) and [developer guide](developer-guide.md).

## App artifact and focused checks

[SingAlong-0.9.0-debug.apk](../artifacts/SingAlong-0.9.0-debug.apk), version code 9, version 0.9.0. SHA-256:

```text
81c334fd3952fac4cc558fe3ac3b58a82db01b8d2449d1e20e541f31d47bed00
```

- Shared tests: **22 passed**.
- New focused Android checks: **6 passed** in 13.068 seconds.
- Final focused recovery/import/HTTP checks: **8 passed** in 21.791 seconds.
- ARM64/x86_64 app/test builds and 16 KB APK alignment pass.
- Lint: **0 errors/fatal issues, 12 warnings**. Existing URI KTX suggestions in touched code were resolved; remaining notices are unchanged dependency suggestions and the room bitmap KTX suggestion.
- Storage cases cover append/preservation, repeated import across archives, missing-private-archive recovery without settings loss, filename Unicode, compressed MIDI reads, active path leases, unsafe/oversized/unknown/non-MIDI members, cancellation/input closure, failed database rollback/publication cleanup, foreign-path refusal and small portable-backup compatibility.
- Real document-picker flow imports a collection, searches and plays it with nonzero native output/embedded lyrics, repeats without duplicates while keeping favorites and verifies persisted rows after recreation.

Initial build/focused evidence: `artifacts/phase9-final-build.txt`, `phase9-test-build.txt` and `phase9-focused-tests.txt`. Final recovery/HTTP-reader build evidence: `phase9-resume-build.txt` and `phase9-resume-focused.txt`. The delivery build removes only a duplicate library-count label after full-catalog validation: `phase9-delivery-build.txt`, `phase9-artifact-checks.txt` and `phase9-delivery-launch.txt` record packaging/alignment and the post-update launch. The final UI dump still shows all 47,907 rows.

## Complete collection installed

The explicit full-collection fixture **passed** in 144.502 seconds. It leaves the imported library installed in the emulator and does not replace the previous library.

| Check | Observed result |
|---|---|
| Collection import | 47,904 unique packed-song IDs added in 99,069 ms |
| Existing data | Three previous entries, queue and selected soundfont preserved; 47,907 total rows |
| Private media | One compressed archive with the expected SHA-256 filename; no per-song extraction |
| Real MIDI playback | Ikaw Ang Lahat Sa Aking Buhay / E.Peregrina: peak 5,369 and 32 lyric lines; Dream On / Depeche Mode: peak 4,227 and 76 lines; Payasito / E. Guzman: peak 2,627 and 55 lines |
| Search | Title/artist lookup reached the intended imported song; one timed query including database/write-boundary overhead took 232 ms |
| Java heap | 31,710,240 used bytes at one observation; this is not a peak or native/PSS measurement |
| Activity restart | Full catalog reloaded paused in 2,907 ms |
| Process launch | A subsequent cold process launch succeeded; the first recorded Activity display took 7,794 ms, not a separately timed catalog-ready measurement |

The query sample is above the initial 150 ms goal and is not a p95 result. Physical-device and broader performance work remains open. Native output proves nonzero synthesis for three examples; it does not establish every song's audible quality or soundfont coverage.

Evidence: `artifacts/phase9-full-collection-final.txt`, `collection-validation-0.9.json`, `phase9-cold-launch.txt`, `phase9-delivery-launch.txt` and `collection-delivery.xml`. The [final library screenshot](../artifacts/collection-delivery-0.9.png) was checked visually. Full import checks ran before the final count-label-only cleanup; the delivered APK was subsequently installed over that library and its count checked again.

## Regression qualification

The latest complete 51-test regression run finished **50 passed, one failed**: `LibrarySearchFlowTest` timed out waiting for recorded-demo playback before exercising search. An isolated rerun **passed** in 16.773 seconds. This intermittent lifecycle/playback result remains a P0 hardening concern; a clean single-run 51/51 result is not claimed for this build.

Earlier attempts exposed snackbar-covered clicks in legacy UI fixtures; those now dismiss messages before subsequent picker/queue actions. The HTTP test helper previously read until socket close and could report a reset after a complete early-rejection response; it now reads the declared fixed-length body. These diagnostics are retained rather than described as passing runs. A first full-catalog attempt correctly rejected the five control-character filenames before publication; the safe-name package above resolves that packaging issue.

Evidence: `artifacts/phase9-regression-passed.txt` (despite its historical filename, this contains the 50/51 run), `phase9-search-recheck.txt`, `phase9-ui-recheck.txt`, `phase9-resume-logcat.txt` and `phase9-full-collection.txt` (the rejected original-name package). Browser code/protocol were unchanged, and Chromium checks were not rerun in this slice.

## Collection artifact

User-ready import: [SingAlong-47904-songs.zip](../artifacts/SingAlong-47904-songs.zip).

- 47,904 MIDI entries, 505,014,942 compressed bytes (about 505 MB).
- 2,157,884,856 declared unpacked bytes; Android retains the compressed archive rather than extracting it.
- SHA-256: `a1ce6404bb3cfc7d614691766af4991f4fd35698ea6f58caf832a3e1884a3c6f`.
- All headers are type 1 with PPQ timing.
- Preparation checked the original 57 archive hashes and streamed every source entry through Python ZIP CRC verification. Five source filenames contained a repeatedly misdecoded `fi` ligature with a C1 control character; the package repairs those names while preserving all MIDI payloads. All 47,904 entry CRCs and lengths match the original package after the explicit five-name mapping, and all paths pass the Android importer checks. Evidence: `artifacts/phase9-normalized-package.txt`, `phase9-package-verification.json`, `SingAlong-47904-songs.json`, and the earlier [download receipts](research/kara-okay-download-verification.md). The original-name package is retained as `SingAlong-47904-songs-raw-names.zip` for evidence.

## Parser audit and known exceptions

`tools/CatalogMidiAudit.java` ran every entry of the original-name package through the app's compiled shared `MidiParser`, one at a time. **47,894 passed with embedded lyrics**, maximum accepted event count 87,274; audit duration 109.994 seconds. The normalized package preserves the MIDI content. This validates parser compatibility, not audible rendering of every song.

Ten entries remain indexed but cannot currently play through that parser:

| Code / song | Existing parser rejection |
|---|---|
| 56544 — Habang Ikaw Ay Narito | Duration exceeds one hour |
| 52361 — Ride | Duration exceeds one hour |
| 59406 — Up out on My Face | Duration exceeds one hour |
| 26687 — The Farmer in the Dell | Duration exceeds one hour |
| 41191 — Cerca De Ti | Variable-length value exceeds four bytes |
| 62142 — I Am a Rock | Variable-length value exceeds four bytes |
| 17510 — Rebozo De Santa Maria (Aires Del Mayab) | Variable-length value exceeds four bytes |
| 31709 — La Promesa Del Amor | Variable-length value exceeds four bytes |
| 71185 — Hace Un Ano | Variable-length value exceeds four bytes |
| 19651 — Wishing on a Star | Event-count limit exceeded |

Full entry names and errors are in `artifacts/phase9-midi-audit.json`; progress is in `phase9-midi-audit.txt`. No source music was repaired or omitted. These ten require a separate compatibility decision or replacement files.

## Use on a phone

1. Install/update to the Android 0.9 APK while keeping existing app data.
2. Transfer `SingAlong-47904-songs.zip` to the phone's Downloads folder.
3. In Library, scroll to **Bring your song collection** → **Import song collection (ZIP)** and choose the file.
4. Wait for the added-song count. Search by title/artist and play offline. The private copy occupies about 505 MB; import temporarily also needs the chosen source and staging copy.

Existing favorites/history/settings are retained. Playback stops and the Wi-Fi room closes during installation. Cancellation is available before commit; reimporting skips entries already present. The basic bundled tone can play notes but remains a sound-check bank; sound quality with representative full banks still needs physical validation.

## Reproduction

```powershell
python tools/prepare-song-collection.py artifacts/kara-okay-song-packs artifacts/SingAlong-47904-songs.zip
.\gradlew.bat --no-daemon '-Dorg.gradle.jvmargs=-Xmx1024m -XX:ActiveProcessorCount=2 -Dfile.encoding=UTF-8' :core:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
adb -s emulator-5556 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5556 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5556 shell am instrument -w -r -e notClass com.singalong.app.RoomBrowserFixture,com.singalong.app.FullSongCollectionFixture com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

The preparation tool refuses to overwrite an existing output; choose a new output path for another run. To install/validate the complete collection in the emulator, explicitly opt into the fixture that leaves the user's imported library installed:

```powershell
adb -s emulator-5556 push artifacts/SingAlong-47904-songs.zip /sdcard/Android/data/com.singalong.app/files/SingAlong-47904-songs.zip
adb -s emulator-5556 shell am instrument -w -r -e class com.singalong.app.FullSongCollectionFixture -e fullCollection true com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

Physical-phone/provider testing, broad audible soundfont compatibility, peak memory across long sessions and cold-process startup measurements remain open. Complete-library portable backup still exceeds the existing 10,000-song/512 MB contract. Automatic catalog updates, a network landing-page downloader, collection removal and stable-code search remain future slices.
