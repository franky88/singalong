"""Combine local verified MIDI ZIP packs into one offline import ZIP; never extract to disk."""
import argparse
import collections
import hashlib
import json
import pathlib
import time
import zipfile

parser = argparse.ArgumentParser()
parser.add_argument("source", type=pathlib.Path)
parser.add_argument("output", type=pathlib.Path)
args = parser.parse_args()
receipt = json.loads((args.source / "download-receipt.json").read_text(encoding="utf-8"))
if not receipt.get("complete"):
    raise ValueError("Source download must be complete")
if args.output.exists() or args.output.with_suffix(args.output.suffix + ".part").exists():
    raise ValueError("Choose a new output file")
args.output.parent.mkdir(parents=True, exist_ok=True)
partial = args.output.with_suffix(args.output.suffix + ".part")
names, formats, divisions = set(), collections.Counter(), collections.Counter()
renamed = []
started, count = time.monotonic(), 0
with zipfile.ZipFile(partial, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as destination:
    for pack in receipt["verified_packs"]:
        source = args.source / pack["filename"]
        with source.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != pack["sha256"]:
                raise ValueError("Source hash mismatch: " + pack["filename"])
        with zipfile.ZipFile(source) as archive:
            for entry in archive.infolist():
                if entry.is_dir():
                    continue
                path = pathlib.PurePosixPath(entry.filename)
                if path.is_absolute() or ".." in path.parts or "\\" in entry.filename or path.suffix.lower() not in (".mid", ".midi", ".kar"):
                    raise ValueError("Unexpected or duplicate member: " + entry.filename)
                # Five source names contain a repeatedly misdecoded fi ligature.
                # Repair display names only; source MIDI bytes are streamed unchanged.
                safe_name = entry.filename.replace("\u00e3\u00af\u00c2\u00ac\u00c2\u0081", "fi")
                safe_name = "".join("_" if ord(c) < 32 or 127 <= ord(c) <= 159 or c == ":" else c for c in safe_name)
                if safe_name in names or not 1 <= len(safe_name) <= 512 or any(not part.strip() or part in (".", "..") for part in safe_name.split("/")):
                    raise ValueError("Unsafe or colliding normalized member name")
                names.add(safe_name)
                if safe_name != entry.filename:
                    renamed.append({"original": entry.filename, "normalized": safe_name})
                with archive.open(entry) as input:
                    prefix = input.read(14)
                    if len(prefix) != 14 or prefix[:4] != b"MThd":
                        raise ValueError("Invalid MIDI header: " + entry.filename)
                    formats[int.from_bytes(prefix[8:10], "big")] += 1
                    divisions["SMPTE" if prefix[12] & 128 else "PPQ"] += 1
                    info = zipfile.ZipInfo(safe_name, entry.date_time)
                    info.compress_type = zipfile.ZIP_DEFLATED
                    info.external_attr = 0o100600 << 16
                    with destination.open(info, "w") as output:
                        output.write(prefix)
                        while block := input.read(256 * 1024):
                            output.write(block)
                count += 1
        print(f"Combined {pack['filename']}: {count:,} MIDI files", flush=True)
partial.rename(args.output)
with args.output.open("rb") as stream:
    digest = hashlib.file_digest(stream, "sha256").hexdigest()
result = {"filename": args.output.name, "songs": count, "bytes": args.output.stat().st_size,
          "sha256": digest, "midi_formats": dict(formats), "timing": dict(divisions),
          "renamed_entries": renamed,
          "elapsed_seconds": round(time.monotonic() - started, 3)}
args.output.with_suffix(".json").write_text(json.dumps(result, indent=2), encoding="utf-8")
print(json.dumps(result, indent=2), flush=True)
