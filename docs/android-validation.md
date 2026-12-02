# Android starter validation (0.1 historical record)

For the native MIDI/SF2 phase, see [the 0.2 backend decision](decisions/0002-android-midi-sf2-prototype.md) and [current work](STATUS.md).

Validated 4 November 2026. Development application ID: `com.singalong.app`, version 0.1.0 (1).

## Results

| Check | Result |
|---|---|
| Debug APK and instrumentation APK | Build successful |
| Shared LRC parser tests | 5 passed; 0 failures |
| Real Android document picker | Audio import, persisted read permission, LRC association, metadata, and imported-audio playback passed |
| Player/lifecycle smoke test | Demo playback, pause, clock freeze, seek, rotation, duplicate reservations, exactly-once natural advance, background pause, and saved queue passed |
| Cold process restart | Selected song restored paused; one pending reservation retained |
| Windows launcher | Installed and launched the final APK successfully on the project emulator |
| Android lint | Successful; 0 errors, 10 dependency-update warnings in the generated report |
| Delivered APK | SHA-256 `f43f95079a000bb2289c02433fe02997c09d92b20acc19a6ea064a78a85a97d1` |

The final instrumentation run completed in 18.326 seconds with `OK (2 tests)`. Local output is saved in the ignored `artifacts/device-tests.txt` file. The delivered debug APK is `artifacts/SingAlong-0.1.0-debug.apk`; its hash matches the assembled APK. Library and stage previews are in `artifacts/library.png` and `artifacts/stage.png`.

## Environment

Windows host, JDK 17, SDK platform 35, Gradle 8.11.1, AGP 8.10.1. Runtime testing used Google's stable Android 10/API 29 default x86_64 image, revision 8, with 1.5 GB guest RAM, a 720×1600 display at 280 dpi, and software graphics. System animations were disabled for automation. The image ZIP was verified against the SHA-1 published in Google's SDK repository metadata before extraction.

The previously installed Android 16 preview/Google Play image had System UI stalls and unreliable file-provider behavior on this host. It was preserved separately; the project-local SingAlong emulator now uses the stable image. On the 8 GB host, build before launching the emulator and stop idle Gradle daemons to avoid memory pressure. The Gradle configuration limits worker count and runs Kotlin compilation in process; the app uses a small original glyph set instead of the extended icon catalog.

The tests exercise actual Android document grants, file-provider results, and the actual Media3 player. Fixtures are generated from the original demo. The picker test publishes its MediaStore files before opening the picker and reads Android's assigned display name, since a text/plain fixture may acquire a `.txt` suffix. It targets the Downloads drawer row by resource ID to avoid confusing it with the page title or breadcrumb on repeated runs.

## Repeat

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :core:jvmTest :app:lintDebug
.\gradlew.bat --stop
powershell -ExecutionPolicy Bypass -File tools/run-android.ps1 -Headless
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5556 install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5556 shell pm clear com.singalong.app
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5556 shell am instrument -w -r com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

The `pm clear` command resets only this app's test data in the isolated emulator. Use a clean test device for the suite: the playback test deliberately asserts the queue size after adding two reservations. File-picker automation expects an English Android UI and API 29+; the app itself supports API 24+.

For normal use, omit `-Headless` when running the launcher. It opens an interactive emulator window with audio output enabled. After editing source, assemble the APK again before using the launcher.

## Limits

The emulator run used silent host output; decoded playback and media-clock progress were checked, not physical speaker quality or latency. Physical-phone audio, focus interruptions, provider revocation/removable storage, large catalogs, long sessions, API 24 hardware, native MIDI/SF2 synthesis, and release packaging remain unvalidated. No microphone, scoring, recording, remote server, key/tempo processing, or Windows application is included in this starter.
