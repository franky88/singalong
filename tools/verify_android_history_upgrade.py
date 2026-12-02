"""Verify 0.4 SQLite -> 0.5 history migration and process-death recovery on the test emulator.

Requires 0.4 installed with a clean demo library and a freshly built 0.5 APK.
Does not clear data. Exports before/after evidence and starts the original audio demo.
"""
import argparse
import json
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts"
OUT.mkdir(exist_ok=True)
PACKAGE = "com.singalong.app"
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--serial", default="emulator-5556")
parser.add_argument("--recovery-only", action="store_true", help="Reuse the preserved schema-1 snapshot after the upgrade portion already passed.")
args = parser.parse_args()
assert args.serial.startswith("emulator-"), "Use an isolated emulator."
sdk = Path(os.environ.get("ANDROID_HOME", Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"))


def adb(*command, check=True):
    return subprocess.run([str(sdk / "platform-tools/adb.exe"), "-s", args.serial, *command],
                          check=check, stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout


def snapshot(label):
    path = OUT / f"phase5-{label}.db"
    data = adb("exec-out", "run-as", PACKAGE, "cat", "databases/singalong-library.db")
    assert data.startswith(b"SQLite format 3\0"), "Library database was not available."
    path.write_bytes(data)
    for suffix in ("-wal", "-shm"):
        remote = "databases/singalong-library.db" + suffix
        sidecar = Path(str(path) + suffix)
        if adb("shell", "run-as", PACKAGE, "ls", remote, check=False).strip() == remote.encode():
            sidecar.write_bytes(adb("exec-out", "run-as", PACKAGE, "cat", remote))
        elif sidecar.exists():
            sidecar.unlink()
    return path


def hierarchy():
    dumped = adb("shell", "uiautomator", "dump", "/sdcard/phase5-ui.xml", check=False)
    if b"dumped to" not in dumped:
        return None
    raw = adb("shell", "cat", "/sdcard/phase5-ui.xml", check=False)
    try:
        return ET.fromstring(raw)
    except ET.ParseError:
        return None


def wait_for_text(text):
    deadline = time.monotonic() + 45
    while True:
        ui = hierarchy()
        if ui is not None and text in {node.get("text") for node in ui.iter("node")}:
            return ui
        assert time.monotonic() < deadline, f"UI did not show {text}."
        time.sleep(.5)


def launch(count):
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
    return wait_for_text(f"All songs · {count}")


def tap_node(ui, attribute, text):
    node = next(node for node in ui.iter("node") if node.get(attribute) == text)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


adb("shell", "am", "force-stop", PACKAGE)
before_path = OUT / "phase5-before-upgrade.db" if args.recovery_only else snapshot("before-upgrade")
tables = ("songs", "lyric_lines", "lyric_spans", "queue_entries", "library_state")
with sqlite3.connect(before_path) as db:
    assert db.execute("PRAGMA user_version").fetchone()[0] == 1
    before = {table: db.execute(f"SELECT * FROM {table} ORDER BY rowid").fetchall() for table in tables}
    count = len(before["songs"])

if not args.recovery_only:
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
launch(count)
adb("shell", "am", "force-stop", PACKAGE)
after_path = snapshot("after-upgrade")
with sqlite3.connect(after_path) as db:
    assert db.execute("PRAGMA user_version").fetchone()[0] == 2
    for table in tables:
        assert before[table] == db.execute(f"SELECT * FROM {table} ORDER BY rowid").fetchall(), table
    assert db.execute("SELECT count(*) FROM play_history").fetchone()[0] == 0
    assert db.execute("PRAGMA integrity_check").fetchone()[0] == "ok"

ui = launch(count)
tap_node(ui, "content-desc", "Play demo")
wait_for_text("NOW SINGING")
time.sleep(1)
adb("shell", "am", "force-stop", PACKAGE)
active_path = snapshot("unfinished-session")
with sqlite3.connect(active_path) as db:
    active = db.execute("SELECT id,outcome FROM play_history").fetchall()
    assert len(active) == 1 and active[0][1] == "IN_PROGRESS", active

ui = launch(count)
assert "Ready when you are" in {node.get("text") for node in ui.iter("node")}
tap_node(ui, "text", "History")
ui = wait_for_text("Interrupted")
assert ui is not None
assert "Interrupted" in {node.get("text") for node in ui.iter("node")}
adb("shell", "screencap", "-p", "/sdcard/phase5-history.png")
adb("pull", "/sdcard/phase5-history.png", str(OUT / "history-0.5.png"))
adb("shell", "am", "force-stop", PACKAGE)
recovered_path = snapshot("recovered-session")
with sqlite3.connect(recovered_path) as db:
    recovered = db.execute("SELECT id,outcome,finished_at_ms FROM play_history").fetchall()
    assert len(recovered) == 1 and recovered[0][0] == active[0][0] and recovered[0][1] == "INTERRUPTED" and recovered[0][2] is not None
    assert not db.execute("PRAGMA foreign_key_check").fetchall()

report = {"result": "passed", "previousSchema": 1, "currentSchema": 2, "songs": count,
          "allPreviousTablesUnchanged": True, "sessionIdPreserved": True,
          "unfinishedSessionRecoveredAs": "INTERRUPTED", "restoredPaused": True}
(OUT / "phase5-upgrade-recovery.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
print(json.dumps(report))
