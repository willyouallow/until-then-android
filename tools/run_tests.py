#!/usr/bin/env python3
"""Compile and execute game-independent installer tests with a JDK 17+."""
import argparse
import pathlib
import shutil
from java_tools import run_java

ROOT = pathlib.Path(__file__).resolve().parents[1]

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--java')
    parser.add_argument('--json', type=pathlib.Path, required=True,
                        help='org.json jar, for host tests only')
    args = parser.parse_args()
    classes = ROOT / 'build/test-classes'
    data = ROOT / 'build/test-data'
    if data.exists():
        shutil.rmtree(data)
    classes.mkdir(parents=True, exist_ok=True)
    sources = [ROOT / 'src/launcher' / (name + '.java') for name in
               ['PckPatcher', 'PatchApplier', 'PackImporter', 'PackFiles', 'SaveTransfer',
                'PortSettings', 'LocalizationManager']]
    run_java(['-m', 'jdk.compiler/com.sun.tools.javac.Main', '--release', '8',
              '-cp', args.json, '-d', classes, *sources, *sorted((ROOT / 'tests').glob('*.java'))], args.java)
    command = ['-cp', str(classes) + ':' + str(args.json),
               'com.polychroma.untilthen.InstallerTests', data]
    run_java(command, args.java)
    for mode in ['crash', 'crash-index', 'crash-commit']:
        # A separate JVM is intentionally terminated in the transaction.
        import subprocess
        try:
            run_java(command + [mode], args.java)
        except subprocess.CalledProcessError as error:
            if error.returncode != 77:
                raise
        else:
            raise RuntimeError('The crash hook did not terminate the child JVM')
        run_java(command + ['recover'] + (['committed'] if mode == 'crash-commit' else []), args.java)
    print('All installer and process-death checks passed.')
    saves = ['-cp', str(classes) + ':' + str(args.json),
             'com.polychroma.untilthen.SaveTransferTests', data / 'saves']
    run_java(saves, args.java)
    import subprocess
    for mode, code in [('crash', 78), ('crash-committed', 79)]:
        try:
            run_java(saves + [mode], args.java)
        except subprocess.CalledProcessError as error:
            if error.returncode != code:
                raise
        else:
            raise RuntimeError('The save-import crash hook did not terminate the child JVM')
        run_java(saves + ['recover'] + (['committed'] if code == 79 else []), args.java)

if __name__ == '__main__':
    main()
