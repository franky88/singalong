# Android-first starter

Date: 4 November 2026. Status: accepted for the initial prototype.

The user chose to build Android first and test it in an emulator. The earlier Windows-first roadmap is superseded for implementation order.

## Build and module boundaries

Use the installed JDK 17 and Android SDK 35. Pin Gradle 8.11.1, Android Gradle Plugin 8.10.1, Kotlin/Compose compiler 2.0.21, Compose BOM 2024.09.00, and Media3 1.5.1. These are an explicit initial compatibility set; this is not a claim that they are the newest releases. AGP's documented compatibility includes JDK 17, Gradle 8.11.1, and SDK 35/36: https://developer.android.com/build/releases/agp-8-10-0-release-notes.

Keep models, search, and LRC parsing in `core/commonMain`. Start with a JVM target consumable by Android, leaving room for the later desktop JVM application. Android-specific UI, storage, and audio remain in `app`.

## Playback scope

Deliver a real recorded-audio player with Media3, rather than block the first runnable build on a native toolchain. The player owns the lyric clock. There is no independent wall-clock lyric timer. Requests, player callbacks, and UI state run on the main thread; file reads/writes run on the I/O dispatcher.

Only foreground playback is supported initially. Backgrounding pauses; rotation keeps the ViewModel and player. A process restart prepares the selected song without starting it and resets its position to zero. A MediaSessionService and notification controls will be a separate change.

This does not validate MIDI synthesis. FluidSynth/Oboe, custom SF2 selection, latency/dropout measurements, physical-device tests, and native ABIs remain M0 gates. Media3 is recommended by Android for new recorded-media playback: https://developer.android.com/media/media3/exoplayer/hello-world.

## Storage scope

Use the system document picker and persist read grants for imported audio. Do not request broad storage, microphone, or internet permissions. Copy small UTF-8 LRC text into the library after validation, so it does not need a retained URI grant. The demo is original generated PCM plus lyric prompts and can be regenerated from source.

For this small prototype, persist versioned JSON through Android AtomicFile, with writes serialized by one coroutine. A failed library read preserves the file and disables library mutations. Replace the store with SQLite/migrations before large imports, history, or a managed catalog. Stable song IDs and distinct queue-entry IDs are already separate from file names.

## Initial limits

- Recorded media stays at normal key and tempo.
- LRC timing is line-level; metadata, repeated timestamps, decimal fractions, and global offsets are supported. Word-level LRC, arbitrary legacy encodings, and song-specific offset controls are later work.
- No microphone, scoring, recording, remote server, or downloads.
- Codec and file availability depend on the device/provider. Lost files report an error and do not trigger an endless auto-skip loop.
- Emulator playback checks establish software behavior, not physical output latency, audio quality, or phone interruption behavior.
