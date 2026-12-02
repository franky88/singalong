"""Original MIDI + small SF2 fixtures. No external recordings or sound banks.

The SF2 contains one looping additive waveform; it is a sound check, not a GM bank.
"""
import math
from pathlib import Path
import struct

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"


def chunk(tag, data):
    return tag.encode() + struct.pack("<I", len(data)) + data + (b"\0" if len(data) & 1 else b"")


def listing(kind, children):
    return chunk("LIST", kind.encode() + b"".join(children))


def name(text):
    return text.encode("ascii")[:19].ljust(20, b"\0")


def vlq(value):
    result = [value & 127]
    while value > 127:
        value >>= 7
        result.insert(0, (value & 127) | 128)
    return bytes(result)


def generate():
    ASSETS.mkdir(parents=True, exist_ok=True)
    sample_count = 84 * 32
    samples = [round(24000 * (math.sin(i * 2 * math.pi / 84) +
               .15 * math.sin(i * 4 * math.pi / 84) + .06 * math.sin(i * 6 * math.pi / 84)) / 1.21)
               for i in range(sample_count)] + [0] * 46
    smpl = struct.pack("<" + "h" * len(samples), *samples)
    phdr = struct.pack("<20sHHHIII", name("SingAlong Basic"), 0, 0, 0, 0, 0, 0)
    phdr += struct.pack("<20sHHHIII", name("EOP"), 0, 0, 1, 0, 0, 0)
    inst = struct.pack("<20sH", name("Original Wave"), 0) + struct.pack("<20sH", name("EOI"), 1)
    generators = [(34, -10000), (38, -4200), (48, 40), (54, 1), (58, 60), (53, 0)]
    igen = b"".join(struct.pack("<Hh", op, amount) for op, amount in generators) + b"\0" * 4
    shdr = struct.pack("<20sIIIIIBbHH", name("Original Wave"), 0, sample_count,
                       84 * 4, 84 * 28, 22050, 60, -6, 0, 1)
    shdr += struct.pack("<20sIIIIIBbHH", name("EOS"), len(samples), len(samples),
                        len(samples), len(samples), 22050, 60, 0, 0, 1)
    info = listing("INFO", [chunk("ifil", struct.pack("<HH", 2, 1)),
        chunk("INAM", b"SingAlong Basic\0"), chunk("ISFT", b"SingAlong fixture generator\0")])
    sdta = listing("sdta", [chunk("smpl", smpl)])
    pdta = listing("pdta", [chunk("phdr", phdr), chunk("pbag", struct.pack("<HHHH", 0, 0, 1, 0)),
        chunk("pmod", b"\0" * 10), chunk("pgen", struct.pack("<HHHH", 41, 0, 0, 0)),
        chunk("inst", inst), chunk("ibag", struct.pack("<HHHH", 0, 0, len(generators), 0)),
        chunk("imod", b"\0" * 10), chunk("igen", igen), chunk("shdr", shdr)])
    (ASSETS / "singalong_basic.sf2").write_bytes(chunk("RIFF", b"sfbk" + info + sdta + pdta))

    tempo = b"\0\xff\x51\x03\x07\xa1\x20\0\xff\x2f\0"
    melody = [60, 64, 67, 69, 67, 64, 62, 60, 65, 69, 72, 69, 67, 64, 62, 60]
    notes = b"\0\xc0\0"
    for pitch in melody * 4:
        notes += b"\0\x90" + bytes([pitch, 96]) + vlq(432) + b"\x80" + bytes([pitch, 0])
        notes += vlq(48) + b"\xff\x01\0"  # Short articulation gap, no independent clock.
    notes += b"\0\xff\x2f\0"
    # Each word is a timed syllable cue. The two formats exercise FF05 and common KAR FF01.
    lines = ["Take a breath, let the day go", "Find a note and let it glow",
             "Just your voice, a little light", "Make a little room tonight",
             "Every note can start a story", "Every room can be a stage",
             "Sing it softly, sing it loudly", "Here's to songs we haven't made"]
    def lyric_track(kind):
        result, previous = b"", 0
        cues = [(0, "@KMIDI KARAOKE FILE"), (0, "@TFirst Light"), (0, "@TSingAlong original demo")]
        for index, line in enumerate(lines):
            words = line.split()
            for word_index, word in enumerate(words):
                tick = index * 3840 + word_index * 3840 // len(words)
                text = ("/" if word_index == 0 else "") + word + (" " if word_index < len(words)-1 else "")
                cues.append((tick, text))
        cues.append((30240, "/♪"))
        for tick, text in cues:
            encoded = text.encode("utf-8")
            result += vlq(tick - previous) + bytes([255, kind]) + vlq(len(encoded)) + encoded
            previous = tick
        return result + vlq(30720 - previous) + b"\xff\x2f\0"
    for filename, kind in (("first_light.mid", 5), ("first_light.kar", 1)):
        midi = b"MThd" + struct.pack(">IHHH", 6, 1, 3, 480)
        for track in (tempo, notes, lyric_track(kind)):
            midi += b"MTrk" + struct.pack(">I", len(track)) + track
        (ASSETS / filename).write_bytes(midi)
    print("Generated original SF2 and 32-second MIDI/KAR fixtures with embedded syllables.")


if __name__ == "__main__":
    generate()
