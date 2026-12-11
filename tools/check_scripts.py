#!/usr/bin/env python3
"""Parse installed target scripts using gdtoolkit's Godot-4 grammar.

This checks grammar, not Godot's runtime types or native extension bindings.
Only identifiers use an ASCII subset, allowing pure-Python Lark on Android
without the optional native regex extension. The tested scripts use that subset.
"""
import argparse
import json
import pathlib
import zipfile
from check_real_pack import ROOT, index

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--pck', type=pathlib.Path, required=True)
    args = parser.parse_args()
    from lark import Lark
    import gdtoolkit.parser
    from gdtoolkit.parser.gdscript_indenter import GDScriptIndenter
    grammar = (pathlib.Path(gdtoolkit.parser.__file__).parent / 'gdscript.lark').read_text()
    grammar = '\n'.join('NAME: /[a-zA-Z_][a-zA-Z_0-9]*/' if line.startswith('NAME:') else line
                        for line in grammar.splitlines())
    gdparser = Lark(grammar, parser='lalr', start='start', postlex=GDScriptIndenter(),
                    maybe_placeholders=False, regex=False)
    manifest = json.loads(zipfile.ZipFile(ROOT / 'patch_bundle.zip').read('manifest.json'))
    _, entries = index(args.pck)
    checked = 0
    with args.pck.open('rb') as stream:
        for target in manifest['targets']:
            if not target['path'].endswith('.gd'):
                continue
            _, offset, size, _ = entries[target['path']]
            stream.seek(offset)
            try:
                gdparser.parse(stream.read(size).decode() + '\n')
            except Exception as error:
                raise ValueError('GDScript grammar failed: ' + target['path']) from error
            checked += 1
    print('Parsed', checked, 'installed GDScript targets')

if __name__ == '__main__':
    main()
