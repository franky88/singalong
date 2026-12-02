# Android 0.8 managed-storage cleanup validation

Date: 4 November 2026. Platform: isolated SingAlong Android 10/API 29 x86_64 emulator on Windows. See [ADR 0008](decisions/0008-managed-storage-cleanup.md), the [roadmap](roadmap.md) and [developer guide](developer-guide.md).

## Artifact and build

Debug APK: [SingAlong-0.8.0-debug.apk](../artifacts/SingAlong-0.8.0-debug.apk), version code 8, version 0.8.0. SHA-256:

```text
b0941014cc9105a0a962cca2cead6dbcbb90f79d937936dfb1cdadfdde68b534
```

- Shared JVM tests: **22 passed**, no failures/errors/skips.
- Complete Android regression suite: **45 passed** in 164.588 seconds, no failures.
- Focused cleanup/shutdown instrumentation: **8 passed** in 20.236 seconds.
- Android app/test APK and ARM64/x86_64 native builds pass. `zipalign -c -P 16 4` passes on the delivered APK.
- Android lint: **0 errors/fatal issues, 14 existing warnings**.
- SQLite schema 4, portable backup format 2 and the Wi-Fi protocol are unchanged.

## Cleanup behavior checked

| Area | Evidence |
|---|---|
| Review and confirmation | Review is read-only; native UI cancel preserves both candidate files; explicit confirmation reports removal |
| Ownership | Only recognized UUID-restored media and UUID soundfonts are eligible; original media/fonts, cache/staged restore, generated basic bank, unknown names and sidecars remain |
| References | Committed and unsaved library references protect song/font files; a newer unreadable database stops cleanup before any deletion |
| Revalidation | New references, changed bytes/mtime, replacement inode with matching size/mtime, disappeared files and files created after review are retained/skipped |
| Active work | Shared/idempotent file leases and publication-directory leases protect assets; an actual backup export pins sources; pending restore cache is outside collection |
| Links and directories | Symlink files and linked managed roots are never followed; pruning removes only empty recognized directories, preserving unknown contents and owning roots |
| Native flow | Selected SF2 and changed/new media survive confirmation; only the fixture's unused bank is deleted; MIDI continues advancing |
| Shutdown | 30 rapid native create/start/pause/close cycles, stale-handle rejection and natural completion pass |

The native UI fixture pins all pre-existing orphan copies, snapshots/restores the library and deletes only files it owns. The [review screenshot](../artifacts/cleanup-review-0.8.png) is captured after the confirmation dialog appears.

Android denied hard-link fixture creation with `EACCES`. The test still exercised symbolic links and linked roots, and the collector explicitly requires `st_nlink == 1`; the multiply-linked-file branch was **not runtime exercised** on this host. This is a capability limit, not a claim of hard-link coverage.

## Regression findings

Initial full-suite attempts exposed shared fixture state: constant imported names/reservation request IDs persisted across runs, and a snackbar could cover the export button. Older UI tests now seed fresh demo state inside a rule, protect original assets and restore the pre-test library afterward. Reservation request IDs are unique per test while retries preserve their request ID. The backup fixture dismisses its message before opening the picker. No application-data reset is required.

A subsequent run crashed on the AudioTrack thread after MIDI teardown. Symbolized frames matched Oboe's detached stop-thread proxy, shortly after stop/close. Pinned [Oboe 1.9.3 source](https://raw.githubusercontent.com/google/oboe/1.9.3/src/aaudio/AudioStreamAAudio.cpp) shows that callback `Stop` on Android R and earlier can launch a detached thread holding a raw stream pointer. This is evidence for a shutdown lifetime race, not proof of every possible native failure cause. Our callback now returns `Continue` with silence when inactive; pause/end control paths request stop, and worker destruction waits for stop before close. The focused stress test passes with this change.

## Reproduction and evidence

Use JDK 17 and the pinned SDK/NDK/CMake tools. Run:

```powershell
.\gradlew.bat --no-daemon '-Dorg.gradle.jvmargs=-Xmx1024m -XX:ActiveProcessorCount=2 -Dfile.encoding=UTF-8' :core:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
powershell -ExecutionPolicy Bypass -File tools/run-android.ps1 -Headless
adb -s emulator-5556 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5556 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5556 shell am instrument -w -r -e notClass com.singalong.app.RoomBrowserFixture com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
zipalign -c -P 16 4 artifacts/SingAlong-0.8.0-debug.apk
```

For the eight focused tests, select `com.singalong.app.ManagedStorageTest,com.singalong.app.StorageCleanupFlowTest,com.singalong.app.MidiShutdownTest` with instrumentation `-e class`.

Final evidence: `artifacts/phase8-shutdown-build.txt`, `phase8-focused-final.txt`, `phase8-device-final.txt`, `phase8-artifact-checks.txt` and `cleanup-review-0.8.png`. The confirmation dialog was visually inspected: counts, estimated space, protection explanation, cancel and removal actions are visible without clipping. Existing document import, MIDI/lyrics/controls, SQLite/search, history, portable backup/restore, reservation receipts, queue editing, authentication and lifecycle tests all pass in the complete run.

Diagnostic attempts are retained in `phase8-device-initial.txt`, `phase8-device-tests.txt`, `phase8-crash-log.txt` and `phase8-crash-process.txt`; those contain failures and are not passing-release evidence.

## Remaining gates

Physical-device storage/audio/SF2 and Wi-Fi/router validation, large-directory contention measurements, disk-full/failure injection and two-hour mixed sessions remain open. There is no automatic/background collector. Deletion is per-file and cannot be rolled back; interruption requires a fresh review. The SQLite write boundary can delay saves/search during maintenance and needs physical measurement.

Full-library startup/memory profiling, broader coordinator/end-event hardening and Android alpha signing/installed-APK upgrade checks remain ahead. The browser assets/protocol were unchanged in this slice; Chromium automation was not rerun, so its seven-check 0.7 result remains historical evidence.
