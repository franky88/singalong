# Android 0.11 catalog and session hardening validation

P0-B, Android 10/API 29 x86_64 project emulator on Windows. Companion: [ADR 0011](decisions/0011-catalog-and-session-hardening.md), [status/checklist](STATUS.md), and the previous [MIDI compatibility evidence](android-midi-compatibility-validation.md).

The 39 shared tests, all 58 Android regressions, initial 15 focused checks, final 13 focused/performance checks and checkpoint-protected one-minute rehearsal passed on the pre-FluidSynth build. The two-hour attempt timed out after 295 completed cycles. Physical-device acceptance remains separate.

## Candidate artifact

[SingAlong-0.11.0-debug.apk](../artifacts/SingAlong-0.11.0-debug.apk), version code 11, version 0.11.0. SHA-256:

```text
8bf030ae86258eb6c1b8e7698bfd0f181af1858e25134a744ef52770764e55cc
```

ARM64/x86_64 app and test APKs build. Lint passes with zero errors/fatal issues and 12 warnings; 16 KB native ZIP alignment passes. SQLite schema 4, portable-backup format 2, supported MIDI limits and guest permissions remain unchanged.

Evidence: `artifacts/phase11-build.txt`, `phase11-initial-focused.txt`, `phase11-final-build.txt` and `phase11-artifact-checks.txt`. A build attempt failed because the host JVM could not allocate native memory (`phase11-final-build-memory-failure.txt`, `hs_err_pid144152.log`); the successful retry stopped the emulator and used one Gradle worker. This was a build-host failure, not an Android app crash.

The complete 58-test Android suite passes in one run, **613.683 seconds**, recorded in `artifacts/phase11-regression.txt`. The 13-check focused/performance run passes in 125.447 seconds (`phase11-final-focused.txt`); the isolated performance fixture passes separately in 29.483 seconds (`phase11-isolated-performance.txt`). The previously intermittent search/playback case passes in the complete run; this alone does not identify its historical cause.

## Comparable full-catalog baseline

`CatalogPerformanceFixture` uses the installed 47,907-row library (47,904 packed entries plus three earlier songs). It measures activity/catalog readiness, three fresh store reads, fifteen queries, six queue-only saves and six single-favorite saves. Mutating benchmarks use a disposable database; the installed library is not used as a write benchmark. A sampler records Java heap, allocated native heap and total process PSS every 250 ms.

| Metric | Android 0.10 baseline | Android 0.11 isolated |
|---|---:|---:|
| Instrumented activity + catalog/first-page ready, 1 sample each | 3,709 ms | 2,767 ms |
| Fresh store read, median of 3 | 794 ms | 772 ms |
| Search query, median / maximum of 15 | 13 / 46 ms | 9 / 35 ms |
| Queue-only snapshot save, median of 6 | **158 ms** | **14 ms** |
| Single favorite snapshot save, median of 6 | **161 ms** | **72 ms** |
| Startup sampled Java heap | 23,496,272 bytes | 29,187,888 bytes |
| Startup sampled native allocation | 20,880,072 bytes | 21,246,592 bytes |
| Startup sampled total PSS | 126,696,448 bytes | 131,794,944 bytes |

Baseline evidence: `artifacts/catalog-performance-baseline-0.10.json`, `phase11-baseline-performance.txt` and `phase11-baseline-test-build.txt`. Final comparable evidence: `catalog-performance-isolated-0.11.json`, `phase11-isolated-performance.txt` and `phase11-performance-comparison.json`. A separate profile after other UI tests (`catalog-performance-final-0.11.json`) is retained but its warmed activity startup is excluded from this comparison.

Queue saves are about 11 times faster by these median samples; favorite updates are about twice as fast. The index increases sampled startup PSS by 5,098,496 bytes (about 4.9 MiB). Startup/read samples are small and subject to host/cache variation; the table is not a physical-device latency guarantee or a startup p95 result. The whole-fixture peaks include temporary benchmark catalogs and are not a steady-state playback budget. A finite sampler is not proof of an absolute memory peak.

