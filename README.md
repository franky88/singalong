# SingAlong

An offline-first karaoke app planned for **Windows and Android**.

SingAlong will let people import songs, search their library, reserve a queue, sing with synchronized lyrics, adjust MIDI key and tempo, and reserve songs from a phone browser.

## Project status

The Android prototype includes playlists, song numbers and keypad lookup, linked song folders, bounded MIDI source recovery, compressed song collections, reviewed unused-copy cleanup, Unicode-aware SQLite search, Wi-Fi reservations, singer names, host queue controls, history, portable backups, embedded MIDI/KAR lyrics, key/tempo controls and recorded-audio/LRC playback. MIDI uses FluidSynth with the bundled GeneralUser GS SoundFont.

Android 0.19 adds microphone-and-backing recordings, gain and peak limiting, recoverable WAV takes, replay, deletion and AAC/M4A sharing. Timing on a physical phone remains uncalibrated.

Android 0.20 adds a **Settings** navigation tab for sound and microphone preferences, Stage appearance/backgrounds, backups, storage cleanup, Wi-Fi room setup and licenses. Library keeps song discovery/import, and Stage keeps playback, recording actions and per-song adjustments.

Android 0.21 adds **Vocal effects** under **Settings → Sound & microphone**. Choose Off, Room, Hall or Echo, or adjust echo and reverb independently. Effects apply to the voice in your next saved take; WAV replay and M4A sharing include the same sound. Existing takes keep their sound. There is no live microphone monitoring. [Effect behavior and limits](docs/decisions/0013-saved-vocal-effects.md).

Lyric lines now fade and slide gently upward on normal and maximized Stage. Word highlighting follows the existing song clock; seeking or changing songs immediately selects the current cue. The transitions follow Android's system animation scale.

[Latest debug APK (0.21.0)](artifacts/SingAlong-0.21.0-debug.apk) · [Vocal effects preview](artifacts/vocal-effects-settings.png) · [Settings preview](artifacts/settings-overview.png) · [Lyric transition preview](artifacts/lyrics-transition-preview.mp4)

**Android comes first.** The user confirmed SF2 playback, catalog performance, Wi-Fi with a real phone and router, and installation and upgrade of their test build. The dedicated-key **0.19.0-alpha.1 (20)** release is packaged and signed, with clean-install, recording and same-key upgrade checks on an isolated Android 10 emulator. Physical signed-alpha qualification remains open, and the two-hour mixed-session soak is deferred. [Signed APK](artifacts/SingAlong-0.19.0-alpha.1.apk) · [Release/signing and migration notes](docs/android-alpha-release.md) · [Current checklist](docs/STATUS.md) · [Roadmap](docs/roadmap.md)

## Project documents

- [Development roadmap](docs/roadmap.md): releases, milestones, estimates, risks and acceptance gates.
- [Developer guide](docs/developer-guide.md): architecture, module layout, audio timing, storage, remote API and implementation tasks.
- [Current work and initial backlog](docs/STATUS.md).
- [Signed Android alpha](docs/android-alpha-release.md): release evidence, repeatable signing, key backup and debug-to-alpha installation limits.
- [Android 0.19 recording validation](docs/android-recording-validation.md): WAV/M4A capture, recovery, emulator evidence and remaining physical timing checks.
- [Android 0.2 MIDI/SF2 validation](docs/android-midi-validation.md) and [historical starter validation](docs/android-validation.md).
- [Android 0.3 validation](docs/android-lyrics-controls-validation.md) and [lyrics/controls decision](docs/decisions/0003-embedded-lyrics-and-midi-controls.md).
- [Android 0.4 SQLite validation](docs/android-sqlite-validation.md) and [storage decision](docs/decisions/0004-android-sqlite-library.md).
- [Android 0.5 validation](docs/android-history-backup-validation.md) and [history/portable-backup decision](docs/decisions/0005-history-and-portable-backups.md).
- [Android 0.6 Wi-Fi validation](docs/android-wifi-validation.md) and [room/queue decision](docs/decisions/0006-android-wifi-reservations.md).
- [Android 0.7 search validation](docs/android-search-validation.md) and [paged-search decision](docs/decisions/0007-paged-library-search.md).
- [Android 0.8 cleanup validation](docs/android-storage-cleanup-validation.md) and [managed-storage decision](docs/decisions/0008-managed-storage-cleanup.md).
- [Android 0.9 song-collection validation](docs/android-song-collection-validation.md) and [compressed-collection decision](docs/decisions/0009-compressed-song-collections.md).
- [Android 0.10 MIDI compatibility validation](docs/android-midi-compatibility-validation.md) and [bounded-recovery decision](docs/decisions/0010-bounded-midi-compatibility.md).
- [Android 0.11 session and FluidSynth validation](docs/android-session-hardening-validation.md), including the suspended-output fix, full-library measurements and remaining acceptance gates.
- [Kara-okay Android architecture/features](docs/research/kara-okay-1.8.0-android-overview.md): evidence behind the prioritized feature backlog.
- [Reference application analysis](docs/research/reference-analysis.md): observations and limitations from KARA-OKAY's release packages.
- [Reference evidence bundle](docs/research/reference-evidence.zip).

