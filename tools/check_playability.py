#!/usr/bin/env python3
"""Offline coverage audit of a patched, private Until Then pack. No gameplay or saves are started."""
import argparse
import collections
import hashlib
import json
import os
import pathlib
import re
import struct
import subprocess
import tempfile
import zipfile

from check_real_pack import ROOT, index


def save(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + '\n')


def verify(pack, entries):
    errors = []
    checked = 0
    with pack.open('rb') as f:
        for path, (_, offset, size, expected) in sorted(entries.items(), key=lambda row: row[1][1]):
            if f.tell() != offset:
                f.seek(offset)
            h = hashlib.md5()
            left = size
            while left:
                chunk = f.read(min(left, 1 << 20))
                if not chunk:
                    break
                h.update(chunk)
                left -= len(chunk)
            if left or h.digest() != expected:
                errors.append(path)
            checked += 1
    return {'checked': checked, 'bad_md5': errors}


def ink_test(pack, entries, apk, folder):
    """Bound native lifetime to a batch. No story commands or external functions are executed."""
    import ctypes as C
    from check_native_ink import Runtime, StoryPtr
    from native_patches import INK_LIBRARY, INK_FIXED_SHA256
    lib, cxx = folder/'libinkcpp.so', folder/'libc++_shared.so'
    with zipfile.ZipFile(apk) as z:
        data = z.read(INK_LIBRARY)
        if hashlib.sha256(data).hexdigest() != INK_FIXED_SHA256:
            raise ValueError('Expected the checked Android Ink library')
        lib.write_bytes(data)
        cxx.write_bytes(z.read('lib/arm64-v8a/libc++_shared.so'))
    runtime = Runtime(lib, cxx)
    names = [name for name in entries if name.endswith('.inkb')]
    failed = []
    def test(batch):
        # The C++ ABI has no Python finalizers. Exit the child to release all allocations.
        pid = os.fork()
        if pid == 0:
            try:
                with pack.open('rb') as stream:
                    for name in batch:
                        _, off, size, md5 = entries[name]
                        stream.seek(off)
                        buf = stream.read(size)
                        if hashlib.md5(buf).digest() != md5 or buf[:10] != struct.pack('<HII', 1, 20, 0):
                            os._exit(3)
                        story, shared = runtime.story(buf)
                        arg = StoryPtr(shared.story, shared.instance, shared.ptr)
                        runner = runtime.runner(story, C.byref(arg))
                        if not runner.ptr:
                            os._exit(4)
                        runtime.keep.extend([arg, runner])
                        runtime.can(runner.ptr)
                os._exit(0)
            except BaseException:
                os._exit(5)
        status = os.waitpid(pid, 0)[1]
        if status:
            if len(batch) == 1:
                failed.append([batch[0], os.waitstatus_to_exitcode(status)])
            else:
                mid = len(batch)//2
                test(batch[:mid])
                test(batch[mid:])
    for i in range(0, len(names), 100):
        test(names[i:i+100])
        if i == 0 and len(failed) == min(100, len(names)):
            raise RuntimeError('No native story could be initialized')
    return {'opened': len(names)-len(failed), 'failed': failed}


def godot_run(command, folder, name, args):
    log = folder/(name+'.log')
    out = folder/(name+'.json')
    with tempfile.TemporaryDirectory(dir=folder) as temp:
        project = pathlib.Path(temp)
        if name == 'controls':
            from check_touch import prepare_project
            prepare_project(project)
            (project/'bindings.bin').write_bytes(args)
            args = []
        else:
            (project/'project.godot').write_text('config_version=5\n[application]\nconfig/name="Local playability tests"\n')
        with log.open('w') as stream:
            subprocess.run(command+['--headless', '--path', str(project), '--script',
                str(ROOT/'tests/playability'/(name+'.gd')), '--', *args, str(out)],
                env=dict(os.environ, XDG_DATA_HOME=temp, XDG_CONFIG_HOME=temp), timeout=300,
                stdout=stream, stderr=subprocess.STDOUT, check=True)
        if 'SCRIPT ERROR' in log.read_text():
            raise ValueError(f'Engine error, see {log}')
        return json.loads(out.read_text())


