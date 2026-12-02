"""Validate an in-place 0.3/schema-3 -> 0.4 SQLite upgrade on the project test emulator.

Does not clear app data. Stops/restarts the app and saves test-library evidence under artifacts/.
Run after building 0.4 while 0.3 is installed with a populated demo library.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.singalong.app"
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--serial", default="emulator-5556")
args = parser.parse_args()
assert args.serial.startswith("emulator-"), "Use an isolated emulator for this verification."
sdk = Path(os.environ.get("ANDROID_HOME", Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"))
adb_path = sdk / "platform-tools/adb.exe"
artifacts = ROOT / "artifacts"
artifacts.mkdir(exist_ok=True)


def adb(*command, check=True):
    result = subprocess.run([str(adb_path), "-s", args.serial, *command], stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, check=check)
    return result.stdout


def private_file(name):
    return adb("exec-out", "run-as", PACKAGE, "cat", name)


adb("shell", "am", "force-stop", PACKAGE)
legacy_bytes = private_file("files/library-v1.json")
legacy = json.loads(legacy_bytes)
assert legacy["version"] == 3, "This verifier expects a schema-3 library from Android 0.3."
(artifacts / "phase4-legacy-upgrade.json").write_bytes(legacy_bytes)
adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
deadline = time.monotonic() + 45
while True:
    adb("shell", "uiautomator", "dump", "/sdcard/singalong-upgrade-ui.xml", check=False)
    raw_ui = adb("shell", "cat", "/sdcard/singalong-upgrade-ui.xml", check=False)
    try:
        ui = ET.fromstring(raw_ui)
        texts = {node.get("text") for node in ui.iter("node")}
    except ET.ParseError:
        texts = set()  # The cold-start window may not yet have an accessible hierarchy.
    if f"All songs · {len(legacy['songs'])}" in texts:
        break
    assert time.monotonic() < deadline, "Upgraded library did not finish loading."
    time.sleep(.5)
adb("shell", "am", "force-stop", PACKAGE)
assert private_file("files/library-v1.json") == legacy_bytes, "Migration changed its source."
database_path = artifacts / "phase4-upgraded-library.db"
database_path.write_bytes(private_file("databases/singalong-library.db"))
for suffix in ("-wal", "-shm"):
    remote_path = "databases/singalong-library.db" + suffix
    local_path = Path(str(database_path) + suffix)
    if adb("shell", "run-as", PACKAGE, "ls", remote_path, check=False).strip() == remote_path.encode():
        local_path.write_bytes(private_file(remote_path))
    elif local_path.exists():
        local_path.unlink()

with sqlite3.connect(database_path) as db:
    db.row_factory = sqlite3.Row
    assert db.execute("PRAGMA user_version").fetchone()[0] == 1
    assert db.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    assert not db.execute("PRAGMA foreign_key_check").fetchall()
    songs = db.execute("SELECT * FROM songs ORDER BY position,id").fetchall()
    assert len(songs) == len(legacy["songs"])
    for row, song in zip(songs, legacy["songs"]):
        for column, key, default in (("id", "id", None), ("title", "title", None),
                ("artist", "artist", None), ("uri", "uri", None), ("lrc", "lyrics", ""),
                ("favorite", "favorite", False), ("demo", "demo", False), ("format", "format", "AUDIO"),
                ("lyric_encoding", "lyricEncoding", None), ("lyric_offset_ms", "lyricOffsetMs", 0),
                ("midi_transpose", "midiTranspose", 0), ("midi_tempo_percent", "midiTempoPercent", 100)):
            assert row[column] == song.get(key, default), (song["id"], column, row[column], song.get(key, default))
        embedded = song.get("embeddedLyrics", {})
        assert row["embedded_title"] == embedded.get("title")
        assert row["embedded_artist"] == embedded.get("artist")
        actual_lines = db.execute("SELECT * FROM lyric_lines WHERE song_id=? ORDER BY position", (song["id"],)).fetchall()
        assert len(actual_lines) == len(embedded.get("lines", []))
        for line_index, (actual, expected) in enumerate(zip(actual_lines, embedded.get("lines", []))):
            assert actual["start_ms"] == expected["startMs"] and actual["text"] == expected["text"]
            actual_spans = db.execute("SELECT start_ms,text FROM lyric_spans WHERE song_id=? AND line_position=? ORDER BY position",
                                     (song["id"], line_index)).fetchall()
            assert [tuple(span) for span in actual_spans] == [(span["startMs"], span["text"]) for span in expected["spans"]]
    queue = db.execute("SELECT id,song_id FROM queue_entries ORDER BY position,id").fetchall()
    assert [tuple(row) for row in queue] == [(entry["id"], entry["songId"]) for entry in legacy["queue"]]
    state = db.execute("SELECT * FROM library_state WHERE id=1").fetchone()
    assert state["current_song_id"] == (legacy.get("currentSongId") or None)
    font = legacy.get("soundFont", {"name": "SingAlong Basic", "path": "asset:///singalong_basic.sf2", "presets": 1})
    assert (state["font_name"], state["font_path"], state["font_presets"]) == (font["name"], font["path"], font["presets"])

adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
report = {"result": "passed", "legacySha256": hashlib.sha256(legacy_bytes).hexdigest(),
          "songs": len(legacy["songs"]), "queueEntries": len(legacy["queue"]),
          "currentSongId": legacy.get("currentSongId"), "sourceUnchanged": True,
          "allSongFieldsLyricsSpansOrderAndSoundFontMatch": True, "integrityCheck": "ok",
          "foreignKeyViolations": 0}
(artifacts / "phase4-upgrade-verification.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
print(json.dumps(report))