## Proposed stack

- Kotlin Multiplatform and Compose for shared application logic and UI.
- Native FluidSynth/Oboe MIDI playback through C++/JNI.
- SQLite for local data.
- A local HTTP API and browser remote for Wi-Fi reservations.

Finalize dependency versions, device targets and the audio backend during the first milestone. Architecture recommendations in the guide are proposals until validated by that prototype.

## First release

MIDI/KAR + SF2 playback, synchronized lyrics, offline library/search, persistent queue, MIDI key/tempo changes, MP3 + LRC at normal speed, favorites/history, and a phone browser remote.

Recording, microphone scoring, DJ decks, Bluetooth and advanced device support follow in later releases.

## Working locally

Requirements: JDK 17, Android SDK platform 35/build tools 35.0.0, NDK 27.2.12479018, CMake 3.22.1, and an Android 7.0+ (API 24+) **ARM64 device or x86_64 emulator**. Gradle can install the pinned native tools when SDK licenses are already accepted. Set `JAVA_HOME` and `ANDROID_HOME`, or configure the SDK using Android Studio's local settings. The Gradle Wrapper and pinned dependency versions are included.

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :core:jvmTest :app:lintDebug
.\gradlew.bat :app:installDebug
```

On Windows, `powershell -ExecutionPolicy Bypass -File tools/run-android.ps1` launches the project-local **SingAlong** emulator, installs the debug APK, and opens the app. An x86_64 system image must already be installed. If no APK exists, the script builds it first. After source changes, run `assembleDebug` again before using this launcher. The emulator uses port 5556; its data stays under the ignored `work/` folder. On an 8 GB machine, finish the build and run `.\gradlew.bat --stop` before starting the emulator.

Open the project root in Android Studio, sync Gradle, select `app`, and run it on your emulator. The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`.

Tap **Meet your stage** for the recorded demo, or play **First Light (MIDI)** from the library for native synthesis. Under **Settings → Sound & microphone → Your MIDI sound**, you can import an SF2 bank or select **Use GeneralUser GS** to return to the bundled bank. Imported soundfonts are validated and copied into private app storage. Updates switch the previous bundled tone to GeneralUser GS and preserve imported selections.

Use **Import songs** for MID/MIDI/KAR, MP3, WAV, M4A, AAC, FLAC, OGG, or Opus files. Recorded-media codec availability depends on the device. MIDI supports standard type 0/1 PPQ files; type 2 and SMPTE timing are rejected. MIDI files are limited to 8 MB, 150,000 events, one hour, and 512 channel events per 10 ms. SF2 import supports files up to 1.5 GiB. For banks over 64 MiB, FluidSynth prepares the song's presets before playback with a 256 MiB read budget. Compressed SF3 and ROM-backed samples are unsupported.

Some damaged MIDI sources can play with a stage notice: a fully verified malformed lyric-only suffix is skipped, or an out-of-range final note-off for a key never played is ignored. Source files stay unchanged. Missing embedded lyrics can be replaced with an LRC file. Actual notes beyond one hour remain unsupported; the player does not guess their intended timing.

MIDI lyric events (FF05) and common KAR text events (FF01) are extracted automatically, with timed syllables, line breaks and UTF-8/Windows-1252 decoding. **First Light (MIDI)** demonstrates this without an LRC file. Other legacy encodings and proprietary karaoke extensions are not supported yet.

On the stage, scroll down to **Make it your key**: adjust MIDI pitch by −12 to +12 semitones and tempo from 50–150%. Both work during playback or while paused and are saved per song. Drum channel 10 keeps its pitch. Tempo changes the event clock while synthesized pitch stays the same. Recorded audio uses normal pitch and speed.

From a song's menu, choose **Add LRC lyrics**, then select a UTF-8 timestamped LRC file. LRC takes priority over embedded lyrics; **Use embedded lyrics** switches back. **Lyric timing** adjusts either lyric source by up to ±5 seconds in 50 ms steps, saved per song. Positive values show words later; negative values show them earlier. Offsets use source song time, so their wall-clock duration scales with MIDI tempo. Tap **+** to reserve songs; the queue can advance between MIDI and recorded audio.

