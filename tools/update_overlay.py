#!/usr/bin/env python3
"""Developer helper: regenerate the overlay hunk using a locally owned PCK.

End users do not need this. Original game bytes are read but never written into
the repository; only the project's overlay and its hash change in the patches.
"""
import argparse
import difflib
import hashlib
import json
import pathlib
from build_bundle import ROOT, build

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--pck', type=pathlib.Path, required=True)
    args = parser.parse_args()
    manifest_path = ROOT / 'patches/manifest.json'
    manifest = json.loads(manifest_path.read_text())
    target = next(t for t in manifest['targets'] if t['path'] == 'res://InputLoader.gd')
    source = target['sources'][0]
    with args.pck.open('rb') as stream:
        stream.seek(target['original_offset'])
        original = stream.read(target['original_size'])
    if hashlib.sha256(original).hexdigest() != source['sha256']:
        parser.error('This PCK does not match the compatibility profile')
    patch_path = ROOT / 'patches' / source['patch']
    patch = json.loads(patch_path.read_text())
    lines = original.decode().split('\n')
    for h in reversed(patch['hunks']):
        lines[h['line']:h['line'] + h['del']] = h['ins']
    current = '\n'.join(lines)
    start = current.index('class TouchOverlayLayer extends CanvasLayer:')
    end = current.index('\n\nfunc _on_root_child_entered', start)
    overlay = (ROOT / 'src/touch/TouchOverlay.gd').read_text().strip()
    result = current[:start] + overlay + current[end:]
    before, after = original.decode().split('\n'), result.split('\n')
    hunks = [{'line': i, 'del': j-i, 'ins': after[k:l]}
             for kind, i, j, k, l in difflib.SequenceMatcher(None, before, after, autojunk=False).get_opcodes()
             if kind != 'equal']
    patch_path.write_text(json.dumps({'file': 'InputLoader.gd', 'hunks': hunks}, separators=(',', ':')) + '\n')
    source['result_sha256'] = hashlib.sha256(result.encode()).hexdigest()
    manifest_path.write_text(json.dumps(manifest, separators=(',', ':')) + '\n')
    built = build(ROOT / 'patch_bundle.zip')
    manifest['revision'] = built['revision']
    manifest_path.write_text(json.dumps(manifest, separators=(',', ':')) + '\n')

if __name__ == '__main__':
    main()