The index deliberately trades memory for repeated lookup and state-write cost. Metadata changes still scan the catalog and create a new immutable index; this phase does not claim fully lazy metadata startup. Physical-phone budgets remain open even when emulator queries meet the initial 150 ms target.

## Real process-cold startup

Three separate force-stop/start rounds report catalog + first-page fully drawn at **3,351 / 1,944 / 1,939 ms**. First-draw `am start -W` totals are **2,310 / 1,119 / 1,253 ms**, demonstrating why first draw is not the catalog-ready endpoint. No OS page-cache flush is performed. Each round captures one coarse post-launch PSS sample (102,347,776 / 108,430,336 / 117,511,168 bytes); those values are not complete startup peaks.

Evidence: `artifacts/cold-start-0.11.json` and `phase11-cold-start.txt`. This standalone process measurement has no equivalent 0.10 fully-drawn signal, so it is not used to claim a cold-start improvement over 0.10.

## Session and storage contracts

Shared coordinator tests cover duplicate completion, stale audio/MIDI generations, pause/seek operation changes, restored-paused selection, stop, error, retry and replay. `SongCatalogTest` covers order/index identity, duplicate IDs, missing references and retained mutable lyric/source collections.

Android storage tests provoke a genuine `SQLiteFullException` using a page limit on a separate database, verify rollback/cache consistency and retry the same store after raising the limit. Trigger-protected tables reject any song/lyric write during queue/history-only changes. Existing corruption/newer-schema, revision, migration, order and foreign-key tests remain part of regression qualification.

`SessionHardeningFlowTest` exercises imminent completion followed by another load/manual next, exactly-once mixed queue consumption/history outcomes, failed-media recovery without an automatic skip loop, paused seek/rotation, and Interrupted history on a new ViewModel. A new ViewModel test is not described as a physical device/process power-loss test.

## Long-session qualification

The real-time fixture mixes original recorded audio, generated MIDI and an installed catalog MIDI. It checks natural/manual advancement, pause/seek/key/tempo/offset, background/rotation, new ViewModels, catalog search, paired guest retry receipts, reviewed cleanup of its own soundfont copy, generated collection append, history retention and private SQLite-full failures. Generated copies are cleaned up and original files/orphans are protected with leases.

The external runner stops the named emulator app, saves a database/WAL checkpoint before instrumentation, and restores/verifies the original database bytes afterward. The checkpoint and result manifests are retained in `artifacts/phase11-soak-*`. A short rehearsal qualifies the runner and scenarios only; two-hour acceptance requires at least 120 real elapsed minutes and completed mixed cycles.

