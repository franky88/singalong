"""Verify old Android library columns survive the 0.19 recording upgrade, without clearing data."""
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts"
ADB = Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb.exe"
PACKAGE = "com.singalong.app"

def adb(*args):
    return subprocess.run([str(ADB), "-s", "emulator-5556", *args], check=True, capture_output=True).stdout

def snapshot(label):
    adb("shell", "am", "force-stop", PACKAGE)
    target = OUT / f"recording-0.19-{label}.db"
    target.write_bytes(adb("exec-out", "run-as", PACKAGE, "cat", "databases/singalong-library.db"))
    return target

before = snapshot("before")
with sqlite3.connect(before) as db:
    version = db.execute("PRAGMA user_version").fetchone()[0]
    tables = [r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'android_%'")]
    columns = {table: [r[1] for r in db.execute(f"PRAGMA table_info({table})")] for table in tables}
    rows = {table: db.execute(f"SELECT {','.join(columns[table])} FROM {table} ORDER BY rowid").fetchall() for table in tables}
adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
deadline = time.monotonic() + 45
while time.monotonic() < deadline:
    time.sleep(1)
    if b"recordings" in adb("shell", "run-as", PACKAGE, "ls", "files"):
        break
# Library initialization can take longer than preferences; require the schema transition.
time.sleep(5)
after = snapshot("after")
with sqlite3.connect(after) as db:
    for table in tables:
        assert rows[table] == db.execute(f"SELECT {','.join(columns[table])} FROM {table} ORDER BY rowid").fetchall(), table
    assert db.execute("PRAGMA user_version").fetchone()[0] == 9
    assert db.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    assert not db.execute("PRAGMA foreign_key_check").fetchall()
report = {"result": "passed", "previousSchema": version, "currentSchema": 9,
          "allPreviousColumnsPreserved": True, "tables": {table: len(rows[table]) for table in tables}}
(OUT / "recording-0.19-upgrade.json").write_text(json.dumps(report, indent=2))
print(json.dumps(report))
