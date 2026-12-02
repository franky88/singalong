"""Inspect APK assets and 16 KiB native ELF alignment without extracting secrets."""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import zipfile


def inspect(apk: Path, root: Path):
    with zipfile.ZipFile(apk) as archive:
        assert archive.testzip() is None, 'APK CRC verification failed'
        assets = {}
        for source in sorted((root / 'app/src/main/assets').rglob('*')):
            if not source.is_file():
                continue
            name = 'assets/' + source.relative_to(root / 'app/src/main/assets').as_posix()
            packaged = archive.read(name)
            assert packaged == source.read_bytes(), f'Asset mismatch: {name}'
            assets[name] = hashlib.sha256(packaged).hexdigest()
        libraries = {}
        for name in archive.namelist():
            if not name.startswith('lib/') or not name.endswith('.so'):
                continue
            data = archive.read(name)
            assert data[:6] == b'\x7fELF\x02\x01', f'Expected 64-bit little-endian ELF: {name}'
            machine = struct.unpack_from('<H', data, 18)[0]
            assert machine == {'arm64-v8a': 183, 'x86_64': 62}[name.split('/')[1]], name
            phoff = struct.unpack_from('<Q', data, 32)[0]
            phsize, phcount = struct.unpack_from('<HH', data, 54)
            alignments = []
            for index in range(phcount):
                header = struct.unpack_from('<IIQQQQQQ', data, phoff + index * phsize)
                if header[0] == 1:  # PT_LOAD
                    alignment = header[7]
                    assert alignment >= 16384 and alignment & (alignment - 1) == 0, name
                    assert header[2] % 16384 == header[3] % 16384, name
                    alignments.append(alignment)
            assert alignments, f'No load segments: {name}'
            libraries[name] = {'loadAlignments': alignments, 'sha256': hashlib.sha256(data).hexdigest()}
        expected = {'libandroidx.graphics.path.so', 'libc++_shared.so', 'libfluidsynth.so', 'liboboe.so', 'libsingalong_midi.so'}
        for abi in ('arm64-v8a', 'x86_64'):
            assert {name.split('/')[-1] for name in libraries if name.startswith(f'lib/{abi}/')} == expected, abi
        assert len(libraries) == 10
    return {'apk': str(apk), 'bytes': apk.stat().st_size,
            'sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'assets': assets, 'libraries': libraries}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    result = inspect(args.apk, Path(__file__).resolve().parents[1])
    args.output.write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'result': 'passed', 'assets': len(result['assets']), 'nativeLibraries': len(result['libraries']),
                      'sha256': result['sha256']}))
