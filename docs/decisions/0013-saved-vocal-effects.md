# Saved vocal effects (Android 0.21)

24 November 2026.

## Behavior

Settings → Sound & microphone → Vocal effects offers Off, Room, Hall and Echo presets plus separate echo/reverb amounts, each 0–50% in 5% steps. Off is the default. Gain, voice timing and effects are saved locally and snapshotted into each take when recording starts. Controls are disabled during capture and saving.

Effects apply to the captured voice during the existing background WAV mix. The backing track is unchanged. There is no live microphone monitoring or new audio callback work. Processing adds save time; it does not change the capture/output audio path. WAV replay and AAC/M4A export use the rendered mix. Changing preferences only affects future takes; completed recordings are never remixed or overwritten by a preference change.

Offline effects can be developed and checked independently of physical input/output timing, but they do not complete the pending phone qualification. Microphone latency, route loss, actual disk exhaustion, ten-minute capture/drift and subjective vocal quality still need a named physical phone. Scoring remains a separate phase.

## Signal path and bounds

`VocalEffects` processes mono captured voice at the mixer's existing 48 kHz output rate. Echo has a 240 ms delay and fixed, decaying feedback. Reverb uses four parallel damped feedback combs and two serial allpass sections per channel, with different left/right delays. Fixed-size delay lines use under 110 KiB of sample buffers, allocated once per mixing job. No buffers are allocated per frame. This is original Kotlin using the standard delay/filter structure described in Julius O. Smith's [Schroeder reverberator discussion](https://www.dsprelated.com/freebooks/pasp/Schroeder_Reverberators.html); it imports no DSP library or implementation.

Wet/dry headroom depends on the selected amounts. The existing final 95% peak limiter remains in place. Off bypasses the processor and retains the previous PCM mix and duration. Effects add at most 1.5 seconds of decay after the captured mix. This tail contains no additional backing audio and is capped by the same ten-minute output limit. It is not an audio-transport delay or a change to lyric timing.

## Persistence and recovery

Recording preferences and `take.json` add optional `echo` and `reverb` percentages. Missing fields mean zero, so existing preferences and manifests remain dry. Existing gain/timing values and completed WAV/M4A files retain their meaning. Interrupted mixing reconstructs fresh effect buffers from the take's saved settings and retained raw sources. Failed publication retains the sources and existing retry path.

Song-library SQLite stays at schema 9. Recordings and their local preferences remain outside portable song backups and managed song cleanup. No additional permission, native library, network API or live monitoring capability is introduced.

## Qualification

Core signal checks cover exact dry bypass, echo onset/repeat decay, stereo reverb decay, finite processing at maximum settings, peak limiting and a fresh processor per take. Android checks cover legacy manifests, effect snapshots, voice-only processing with resampling/offset, source preservation, interrupted recovery, AAC decode and the ten-minute rendered-output cap. The Stage recording flow sets presets and custom amounts through Settings, verifies that effects are locked during capture, then records, rotates, saves, replays and deletes a take.

Results and the installable build are recorded in [STATUS](../STATUS.md). These are deterministic signal/storage checks and emulator evidence; physical recording qualification remains open.
