"""Regenerate SingAlong's original, instrumental 32-second sound-check fixture.

Only Python's standard library is used. Music and lyric prompts were created for
this project; there are no sampled recordings or third-party music assets.
"""

from pathlib import Path
import array
import math
import sys
import wave

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
SAMPLE_RATE = 22050
MELODY = [60, 64, 67, 69, 67, 64, 62, 60, 65, 69, 72, 69, 67, 64, 62, 60]
CHORDS = [(48, 52, 55), (45, 48, 52), (41, 45, 48), (43, 47, 50)]


def generate():
    ASSETS.mkdir(parents=True, exist_ok=True)
    samples = array.array("h")
    for frame in range(SAMPLE_RATE * 32):
        time = frame / SAMPLE_RATE
        note_index = int(time * 2) % len(MELODY)
        note_time = time % 0.5
        envelope = min(note_time / 0.015, 1) * math.exp(-note_time * 4)
        frequency = 440 * 2 ** ((MELODY[note_index] - 69) / 12)
        lead = math.sin(2 * math.pi * frequency * time) * envelope * 0.18
        chord = CHORDS[int(time / 4) % len(CHORDS)]
        pad = sum(math.sin(2 * math.pi * 440 * 2 ** ((note - 69) / 12) * time)
                  for note in chord) * 0.035
        fade = min(time / 0.03, 1, (32 - time) / 0.8)
        samples.append(int(max(-1, min(1, (lead + pad) * fade)) * 32767))
    if sys.byteorder != "little":
        samples.byteswap()
    with wave.open(str(ASSETS / "first_light.wav"), "wb") as output:
        output.setparams((1, 2, SAMPLE_RATE, 0, "NONE", "not compressed"))
        output.writeframes(samples.tobytes())
    print(f"Generated {ASSETS / 'first_light.wav'}")


if __name__ == "__main__":
    generate()
