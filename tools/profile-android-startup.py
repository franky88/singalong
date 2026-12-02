"""Measure real process-cold catalog readiness and sampled process PSS on the project emulator."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--rounds', type=int, default=3)
    parser.add_argument('--label', default='0.11')
    args = parser.parse_args()
    if not 1 <= args.rounds <= 10 or not re.fullmatch(r'[a-zA-Z0-9._-]+', args.label):
        parser.error('Use 1..10 rounds and a simple artifact label')
    root = Path(__file__).resolve().parent.parent
    sdk = os.environ.get('ANDROID_HOME')
    adb = str(Path(sdk) / 'platform-tools' / 'adb.exe') if sdk else shutil.which('adb')
    if not adb:
        raise RuntimeError('Set ANDROID_HOME or install adb')
    def call(*parts):
        return subprocess.run([adb, '-s', 'emulator-5556', *parts], capture_output=True, check=True, timeout=60).stdout.decode(errors='replace')
    if call('emu', 'avd', 'name').splitlines()[0].strip() != 'SingAlong':
        raise RuntimeError('Only the SingAlong project emulator is supported')
    package = 'com.singalong.app'
    def readiness_lines():
        return [line for line in call('logcat', '-d', '-v', 'epoch', '-s', 'ActivityTaskManager:I', 'ActivityManager:I').splitlines()
                if 'Fully drawn ' + package + '/' in line]
    def duration_ms(value):
        scales = {'h': 3_600_000, 'm': 60_000, 's': 1000, 'ms': 1}
        return sum(int(number) * scales[unit] for number, unit in re.findall(r'(\d+)(ms|[hms])', value))
    results = []
    for index in range(args.rounds):
        call('shell', 'am', 'force-stop', package)
        previous = set(readiness_lines())
        started = time.monotonic()
        launch = call('shell', 'am', 'start', '-W', '-n', package + '/.MainActivity')
        deadline = time.monotonic() + 60
        line = None
        pss = []
        while time.monotonic() < deadline:
            memory = call('shell', 'dumpsys', 'meminfo', package)
            total = re.search(r'TOTAL PSS:\s*(\d+)', memory) or re.search(r'^\s*TOTAL\s+(\d+)', memory, re.M)
            if total:
                pss.append(int(total.group(1)) * 1024)
            fresh = [item for item in readiness_lines() if item not in previous]
            if fresh:
                line = fresh[-1]
                break
            time.sleep(.25)
        if line is None:
            raise RuntimeError('No fresh fully-drawn catalog readiness event; check app/storage state')
        match = re.search(r':\s*\+([0-9a-z]+)\s*$', line)
        if not match:
            raise RuntimeError('Unexpected readiness log: ' + line)
        first_draw = re.search(r'^TotalTime:\s*(\d+)', launch, re.M)
        row = {'round': index + 1, 'fully_drawn_ms': duration_ms(match.group(1)),
               'am_start_total_ms': int(first_draw.group(1)) if first_draw else None,
               'host_observation_ms': round((time.monotonic() - started) * 1000),
               'sampled_pss_bytes': pss, 'sampled_peak_pss_bytes': max(pss) if pss else None,
               'readiness_log': line}
        results.append(row)
        print(json.dumps(row), flush=True)
    output = root / 'artifacts' / f'cold-start-{args.label}.json'
    output.write_text(json.dumps({'label': args.label, 'rounds': results,
        'measurement': 'process-cold fully-drawn catalog+first-page; OS page cache is not cleared; PSS is sampled'}, indent=2), encoding='utf-8')


if __name__ == '__main__':
    main()
