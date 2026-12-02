# Android 0.19 recording validation

17 November 2026. See [recording design and limits](decisions/0012-recording-and-export.md).

## Implemented behavior

- Explicit microphone permission and activation from Stage; record from the beginning using the current MIDI controls or decoded-media backing.
- Bounded native/decoded output taps and an IO capture worker. Voice gain and a 95% peak limiter, saved manual voice timing, streaming 48 kHz stereo WAV mixing.
- Atomic per-take metadata, raw WAV checkpoints, interrupted-take recovery, visible failed recovery and retry. No automatic deletion.
- Saved recordings, replay, confirmed deletion, WAV sharing and AAC-LC/M4A export. FileProvider grants access only to an explicitly shared export.
- Pause/seek/skip/key/tempo changes, Stop/Next/completion/failure and backgrounding finish a take. Rotation/maximizing preserve capture. No live microphone monitoring.

The SQLite schema stays at 9. Recordings and their device timing/gain preferences are separate from portable song backups. The recordings screen explains this boundary.

## Upgrade and fixture evidence

An actual 0.11/schema-4 emulator installation upgraded to 0.19/schema 9. Every pre-existing column survived: 47,907 songs, 172 lyric lines, 671 lyric spans, four history entries, nine reservation receipts and library state. Integrity and foreign-key checks passed. The original emulator was stopped with its upgraded full library preserved; subsequent regressions used a separate fresh Android 10/API 29 x86_64 emulator. [Upgrade report](../artifacts/recording-0.19-upgrade.json)

All **52 core tests** passed. The final ARM64/x86_64 debug build and Android test APK assembled. Android lint passed with **zero errors and eight warnings**; the warnings are outside the recording implementation. APK ZIP alignment and all ten native libraries' ELF load-segment alignment pass the 16 KiB checks. [Build log](../artifacts/recording-0.19-build.txt) · [Native alignment](../artifacts/recording-0.19-native-alignment.json)

All **nine recording checks** passed. They cover:

- A known impulse at a specified positive offset, resampling, stereo output and peak limiting.
- Recovering complete frames beyond a stale WAV header checkpoint, preserving take/song/session identity, refusing paths outside a UUID-owned session and retaining broken captures.
- Failed file publication preserving raw audio and a successful retry after the destination is repaired. This exercises filesystem failure; it does not claim a real disk-full run.
- Bounded decoded-audio queues and refusing new chunks after capture finishes.
- Denied permission never arming capture, and FileProvider refusing private raw-session paths.
- AAC export preserving the WAV, an actual AAC decode, stereo/rate/duration checks and nonzero known-tone content.
- Actual AudioRecord plus MIDI capture through rotation, saved gain/offset, WAV signal content, pause/save, replay and deletion.
- Decoded backing capture, background/save, and discard without retaining a second take.

The measured MIDI take captured microphone PCM at 48 kHz and backing at 44.1 kHz, then produced a 5,160 ms stereo 48 kHz WAV. Both input and output hardware timestamps were available. This proves adapter operation and format conversion on this emulator, not physical latency accuracy. The emulator microphone is silent; the waveform signal assertion verifies the backing, while synthetic fixtures verify voice alignment/mixing. [Nine recording checks](../artifacts/recording-0.19-final-tests.txt) · [Capture metadata](../artifacts/recording-midi-validation.txt) · [Recording card](../artifacts/recording-card.png)

The first six-check run passed five checks and failed a fixed-duration assertion after UI work during MIDI recording. Meter updates were reduced to ten per second, and the assertion now compares the saved duration to captured time. The fresh-emulator recording run passed all nine checks. Earlier overlapping build jobs invalidated lint temporary files; the sequential qualification build above is the passing build evidence.

There are **37 distinct passing Android checks** across the recording, regression and final UI runs. The related regression run passed 27 of 28, covering MIDI controls, recorded playback, queue/history, native/decoded EQ, mixed video/backgrounds, storage and Wi-Fi protocol. The remaining full-screen check failed because Android's first-use immersive tutorial consumed Back. The first focused UI run exposed that overlay and a test attempting to tap a recordings button below the landscape viewport. The emulator's tutorial was acknowledged and the tests now wait for Back delivery and explicitly scroll buttons into view. The final three-check run passed full-screen controls/Back, the recording dialog's replay/confirmed deletion and decoded recording/discard. The nine recording checks' production APK was unchanged for these test-only corrections. [Regression run](../artifacts/recording-0.19-regressions.txt) · [Final UI checks](../artifacts/recording-0.19-ui-final.txt) · [Recording library](../artifacts/recordings-library.png) · [Combined summary](../artifacts/recording-0.19-summary.json)

Installable debug APK: [SingAlong 0.19.0](../artifacts/SingAlong-0.19.0-debug.apk). SHA-256: `0619b6eec8de7f19d80551803fff373f140dbf245b35a49cd59690ca732e5e20`. This is not the qualified signed alpha.

## Remaining physical acceptance

Record the phone model, Android version and wired/output route. Check MIDI, recorded audio and a video song, with headphones. Record a known transient and measure the input/output offset; verify the sign of manual timing and retention after restart. Repeat after changing routes. A hardware timestamp does not account for every physical delay, and decoded-media output currently uses a position-based estimate.

Exercise permission revocation, input/output device loss, other microphone users, real storage exhaustion during capture/mix/export and recovery after killing the app during a take. Verify ten-minute memory/clock behavior, actual mic level/quality and exported content/duration on that device. The limits and failure paths are implemented, but these physical scenarios remain unchecked.

Echo/reverb, monitoring, drift correction and microphone scoring follow their separate timing and device gates. The [signed 0.19.0-alpha.1 package](android-alpha-release.md) passes isolated-emulator clean installation, recording and same-key legacy upgrade checks. Physical signed-alpha acceptance and the previously deferred two-hour session remain open.
