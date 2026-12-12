#!/usr/bin/env python3
"""Install on a disposable COPY, then independently verify every target.

Run run_tests.py first. The original PCK is opened read-only. Work must be in
build/ and is reset between scenarios. No extracted game source is published.
"""
import argparse
import hashlib
import json
import pathlib
import shutil
import struct
import zipfile
from java_tools import run_java

ROOT = pathlib.Path(__file__).resolve().parents[1]

def index(pack):
    entries = {}
    with pack.open('rb') as stream:
        header = stream.read(100)
        if header[:4] != b'GDPC' or struct.unpack_from('<I', header, 4)[0] != 2:
            raise ValueError('Not a format-2 PCK')
        base = struct.unpack_from('<Q', header, 24)[0]
        for _ in range(struct.unpack_from('<I', header, 96)[0]):
            length = struct.unpack('<I', stream.read(4))[0]
            name = stream.read(length).rstrip(b'\0').decode()
            record = stream.tell()
            offset, size, md5, flags = struct.unpack('<QQ16sI', stream.read(36))
            entries[name] = (record, base + offset, size, md5)
    return base, entries

def apply(source, patch):
    lines = source.decode().split('\n')
    for hunk in reversed(patch['hunks']):
        lines[hunk['line']:hunk['line'] + hunk['del']] = hunk['ins']
    return '\n'.join(lines).encode()

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--pck', type=pathlib.Path, required=True)
    parser.add_argument('--work', type=pathlib.Path, default=ROOT / 'build/real-test.pck')
    parser.add_argument('--json', type=pathlib.Path, required=True)
    parser.add_argument('--java')
    parser.add_argument('--legacy-bundle', type=pathlib.Path)
    parser.add_argument('--upgrade-from', type=pathlib.Path, action='append', default=[],
                        help='Also install a previous schema-1 bundle before the new one')
    parser.add_argument('--translation', type=pathlib.Path)
    args = parser.parse_args()
    original, work = args.pck.resolve(), args.work.resolve()
    if work == original or not work.is_relative_to((ROOT / 'build').resolve()):
        parser.error('Work must be a separate disposable file under build/')
    base, entries = index(original)
    original_size = original.stat().st_size
    with original.open('rb') as stream:
        pristine_index = stream.read(base)
    if not work.exists():
        shutil.copyfile(original, work)
    manifest = json.loads(zipfile.ZipFile(ROOT / 'patch_bundle.zip').read('manifest.json'))
    scenarios = ['original'] + (['legacy'] if args.legacy_bundle else []) + (['translation'] if args.translation else [])
    if args.legacy_bundle and args.translation:
        scenarios.append('legacy-translation')
    upgrades = {f'upgrade-{i}-{bundle.name}': bundle for i, bundle in enumerate(args.upgrade_from)}
    scenarios.extend(upgrades)
    results = []
    for scenario in scenarios:
        # All patch writes are append-only plus the index. Restore those bytes on
        # the disposable copy instead of copying 3.5 GB again for every case.
        with work.open('r+b') as out:
            out.write(pristine_index)
            out.truncate(original_size)
        for suffix in ['.android.json', '.transaction', '.lock']:
            pathlib.Path(str(work) + suffix).unlink(missing_ok=True)
        if scenario in ['legacy', 'legacy-translation']:
            changes = {}
            with zipfile.ZipFile(args.legacy_bundle) as old, work.open('rb') as stream:
                for name in old.namelist():
                    if '/hunks_out/' in name or '/files_out/' in name:
                        continue
                    path = None
                    if name.startswith('hunks/') and name.endswith('.json'):
                        path = 'res://' + name[6:-5]
                        _, offset, size, _ = entries[path]
                        stream.seek(offset)
                        data = apply(stream.read(size), json.loads(old.read(name)))
                    elif name.startswith('files/') and not name.endswith('/'):
                        path = 'res://' + name[6:]
                        data = old.read(name)
                    elif name == 'project.binary.bdelta':
                        path = 'res://project.binary'
                        _, offset, size, _ = entries[path]
                        stream.seek(offset)
                        source = stream.read(size)
                        cursor, parts = 0, []
                        for op in json.loads(old.read(name))['ops']:
                            parts += [source[cursor:op['o']], bytes.fromhex(op['i'])]
                            cursor = op['o'] + op['d']
                        data = b''.join(parts) + source[cursor:]
                    if path:
                        changes[path] = data
            if scenario == 'legacy-translation':
                # The old launcher installed Android mods, then the translation.
                # New APKs must recognize that existing pack without re-import.
                with zipfile.ZipFile(args.translation) as translation:
                    for entry in translation.infolist():
                        name = 'res://' + entry.filename
                        if not entry.is_dir() and name in entries:
                            changes[name] = translation.read(entry)
            with work.open('r+b') as out:
                for path, data in changes.items():
                    out.seek(0, 2)
                    out.write(bytes((-out.tell()) % 16))
                    offset = out.tell()
                    out.write(data)
                    out.seek(entries[path][0])
                    out.write(struct.pack('<QQ16sI', offset - base, len(data), hashlib.md5(data).digest(), 0))
        command = ['-Xmx256m', '-cp', str(ROOT / 'build/test-classes') + ':' + str(args.json),
                   'com.polychroma.untilthen.PackCheck', work, ROOT / 'patch_bundle.zip']
        before_size = original_size
        before = {}
        if scenario in upgrades:
            run_java(command[:-1] + [upgrades[scenario]], args.java)
            before_size = work.stat().st_size
            _, previous = index(work)
            before = {t['path']: previous[t['path']] for t in manifest['targets']}
            del previous
        run_java(command + ([args.translation] if scenario == 'translation' else []), args.java)
        installed_size = work.stat().st_size
        run_java(command, args.java)
        assert work.stat().st_size == installed_size, 'Repeated installation changed the pack'
        _, installed = index(work)
        state = json.loads(pathlib.Path(str(work) + '.android.json').read_text())
        assert state['revision'] == manifest['revision']
        assert installed.keys() == entries.keys()
        moved = 0
        with work.open('rb') as stream:
            for target in manifest['targets']:
                _, offset, size, md5 = installed[target['path']]
                if before:
                    prior = before[target['path']]
                    if prior[2:] == (size, md5):
                        assert prior == installed[target['path']], 'Unchanged entry was rewritten'
                    else:
                        assert offset >= before_size
                        moved += 1
                assert base <= offset <= installed_size - size
                stream.seek(offset)
                data = stream.read(size)
                sha = hashlib.sha256(data).hexdigest()
                assert hashlib.md5(data).digest() == md5
                assert sha == state['outputs'][target['path']]
                assert sha in [source['result_sha256'] for source in target['sources']]
        results.append({'scenario': scenario, 'verified_targets': len(manifest['targets']), 'index_entries': len(installed), 'size': installed_size})
        if before:
            results[-1].update(changed=moved, appended_bytes=installed_size - before_size)
        print('PASS', results[-1], flush=True)
    with original.open('rb') as stream:
        assert stream.read(base) == pristine_index
    assert original.stat().st_size == original_size
    (ROOT / 'build/real-pack-results.json').write_text(json.dumps(results, indent=2) + '\n')

if __name__ == '__main__':
    main()
