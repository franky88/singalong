# Android 0.3 lyrics and controls validation

Build date: 4 November 2026. Package `com.singalong.app`, version 0.3.0 (3).

## Build and shared checks

- Debug app and instrumentation APKs build for ARM64/x86_64.
- 16 shared tests pass: 5 LRC, 7 MIDI parser/tempo-map checks and 4 embedded-lyric normalization checks.
- Parser integration verifies lyric and note cues on the same merged tempo map across a tempo change.
- Embedded text checks cover KAR headers/syllables, duplicate-track preference, UTF-8 Chinese, Windows-1252, simultaneous lines, offset direction and LRC override priority.
- Lint: zero errors and twelve dependency-update warnings.
- All inspected ARM64 ELF LOAD segments have 16 KB alignment; `zipalign -c -P 16 4` passes.

APK: `artifacts/SingAlong-0.3.0-debug.apk`.

SHA-256: `3200a8ba28fb68c69135417424e31a829fdd3209d02293edfc1342ed7dabe630`.

## Emulator checks

All **8 emulator tests pass**, zero failures, in 56.339 seconds. Output: `artifacts/phase3-device-tests.txt`.

| Check | Result |
|---|---|
| Native pitch/tempo | A +12 shift approximately doubles the measured tone frequency; 50% and 150% tempo retain the original pitch |
| Source clock | Two output seconds advance 1,000 / 2,000 / 3,000 source ms at 50 / 100 / 150% |
| Drums | Channel 10 retains the same PCM zero-crossing estimate under a +12 shift |
| Live controls | Stage buttons update key/tempo during playback; live 150% and 50% clock rates fall within test tolerances |
| Lyric timing | Paused seek to 4,025 ms selects the preceding or following line under +50 / −50 ms offsets |
| Pause/persistence | Tempo/key changes while paused keep the clock frozen; per-song settings save and survive activity recreation |
| Queue | Completion after a tempo change advances MIDI to recorded audio once, preserving the next reservation |
| Import | Real KAR and SF2 pickers, embedded spans, persisted read grant, and saved private soundfont copy pass |
| Migration | Schemas 1/2 preserve favorites, queue, selection and LRC overrides; schema 3 round-trips new settings and lyric spans |
| Regression | Existing recorded audio/LRC import, rotation, background pause, native seeking and natural completion pass |

Native probe output: `artifacts/phase3-midi-metrics.txt`. Approximate zero-crossing frequency is 265 Hz normally, 520 Hz at +12 semitones, and 265 Hz at 150% tempo; drum estimates are 265 Hz with both shifts. The short window is a coarse pitch check. Offline PCM peak is 0.124017 and RMS 0.083797. Live output negotiates 44,100 Hz, a 1,322-frame buffer, and zero observed xruns in the short check.

Visual previews were captured from the actual emulator and inspected: `artifacts/embedded-lyrics-0.3.png` shows sung/upcoming syllables, and `artifacts/midi-controls-0.3.png` shows key, tempo, offset and embedded-source controls. A manual process-stop/relaunch restored +2 semitones, 85% tempo and +200 ms offset, paused at the start. The UI evidence is in `artifacts/phase3-restored-controls.txt`. Demo controls were reset afterward.

## Repeat

Use the [0.2 validation commands](android-midi-validation.md#repeat), with the current source-built app and instrumentation APKs. On an 8 GB Windows host, build with the emulator closed:

```powershell
.\gradlew.bat --no-daemon '-Dorg.gradle.jvmargs=-Xmx1024m -XX:ActiveProcessorCount=2 -Dfile.encoding=UTF-8' :core:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
powershell -NoProfile -ExecutionPolicy Bypass -File tools/run-android.ps1 -Headless
```

## Limits

The headless Android 10/API 29 x86_64 emulator uses muted host output. Tests check actual synthesized PCM, native callbacks, clocks, picker flows, UI and persistence. They do not establish audible quality or physical latency. Physical ARM64 playback, representative third-party soundfonts, legacy code pages beyond Windows-1252, proprietary karaoke extensions, long-session dropout tests and 16 KB runtime hardware remain open. See the [0.3 decision](decisions/0003-embedded-lyrics-and-midi-controls.md) for timing and seek semantics. SQLite is the next software phase.