def story_paths(scene_id):
    parts = scene_id.split('.')
    for split in range(len(parts)):
        yield '/'.join(parts[:split]+['.'.join(parts[split:])])+'.inkb'
    yield '/'.join(parts)+'/_main.inkb'


def analyze(pack, entries, engine, controls):
    from functools import lru_cache
    stream = pack.open('rb')
    def data(path):
        _, offset, size, _ = entries[path]
        stream.seek(offset)
        return stream.read(size)

    uid_data = data('res://.godot/uid_cache.bin')
    cache, pos = {}, 4
    for _ in range(struct.unpack_from('<I', uid_data)[0]):
        uid, size = struct.unpack_from('<QI', uid_data, pos)
        pos += 12
        cache[uid] = uid_data[pos:pos+size].decode()
        pos += size

    @lru_cache(None)
    def resolve(value):
        if not value.startswith('uid://'):
            return value
        key, _, fallback = value.partition('::::')
        code = 0
        for char in key[6:]:
            code = code*34 + (ord(char)-97 if char.isalpha() else int(char)+25)
        return cache.get(code, fallback or value)

    def exists(path):
        return path in entries or path+'.import' in entries

    graph = {}
    missing = {}
    actions = {}
    scene_ids = {}
    loads = {}
    for path in entries:
        if path.endswith('.gd'):
            text = data(path).decode()
            text = '\n'.join(line for line in text.splitlines() if not line.lstrip().startswith('#'))
            actions[path] = set(re.findall(r'(?:is_action(?:_just)?(?:_pressed|_released)?|get_action_strength)\(\s*["\'](\w+)["\']', text))
            for kind, ref in re.findall(r'\b(preload|load)\(\s*["\']([^"\']+)["\']\s*\)', text):
                if not ref.startswith('res://'):
                    ref = 'res://'+os.path.normpath(os.path.join(os.path.dirname(path[6:]),ref))
                if exists(ref):
                    graph.setdefault(path,set()).add(ref)
                else:
                    loads.setdefault(path,[]).append([kind,ref])
        elif path.endswith('.tscn'):
            scene_ids[path] = re.findall(r'^scene_id = "([^"]+)"',data(path).decode(),re.M)
    for path, refs in engine['dependencies'].items():
        graph[path] = set()
        for value in refs:
            target = resolve(value)
            if not exists(target):
                target = value.split('::::')[-1]
            if exists(target):
                graph[path].add(target)
            else:
                missing.setdefault(path,[]).append(target)
    routes = {k:(p,n) for k,p,n in engine['routes']}
    catalog = {}
    issues = []
    for suffix in ['', '_red_velvet']:
        db = json.loads(data('res://assets/databases/scene_directory'+suffix+'.json'))
        keys = [s['key'] for ch in db['chapters'] for s in ch['scenes']]
        if len(set(keys)) != len(keys):
            issues.append(['duplicate',suffix])
        for k, expected in zip(keys,keys[1:]+['']):
            if routes.get(k) != (db['paths'].get(k), expected):
                issues.append(['transition',k,expected,routes.get(k)])
        catalog.update(db['paths'])
    all_reached = collections.defaultdict(set)
    used = set(sum(controls['mapping'].values(),[]))
    def closure(start):
        seen, todo = set(), [start]
        while todo:
            node = todo.pop()
            if node in seen:
                continue
            seen.add(node)
            todo.extend(x for x in graph.get(node,()) if x in graph or x in actions)
        return seen

    def audit(nodes):
        required = set().union(*(actions.get(n,set()) for n in nodes))
        return {'scenes':sum(n.endswith(('.tscn','.scn')) for n in nodes),
                'actions':sorted(required), 'unmapped':sorted(required-used),
                'broken_dependencies':sorted(nodes & missing.keys())}

    records = {}
    locales = {n.split('/')[5] for n in entries if n.startswith('res://assets/story/locales/')}
    for k,path in catalog.items():
        nodes = closure(path)
        for node in nodes:
            all_reached[node].add(k)
        stories = []
        if path not in entries:
            issues.append(['scene',k,path])
        for sid in scene_ids.get(path,[]):
            candidates = list(story_paths(sid))
            story = next((name for name in candidates if 'res://assets/story/'+name in entries),None)
            if not story:
                issues.append(['story',k,sid])
            stories.append({'id':sid, 'file':story,'fallback':sorted(loc for loc in locales if not any(
                'res://assets/story/locales/'+loc+'/'+r in entries for r in candidates))})
        records[k] = dict(path=path, next=routes.get(k, ('',None))[1], stories=stories, **audit(nodes))
    def minigame(n):
        low = n.lower()
        return any(token in low for token in ('minigame','rhythm','karaoke','/ch1sc1c/tvmscreen.', '/binoculars.', '/tarot/'))
    games = {}
    for node in sorted(set(engine['dependencies'])|actions.keys()):
        if minigame(node):
            games[node] = dict(owners=sorted(all_reached.get(node,())), **audit(closure(node)))
    unresolved = {n:{'targets':refs,'owners':sorted(all_reached.get(n,()))} for n,refs in missing.items()}
    stream.close()
    return {'scenes':records, 'route_errors':issues, 'minigame_resources':games,
            'missing':unresolved, 'script_loads_missing':loads, 'references':sum(map(len,engine['dependencies'].values())),
            'checked_scenes':len(engine['dependencies']), 'no_dependencies':sum(not v for v in engine['dependencies'].values()),
            'routes':len(routes),'catalog':len(catalog),'controls':controls}


