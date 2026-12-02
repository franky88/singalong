"""Qualify release install, native/decoded recording, and a same-key legacy upgrade on an empty test AVD."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import sqlite3
import struct
import subprocess
import time
import wave
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = 'com.singalong.app'
DATA = f'/data/user/0/{PACKAGE}'


def verify_upgrade(before, after):
    with sqlite3.connect(before) as source, sqlite3.connect(after) as target:
        old_schema = source.execute('PRAGMA user_version').fetchone()[0]
        assert target.execute('PRAGMA user_version').fetchone()[0] == 9
        assert target.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'
        assert not target.execute('PRAGMA foreign_key_check').fetchall()
        tables = [row[0] for row in source.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'android_%'")]
        counts, expected_changes, expired_receipts = {}, {}, 0
        for table in tables:
            columns = [row[1] for row in source.execute(f'PRAGMA table_info({table})')]
            old_rows = source.execute(f'SELECT {",".join(columns)} FROM {table} ORDER BY rowid').fetchall()
            new_rows = target.execute(f'SELECT {",".join(columns)} FROM {table} ORDER BY rowid').fetchall()
            expected_rows = old_rows
            if table == 'library_state' and len(old_rows) == 1:
                old_state = dict(zip(columns, old_rows[0]))
                if old_state['font_path'] == 'asset:///singalong_basic.sf2':
                    # Existing ViewModel startup deliberately promotes the original basic bank.
                    replacements = {'font_name': 'GeneralUser GS', 'font_path': 'asset:///generaluser_gs.sf2',
                                    'font_presets': 287, 'revision': old_state['revision'] + 1}
                    expected_rows = [tuple(replacements.get(column, value) for column, value in zip(columns, old_rows[0]))]
                    expected_changes = {column: {'before': old_state[column], 'after': value}
                                        for column, value in replacements.items()}
            if table == 'reservation_receipts':
                cutoff = int(time.time() * 1000) - 24 * 60 * 60 * 1000
                time_column = columns.index('accepted_at_ms')
                expected_rows = [row for row in old_rows if row[time_column] >= cutoff]
                expired_receipts = len(old_rows) - len(expected_rows)
            assert expected_rows == new_rows, f'Unexpected old-column change: {table}'
            counts[table] = len(old_rows)
        return {'passed': True, 'previousSchema': old_schema, 'schema': 9, 'allUserDataPreserved': True,
                'allPreviousColumnsPreservedExceptDocumentedStartupMaintenance': True,
                'expectedBundledBankPromotion': expected_changes, 'expectedExpiredRetryReceiptsRemoved': expired_receipts,
                'tablesBefore': counts}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', default='emulator-5560')
    parser.add_argument('--apk', type=Path, default=ROOT / 'artifacts/SingAlong-0.19.0-alpha.1.apk')
    parser.add_argument('--baseline', type=Path, default=ROOT / 'work/alpha-qualification/SingAlong-0.11.0-signed-baseline.apk')
    parser.add_argument('--legacy-db', type=Path, default=ROOT / 'artifacts/recording-0.19-before.db')
    args = parser.parse_args()
    if not re.fullmatch(r'emulator-\d+', args.serial):
        raise RuntimeError('Qualification is restricted to an isolated emulator.')
    out = ROOT / 'artifacts/alpha-0.19.0-qualification'
    out.mkdir(exist_ok=True)
    adb = str(Path(os.environ['ANDROID_HOME']) / 'platform-tools/adb.exe')

    def call(*parts, check=True, timeout=60):
        result = subprocess.run([adb, '-s', args.serial, *map(str, parts)], capture_output=True, timeout=timeout)
        if check and result.returncode:
            raise RuntimeError(f'ADB command failed: {parts}\n{result.stdout.decode(errors="replace")}\n{result.stderr.decode(errors="replace")}')
        return result.stdout

    avd = call('emu', 'avd', 'name').decode().splitlines()[0].strip()
    if avd != 'SingAlongAlpha':
        raise RuntimeError(f'Refusing to modify another AVD: {avd}')
    if call('shell', 'pm', 'path', PACKAGE, check=False).strip():
        raise RuntimeError('Use an empty SingAlongAlpha AVD; an installed app is never removed implicitly.')
    for source in (args.apk, args.baseline, args.legacy_db):
        if not source.is_file():
            raise FileNotFoundError(source)
    call('root')
    call('wait-for-device')
    if call('shell', 'id', '-u').strip() != b'0':
        raise RuntimeError('Use the root-capable AOSP validation image.')
    call('logcat', '-c')
    for setting in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
        call('shell', 'settings', 'put', 'global', setting, '0')
    call('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    call('shell', 'wm', 'dismiss-keyguard')
    report = {'device': {key: call('shell', 'getprop', prop).decode().strip() for key, prop in (
        ('model', 'ro.product.model'), ('android', 'ro.build.version.release'), ('abi', 'ro.product.cpu.abi'))},
        'avd': avd, 'apkSha256': hashlib.sha256(args.apk.read_bytes()).hexdigest()}

    def launch():
        call('shell', 'am', 'start', '-W', '-n', f'{PACKAGE}/.MainActivity')
        time.sleep(4)
        if not call('shell', 'pidof', PACKAGE).strip():
            raise RuntimeError('App exited during startup.')

    def snapshot(label):
        call('shell', 'am', 'force-stop', PACKAGE)
        target = out / f'{label}.db'
        target.write_bytes(call('exec-out', 'cat', f'{DATA}/databases/singalong-library.db'))
        # SQLite's WAL may contain the last committed state after force-stop.
        wal = call('exec-out', 'cat', f'{DATA}/databases/singalong-library.db-wal', check=False)
        if wal:
            target.with_name(target.name + '-wal').write_bytes(wal)
        with sqlite3.connect(target) as db:
            if db.execute('PRAGMA integrity_check').fetchone()[0] != 'ok':
                raise RuntimeError(f'Database integrity failed: {label}')
            if db.execute('PRAGMA foreign_key_check').fetchall():
                raise RuntimeError(f'Foreign keys failed: {label}')
            db.execute('PRAGMA wal_checkpoint(TRUNCATE)')
        return target

    def hierarchy():
        call('shell', 'uiautomator', 'dump', '--compressed', '/data/local/tmp/alpha-ui.xml', timeout=35)
        return ET.fromstring(call('exec-out', 'cat', '/data/local/tmp/alpha-ui.xml'))

    def tap(label, *, description=False, scroll=False):
        for attempt in range(9 if scroll else 3):
            tree = hierarchy()
            attribute = 'content-desc' if description else 'text'
            for node in tree.iter('node'):
                if node.get(attribute) == label:
                    x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
                    if x2 > x1 and y2 > y1:
                        call('shell', 'input', 'tap', (x1 + x2) // 2, (y1 + y2) // 2)
                        time.sleep(.5)
                        return
            if scroll:
                call('shell', 'input', 'swipe', '360', '1150', '360', '750', '300')
            else:
                time.sleep(1)
        (out / 'missing-control.xml').write_bytes(ET.tostring(tree))
        raise RuntimeError(f'Control not found: {label}')

    print('Checking clean signed installation...', flush=True)
    call('install', args.apk)
    launch()
    clean = snapshot('clean-install')
    with sqlite3.connect(clean) as db:
        assert db.execute('PRAGMA user_version').fetchone()[0] == 9
        assert db.execute('SELECT count(*) FROM songs').fetchone()[0] == 2
    package_dump = call('shell', 'dumpsys', 'package', PACKAGE).decode()
    assert 'versionCode=20 ' in package_dump and 'versionName=0.19.0-alpha.1' in package_dump
    assert not re.search(r'pkgFlags=\[[^\]]*\bDEBUGGABLE\b', package_dump)
    report['cleanInstall'] = {'passed': True, 'schema': 9, 'songs': 2, 'debuggable': False}
    print('Clean install, schema and non-debuggable checks passed.', flush=True)
    call('shell', 'pm', 'grant', PACKAGE, 'android.permission.RECORD_AUDIO')
    launch()
    captures = []
    for title in ('First Light', 'First Light (MIDI)'):
        print(f'Checking release recording: {title}', flush=True)
        tap('Library')
        # A force-stop can retain the previous list offset; start each selection at the top.
        for _ in range(4):
            call('shell', 'input', 'swipe', '360', '450', '360', '1250', '200')
        tap(f'Play {title}', description=True, scroll=True)
        tap('Stage')
        tap('Record from beginning', scroll=True)
        time.sleep(3)
        tap('Save take', scroll=True)
        time.sleep(4)
        # Export files are checked independently of the implementation's manifest filename.
        exports = call('shell', 'find', f'{DATA}/files/recordings/exports', '-name', '*.wav').decode().splitlines()
        new = [path for path in exports if path not in {capture['path'] for capture in captures}]
        if len(new) != 1:
            raise RuntimeError(f'Expected one saved WAV after {title}, got {new}')
        data = call('exec-out', 'cat', new[0])
        (out / f'{"midi" if "MIDI" in title else "decoded"}-capture.wav').write_bytes(data)
        with wave.open(io.BytesIO(data)) as recording:
            assert recording.getnchannels() == 2 and recording.getframerate() == 48000
            assert recording.getsampwidth() == 2
            duration = recording.getnframes() / recording.getframerate()
            samples = recording.readframes(recording.getnframes())
            peak = max(abs(value[0]) for value in struct.iter_unpack('<h', samples))
            assert 1 < duration < 45 and peak > 100, (title, duration, peak)
        captures.append({'song': title, 'path': new[0], 'seconds': duration, 'peak': peak, 'stereoRate': 48000})
        print(f'Recording passed: {title}, {duration:.3f} seconds, peak {peak}.', flush=True)
        call('shell', 'am', 'force-stop', PACKAGE)
        launch()
    report['releaseRecordings'] = captures
    (out / 'release-smoke.png').write_bytes(call('exec-out', 'screencap', '-p'))
    call('shell', 'am', 'force-stop', PACKAGE)
    # This package was installed above on an empty, explicitly named disposable AVD.
    call('uninstall', PACKAGE)
    print('Checking same-key legacy installation and upgrade...', flush=True)
    call('install', args.baseline)
    launch()
    call('shell', 'am', 'force-stop', PACKAGE)
    uid = re.search(r'userId=(\d+)', call('shell', 'dumpsys', 'package', PACKAGE).decode()).group(1)
    call('push', args.legacy_db, '/data/local/tmp/alpha-legacy.db')
    # Only the disposable AVD receives a copy; the original library/checkpoints stay untouched.
    call('shell', 'rm', '-f', f'{DATA}/databases/singalong-library.db-wal', f'{DATA}/databases/singalong-library.db-shm')
    call('shell', 'cp', '/data/local/tmp/alpha-legacy.db', f'{DATA}/databases/singalong-library.db')
    call('shell', 'chown', f'{uid}:{uid}', f'{DATA}/databases/singalong-library.db')
    call('shell', 'restorecon', f'{DATA}/databases/singalong-library.db')
    # Snapshot before launching so history/current selection cannot change the source fixture.
    before = snapshot('before-upgrade')
    install_result = call('install', '-r', args.apk).decode().strip()
    launch()
    time.sleep(8)
    after = snapshot('after-upgrade')
    report['sameKeyUpgrade'] = {**verify_upgrade(before, after), 'installResult': install_result,
        'previousVersion': '0.11.0 (11)', 'version': '0.19.0-alpha.1 (20)',
        'fixtureBoundary': 'Copied legacy database; original managed catalog files are not present on this disposable AVD.'}
    logs = call('logcat', '-d', '-b', 'crash').decode(errors='replace')
    (out / 'crash-log.txt').write_text(logs, encoding='utf-8')
    assert 'FATAL EXCEPTION' not in logs and 'Fatal signal' not in logs, logs
    report['crashBufferClean'] = True
    (out / 'report.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
