# Android 0.5 history and portable backup validation

Build date: 4 November 2026. Package `com.singalong.app`, version 0.5.0 (5).

## Build

Android app and instrumentation APKs build for ARM64/x86_64. All 19 shared tests pass, including session identity, pause/resume continuity, exactly-once finish, restart normalization and record/reference validation. Lint has zero errors and thirteen warnings (dependency updates and optional KTX suggestions). APK `zipalign -c -P 16 4` passes. Native audio code is unchanged.

APK: `artifacts/SingAlong-0.5.0-debug.apk`.

SHA-256: `4008cf6454e1c96622d5ce7c5f3dc13d3d9b89d88b1a5f3811d85b5917401042`.

## Device validation

An actual 0.4-to-0.5 upgrade preserves every row of the five previous tables and adds history with SQLite schema 2. A started demo session persists as unfinished after a force-stop; relaunch keeps its session ID, marks it Interrupted, and restores playback paused. Evidence is in `artifacts/phase5-upgrade-recovery.json` and the `phase5-*-upgrade.db` / session snapshots. The repeatable verifier is `tools/verify_android_history_upgrade.py`.

All **23 emulator tests pass**, zero failures, in **70.644 seconds**, alongside the 19 shared tests. The final complete suite ran against the packaged APK. Output: `artifacts/phase5-device-tests.txt`.

| Check | Result |
|---|---|
| Portable picker flow | CreateDocument export and OpenDocument restore pass, including review/cancel and confirmed replacement |
| Independent media | Delete original imported WAV, original SF2 provider file and the previously copied private font, then restore and play actual recorded audio and native MIDI successfully |
| Complete round trip | Song fields, IDs, order, favorites, LRC, embedded spans, controls, queue, soundfont, history and media bytes match; restored media can be exported again |
| Input validation | Reject altered media, wrong/future versions, unsafe paths, missing references, oversize descriptors, deeply nested metadata and invalid ZIP data before commit |
| Cancellation/rollback | Discard staged review, cancel preparation, or inject a failing database commit; the prior library and published-file set remain unchanged |
| History | Pause/resume, rotation and seek retain one session; natural completion records once; replay/skip/stop and clearing finished records pass |
| Regression | Existing audio/LRC/KAR/SF2 imports and grants, native PCM, live key/tempo/offsets, pause/seek, queue completion, migrations, corruption protection and the 2,000-song storage fixture pass |

Earlier harness issues were corrected before the final pass: explicit Unit return types for JUnit discovery, and scrolling/dismissing transient snackbars before older picker tests tap library controls. The two picker tests also pass together against an already populated library (`artifacts/phase5-picker-tests.txt`).

Actual-emulator previews are `artifacts/history-0.5.png` and `artifacts/backup-controls-0.5.png`; both layouts were visually inspected after the successful final suite. Measurements are in `artifacts/phase5-metrics.txt`: 2,000-song save/reload 2,013 ms, single favorite save 17 ms, native output 44,100 Hz / 1,322-frame buffer, and zero observed xruns during the short check. Offline PCM remains finite and nonzero (peak 0.124017, RMS 0.083797).

## Repeat and scope

Build with the emulator closed on the 8 GB development host:

```powershell
.\gradlew.bat --no-daemon '-Dorg.gradle.jvmargs=-Xmx1024m -XX:ActiveProcessorCount=2 -Dfile.encoding=UTF-8' :core:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
```

For the actual upgrade, boot the project emulator with 0.4 still installed and its SQLite library intact, then run `python tools/verify_android_history_upgrade.py`. It preserves before/after snapshots, checks all old tables, starts the recorded demo, force-stops the process, and checks interrupted-session recovery and paused restart. It does not clear app data.

Run instrumentation on the isolated English-language Android 10/API 29 x86_64 emulator using the [SQLite validation commands](android-sqlite-validation.md). Reset only the app's test data after preserving upgrade evidence. The backup UI test creates/deletes its own Downloads fixtures, exports through CreateDocument, restores through OpenDocument, and removes the original imported audio and font before checking restored playback.

## Limits

Portable backups include media and the bank as requested, with a 512 MB total file-payload cap, 256 MB per audio file, 10,000 songs and 1,000 history entries. Recorded formats still depend on device codecs. The user must have enough temporary space for the archive and extracted files. Missing source files make export fail rather than produce an incomplete portable backup.

Restore replaces the library after review. It does not merge catalogs or repair an already unreadable database. Failed/cancelled provider writes can leave an incomplete destination document. Old managed media is retained after replacement; garbage collection remains future work. Pending uncommitted database writes and physical power/disk failure remain outside these emulator checks.

The headless emulator checks actual PCM/callbacks with muted host sound. Physical audio quality/latency, phone storage providers, representative large banks, long sessions and the 50,000-row search target remain open. See the [history and backup decision](decisions/0005-history-and-portable-backups.md).
