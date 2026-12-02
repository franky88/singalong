# Original test fixtures

The fixtures below were created for SingAlong. They contain no third-party recordings, fonts, or reference-application assets.

| File | Source | Purpose |
|---|---|---|
| `first_light.wav` | `tools/generate_demo.py` | Original 32-second additive-synthesis instrumental |
| `first_light.lrc` | Authored lyric prompts in app assets | Line timing and playback-stage checks |
| `first_light.mid` | `tools/generate_midi_fixtures.py` | Type-1, PPQ 480, 120 BPM, original melody, 32-second event timeline |
| `singalong_basic.sf2` | `tools/generate_midi_fixtures.py` | One preset/instrument, original looping additive waveform, SF2 2.1 tables |

The MIDI and recorded demo share melody and line timing. The tiny SF2 is a sound-check fixture; it does not represent a General MIDI catalog. Test imports make permitted copies of these files through Android's document providers. Native library licenses and revision information are separate from these original music fixtures.