The prototype keeps the screen awake during playback and pauses when you leave the app. Rotation keeps the active player; a process restart restores the selected song paused at the beginning, plus the library, favorites, pending queue, key, tempo and lyric offsets. Imported audio stays in its original location using persisted Android document permissions. Moving/deleting that file can require importing it again.

Library data uses `databases/singalong-library.db` (SQLite schema 9). JSON schemas 1–3 and SQLite schemas 1–8 migrate transactionally, preserving IDs, order, lyrics, settings, history, singers, receipts and soundfont paths. Schema 5 adds song numbers, playlists and folders. Schema 6 stores stage appearance, schema 7 stores per-song MIDI melody settings, schema 8 stores the equalizer, and schema 9 stores video-song presentation and the Stage background. Original JSON files remain migration sources rather than live backups. Damaged/newer databases are preserved and library changes remain disabled until recovery. Storage/search run off the UI/audio thread. Search returns 50 metadata results per page. **Load more songs** reaches later matches, and catalog changes restart paging.

Open **History** for the latest 1,000 started sessions, outcomes and replay. Pause/resume and seek stay in one session. A process restart marks unfinished sessions Interrupted. **Clear finished history** keeps an active session.

Open **Settings → Library & storage** to **Export backup** or **Restore backup**. Portable ZIP backups include media, SF2, lyrics, favorites, playlists, song numbers, history, queue and settings. Limits are 512 MB total file payload, 256 MB per recorded-audio file, 64 MiB per SF2 and 10,000 songs. Select GeneralUser GS before exporting if your active bank exceeds the backup limit. All source files must be readable. Restore checks the archive and shows a review before replacing the library. Restored files are copied into private storage and playback restores paused, without needing the original files or Android document grants. A valid restore needs temporary space for both the archive and its extracted payload. See the decision above for commit/cancellation limits and retained managed files.

`core/` is Kotlin Multiplatform (currently a JVM target), with platform-independent models, bounded MIDI/tempo-map parsing, SF2 admission checks, and LRC parsing. `app/` contains Android storage, playback, lifecycle, and Compose UI adapters; `native/audio/` contains the SF2 renderer, Oboe output, and JNI boundary. Recreate fixtures with `python tools/generate_demo.py` and `python tools/generate_midi_fixtures.py`; their music, samples, and lyrics were created for this project.

In **Settings → Library & storage**, choose **Review unused copies** below backups to inspect old private media/soundfont copies. The review shows counts and size; **Remove unused copies** confirms removal. Current library files, selected soundfonts and files in use are protected; changed files are kept. Originals, cache/staged backups and unknown files remain outside cleanup. Playback can continue; new import/backup work waits until the review is dismissed or cleanup finishes.

To add a large local MIDI library, choose **Library → Bring your song collection → Import song collection (ZIP)**. A MIDI/KAR ZIP up to 1 GiB/50,000 songs is copied into private storage, indexed by filename title/artist and kept compressed; lyrics load when a song is selected. Existing songs, favorites, history, settings and queue are retained, and repeated entries are skipped. Playback stops and the Wi-Fi room closes during installation. The prepared 47,904-song package is described in the 0.9 validation note; the 0.10 compatibility note tracks its source exceptions. Keep the original collection ZIP separately: the current 10,000-song/512 MB portable-backup limits cannot export this entire library.

**Library → Keypad** finds a song by its number. Numbers are assigned on upgrade or import, and **Edit song number** is in each song's options menu. Choose **Add to playlist** from that menu. Open **Library → Playlists** to reorder songs or queue a whole playlist when it fits in the 200-song queue.

**Library → Folders → Choose folder** scans supported files and subfolders. Review additions, duplicate copies, unreadable files and missing songs before applying the changes. **Rescan** checks a saved folder, and **Reconnect** restores access or lets you choose its new location. Missing songs keep their numbers, favorites, history and playlist entries. A scan supports up to 10,000 directory entries, 16 levels of nesting and 8 GiB of file reads. Portable restore keeps the song files and playlists in private storage. Folder links and Android grants are local to the device.

Open **Settings → Stage & lyrics → Customize lyrics** to preview a preset or adjust font, size, colors, outline and vertical placement. **Stage settings** on Stage opens the same section. Save once to apply the style across songs. Portable backups include stage appearance. Choose **Off**, **3 seconds**, or **5 seconds** for the visual count-in. It uses the existing intro and lyric offset to count down to the first sung line. Songs with lyrics at the start begin immediately.

