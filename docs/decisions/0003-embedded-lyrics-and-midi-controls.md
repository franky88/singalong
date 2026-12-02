# Embedded lyrics and MIDI controls

Date: 4 November 2026. Android prototype 0.3. Extends the [native backend decision](0002-android-midi-sf2-prototype.md).

## Lyrics

Parse FF05 lyric events and common Soft Karaoke FF01 text in the shared MIDI parser. Both pass through the same merged PPQ tempo map as channel events. Prefer a useful FF05 track; otherwise choose a KAR text track identified by headers or line markers. Select one track deterministically to avoid displaying duplicate text from alternative tracks. Preserve cue times as syllable spans inside normalized lines.

Handle `/`, `\`, carriage returns, newlines and form feeds as line boundaries; skip `@` headers, reading `@T` title and artist. Join consecutive syllables without inventing spaces. Decode a whole candidate track as strict UTF-8 when valid, otherwise Windows-1252. Other legacy code pages, full RP-026 language extensions and proprietary XF streams are outside this prototype. Ordinary text/copyright events without karaoke markers are not treated as lyrics. Text admission is bounded to 1 MB and 20,000 cues within the existing MIDI budget.

The stage colors syllables whose cue time has passed, with upcoming syllables dimmed. External UTF-8 LRC is an explicit override. Users can switch back to embedded lyrics without reimporting a song. Existing imported MIDI gains cached embedded lyrics the next time it is loaded; the bundled demo is refreshed during upgrade.

## Controls and clock

Key is −12…+12 semitones. Apply the key as TinySoundFont channel tuning, independent of note identity and file-authored RPN tuning. This retunes active voices and keeps original note-off, sustain and pitch-wheel semantics. Exclude channel 10 (zero-based channel 9) from the user shift. MIDI controller messages restore authored tuning before being processed, then reapply the user shift.

Tempo is 50…150% of the file's tempo map. Render synth envelopes and samples at the actual output sample rate; advance the event timeline at the chosen ratio. Thus pitch stays constant as event timing changes. Read key and tempo together from an atomic control word at callback boundaries, including changes made while paused/preparing. Rendering retains a fixed one-output-second release tail after the source ends.

Report source song time for lyrics and seeking. A bounded atomic callback history maps queued output frames to source frames across tempo changes, rather than applying the latest ratio to previously queued audio. Subtract the negotiated output buffer to estimate audible progress. This is an estimate, not physical latency calibration or a hardware presentation timestamp. Seek resets the history and synth on the control worker. As in 0.2, sustained notes already underway at a seek target are omitted.

Lyric offset is −5,000…+5,000 ms in 50 ms steps. Compute lyric position as `songPositionMs - lyricOffsetMs`: positive values delay the words. Offset units are source song milliseconds; changing MIDI tempo scales their wall-clock duration. Offset applies to both embedded and LRC lyrics, including recorded audio.

## Persistence

Schema 3 adds embedded lines/spans, detected encoding, lyric offset, key and tempo per song. Upgrade schemas 1/2 with defaults 0 ms, 0 semitones and 100%, preserving song IDs, favorites, reservations, selection, soundfont and LRC overrides. The generated demo's old bundled LRC is replaced with its embedded lyrics; user-supplied LRC remains an override. Continue using the existing atomic library file pending the SQLite phase.

Physical-phone latency, soundfont compatibility, route/focus behavior and long-session audio testing remain open hardware gates. The headless emulator can verify PCM, transport and UI behavior but cannot establish listening quality.
