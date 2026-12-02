# Android 0.2 MIDI/SF2 validation

Validated 4 November 2026. Package `com.singalong.app`, version 0.2.0 (2).

## Results

| Check | Result |
|---|---|
| Native compilation | ARM64 and x86_64 built with NDK 27.2.12479018 and CMake 3.22.1 |
| Shared parser tests | 11 passed: 5 LRC and 6 MIDI timing/format checks |
| Emulator suite | 5 passed, 0 failures, 32.935 seconds |
| Native SF2/PCM | Bundled SF2 validated and loaded; actual rendered PCM is finite, bounded, and nonzero |
| MIDI transport | Output callbacks, clock progress, pause/freeze, paused seek, resume, background pause, and MIDI-to-recorded queue advancement passed |
| Import/persistence | Real SF2 and MIDI document pickers, MIDI read grant, saved private SF2 copy, and retained selection passed |
| Upgrade | Version-1 library preserved favorites, reservations, current song, and stable IDs in schema 2 |
| Recorded audio | Existing audio/LRC import, seek/pause, queue, rotation, and restart-related persistence checks pass |
| Lint | 0 errors; 12 dependency-update warnings |
| Native alignment | All inspected ARM64 ELF LOAD segments use 16 KB alignment; APK `zipalign -c -P 16 4` passed |

Final APK: `artifacts/SingAlong-0.2.0-debug.apk`.

SHA-256: `db2848aca00a61410746399c3f6da6bbe4388e17a2d9b4df7abcb59f1863cc23`.

Local test output: `artifacts/phase2-device-tests.txt`; native measurements: `artifacts/phase2-midi-metrics.txt`; a running MIDI memory snapshot: `artifacts/phase2-meminfo.txt`; native-stage preview: `artifacts/midi-stage-0.2.png`. Build logs are in the ignored `work/` folder. The APK matches the assembled/tested package.

## Native measurements

On the stable Android 10/API 29 x86_64 emulator, the original basic bank produced:

- Offline native probe: 96,000 stereo frames at 48 kHz, peak 0.124017 and RMS 0.083797.
- Live Oboe callback: 44,100 Hz, negotiated 1,322-frame buffer, observed PCM peak 4,063/32,767.
- Xrun count: 0 during the short check.

The 1,322-frame buffer represents about 30 ms of audio at this rate. It is not a measured input/output latency or proof of lyric alignment on physical hardware. Host audio output was muted for automation; synthesized PCM and active device callbacks were checked.

The initial paused-seek test exposed competing pause/stop requests during an AAudio state transition. The corrected renderer stops through its callback and the control worker waits for a stopped output before resetting synth state. The native transport test and complete suite pass after that fix.

## Repeat

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :core:jvmTest :app:lintDebug
.\gradlew.bat --stop
powershell -ExecutionPolicy Bypass -File tools/run-android.ps1 -Headless
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5556 install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5556 shell pm clear com.singalong.app
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5556 shell am instrument -w -r com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

Use an isolated, English-language test emulator. `pm clear` resets this app's test data. The schema test restores the previous library after its fixture; picker tests delete their shared-storage fixtures. The selected SF2 persists through an app-private copy, which the import test verifies after deleting the original provider file.

## Remaining gates

Physical ARM64 playback, API 24 hardware, hardware latency/lyric alignment, large third-party banks, long-session memory/dropout behavior, audio-route/focus interruptions, and runtime 16 KB-page devices remain unvalidated. Embedded KAR lyrics, MIDI key/tempo controls, and SQLite are later work. See the [backend decision](decisions/0002-android-midi-sf2-prototype.md) for supported features and limits.