def exits(pack, entries, report):
    """Look for exit commands in the base Ink string table, not a proof of branch reachability."""
    result = {}
    with pack.open('rb') as stream:
        def read(name):
            _, offset, size, _ = entries[name]
            stream.seek(offset)
            return stream.read(size)

        for key, row in report['scenes'].items():
            commands = set()
            for item in row['stories']:
                if not item['file']:
                    continue
                binary = read('res://assets/story/'+item['file'])
                for line in binary[10:].split(b'\0\0',1)[0].split(b'\0'):
                    if line.startswith(b'$ next_scene'):
                        commands.add('next_scene')
                    if line.startswith(b'$ go_to_main_menu'):
                        commands.add('main_menu')
                    if line.startswith(b'$ change_scene '):
                        target = line.decode().split()[-1]
                        commands.add('change_scene '+target)
                        if target not in report['scenes']:
                            report['route_errors'].append(['ink',key,target])
            if key in ('pre_opening','credits') and row['path'] in entries:
                for path in re.findall(rb'path="(res://[^"]+\.gd)"', read(row['path'])):
                    if path.endswith((b'/PreOpening.gd',b'/Credits.gd')) and path.decode() in entries:
                        code = read(path.decode())
                        if b'Game.go_to_main_menu()' in code:
                            commands.add('menu_handler')
                        if b'Game.to_scene_key(next_scene_key' in code:
                            commands.add('dynamic_target')
            if key.endswith('_blank') and row['path'] in entries:
                for path in re.findall(rb'path="(res://[^"]+/skipall.gd)"', read(row['path'])):
                    if path.decode() in entries:
                        targets = re.findall(rb'Game\.to_scene_key\(\s*"([^"]+)"', read(path.decode()))
                        if row['next'] and row['next'].encode() in targets:
                            commands.add('skipall')
            row['exit_markers'] = sorted(commands)
            result[key] = sorted(commands)
    return collections.Counter(command for commands in result.values() for command in commands)


