"""Verify an existing Android 0.5/schema-2 installation upgrades to the current build.

Requires the isolated emulator with 0.5 already installed and no unfinished playback.
Does not clear data. Captures all old columns, installs the new APK, and compares them.
"""
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts"
PACKAGE = "com.singalong.app"
SDK = Path(os.environ.get("ANDROID_HOME", Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"))


def adb(*args):
    return subprocess.run([str(SDK / "platform-tools/adb.exe"), "-s", "emulator-5556", *args], check=True, capture_output=True).stdout


def snapshot(label):
    target = OUT / f"phase6-{label}.db"
    target.write_bytes(adb("exec-out", "run-as", PACKAGE, "cat", "databases/singalong-library.db"))
    # Force-stop plus short-lived SQLite helpers leave a checkpointed database.
    assert target.read_bytes().startswith(b"SQLite format 3\0")
    return target


adb("shell", "am", "force-stop", PACKAGE)
before_path = snapshot("before-upgrade")
with sqlite3.connect(before_path) as db:
    assert db.execute("PRAGMA user_version").fetchone()[0] == 2, "Start from the actual 0.5 APK."
    assert not db.execute("SELECT 1 FROM play_history WHERE outcome='IN_PROGRESS'").fetchall()
    tables = [row[0] for row in db.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'android_%'")]
    columns = {table: [row[1] for row in db.execute(f"PRAGMA table_info({table})")] for table in tables}
    before = {table: db.execute(f"SELECT {','.join(columns[table])} FROM {table} ORDER BY rowid").fetchall() for table in tables}

adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
deadline = time.monotonic() + 45
while True:
    dumped = adb("shell", "uiautomator", "dump", "/sdcard/phase6-upgrade.xml")
    if b"dumped to" in dumped:
        ui = ET.fromstring(adb("shell", "cat", "/sdcard/phase6-upgrade.xml"))
        if any(node.get("text") == f"All songs · {len(before['songs'])}" for node in ui.iter("node")):
            break
    assert time.monotonic() < deadline, "Upgraded library did not appear."
    time.sleep(.5)
adb("shell", "am", "force-stop", PACKAGE)
after_path = snapshot("after-upgrade")
with sqlite3.connect(after_path) as db:
    assert db.execute("PRAGMA user_version").fetchone()[0] == 3
    for table in tables:
        assert before[table] == db.execute(f"SELECT {','.join(columns[table])} FROM {table} ORDER BY rowid").fetchall(), table
    assert not db.execute("SELECT 1 FROM queue_entries WHERE singer<>''").fetchall()
    assert db.execute("SELECT current_singer FROM library_state").fetchone()[0] == ""
    assert db.execute("SELECT count(*) FROM reservation_receipts").fetchone()[0] == 0
    assert db.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    assert not db.execute("PRAGMA foreign_key_check").fetchall()
report = {"result":"passed", "previousSchema":2, "currentSchema":3, "songs":len(before['songs']), "queue":len(before['queue_entries']), "history":len(before['play_history']), "allPreviousColumnsPreserved":True, "singersDefaultEmpty":True, "receiptsInitiallyEmpty":True}
(OUT / "phase6-upgrade-verification.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
print(json.dumps(report))
