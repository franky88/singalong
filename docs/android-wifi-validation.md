# Android 0.6: Wi-Fi reservation validation

Date: 4 November 2026. Platform: isolated SingAlong Android 10/API 29 x86_64 emulator on Windows. See the [implementation decision](decisions/0006-android-wifi-reservations.md).

## Artifact and checks

Debug build: `artifacts/SingAlong-0.6.0-debug.apk`, version code 6, version 0.6.0. SHA-256:

```text
75648940333d97328357f92221ef62fe60952a5e720e92f38b1ded14e2ea8c77
```

- Shared JVM tests: **22 passed**, no failures/errors/skips.
- Android regression suite: **31 passed** in 99.995 seconds, no failures. The opt-in browser host fixture passed separately. See `artifacts/phase6-device-tests.txt`.
- Real Chromium browser checks: **11 passed**, two isolated browser contexts connected through ADB forwarding to the Android server. No JavaScript page errors.
- Actual 0.5 → 0.6 APK upgrade: passed; every previous column in songs, lyric lines/spans, queue, singleton state and history remained unchanged. Fixture had two songs, two queued reservations, a favorite and one stopped session. New singer fields defaulted empty; receipt table started empty; integrity/foreign-key checks passed.
- Normal host UI startup: bound the emulator's private Wi-Fi address (`10.0.2.16:8787`), displayed the address/code/QR, and closed the room when Wi-Fi was disabled. Wi-Fi was restored afterward; see `artifacts/phase6-lan-check.json` and `artifacts/room-lan-0.6.png`.
- ARM64/x86_64 native and Android/test APK builds pass. `zipalign -c -P 16 4` passes. Lint reports **0 errors, 14 warnings**: eleven pinned dependency-update notices and three KTX suggestions.

## Coverage

| Area | Verified behavior |
|---|---|
| Pairing | Six-digit code, ten-minute expiry, normalized singer names, random HttpOnly cookie, four-hour expiry, code rotation retains paired guests, stop/logout revocation, attempt/API limits |
| HTTP | Exact Host/Origin checks, unauthenticated state rejection, bounded POST body, metadata-only responses, restrictive response headers, no guest transport endpoint |
| Persistence | Queue and receipt commit together; injected SQLite failure rolls both back; retry after consumption/clear or reopening storage returns the same receipt without restoring an old queue snapshot; reused payload ID conflicts |
| Migration/backup | Genuine schema-1 and schema-2 DDL upgrade to schema 3, stable IDs/history/default singers, singer fields in portable round trips, original backup format 1 accepted |
| Host workflow | Concurrent guest reservations, persisted singer names, edit singer, move down, queued singer shown on stage, clear confirmation/cancel, clear while playing, rotation retains room, background closes room and pauses audio |
| Browser workflow | Two guest cookies, library search, concurrent reservations, live host reorder, offline reconnect to full state, dropped acknowledgement and reload retry, retry after host clear, continued source-clock progress, logout |
| Rendering | 390-pixel mobile layout fits without horizontal overflow; desktop layout and native QR dialog visually inspected; HTML-looking metadata remains text without creating image elements |

The browser run found and fixed a real integration issue: NanoHTTPD's default gzip buffered SSE output. Event responses now disable compression, including when browsers advertise gzip. The Android reconnect test includes that header so the regression cannot hide behind a raw socket client that requests no compression.

An initial socket EPERM failure persisted on the long-lived emulator despite granted permissions after adding INTERNET to an older installation. A fresh isolated installation resolved it; the later upgrade was followed by an emulator restart before browser checks. Both production and instrumentation APKs declare their network permissions. This emulator behavior is recorded here rather than attributed to a successful physical-device upgrade.

Browser evidence: `artifacts/phase6-browser-tests.json`, `artifacts/phase6-browser-output.txt`, `artifacts/phase6-browser-fixture.txt`. Upgrade evidence: `artifacts/phase6-before-upgrade.db`, `artifacts/phase6-after-upgrade.db`, `artifacts/phase6-upgrade-verification.json`. Visually inspected screenshots: `artifacts/room-0.6.png`, `artifacts/remote-mobile-0.6.png`, `artifacts/remote-desktop-0.6.png`.

Regression measurements (`artifacts/phase6-metrics.txt`): 2,000-song save/reload 2,184 ms; one favorite update 14 ms. Native MIDI output negotiated 44,100 Hz and a 1,322-frame buffer, with nonzero output peak and zero observed xruns during the short check.

## Repeat

Build with the emulator closed on an 8 GB host:

```powershell
.\gradlew.bat --no-daemon '-Dorg.gradle.jvmargs=-Xmx1024m -XX:ActiveProcessorCount=2 -Dfile.encoding=UTF-8' :core:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
```

Use the project-local emulator (serial `emulator-5556`). Install both APKs. Reset only its test app data before the full suite, and exclude the opt-in browser fixture:

```powershell
adb -s emulator-5556 shell pm clear com.singalong.app
adb -s emulator-5556 shell input keyevent KEYCODE_WAKEUP
adb -s emulator-5556 shell wm dismiss-keyguard
adb -s emulator-5556 shell am instrument -w -r -e notClass com.singalong.app.RoomBrowserFixture com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

For browser validation, install Playwright Core into ignored `work/browser-tests`, forward port 18080, then start the opt-in fixture in one process. Run the Node script from the project root in another. It signals the fixture to stop on completion; the fixture also has a four-minute deadline. The script defaults to the locally installed Chromium shell; set `SINGALONG_CHROMIUM` to another compatible executable when needed.

```powershell
npm install --prefix work/browser-tests playwright-core --no-audit --no-fund
adb -s emulator-5556 forward tcp:18080 tcp:18080
adb -s emulator-5556 shell am instrument -w -r -e class com.singalong.app.RoomBrowserFixture -e browserFixture true com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
node tools/test-room-browser.cjs
```

The fixture binds loopback only through an internal instrumentation entry point. The shipped UI always requires an active Wi-Fi/Ethernet private address. `python tools/verify_android_room_upgrade.py` verifies an existing 0.5 installation with completed/stopped history, without clearing its data.

## Remaining acceptance gates

ADB forwarding proves real HTTP/browser/Android integration, not phone-to-phone Wi-Fi reachability. Private Wi-Fi binding and loss handling passed on the emulator. Physical Android phones, router isolation/firewalls, physical network loss/address changes, IPv6-only networks and mobile-browser compatibility remain unvalidated. Rooms deliberately close in the background and require fresh pairing after restart. Local HTTP is unencrypted and requires a trusted network.

The headless emulator uses muted host output; automated transport/native PCM checks do not establish audible quality, latency or physical SF2 compatibility. Representative soundfonts, long-running sessions, large-catalog search, managed-file cleanup and release signing remain future work. Search is still in memory with 50 results per response, and the room caps guests at eight and new queued reservations at 200.
