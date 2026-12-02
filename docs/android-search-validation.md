# Android 0.7 paged library search validation

Date: 4 November 2026. Platform: isolated SingAlong Android 10/API 29 x86_64 emulator on Windows. See the [search decision](decisions/0007-paged-library-search.md), [roadmap](roadmap.md), and [developer guide](developer-guide.md).

## Artifact and results

Debug APK: `artifacts/SingAlong-0.7.0-debug.apk`, version code 7, version 0.7.0. SHA-256:

```text
5fa77a7161eb7eb79c34c37e453c8c5f639fc90e332ed108cb4afea9477601d0
```

- Shared JVM tests: **22 passed**, no failures/errors/skips.
- Complete Android regression suite: **37 passed** in 156.392 seconds, no failures. The opt-in browser host fixture passed separately.
- Real Chromium browser integration: **7 checks passed**, two isolated browser contexts, no JavaScript page errors.
- ARM64/x86_64 native builds, Android APK and instrumentation APK builds pass. `zipalign -c -P 16 4` passes.
- Android lint: **0 errors/fatal issues, 14 warnings**, consisting of existing dependency-update notices and KTX suggestions.
- A synthetic **50,000-song database** ran 15 measured queries: **p95 61 ms, maximum 61 ms**. Queries cover empty browse, a late title match, no matches, words split across title/artist, and favorites. Each query opens the existing storage boundary and returns at most 50 metadata items. These are short emulator samples, not physical-device or long-session guarantees.

## Verified behavior

| Area | Evidence |
|---|---|
| Matching | Unicode lowercase across title/artist; all query words must match; favorites; literal `%`, `_`, backslash and quote characters; SQL-looking input stays data |
| Pagination | 123 ordered songs split into 50/50/23 with no duplicate/omitted IDs; final page has no next offset; results contain metadata/lyric flags rather than lyric bodies/media paths |
| Catalog changes | A changed song/favorite invalidates old pages; queue-only commits retain valid search revisions; stale HTTP page returns 409 and browser restarts |
| Migration | Genuine schema-1, schema-2 and schema-3 DDL upgrades to schema 4; Unicode fields backfill; IDs/order, favorite, selected song, history, singers, receipts and existing state revision survive; integrity/foreign-key checks pass |
| Native UI | Search and Load more reach 100 results; rapid query replacement cannot restore old results; favorites and query survive rotation; no-results UI appears; playback remains active |
| HTTP | Pairing still required; first and subsequent pages use the database; invalid/missing page metadata returns 400; responses omit private URI and lyrics |
| Browser | Unicode search reaches all 123 results, a song on the last page is reserved with durable acknowledgement, catalog changes restart paging, an intentionally delayed response cannot overwrite a newer query, and failed search retries without re-pairing |
| Regression | Existing document import, MIDI/lyrics/controls, SQLite, history, portable backup/restore, reservation receipts, queue editing, authentication and lifecycle checks pass |

The browser viewport was 390 pixels wide; horizontal overflow was absent. The generated [mobile search screenshot](../artifacts/search-remote-0.7.png) was inspected. The fixture restores its pre-test library after completion.

## Reproduction

Build with JDK 17 and the pinned SDK/NDK/CMake tools. On a memory-constrained host, finish the build before starting the emulator:

```powershell
.\gradlew.bat --no-daemon '-Dorg.gradle.jvmargs=-Xmx1024m -XX:ActiveProcessorCount=2 -Dfile.encoding=UTF-8' :core:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
powershell -ExecutionPolicy Bypass -File tools/run-android.ps1 -Headless
adb -s emulator-5556 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5556 shell am instrument -w -r -e notClass com.singalong.app.RoomBrowserFixture com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

For only the new storage/native checks, select `com.singalong.app.LibrarySearchTest,com.singalong.app.LibrarySearchFlowTest`. Storage fixtures own separate temporary databases; the native UI fixture saves/restores the test app's existing library. No application-data reset was used for the successful regression run.

For browser checks, use the existing Playwright Core/Chromium test installation described in [Wi-Fi validation](android-wifi-validation.md). Start this opt-in fixture in one process and run the Node script in another:

```powershell
adb -s emulator-5556 forward tcp:18080 tcp:18080
adb -s emulator-5556 shell am instrument -w -r -e class com.singalong.app.RoomBrowserFixture -e browserFixture true -e searchFixture true com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
node tools/test-room-browser.cjs --search
adb -s emulator-5556 forward --remove tcp:18080
```

The browser fixture adds 123 synthetic metadata rows using the original demo media, hosts only loopback, and restores the original library afterward. The runner signals it to finish; there is also a four-minute deadline.

Evidence: `artifacts/phase7-build.txt`, `phase7-test-build.txt`, `phase7-device-tests.txt`, `phase7-metrics.txt`, `phase7-browser-tests.json`, `phase7-browser-output.txt`, `phase7-browser-fixture.txt`, and `search-remote-0.7.png`. The metrics file also contains a prior-run measurement; the 50,000-row line belongs to this run. Its 2,000-song persistence regression measured 3,646 ms for save/reload and 24 ms for one favorite update.

## Remaining gates

The initial 150 ms query target was met in these emulator samples. Physical-phone search/startup/memory/audio measurements remain open. Substring search scans candidate fields; this is not FTS. Playback/actions/backups still retain or traverse a full `Library` snapshot, and portable backups remain limited to 10,000 songs and existing byte budgets. SQL paging alone does not establish fully lazy startup or cheap large-catalog saves.

The new migration tests use real old schemas, not a complete 0.6-to-0.7 installed-APK data-preservation fixture. A recorded old-APK upgrade remains an alpha release gate. Real phone/router Wi-Fi, audible audio quality, broad SF2 compatibility, two-hour contention tests, managed-file cleanup and release signing remain outside this slice.

Playlists/song codes, folder rescan, lyric styles/count-in, phone lyrics, video/backdrops, recording, scoring, controller/upload roles, TV/PiP/camera and catalog/desktop delivery are prioritized in the roadmap and have developer contracts; they are not claimed implemented by Android 0.7.
