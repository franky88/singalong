# Android MIDI/SF2 prototype

Date: 4 November 2026. Status: prototype decision; physical-device feasibility remains open.

## Backend

Use TinySoundFont with a small C++/JNI wrapper and Google's Oboe output adapter for the Android feasibility build. TinySoundFont is a compact MIT-licensed SF2 synthesizer with standard C library dependencies; Oboe supplies Android output APIs and device format negotiation. The app retains Media3 for recorded audio behind the same transport facade.

The earlier FluidSynth proposal remains a candidate for broader synthesis compatibility. This build validates file selection, SF2 loading, MIDI scheduling, native PCM generation, and output/lifecycle integration. Final backend selection requires physical-phone measurements and representative permitted soundfonts.

References: [TinySoundFont source/API](https://github.com/schellingb/TinySoundFont), [Oboe 1.9.3](https://github.com/google/oboe/releases/tag/1.9.3). The TinySoundFont revision, upstream hash, license, and local field-offset patch are recorded in `native/third_party/tinysoundfont/`. Oboe is pinned through its Google Maven Prefab package. Both licenses ship in app assets and the Audio licenses dialog.

## Scheduling and transport

The Kotlin Multiplatform core parses SMF type 0/1 into one stable, merged timeline. It handles PPQ tempo changes, running status, channel messages, track lengths, and source end time. Integer remainder accumulation prevents rounding error from growing at tempo/event boundaries. Malformed lengths/data, type 2, SMPTE timing, excessive duration, size, and density are rejected before native preparation.

The C++ callback splits rendering at event boundaries and dispatches channel messages to the SF2 synth. MIDI is scheduled once, on the audio frame clock. There are no Kotlin calls, file reads, blocking locks, or growing allocations in the render callback. Voice count is preallocated and capped at 128; channels are initialized before playback.

The reported song position estimates output progress from rendered frames minus the negotiated output buffer. It is not a measured hardware timestamp or a physical latency calibration. Pause freezes transport and stops the callback; resume preserves the synthesizer's envelopes. Seek stops output on the native control worker, silences old notes, resets synth/channel state, and replays prior programs/controllers/pitch bend. Notes already in progress at the target are omitted; later note events resume normally. A fixed one-second release tail follows the file's end before queue advancement.

Preparation, seek, and release are serialized on a dedicated worker. Generation/operation IDs suppress stale preparation and end callbacks. Native handles resolve through shared ownership, so a stale handle cannot become a dangling pointer during asynchronous cleanup. Audio focus loss, noisy output, and app backgrounding pause MIDI; automatic focus-gain resumption is disabled. A disconnected device can be reopened by playing again.

## Files and persistence

Import MIDI/KAR with Android document grants and validate before admitting a song. Import SF2 with bounded reads, RIFF/table/sample-reference checks, native preset validation, and an atomic app-private copy. Fonts do not depend on a provider remaining mounted after import. Persist song format and selected soundfont in schema 2, retaining the existing library file path. Schema-1 libraries preserve song IDs, favorites, reservations, and the selected song, and receive the MIDI example once.

The generated bank contains one original looping waveform. Missing programs fall back to its first preset; a complete GM bank supplies its own instruments. The original type-1 MIDI uses the same melody/timing as the recorded sound-check fixture. No sampled third-party music or reference-application content is included.

## Supported prototype limits

- ARM64 phones and x86_64 emulators; API 24+; NDK 27.2.12479018, CMake 3.22.1, shared C++ runtime.
- Standard PCM SF2 banks up to 64 MB. SF3/compressed and ROM-backed samples are rejected; structurally unusual banks may be rejected by the admission checks.
- MID/MIDI/KAR up to 8 MB, 100,000 events, one hour, and 512 channel events in any 10 ms interval.
- Notes, programs, bank selection, implemented MIDI controllers, sustain, and pitch wheel. Aftertouch, SysEx, and TinySoundFont's unsupported SF2 modulators/chorus/reverb features are not reproduced.
- MIDI + external LRC supported. Embedded KAR lyric extraction, user key/tempo changes, and per-song lyric offsets remain next work.
- All ARM64 shared libraries have 16 KB ELF load alignment in the inspected debug package. Runtime testing on 16 KB-page hardware is still required.

Physical audio quality, latency, memory with large banks, long-session dropout behavior, format compatibility, and device-route recovery remain acceptance gates. Emulator PCM/clock checks cannot close those gates.
