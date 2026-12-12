#!/usr/bin/env python3
"""Back up an accessible Until Then save folder; never requests elevated access.

PC users can use their normal account. Android v1.0 private data is accessible
only with separately authorized access; the new APK needs no root to import ZIPs.
"""
import argparse
import hashlib
import json
import os
import pathlib
import re
import tempfile
import zipfile

ROOT_FILES = ('savegame.res', 'savegame.bak.res', 'settings.res', 'input.res', 'touch_controls.cfg')

def backup(source, output):
    source = source.resolve(strict=True)
    names = [name for name in ROOT_FILES if (source / name).is_file()]
    store = source / 'store'
    if store.is_dir():
        names += [p.relative_to(source).as_posix() for p in store.rglob('*.json')
                  if re.fullmatch(r'store/(?:[A-Za-z0-9_.-]+/)+[A-Za-z0-9_.-]+\.json', p.relative_to(source).as_posix())]
    if len(names) > 4096:
        raise ValueError('Too many user files')
    output.parent.mkdir(parents=True, exist_ok=True)
    fd, temporary = tempfile.mkstemp(prefix='.untilthen-backup-', dir=output.parent)
    manifest = {'format': 'untilthen-user-data', 'schema': 1, 'files': {}}
    total = 0
    try:
        with os.fdopen(fd, 'wb') as stream:
            with zipfile.ZipFile(stream, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
                for name in sorted(names):
                    path = source / name
                    if path.resolve() != path or not path.is_file():
                        raise ValueError('Backup source contains a link: ' + name)
                    if path.stat().st_size > 16 << 20:
                        raise ValueError('User file exceeds the supported backup size')
                    data = path.read_bytes()
                    total += len(data)
                    if len(data) > 16 << 20 or total > 128 << 20:
                        raise ValueError('User data exceeds the supported backup size')
                    archive.writestr(name, data)
                    manifest['files'][name] = {'size': len(data), 'sha256': hashlib.sha256(data).hexdigest()}
                archive.writestr('untilthen-backup.json', json.dumps(manifest, separators=(',', ':')))
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temporary, output)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)
    return len(manifest['files'])

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', required=True, type=pathlib.Path)
    parser.add_argument('--output', required=True, type=pathlib.Path)
    args = parser.parse_args()
    count = backup(args.source, args.output)
    print('Backed up', count, 'user files to', args.output)