def finish(pack, entries, folder, engine, controls, integrity, ink):
    if set(engine['dependencies']) != {n for n in entries if n.endswith(('.scn','.tscn'))}:
        raise ValueError('Incomplete dependency scan')
    if not controls['mapping'] or not controls['bindings']:
        raise ValueError('No control mappings recorded')
    result = analyze(pack, entries, engine, controls)
    result['exit_counts'] = dict(exits(pack, entries, result))
    result['integrity'] = integrity
    result['patch_revision'] = json.loads((ROOT/'patches/manifest.json').read_text())['revision']
    result['scope'] = 'Resource, catalog, Ink initialization and input checks only. No full playthrough.'
    result['native_ink'] = ink
    save(folder/'audit.json', result)
    import csv
    with (folder/'scenes.csv').open('w', newline='', encoding='utf-8-sig') as file:
        writer = csv.writer(file)
        writer.writerow(['scene','next_in_catalog','exit_markers','scene_path','stories','missing_dependencies','unmapped_actions'])
        for key, row in result['scenes'].items():
            writer.writerow([key,row['next'],', '.join(row['exit_markers']),row['path'],
                             ', '.join(s['id'] for s in row['stories']),
                             ', '.join(row['broken_dependencies']),', '.join(row['unmapped'])])
    with (folder/'minigames.csv').open('w', newline='', encoding='utf-8-sig') as file:
        writer = csv.writer(file)
        writer.writerow(['resource','linked_scenes','actions','unmapped_actions','missing_dependencies'])
        for path, row in result['minigame_resources'].items():
            writer.writerow([path,*[', '.join(row[field]) for field in ('owners','actions','unmapped','broken_dependencies')]])
    print('Scenes:', result['checked_scenes'], 'catalog:',result['catalog'],'ordered:',result['routes'],
          'route issues:',len(result['route_errors']), 'minigame resources:',len(result['minigame_resources']))
    print('Bad MD5:',len(integrity['bad_md5']), 'Ink failures:',len(ink['failed']) if ink else 'skipped',
          'unresolved refs:',sum(len(v['targets']) for v in result['missing'].values()),
          'nonzero after release:',len(controls['stuck']),
          'pressed at zero:',len(controls['zero_strength']), 'empty bindings:',len(controls['empty_slots']))
    print('Report:', folder/'audit.json')
    if (result['route_errors'] or result['missing'] or integrity['bad_md5'] or
            controls['stuck'] or controls['zero_strength'] or controls['empty_slots'] or
            (ink and ink['failed'])):
        raise SystemExit(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--patched-pck', type=pathlib.Path, required=True)
    parser.add_argument('--godot', type=pathlib.Path, required=True)
    parser.add_argument('--android-libs', type=pathlib.Path)
    parser.add_argument('--native-apk', type=pathlib.Path, help='Also initialize all Ink runners on Android ARM64')
    parser.add_argument('--out', type=pathlib.Path, default=ROOT/'build/playability')
    args = parser.parse_args()
    folder = args.out.resolve()
    folder.mkdir(exist_ok=True, parents=True)
    pack = args.patched_pck.resolve()
    _, entries = index(pack)
    with zipfile.ZipFile(ROOT/'patch_bundle.zip') as archive:
        manifest = json.loads(archive.read('manifest.json'))
    with pack.open('rb') as stream:
        for target in manifest['targets']:
            _, offset, size, _ = entries[target['path']]
            stream.seek(offset)
            data = stream.read(size)
            if hashlib.sha256(data).hexdigest() not in {s['result_sha256'] for s in target['sources']}:
                parser.error('Expected patched target '+target['path'])
            if target['path'] == 'res://project.binary':
                settings = data
    integrity = verify(pack, entries)
    if integrity['bad_md5']:
        save(folder/'integrity.json', integrity)
        parser.error('PCK checksum failures. See integrity.json')
    ink = None
    if args.native_apk:
        import platform
        if not pathlib.Path('/system/bin/linker64').exists() or platform.machine() != 'aarch64':
            parser.error('--native-apk requires Android ARM64')
        with tempfile.TemporaryDirectory(dir=folder) as temp:
            ink = ink_test(pack, entries, args.native_apk, pathlib.Path(temp))
    listing = folder/'list.txt'
    listing.write_text('\n'.join(n for n in entries if n.endswith(('.scn','.tscn'))))
    command = [str(args.godot.resolve())]
    if args.android_libs:
        command.insert(0, '/system/bin/linker64')
        os.environ['LD_LIBRARY_PATH'] = str(args.android_libs.resolve())
    engine = godot_run(command, folder, 'runner', [str(pack), str(listing)])
    controls = godot_run(command, folder, 'controls', settings)
    finish(pack, entries, folder, engine, controls, integrity, ink)


if __name__ == '__main__':
    main()
