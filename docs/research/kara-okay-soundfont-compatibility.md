# Kara-okay soundfonts and SingAlong 0.9 compatibility

Checked 5 November 2026 against the live catalog used by the supplied Android 1.8.0 APK and the current SingAlong source. Sizes below are decimal MB/GB. SingAlong's UI says 64 MB; its actual cap is 67,108,864 bytes (64 MiB).

## Banks found

| Catalog label | Embedded SF2 `INAM` | Declared bytes | Size | Current SingAlong import |
|---|---|---:|---:|---|
| Basic | GeneralUser GS 2.0.3 BETA | 32,319,396 | 32.3 MB | Within size cap, but original file fails one sample-loop validation check |
| Classic (catalog default) | reSAM 16.sf2 | 98,574,116 | 98.6 MB | Rejected by size cap |
| Major | KaraOke_King.sf2 | 486,788,520 | 486.8 MB | Rejected by size cap |
| Dreamsam | SGM-V2.01 | 1,323,085,196 | 1.32 GB | Rejected by size cap |

These are observed labels/header strings, not proof that the files are unmodified upstream releases. In particular, Dreamsam's internal name does not establish equivalence with a separately downloaded SGM-V2.01 bank. Major's header declares SF2 version 2.4; the others declare 2.1. Major and Dreamsam are marked optional/layered in the catalog. Kara-okay's [published 1.8 notes](https://github.com/PrinceSanguan/KARA-OKAY#-new-in-18-phone-and-tv) also name Classic, Major and Dreamsam.

## Actual Basic-bank tests

The complete Basic file was downloaded and matched catalog SHA-256 `9575028c7a1f589f5770fccc8cff2734566af40cd26ed836944e9a5152688cfe`. Only 65,536-byte headers were fetched from each larger bank; their full data and hashes were not verified.

SingAlong's compiled shared `SoundFontValidator` rejected the original Basic file with `Invalid or ROM-backed SF2 sample.` A focused table inspection isolated one cause, not a ROM sample:

- Sample index 424, `Orchestra Hit-2xt`, sample type 1.
- Sample start/end: 8,089,900 / 8,095,001.
- Loop start/end: 8,089,900 / 8,095,002.
- The loop end exceeds the sample end by one sample.

A separate Android x86_64 harness compiled against the exact vendored TinySoundFont header loaded the original bank. At 44.1 kHz stereo, -8 dB output gain, velocity 0.7 and a 100 ms middle-C probe per GM program, all 128 bank-0 programs produced finite, nonzero PCM. It found 287 presets and 13 drum kits; a standard drum-kit bass-drum probe also produced PCM. This bypasses the importer for diagnosis and does not make the original file importable.

## Separately corrected candidate

A local copy, `artifacts/kara-soundfont-compatibility/GeneralUser-GS-Kara-Basic-loopfix.sf2`, changes only that sample's loop-end field to 8,095,001. Exactly one stored byte differs (file offset 32,296,566). PCM sample data and all other bank data are unchanged. The original downloaded bank is retained separately.

- Corrected SHA-256: `283fe0fbd56a5b93f2ed194554d936a3259b1fa08e5fa15884c7801a8f9442be`.
- Current SingAlong validator: **passes**.
- Same standalone native test: **loads**, 287 presets, **128/128 GM programs with nonzero finite PCM**, 13 drum kits and a nonzero drum probe.
- Maximum melodic probe peak: 0.62175649; drum probe peak: 0.19329177.

This is a modified test candidate, not the publisher's original asset. The embedded GeneralUser GS license/source text accompanies it in `GeneralUser-GS-license-and-source.txt`; the exact edit is recorded in `loopfix-record.json`. Import it through **Library → Your MIDI sound → Choose soundfont**. Tests did not change the app's selected bank or its 47,904-song collection.

## Sound and engine limits

Kara-okay uses BASSMIDI. Its retained `BassKaraokeEngine.open(base, top)` and `applyMapping` disassembly shows base/top font handles mapped to `BASS_MIDI_StreamSetFonts`. SingAlong 0.9 selects one bank and uses TinySoundFont.

The shipped TinySoundFont header explicitly lists modulators, chorus-send and reverb-send generators as unimplemented. This Basic bank contains 448 preset modulators and 1,808 instrument modulators. Passing loading/note probes therefore does **not** establish equivalent sound to Kara-okay, full MIDI-controller/GS behavior or correct rendering of every instrument articulation. The [GeneralUser author's compatibility notes](https://www.schristiancollins.com/generaluser) likewise distinguish fully compliant synths from the legacy SoftSynth edition.

Classic is the closest named target for reproducing Kara-okay's advertised new default sound, but it currently requires larger-bank import/validation and memory work, followed by renderer/sound tests. Raising the byte cap alone does not establish compatibility. Major/Dreamsam also require substantial memory and investigation of the layered-bank behavior; their complete SF2 structures and rendering were not tested here.

## Evidence

- Fresh catalog: `artifacts/kara-soundfont-compatibility/catalog-soundfonts.json`, catalog version `91e7a76ff8f84b9b`, checked at 12:04:30 UTC on 5 November. Complete catalog response SHA-256: `5ae7290218be01b7475c6a08fe5a0b9773997195cea04e533cd7b95ed515dba7`. Request headers follow the matching retained APK evidence; keys/signed URLs are not reproduced here.
- Exact APK identity and retained SDK disassembly: [Android overview](kara-okay-1.8.0-android-overview.md). Existing evidence was reused; no REA configuration/provider installation was needed. Download, RIFF inspection and native probes are shell observations, not new REA Evidence records.
- `font-inspection.json`, `basic-tables.json`, `validator-diagnosis.json`, `basic-admission-error.txt`, `basic-native-probe.json`, `corrected-admission.json`, `corrected-native-probe.json` and `loopfix-record.json` in that artifact directory.
- Reproduction harnesses: `Sf2AdmissionProbe.java`, `font_probe.c`; compiler: existing Android NDK 27.2.12479018, target x86_64 Android API 24. The native harness runs separately from the installed app, with no device-audio output or app-setting changes. Physical ARM64 and listening tests remain open.
