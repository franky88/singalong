# Android 0.4 SQLite validation

Build date: 4 November 2026. Package `com.singalong.app`, version 0.4.0 (4).

## Build

Debug app and instrumentation APKs build successfully for ARM64/x86_64. Shared tests remain at 16 passing checks. Lint reports zero errors and twelve dependency-update warnings. APK `zipalign -c -P 16 4` passes; native audio code is unchanged from 0.3.

APK: `artifacts/SingAlong-0.4.0-debug.apk`.

SHA-256: `1b6b2395ef53d8269abbccdf196612f60247c101a50cf559165b431326212f94`.

## In-place upgrade

Installed 0.4 over the actual 0.3 debug app on the project Android 10/API 29 x86_64 emulator, without clearing its library. The old app had two demo songs, an audio favorite, two reservations of that song with distinct IDs, and MIDI settings +3 semitones, 110% tempo and +250 ms offset.

The verifier compares every stored song field, embedded line/span, source URI, queue ID/order, selection and soundfont field against the pre-upgrade JSON. All match. The source JSON is byte-for-byte unchanged, SQLite integrity is `ok`, and foreign-key violations are zero. The database is exported after stopping the app, then the app is relaunched.

Evidence:

- `artifacts/phase4-upgrade-verification.json`
- `artifacts/phase4-legacy-upgrade.json`
- `artifacts/phase4-upgraded-library.db`

The repeatable verifier is `tools/verify_android_sqlite_upgrade.py`. It requires an isolated emulator with a populated schema-3 library from 0.3, a newly built 0.4 APK, and the Android SDK. It stops/restarts the app and saves test-library evidence under `artifacts/`; it does not clear app data. The startup wait uses the loaded library UI rather than a fixed delay.

## Device suite

All **16 emulator tests pass**, zero failures, in 60.653 seconds. Output: `artifacts/phase4-device-tests.txt`.

| Check | Result |
|---|---|
| JSON migration | Schemas 1/2/3 migrate, including stable IDs, favorites, duplicate reservations, order, selection, custom font path, LRC overrides, embedded metadata/spans, encoding and per-song controls |
| Failed migration | Injected failure after row inserts rolls back all imported tables and the marker; the same source retries successfully |
| Failed save | Injected failure before state update rolls back songs, queue, soundfont and selection; the same repository retries successfully |
| Source protection | Malformed/future JSON remains unchanged; committed AtomicFile backup is used without modifying the base, backup or pending file |
| Database protection | Damaged bytes and newer database versions are preserved; no silent reset or fallback to stale JSON |
| Data integrity | Foreign keys reject missing-song references, lyric children cascade on removal, order survives changes, and an external repository revision invalidates a stale cache |
| Larger fixture | 2,000 songs with lines/spans save and reload exactly, preserving a repeated queue entry |
| Incremental writes | Changing one favorite updates exactly one song and does not delete/rewrite lyric rows |
| Playback regressions | Audio/LRC/KAR/SF2 pickers, file grants, native PCM, live key/tempo, offsets, pause/seek, rotation, background pause and queue completion all pass |

The measured 2,000-song save plus reopen/read took 3,122 ms on this emulator. A single favorite save took 30 ms. Integrity check is `ok` and foreign-key violations are zero. Native output remains 44,100 Hz with a 1,322-frame buffer and zero observed xruns during the short check. Measurements are in `artifacts/phase4-metrics.txt`.

The storage tests use isolated database/source names and leave the running app's library untouched. The full regression suite runs after resetting only this app's data on the dedicated test emulator, after preserving the in-place upgrade evidence.

A final force-stop/relaunch restored the post-test SQLite library with four songs and the selected recorded demo paused (`Ready when you are`, with a Play control). There was no legacy JSON file in that fresh-test installation. UI evidence: `artifacts/phase4-restart-ui.json`. Test data was reset to the clean bundled demos after verification.

## Limits

Fault tests simulate rejected SQLite operations, not physical power failure. The serialized writer is asynchronous; commands still waiting in memory at process death are outside the committed recovery boundary. Retained JSON is a migration source rather than a live backup. A damaged database is preserved; user-facing recovery/export remains future work.

The 2,000-song storage fixture is not evidence for the 50,000-row search or two-hour-session targets. The app still loads/searches its library in memory. Physical phone audio, large soundfonts and long-session behavior remain open hardware gates. See the [SQLite decision](decisions/0004-android-sqlite-library.md).