For the continuous run, a temporary Windows [system-awake request](https://learn.microsoft.com/en-us/windows/win32/api/winbase/nf-winbase-setthreadexecutionstate) lasts until the runner exits. A host polling gap over two minutes invalidates the run; host elapsed time must also meet the requested duration. Progress samples and minute-level process PSS samples are retained. Creating `cancel.request` in the active checkpoint folder requests cancellation and checkpoint restoration.

The runner also samples Windows physical-memory and commit headroom through [GlobalMemoryStatusEx](https://learn.microsoft.com/en-us/windows/win32/api/sysinfoapi/ns-sysinfoapi-memorystatusex). Below 512 MiB of available commit it aborts and attempts checkpoint restoration, preserving room for ADB subprocesses. This guard cannot recover from an abrupt host shutdown.

The one-minute rehearsal passed four cycles in 62,632 ms of fixture elapsed time (68.242 seconds total instrumentation): four natural advances, four manual advances, two guest retries, one generated collection import, one reviewed cleanup and one SQLite-full check. No MIDI xruns were observed. The original main database was restored and its SHA-256 matched. The files labeled WAL and SHM in that checkpoint contained ADB's missing-file diagnostic. The revised runner reads file presence and checksums through the ADB shell, transfers binary data through `exec-out`, and lets SQLite rebuild SHM. Evidence: `artifacts/phase11-soak-1m-20261105T153705Z-2af1bc90/manifest.json`, `result.json` and `instrumentation.txt`.

The earlier full run timed out waiting for the recorded demo after seeking near the end of the MIDI demo. The checkpoint was restored. The host reported insufficient elapsed time because it checked duration before the instrumentation result. The current runner checks the fixture outcome first and the fixture records the transport phase, position and queue when playback times out. The earlier result does not identify whether MIDI completion or the start of the queued audio stalled. Evidence: [fixture result](../artifacts/phase11-soak-120m-20261105T155405Z-c292b3c4/result.json) and [host manifest](../artifacts/phase11-soak-120m-20261105T155405Z-c292b3c4/manifest.json).

## Reproduction

On the 8 GB host, stop the project emulator before compilation, then restart it after Gradle exits:

```powershell
.\gradlew.bat --offline --no-daemon --max-workers=1 '-Dorg.gradle.jvmargs=-Xmx1024m -XX:ActiveProcessorCount=2 -Dfile.encoding=UTF-8' :core:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
powershell -NoProfile -ExecutionPolicy Bypass -File tools/run-android.ps1 -Headless
adb -s emulator-5556 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

Ordinary regression qualification excludes the opt-in fixtures:

```powershell
adb -s emulator-5556 shell am instrument -w -r -e notClass com.singalong.app.RoomBrowserFixture,com.singalong.app.FullSongCollectionFixture,com.singalong.app.CatalogMidiCompatibilityFixture,com.singalong.app.CatalogPerformanceFixture,com.singalong.app.SessionSoakFixture,com.singalong.app.MidiSeekStressFixture,com.singalong.app.LargeSoundFontFixture com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
```

Run performance, real process-cold startup and checkpoint-protected sessions separately:

```powershell
adb -s emulator-5556 shell am instrument -w -r -e class com.singalong.app.CatalogPerformanceFixture -e profileCatalog true -e profileLabel final-0.11 com.singalong.app.test/androidx.test.runner.AndroidJUnitRunner
python -u tools/profile-android-startup.py --rounds 3 --label 0.11
python -u tools/run-session-soak.py --minutes 1
python -u tools/run-session-soak.py --minutes 120
```

## Remaining physical/release gates

Physical-device timing and memory measurements, audio latency and lyric alignment, provider and removable-storage behavior, storage contention, runtime 16 KiB page-size checks, Wi-Fi reconnect scenarios, and signed alpha install and upgrade still need evidence. The five partial-lyric sources and two unsupported long-note sources from 0.10 remain known content issues. Full-catalog portable backup still exceeds the 10,000-song/512 MB contract.

## FluidSynth alpha validation

The same API 29 x86_64 system image was used with separate emulator data directories and clean app installs. The APK contains FluidSynth 2.6.2 and GeneralUser GS. Both native ABIs built, the 16 KiB APK alignment check passed, and lint reported zero errors and two warnings. The APK and final test APK hashes are recorded in [the build artifacts](../artifacts/fluid-alpha-apk-sha256-final.txt).

- The clean install imported all **47,904 catalog songs** in **92.8 s** and retained the **47,906-song** library on restart. Three catalog tracks produced nonzero PCM with embedded lyrics. [Collection evidence](../artifacts/fluid-alpha-collection.json)
- Three process-cold starts reached the full catalog and first search page in **10.0, 4.8, and 5.9 s**. Coarse PSS samples at startup ranged from **104 to 145 MiB**. The separate instrumented profile sampled **137 MiB** peak startup PSS and measured **13.1 ms** median and **48.5 ms** maximum across 15 queries. Queue-only saves had a **22.5 ms** median. These measurements use a fresh import and are separate from the historical emulator baseline. [Cold-start evidence](../artifacts/cold-start-fluid-alpha.json) · [Catalog profile](../artifacts/catalog-performance-fluid-alpha.json)
- The initial one-minute GeneralUser GS rehearsal completed **four** mixed cycles and verified the restored main database by SHA-256. Its missing WAL was subject to the ADB checkpoint bug above. [Rehearsal result](../artifacts/phase11-soak-1m-20261106T165206Z-9d77a76b/result.json) · [Checkpoint manifest](../artifacts/phase11-soak-1m-20261106T165206Z-9d77a76b/manifest.json)
- The binary-safe runner rehearsal completed **two** mixed cycles in **72.2 s** of device time. It matched the main database against the on-device SHA-256 before and after restoration. The WAL was absent at checkpoint time. The preceding rehearsal caught Windows ADB shell newline translation in a binary database transfer, and the original test database was recovered from the known-good checkpoint. [Verified rehearsal](../artifacts/phase11-soak-1m-20261106T172747Z-9ee21def/manifest.json)
- All **58** standard Android tests passed in **274 s** on the clean emulator. The backup test now hashes the restored SoundFont in chunks and compares it with the selected asset. The version 1 backup test explicitly uses the legacy bank. The first attempt exposed the old bank assertion, and host memory exhaustion interrupted the suite during a concurrent rebuild. The successful run completed the build before starting the emulator. [Final regression log](../artifacts/fluid-alpha-regression-final.txt)

## MIDI live seek

The initial FluidSynth soak completed **100** mixed cycles before Windows ran out of committed memory and ADB disconnected at about 27 minutes. The retained checkpoint was restored and checked separately. The retry with a smaller emulator completed **117** cycles, then timed out waiting for the next queued track. The MIDI song was still marked playing at **227,922 ms** of **228,922 ms**, with the queue untouched. The retry restored its checkpoint. [Host failure manifest](../artifacts/phase11-soak-120m-20261106T172934Z-fe7fd3cc/manifest.json) · [Playback failure snapshot](../artifacts/phase11-soak-120m-20261106T180342Z-88e78ad2/result.json)

The seek path now mutes rendering immediately, lets the in-flight callback finish, and resets the renderer while later callbacks supply silence. Playback resumes on the running output stream. A seek on an already stopped or stopping stream still waits for the stop. The native regression exercises repeated live seeks and checks that they use one stream start through natural completion.

The app and test APKs built for both supported ABIs, and 16 KiB APK alignment passed. All **58** standard Android tests passed in **278 s** on a fresh API 29 emulator using the standard graphics configuration. The first regression attempt with the reduced graphics configuration encountered an Android launcher crash that interrupted four document-picker tests. [APK hashes](../artifacts/fluid-alpha-live-seek-apk-sha256.txt) · [Passing regression log](../artifacts/fluid-alpha-live-seek-regression-final.txt)

## Suspended output reopen

Keeping the output open during live seeks did not clear the pause/resume stall. The targeted stress fixture captured a stream reported as Started with **13 callbacks** before and after the failed seek. The main thread and MIDI control thread were idle. A pause/resume sequence now rebuilds the suspended Oboe output on the MIDI control thread, preserving the existing FluidSynth renderer, voices, source frame and sample rate. Active playback seeks keep the running output and reset only the renderer. Output buffer metadata is atomic, and errors from an older closed stream are ignored. [Captured callback stall](../artifacts/fluid-alpha-seek-stress.json)

The rebuilt APK passed **300** targeted pause/resume/seek/queue cycles in **745 s**, followed by all **58** standard Android tests in **180 s**. The native regression checks both resumed callback delivery and continuous output across live seeks. [Targeted result](../artifacts/fluid-alpha-reopen-stress.json) · [Standard regression log](../artifacts/fluid-alpha-reopen-regression.txt) · [APK hashes](../artifacts/fluid-alpha-reopen-apk-sha256.txt)

Final lint on 8 November passed with **zero errors and two warnings**. The application and test APK hashes still match the artifacts used for the 300-cycle and 58-test runs. [Lint log](../artifacts/fluid-alpha-reopen-lint.txt)

The first two-hour attempt on this build recorded **339** completed mixed cycles over **104.0 minutes**, with no fixture failure reported in the saved progress. Windows resource-exhaustion events and a later reboot interrupted the host runner before any final instrumentation result. This attempt does not qualify the two-hour gate. [Last progress](../artifacts/phase11-soak-120m-20261107T041617Z-11881e60/progress.json) · [Checkpoint manifest](../artifacts/phase11-soak-120m-20261107T041617Z-11881e60/manifest.json)

On 8 November, the interrupted run's original **47,906-row** checkpoint passed local SQLite integrity checking and was restored to the isolated emulator with a matching on-device SHA-256. The prior manifest is preserved alongside the recovery record. Both installed APKs and the catalog archive matched their expected hashes before the retry. [Recovery log](../artifacts/fluid-alpha-nov8-recovery.txt)

The retry completed **85** mixed cycles over **23.7 minutes** before Windows entered Modern Standby. The runner detected a **371.3-second** host polling gap, invalidated continuous-session qualification, and restored the checkpoint with a matching SHA-256. Windows Kernel-Power events confirm the standby interruption. No final fixture result is available. The user deferred the two-hour soak on 8 November; it remains unchecked and should not restart automatically. The validation emulator was shut down afterward. [Retry manifest](../artifacts/phase11-soak-120m-20261108T013015Z-d1cc104a/manifest.json) · [Last progress](../artifacts/phase11-soak-120m-20261108T013015Z-d1cc104a/progress.json) · [Host power events](../artifacts/fluid-alpha-nov8-host-power-events.json)

## Release package preparation

The unsigned, R8-minified **0.11.0 (11)** release APK built successfully on 8 November for ARM64 and x86_64. It is **37,072,131 bytes**, SHA-256 `5341076ce473d6a2918414bc39d0734a5747e4b1c7ba9b0ab7973b9dbd3fcef5`. The manifest identifies `com.singalong.app` and has no debuggable flag. The release APK is unsigned; it has not been installed or runtime-qualified. Signing and actual signed install/upgrade remain open gates. [Build log](../artifacts/fluid-alpha-release-build.txt) · [Release APK](../app/build/outputs/apk/release/app-release-unsigned.apk) · [Manifest inspection](../artifacts/fluid-alpha-release-badging.txt)

Both debug and release packages contain the expected GeneralUser GS bytes and FluidSynth/GeneralUser GS/GCEM/Oboe notices. All **ten** native libraries in each package have the expected architecture and 16 KiB ELF load-segment alignment; ZIP alignment also passes. The debug APK signature verifies, and its hash is unchanged from the tested reopen build. Static alignment checks do not replace runtime validation on a 16 KiB-page device. [Package report](../artifacts/fluid-alpha-package-validation.json) · [Debug signature](../artifacts/fluid-alpha-debug-signature.txt) · [Unsigned release check](../artifacts/fluid-alpha-release-signature.txt)

## Large SoundFont import

On 9 November, the 1.5 GiB SF2 import build copied the 1,323,085,196-byte DreamSAM bank into private storage and saved its 488-preset selection. The source matched the publisher catalog SHA-256 `08b9e1d0d13eaed8eb8248cfcb5e22dc5e8cca161ecac4a50dd774e3f0086f97`. The API 29 x86_64 emulator played the MIDI demo with nonzero PCM before and after a paused seek and resume. All 39 shared tests and 11 targeted Android checks passed. [Android validation log](../artifacts/dreamsam-android-validation.txt)

A repeat import took 18.2 seconds. A separate rendering probe in the same run produced distinct PCM for the standard and bank-8 guitar presets after timed bank and program changes. [Preset validation log](../artifacts/dreamsam-android-preset-validation.txt)

For SF2 files over 64 MiB, the renderer prepares and pins the presets selected by a song before playback. Preparation permits up to 256 MiB of SF2 reads. The optional `LargeSoundFontFixture` runs with `-e largeSoundFont true` and expects `dreamsam.sf2` in the app's external files directory. Portable backups have a separate 64 MiB limit per SoundFont.

## Physical-device checks

On 9 November, the user reported that SF2 playback and catalog performance worked on their physical Android phone and that Wi-Fi worked with a real phone and router. The checklist records those as functional passes. Device model, catalog timings and memory figures are pending.

The user also reported that installation and upgrade worked on the phone. This result applies to the build they tested. Qualification with the alpha release signing identity remains open.
