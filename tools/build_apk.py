#!/usr/bin/env python3
"""Rebuild the checked-in loader base, preserving Godot and native extensions.

Dependencies: JDK 17, Android android.jar, Google R8 r8.jar, apksigner.jar.
No game PCK, Gradle, apktool or native desktop binaries are required.
"""
import argparse
import os
import pathlib
import re
import shutil
import zipfile
from apk_format import aligned_entry, dex_classes, manifest_attributes, update_manifest, verify_alignment
from build_bundle import build
from java_tools import run_java
from native_patches import INK_LIBRARY, fix_ink_globals

ROOT = pathlib.Path(__file__).resolve().parents[1]

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--base', type=pathlib.Path, default=ROOT / 'UntilThen-Loader.apk')
    parser.add_argument('--tools-dir', type=pathlib.Path, required=True)
    parser.add_argument('--java')
    parser.add_argument('--version-code', type=int)
    parser.add_argument('--version-name', help='Display version, same encoded length as the base (e.g. 1.1)')
    parser.add_argument('--test-package', action='store_true', help='Install beside the existing game, with separate data')
    parser.add_argument('--translation', type=pathlib.Path, help='Explicitly include your optional translation ZIP')
    parser.add_argument('--output', type=pathlib.Path, default=ROOT / 'build/UntilThen-fixed-unsigned.apk')
    parser.add_argument('--keystore', type=pathlib.Path)
    parser.add_argument('--alias', default='untilthen')
    args = parser.parse_args()
    sdk = args.tools_dir
    for name in ['android.jar', 'r8.jar'] + (['apksigner.jar'] if args.keystore else []):
        if not (sdk / name).is_file():
            parser.error('Missing tool: ' + str(sdk / name))
    if args.output.resolve() == args.base.resolve():
        parser.error('Output must differ from the base APK')
    if args.keystore and 'UNTIL_KS_PASS' not in os.environ:
        parser.error('Set UNTIL_KS_PASS for signing; do not put passwords in source files')
    classes, dex = ROOT / 'build/apk-classes', ROOT / 'build/apk-dex'
    for directory in [classes, dex]:
        if directory.exists():
            shutil.rmtree(directory)
        directory.mkdir(parents=True)
    bundle = ROOT / 'patch_bundle.zip'
    build(bundle)
    run_java(['-m', 'jdk.compiler/com.sun.tools.javac.Main', '--release', '8',
              '-cp', sdk / 'android.jar', '-d', classes,
              *sorted((ROOT / 'src/launcher').glob('*.java'))], args.java)
    run_java(['-cp', sdk / 'r8.jar', 'com.android.tools.r8.D8', '--release',
              '--min-api', '24', '--lib', sdk / 'android.jar', '--output', dex,
              *sorted(classes.rglob('*.class'))], args.java)
    if len(list(dex.glob('*.dex'))) != 1:
        raise ValueError('Unexpected multidex launcher')
    args.output.parent.mkdir(parents=True, exist_ok=True)
    unsigned = args.output.with_name(args.output.stem + '.unsigned.apk') if args.keystore else args.output
    with zipfile.ZipFile(args.base) as original, zipfile.ZipFile(unsigned, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=9) as output:
        if len(set(original.namelist())) != len(original.namelist()):
            raise ValueError('Base APK has duplicate entries')
        if any(not name.startswith('Lcom/polychroma/untilthen/') for name in dex_classes(original.read('classes3.dex'))):
            raise ValueError('classes3.dex contains code outside the launcher')
        for info in original.infolist():
            name = info.filename
            if info.is_dir() or name in ['classes3.dex', 'assets/patch_bundle.zip', 'assets/ru_patch.zip']:
                continue
            if name.upper() == 'META-INF/MANIFEST.MF' or re.match(r'^META-INF/[^/]+\.(SF|RSA|DSA|EC)$', name, re.I):
                continue
            if name.lower().endswith('.pck'):
                raise ValueError('Base APK unexpectedly contains a game PCK')
            data = original.read(name)
            if name == 'AndroidManifest.xml':
                data = update_manifest(data, args.version_code, args.test_package, args.version_name)
            if name == 'assets/_cl_' and args.test_package:
                data = data.replace(b'com.polychroma.untilthen', b'com.polychroma.untiltest')
            if name == INK_LIBRARY:
                data = fix_ink_globals(data)
            aligned_entry(output, name, data, info.compress_type)
        aligned_entry(output, 'classes3.dex', (dex / 'classes.dex').read_bytes())
        aligned_entry(output, 'assets/patch_bundle.zip', bundle.read_bytes())
        if args.translation:
            aligned_entry(output, 'assets/ru_patch.zip', args.translation.read_bytes())
    verify_alignment(unsigned)
    with zipfile.ZipFile(unsigned) as output, zipfile.ZipFile(args.base) as original:
        for name in original.namelist():
            if name == INK_LIBRARY:
                if output.read(name) != fix_ink_globals(original.read(name)):
                    raise ValueError('Native Ink patch verification failed')
                continue
            if name.startswith('lib/') or name in ['classes.dex', 'classes2.dex', 'resources.arsc'] or name == 'assets/_cl_' and not args.test_package:
                if original.read(name) != output.read(name):
                    raise ValueError('Base engine changed: ' + name)
        required = ['LauncherActivity', 'PckPatcher', 'PatchApplier', 'PackImporter', 'PackFiles']
        names = dex_classes(output.read('classes3.dex'))
        for name in required:
            if 'Lcom/polychroma/untilthen/' + name + ';' not in names:
                raise ValueError('Missing launcher class: ' + name)
        values = {(element, name): value for element, name, value, _, _ in manifest_attributes(output.read('AndroidManifest.xml'))}
        if args.version_name is not None and values['manifest', 'versionName'] != args.version_name:
            raise ValueError('APK versionName verification failed')
        print('Manifest:', {key[1]: value for key, value in values.items() if key in [('manifest', 'package'), ('manifest', 'versionCode'), ('manifest', 'versionName'), ('uses-sdk', 'minSdkVersion')]})
    if args.keystore:
        run_java(['-jar', sdk / 'apksigner.jar', 'sign', '--ks', args.keystore,
                  '--ks-key-alias', args.alias, '--ks-pass', 'env:UNTIL_KS_PASS',
                  '--key-pass', 'env:UNTIL_KS_PASS', '--v4-signing-enabled', 'false',
                  '--out', args.output, unsigned], args.java)
        run_java(['-jar', sdk / 'apksigner.jar', 'verify', '--verbose', args.output], args.java)
        verify_alignment(args.output)
    print('Built and checked:', args.output)

if __name__ == '__main__':
    main()
