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
from apk_format import (aligned_entry, dex_classes, manifest_attributes, update_manifest,
                        verify_alignment, small_page_libraries, RELEASE_PACKAGE, TEST_PACKAGE)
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
    parser.add_argument('--version-name', help='Display version, same encoded length as the base (e.g. 1.6)')
    parser.add_argument('--test-package', action='store_true', help='Install beside the existing game, with separate data')
    parser.add_argument('--application-id', help='Equal-length Android package; defaults to the new release package')
    parser.add_argument('--translation', type=pathlib.Path, help='Explicitly include your optional translation ZIP')
    parser.add_argument('--output', type=pathlib.Path, default=ROOT / 'build/UntilThen-fixed-unsigned.apk')
    parser.add_argument('--keystore', type=pathlib.Path)
    parser.add_argument('--alias', default='untilthen')
    args = parser.parse_args()
    if args.test_package and args.application_id:
        parser.error('Choose either --test-package or --application-id')
    target_package = TEST_PACKAGE if args.test_package else args.application_id or RELEASE_PACKAGE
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
        base_values = {(e, n): v for e, n, v, _, _ in manifest_attributes(original.read('AndroidManifest.xml'))}
        base_package = base_values['manifest', 'package']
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
                data = update_manifest(data, args.version_code, False, args.version_name, target_package)
            if name == 'assets/_cl_':
                data = data.replace(base_package.encode(), target_package.encode())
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
            if name.startswith('lib/') or name in ['classes.dex', 'classes2.dex', 'resources.arsc'] or name == 'assets/_cl_' and target_package == base_package:
                if original.read(name) != output.read(name):
                    raise ValueError('Base engine changed: ' + name)
        required = ['LauncherActivity', 'PckPatcher', 'PatchApplier', 'PackImporter', 'PackFiles', 'SaveTransfer']
        names = dex_classes(output.read('classes3.dex'))
        for name in required:
            if 'Lcom/polychroma/untilthen/' + name + ';' not in names:
                raise ValueError('Missing launcher class: ' + name)
        values = {(element, name): value for element, name, value, _, _ in manifest_attributes(output.read('AndroidManifest.xml'))}
        if values['manifest', 'package'] != target_package or values['provider', 'authorities'] != target_package + '.fileprovider':
            raise ValueError('Application ID/provider verification failed')
        if target_package.encode() not in output.read('assets/_cl_'):
            raise ValueError('Godot pack path verification failed')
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
    for name in small_page_libraries(args.output):
        print('Warning: ELF LOAD alignment below 16 KiB:', name)
    print('Built and checked:', args.output)

if __name__ == '__main__':
    main()