On a MIDI or KAR song, open **Stage → Melody guide**. Automatic selection uses an explicit track label and a channel that carries notes only from the labeled melody tracks. Choose a channel manually when the file has no clear label. **Mute melody** stops notes on that channel while the other channels keep playing. **Guide on** brings it back on the next note. Channel and mute settings are saved per song and included in portable backups.

**Skip interlude** appears in Stage during a marked break with a known ending. SingAlong reads explicit interlude markers from MIDI/KAR and bracketed annotations in LRC. Add `[00:04][Interlude]` at the start of an LRC break. The next sung cue or a timestamped `[Interlude end]` closes the interval. Skipping lands two source seconds before that ending.

In **Settings → Sound & microphone → Equalizer**, adjust Bass, Mid and Treble from −6 to +6 dB or choose **Reset to flat**. These settings apply across songs and are included in backups. The equalizer processes synthesized MIDI and recorded audio decoded to supported PCM. Boosts lower the overall gain to leave headroom.

**Import songs** also accepts MP4/M4V, WebM, MKV and 3GP videos. Video songs share the queue, playback controls and history with MIDI and audio. Stage fits the full video frame and shows attached LRC lyrics when available. Codec support depends on the Android device. [Media3 supported formats](https://developer.android.com/media/media3/exoplayer/supported-formats)

In **Settings → Stage & lyrics → Stage background**, choose an image or video up to 128 MiB. Video backgrounds support up to 1080p, loop silently and pause with the song. Use **Fit** or **Fill** to adjust the background, or **Remove background** to return to the default colors. A video song displays its own video. Backgrounds are copied into private storage and included in portable backups. Backups containing video songs or a background use manifest version 3, which requires SingAlong 0.17 or newer.

Tap **Stage → Maximize Stage** to fill the screen with lyrics, video or the chosen background. Rotate the phone for landscape. **Exit full screen** or Android Back returns to the normal Stage. Play/Pause, Stop and Next remain available in the maximized view.

Set microphone gain and optional voice timing under **Settings → Sound & microphone → Microphone**. Then choose **Stage → Record your performance → Record from beginning** and allow microphone access. **Microphone settings** on Stage opens the same preferences. Use headphones to avoid picking up the backing twice. **Save take** keeps the recording while playback continues; **Discard** removes the current take. Pause, seek, key/tempo changes, Stop, Next, song completion and leaving the app finish the take. Rotation and maximizing Stage keep it active. There is no live microphone monitoring.

**Stage → My recordings** replays, shares or deletes takes. WAV captures are mixed to 48 kHz stereo; **Export & share M4A** creates an AAC copy while preserving the WAV. Interrupted takes recover when the app next opens; failed recovery retains the source files and offers a retry. Recordings stay on this device and are separate from portable song backups. Share a take to keep another copy. Limits are ten minutes per take and admission limits of 50 takes / 1 GiB. Recording starts with at least 64 MiB free and stops below 16 MiB; mixing may need more free space.

Voice timing defaults to zero and is **uncalibrated**. Negative values move the recorded voice earlier; positive values move it later, up to 500 ms. Gain and timing preferences are saved locally. Physical input/output latency, device changes and longer-session drift still require measurement. See the [recording decision](docs/decisions/0012-recording-and-export.md).

Open **Settings → Wi-Fi room → Start room** on a private Wi-Fi/Ethernet network; Queue also provides a **Wi-Fi room** shortcut. Guests join the same network, scan the QR or enter the displayed address, and enter the six-digit room code in their browser. The code lasts ten minutes; **New code** refreshes it without signing out existing guests. Up to eight guests can search and reserve with singer names, with live queue/now-playing updates. Guests cannot control playback. Queue menus let the host edit names and move songs; **Clear queue** requires confirmation and keeps the current song playing.

Paired guests see the current and upcoming timed lyrics under **On Stage**. Embedded MIDI/KAR syllables highlight when timing is available, and the phone follows the host’s pause, seek, tempo, and lyric offset. **Share live lyrics** is on when a room starts. The host can switch it off from the Wi-Fi room dialog.

Keep SingAlong open while hosting. Backgrounding, stopping the room or changing its network signs guests out; rotation keeps the room. The screen stays awake while hosting. Local HTTP is unencrypted, so use trusted Wi-Fi; router client isolation may prevent connection. Browser search supports Load more and query retries without re-pairing. Reservations wait for durable storage and browser retries reuse their saved request ID for 24 hours. New reservations stop at 200 queued songs. Backup format 2 preserves singers and still reads format 1; older app versions cannot restore format 2.

See the [FluidSynth build and source notes](native/third_party/fluidsynth/README.md) for the pinned synthesizer and SoundFont. FluidSynth, GeneralUser GS, Oboe, NanoHTTPD and ZXing notices are available through **Open source licenses** in the library.
