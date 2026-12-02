"""Run the real-time emulator soak, restoring a verified SQLite checkpoint afterward."""
import argparse
import atexit
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
import uuid


def host_memory():
    if os.name != 'nt':
        return None
    import ctypes

    class MemoryStatus(ctypes.Structure):
        _fields_ = [('length', ctypes.c_uint32), ('load', ctypes.c_uint32)] + [
            (name, ctypes.c_uint64) for name in (
                'total_physical', 'available_physical', 'commit_limit', 'available_commit',
                'total_virtual', 'available_virtual', 'reserved')]

    status = MemoryStatus()
    status.length = ctypes.sizeof(status)
    read_memory = ctypes.windll.kernel32.GlobalMemoryStatusEx
    read_memory.argtypes = [ctypes.POINTER(MemoryStatus)]
    read_memory.restype = ctypes.c_int
    if not read_memory(ctypes.byref(status)):
        raise OSError('Could not read host memory before polling the emulator')
    return {'available_physical_bytes': status.available_physical,
            'available_commit_bytes': status.available_commit}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--minutes', type=int, default=120)
    parser.add_argument('--serial', default='emulator-5556')
    args = parser.parse_args()
    if not 1 <= args.minutes <= 180:
        parser.error('--minutes must be between 1 and 180')
    if args.serial != 'emulator-5556':
        parser.error('This checkpoint runner is restricted to the project emulator-5556')
    if os.name == 'nt':
        import ctypes
        power_request = ctypes.windll.kernel32.SetThreadExecutionState
        power_request.argtypes = [ctypes.c_uint]
        power_request.restype = ctypes.c_uint
        if not power_request(0x80000001):  # ES_CONTINUOUS | ES_SYSTEM_REQUIRED; leave display policy alone.
            raise OSError('Could not keep the host awake for a real-time soak')
        atexit.register(lambda: power_request(0x80000000))
    root = Path(__file__).resolve().parent.parent
    artifact_root = (root / 'artifacts').resolve()
    stamp = time.strftime('%Y%m%dT%H%M%SZ', time.gmtime())
    run_id = uuid.uuid4().hex
    checkpoint = (artifact_root / f'phase11-soak-{args.minutes}m-{stamp}-{run_id[:8]}').resolve()
    if not checkpoint.is_relative_to(artifact_root):
        raise RuntimeError('Checkpoint must stay inside project artifacts')
    checkpoint.mkdir(parents=True)
    sdk = os.environ.get('ANDROID_HOME')
    adb = str(Path(sdk) / 'platform-tools' / 'adb.exe') if sdk else shutil.which('adb')
    if not adb:
        raise RuntimeError('Set ANDROID_HOME or install adb')
    prefix = [adb, '-s', args.serial]
    def call(*parts, check=True):
        return subprocess.run(prefix + list(parts), capture_output=True, check=check, timeout=60)
    avd = call('emu', 'avd', 'name').stdout.decode().splitlines()[0].strip()
    if avd != 'SingAlong':
        raise RuntimeError(f'Refusing to checkpoint another emulator: {avd!r}')
    package = 'com.singalong.app'
    version = call('shell', 'dumpsys', 'package', package).stdout.decode()
    if 'versionName=0.11.0' not in version:
        raise RuntimeError('Install the Android 0.11 app and test APK before this run')
    database = 'singalong-library.db'
    wal = database + '-wal'
    saved = {}
    call('shell', 'am', 'force-stop', package)
    for name in (database, wal):
        path = 'databases/' + name
        # Shell v2 returns the remote status. Use exec-out for bytes because Windows adb
        # can translate newlines in shell output even without a PTY.
        result = call('shell', '-T', 'run-as', package, 'sha256sum', path, check=False)
        if result.returncode == 0:
            data = call('exec-out', 'run-as', package, 'cat', path).stdout
            digest = hashlib.sha256(data).hexdigest()
            if result.stdout.split()[0].decode() != digest:
                raise RuntimeError(f'Checkpoint transfer hash mismatch for {path}')
            if name == wal and data and (len(data) < 32 or data[:4] not in (b'\x37\x7f\x06\x82', b'\x37\x7f\x06\x83')):
                raise RuntimeError('Invalid SQLite WAL. Resolve the database state before starting a soak.')
            (checkpoint / name).write_bytes(data)
            saved[name] = digest
        elif name == database or b'no such file' not in result.stderr.lower():
            raise RuntimeError(f'Cannot checkpoint {path}: {(result.stdout + result.stderr).decode(errors="replace")}')
    if database not in saved or not (checkpoint / database).read_bytes().startswith(b'SQLite format 3\0'):
        raise RuntimeError('A valid existing database checkpoint is required')
    manifest = {'run_id': run_id, 'serial': args.serial, 'minutes': args.minutes, 'checkpoint_sha256': saved,
                'checkpoint_restored': False, 'status': 'running'}
    manifest_path = checkpoint / 'manifest.json'
    manifest_path.write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    def restore_checkpoint():
        call('shell', 'am', 'force-stop', package)
        # Prepare every replacement before touching the live DB.
        prepared = {}
        uploaded = []
        for name in (database, wal):
            if name not in saved:
                continue
            upload = f'/sdcard/Android/data/{package}/files/soak-checkpoint-{run_id}-{name}'
            call('push', str(checkpoint / name), upload)
            uploaded.append(upload)
            temporary = 'databases/.phase11-restore-' + run_id + ('-wal' if name == wal else '-main')
            call('shell', 'run-as', package, 'cp', upload, temporary)
            call('shell', 'run-as', package, 'chmod', '600', temporary)
            prepared[name] = temporary
        for name, temporary in prepared.items():
            call('shell', 'run-as', package, 'mv', temporary, 'databases/' + name)
        # SQLite rebuilds SHM, which can contain stale locks.
        call('shell', 'run-as', package, 'rm', '-f', 'databases/' + database + '-shm')
        if wal not in saved:
            call('shell', 'run-as', package, 'rm', '-f', 'databases/' + wal)
        for name in prepared:
            digest = call('shell', '-T', 'run-as', package, 'sha256sum', 'databases/' + name).stdout.split()[0].decode()
            if digest != saved[name]:
                raise RuntimeError(f'Checkpoint restore hash mismatch for {name}; retained at {checkpoint}')
        for upload in uploaded:
            call('shell', 'rm', '-f', upload)
        manifest['checkpoint_restored'] = True

    log = checkpoint / 'instrumentation.txt'
    report_path = f'/sdcard/Android/data/{package}/files/session-soak-{args.minutes}-minutes.json'
    started = time.monotonic()
    last_cycles = -1
    last_memory_sample = 0.0
    last_poll = time.monotonic()
    max_poll_gap = 0.0
    process = None
    try:
        with log.open('wb') as output:
            process = subprocess.Popen(prefix + ['shell', 'am', 'instrument', '-w', '-r', '-e', 'class',
                'com.singalong.app.SessionSoakFixture', '-e', 'sessionSoak', 'true', '-e', 'soakMinutes', str(args.minutes),
                '-e', 'soakRun', run_id, package + '.test/androidx.test.runner.AndroidJUnitRunner'], stdout=output, stderr=subprocess.STDOUT)
            while process.poll() is None:
                time.sleep(15)
                now = time.monotonic()
                max_poll_gap = max(max_poll_gap, now - last_poll)
                last_poll = now
                memory_status = host_memory()
                if memory_status is not None:
                    with (checkpoint / 'host-memory.jsonl').open('a', encoding='utf-8') as samples:
                        samples.write(json.dumps({'elapsed_seconds': round(now - started, 3),
                                                  **memory_status}) + '\n')
                    if memory_status['available_commit_bytes'] < 512 * 1024 * 1024:
                        raise RuntimeError('Host commit headroom fell below 512 MiB; restoring before resource exhaustion')
                if max_poll_gap > 120:
                    raise RuntimeError('The host paused for over two minutes; continuous-session qualification is invalid')
                if (checkpoint / 'cancel.request').exists():
                    raise InterruptedError('Session cancelled; restoring the original library checkpoint')
                if time.monotonic() - started > (args.minutes + 20) * 60:
                    raise TimeoutError('Soak exceeded its runtime plus teardown budget')
                raw = call('exec-out', 'cat', report_path, check=False)
                try:
                    progress = json.loads(raw.stdout)
                    if progress.get('run_id') != run_id:
                        continue
                    (checkpoint / 'progress.json').write_text(json.dumps(progress, indent=2), encoding='utf-8')
                    if progress['cycles'] != last_cycles:
                        last_cycles = progress['cycles']
                        with (checkpoint / 'progress-samples.jsonl').open('a', encoding='utf-8') as samples:
                            samples.write(json.dumps(progress) + '\n')
                        print(json.dumps({'elapsed_minutes': round(progress.get('elapsed_ms', 0) / 60000, 1),
                                          'cycles': last_cycles, 'status': progress['status']}), flush=True)
                    if time.monotonic() - last_memory_sample >= 60:
                        memory = call('shell', 'dumpsys', 'meminfo', package).stdout.decode(errors='replace')
                        total = re.search(r'TOTAL PSS:\s*(\d+)', memory) or re.search(r'^\s*TOTAL\s+(\d+)', memory, re.M)
                        if total:
                            with (checkpoint / 'process-memory.jsonl').open('a', encoding='utf-8') as samples:
                                samples.write(json.dumps({'elapsed_seconds': round(time.monotonic() - started, 3),
                                                          'pss_bytes': int(total.group(1)) * 1024}) + '\n')
                        last_memory_sample = time.monotonic()
                except (ValueError, KeyError):
                    pass
        result = call('exec-out', 'cat', report_path)
        report = json.loads(result.stdout)
        (checkpoint / 'result.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
        if process.returncode != 0 or 'OK (1 test)' not in log.read_text(errors='replace') or report.get('status') != 'passed' or report.get('run_id') != run_id:
            detail = report.get('error') if report.get('run_id') == run_id else None
            raise RuntimeError(detail or 'Soak failed; inspect instrumentation.txt and result.json')
        if time.monotonic() - started < args.minutes * 60:
            raise RuntimeError('The device clock advanced faster than the host; real-time duration was not met')
        manifest['status'] = 'passed'
    except BaseException as error:
        manifest['status'] = 'cancelled' if isinstance(error, InterruptedError) else 'failed'
        manifest['error'] = str(error)
        raise
    finally:
        try:
            if process is not None and process.poll() is None:
                process.terminate()
                process.wait(timeout=15)
            restore_checkpoint()
        except BaseException as error:
            manifest['status'] = 'failed'
            manifest['restore_error'] = str(error)
            raise
        finally:
            manifest['wall_seconds'] = round(time.monotonic() - started, 3)
            manifest['max_host_poll_gap_seconds'] = round(max_poll_gap, 3)
            manifest_path.write_text(json.dumps(manifest, indent=2), encoding='utf-8')
        call('shell', 'am', 'start', '-n', package + '/.MainActivity')
        print(json.dumps({'status': manifest['status'], 'checkpoint_restored': True, 'artifacts': str(checkpoint)}), flush=True)


if __name__ == '__main__':
    main()
