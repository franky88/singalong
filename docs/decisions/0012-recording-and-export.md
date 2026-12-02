# Recording and export (Android 0.19)

SingAlong records a user-activated microphone and the current song's backing audio. The Stage starts a take from the beginning, with the song's current MIDI key, tempo, melody and EQ settings. There is no live microphone monitoring. Gain is bounded to −12…+12 dB; a recording peak limiter caps the captured voice and final mix at 95% of full scale.

## Capture and clock

`RecordingController` owns an independent IO worker. Android `AudioRecord` supplies mono PCM at 48 kHz or 44.1 kHz. The capture loop uses nonblocking reads, a two-second input-stall guard, and hardware monotonic timestamps when available. MIDI copies its rendered stereo output into a fixed 262,144-sample SPSC ring; its callback performs no file writes, JNI calls, allocations or timestamp queries. The ordinary control snapshot samples the Oboe output clock. Media3 copies decoded 16-bit PCM after EQ into a bounded 128-chunk queue; its first playing position anchors the output timeline. A queue overflow finishes the partial take with an explanation rather than silently claiming continuous capture.

Separate microphone and backing WAVs retain their sample rates and monotonic origins. The worker resamples and mixes to 48 kHz stereo PCM. Backing audio defines the timeline; the recording ends at the captured microphone endpoint even if Media3 has buffered later samples. A saved manual voice offset of −500…+500 ms shifts the voice earlier or later. Timestamp availability is diagnostic evidence, **not physical latency calibration**. Media3's position-based anchor is an estimate. The UI continues to label timing uncalibrated; headphones, a known-signal fixture and measurements on a named phone remain the hardware acceptance gate.

Pause, seek, interlude skip, key/tempo changes, Stop, Next, natural completion, playback failure and backgrounding finish a take. Rotation and maximizing Stage retain it. A capture that cannot start playback within 15 seconds finishes with a notice. The microphone is closed before mixing or exporting. A take is at most ten minutes. New capture requires 64 MiB free; capture stops below 16 MiB free. Mixing can still require additional space; failed mixing retains both source WAVs for retry.

## Ownership and recovery

Recordings have UUIDs and song/session identity in individual atomic manifests under `files/recordings/sessions`. Raw WAV headers and manifests checkpoint about once per second. Startup recovers complete PCM frames after an interrupted process, including frames written beyond the last header checkpoint. An unreadable or unmixed take remains visible with Retry recovery and Delete actions. Successfully published mixed WAVs replace temporary output files before the raw files are removed. User deletion removes that take's sources, WAV and M4A. There is no automatic retention deletion. Admission is capped at 50 takes and a 1 GiB recording-store budget.

Takes are separate from song-library SQLite schema 9, portable song backups and managed song cleanup. The recordings dialog explains the backup boundary. FileProvider exposes only the recording export directory, with a per-file read grant through the Android share sheet. No broad storage permission is added.

## Export

WAV is the recoverable source format. M4A export reads an existing mixed WAV and uses AAC-LC at 48 kHz stereo / 192 kbps, with a ten-second codec-progress watchdog. Export stages a temporary file and publishes only after the muxer finishes. Failure preserves the original WAV. The AAC validation fixture decodes the exported signal and checks duration, channel count and signal amplitude; emulator results do not qualify physical microphone quality or latency.

Android 0.21 adds offline saved-take echo/reverb under [ADR 0013](0013-saved-vocal-effects.md), without changing capture or adding live monitoring. Physical timing/route/storage validation remains open. Live monitoring, Bluetooth/phone microphones, drift correction over longer sessions and scoring remain separate work after hardware timing validation. Scoring never follows from a recorded waveform alone.

Platform contracts: [AudioRecord](https://developer.android.com/reference/android/media/AudioRecord), [Oboe output timestamp guidance](https://github.com/google/oboe/blob/1.9.3/include/oboe/AudioStream.h), [MediaCodec](https://developer.android.com/reference/android/media/MediaCodec), and [secure file sharing](https://developer.android.com/training/secure-file-sharing).
