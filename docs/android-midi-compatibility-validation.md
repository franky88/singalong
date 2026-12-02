# Android 0.10 MIDI compatibility validation

5 November 2026. Windows host; Android 10/API 29 x86_64 project emulator. See [ADR 0010](decisions/0010-bounded-midi-compatibility.md), [current status](STATUS.md), and the original [0.9 collection evidence](android-song-collection-validation.md).

## Artifact and checks

[SingAlong-0.10.0-debug.apk](../artifacts/SingAlong-0.10.0-debug.apk), version code 10, version 0.10.0. SHA-256:

```text
ebfed0cb4f57e82aa074bf1f0a49b8f4e82bba9f02ce71e22757545707334107
```

| Check | Result |
|---|---|
| Shared tests | 30 passed, including eight new generated compatibility tests |
| Focused Android compatibility tests | 2 passed in 102.724 seconds |
| Complete Android regression suite | **53/53 passed** in one run, 618.641 seconds |
| Installed-catalog native fixture | 1 passed in 46.908 seconds; eight sources produce nonzero PCM and complete after end seek; two expected source refusals confirmed |
| Android build | ARM64/x86_64 app and test APK builds pass |
| Lint | 0 errors/fatal issues, 12 warnings |
| APK alignment | 16 KB native ZIP alignment passes |
| Stage notice | Screenshot inspected; text fits the phone layout and remains readable |

Evidence: `artifacts/phase10-build.txt`, `phase10-core-tests.txt`, `phase10-compatibility-tests.txt`, `phase10-regression.txt`, `phase10-artifact-checks.txt`, and [stage screenshot](../artifacts/midi-compatibility-0.10.png). The APK was installed over the existing full-catalog 0.9 application without clearing its data. The previously intermittent search/playback test passes in this complete run; its cause has not been separately diagnosed, so a passing run alone is not a stability fix.

## Complete shared-parser audit

The final audit uses the delivered shared parser and final `tools/CatalogMidiAudit.java`, reading one bounded source at a time. It checks every entry of the unchanged `SingAlong-47904-songs.zip`.

| Measure | Result |
|---|---|
| Total entries | 47,904 |
| Accepted with at least some embedded lyrics | **47,902** (previously 47,894) |
| Accepted with incomplete-lyric notice | 5 |
| Accepted with ignored trailing-note-off notice | 2 |
| Largest accepted channel timeline | 136,492 events, Wishing on a Star |
| Remaining refusals | 2, both exceeding the supported one-hour duration |
| Audit duration | 253.228 seconds; not a physical-device performance benchmark |

The auditor intentionally returns exit code 1 while any source remains rejected. The two failures are retained in the report and are not described as a completely passing catalog. Comparing the complete old/new failure sets finds eight resolved sources and no new parser refusals (`artifacts/phase10-audit-comparison.json`). Evidence: `artifacts/phase10-final-midi-audit.json` and `phase10-final-midi-audit.txt`. An earlier audit also wrote per-song event/lyric fingerprints; these are an initial snapshot, not a comparison with a pre-change baseline. The collection's SHA-256 remains `a1ce6404bb3cfc7d614691766af4991f4fd35698ea6f58caf832a3e1884a3c6f`.

| Code / source | Android 0.10 treatment |
|---|---|
| 56544 — Habang Ikaw Ay Narito | Omit out-of-range final note-off for an unused key; preserve 8,055 other channel events |
| 26687 — The Farmer in the Dell | Same bounded no-op recovery; preserve 2,441 other channel events |
| 41191 — Cerca De Ti | Preserve music and valid lyric prefix; skip verified malformed lyric-only suffix |
| 62142 — I Am a Rock | Same lyric-only recovery |
| 17510 — Rebozo De Santa Maria (Aires Del Mayab) | Same lyric-only recovery |
| 31709 — La Promesa Del Amor | Same lyric-only recovery, including the second malformed lyric delta |
| 71185 — Hace Un Ano | Same lyric-only recovery |
| 19651 — Wishing on a Star | Accept its 136,492 channel events under the explicit 150,000-event budget |
| 52361 — Ride | Still rejected: actual late percussion-note pair exceeds one hour; needs corrected source |
| 59406 — Up out on My Face | Still rejected for the same reason; needs corrected source |

Parser acceptance is not proof of audible quality, complete lyrics or correct authoring in every source. Five recovered lyric sources are explicitly incomplete; a replacement LRC can provide lyrics without changing the MIDI file. The two remaining sources are kept indexed with all user state intact.

## Recovery boundaries

Generated fixtures verify exact preservation of channel messages, timing, other tracks and earlier lyric cues. Recovery refuses channel/tempo/SysEx events after a broken delta, padded or oversized VLQs, malformed metadata lengths, missing EOT, bytes after EOT and lyric budgets exceeded within or across tracks. A late real note, controller, previously used key, nonzero EOT delta or declared long silence still fails the duration gate. Valid rests and note-offs remain unchanged.

Shared tests accept exactly 150,000 timeline events and reject the next event; both shared/native checks enforce the 512-event/10 ms boundary. Android tests create and seek the maximum native timeline, reject 150,001 events and 513 simultaneous events, and accept 512. The stage test checks nonzero PCM, persistent notice text, pause/rotation, notice clearing on recorded-audio playback, and unchanged generated source bytes. These tests use original generated music/text, not bundled catalog songs.

## Real catalog playback

The separately opted-in installed-catalog fixture passes for all ten previous exceptions. It reads the eight newly supported sources from their original private collection, verifies that parsing leaves their byte arrays unchanged, prepares their complete native timelines, seeks to the first note and observes nonzero output. It then seeks near the song end and verifies natural native completion. Both remaining duration refusals are asserted explicitly. This is not an uninterrupted full-length listening test of eight songs or a two-hour session stress test.

Evidence: `artifacts/phase10-catalog-native.txt` and `catalog-compatibility-0.10.json`, with per-song event counts, duration, lyric-line counts, notices and PCM peaks. The test uses the bundled original basic SF2, so it does not qualify a full General MIDI bank. No catalog rows or source files are replaced by the fixture.

## Reproduction

```powershell
.\gradlew.bat --offline --no-daemon '-Dorg.gradle.jvmargs=-Xmx1024m -XX:ActiveProcessorCount=2 -Dfile.encoding=UTF-8' :core:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
adb -s emulator-5556 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5556 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5556 shell am instrument -w -r -e notClass com.singalong.app.RoomBrowserFixture,com.singalong.app.FullSongCollectionFixture,com.singalong.app.CatalogMidiCompatibilityFixture com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

With the 47,904-song collection already installed, explicitly run the read-only source-compatibility fixture:

```powershell
adb -s emulator-5556 shell am instrument -w -r -e class com.singalong.app.CatalogMidiCompatibilityFixture -e catalogCompatibility true com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

The fixture exercises native playback, seek and completion for the eight supported sources, checks both remaining refusals and leaves library contents unchanged. It does not reinstall/import the collection. Browser assets/protocol are unchanged; historical browser checks were not rerun for this slice.

## Remaining gates

Corrected MIDI sources for Ride and Up out on My Face, complete lyrics for the five damaged-lyric sources, broad SF2/audible compatibility, physical-device latency/memory/storage/Wi-Fi, full-catalog cold startup and snapshot costs, coordinator/intermittent-playback diagnosis, disk-full recovery, two-hour mixed sessions, and Android alpha release signing remain open. Source ZIPs/identities, SQLite schema 4, backup format 2 and browser permissions are unchanged. Full-catalog portable backup still exceeds the existing 10,000-song/512 MB limits.
