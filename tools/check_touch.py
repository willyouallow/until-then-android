#!/usr/bin/env python3
"""Run the production touch overlay in an isolated Godot project.

Uses a native Godot executable supplied by the developer, with --headless.
No original game content, Android permissions or installed game data is used.
"""
import argparse, hashlib, os, pathlib, shutil, struct, subprocess
ROOT = pathlib.Path(__file__).resolve().parents[1]

def prepare_project():
    project = ROOT / 'build/touch-tests'
    project.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / 'src/touch/TouchOverlay.gd', project / 'TouchOverlay.gd')
    shutil.copyfile(ROOT / 'tests/touch/runner.gd', project / 'runner.gd')
    (project / 'project.godot').write_text('''config_version=5
[application]
config/name="Until Then touch tests"
config/use_custom_user_dir=true
config/custom_user_dir_name="untilthen-isolated-touch-tests"
[display]
window/size/viewport_width=1280
window/size/viewport_height=720
[rendering]
renderer/rendering_method="gl_compatibility"
[autoload]
Game="*res://Game.gd"
Utils="*res://Utils.gd"
FocusManager="*res://FocusManager.gd"
Service="*res://Service.gd"
''')
    (project / 'Game.gd').write_text('''extends Node
var paused: bool:
 set(value): get_tree().paused = value
 get: return get_tree().paused
var ng_plus = false
var is_main_game = true
var was_scene_completed = false
''')
    (project / 'Utils.gd').write_text('''extends Node
const TOUCH_INPUT_DEVICE = 15
var is_phone_active = false
''')
    (project / 'FocusManager.gd').write_text('''extends Node
var stack = ["main"]
func push_focus(value): stack.push_front(value)
func pop_focus(value): stack.erase(value)
func is_focus_universal(): return stack.front() == "main"
''')
    (project / 'Service.gd').write_text('''extends Node
var registry = {}
func of(value): return registry.get(value)
''')
    return project


def build_probe(project, output):
    """Synthetic PCK for the exact engine in a disposable Android test package.

    Does not install anything or replace user files. Deploy only to an isolated
    QA package, preserving its original pack. No original game assets are used.
    """
    names = ['project.godot', 'Game.gd', 'Utils.gd', 'FocusManager.gd', 'Service.gd', 'TouchOverlay.gd', 'runner.gd']
    files = {name: (project / name).read_bytes() for name in names}
    adapter = '''extends Node
var root: Window:
\tget: return get_tree().root
var current_scene: Node:
\tget: return get_tree().current_scene
var process_frame: Signal:
\tget: return get_tree().process_frame
func quit(code: int = 0):
\tget_tree().quit(code)
'''
    files['runner.gd'] = files['runner.gd'].decode().replace('extends SceneTree', adapter, 1).replace('func _initialize():', 'func _ready():', 1).encode()
    files['Runner.tscn'] = b'[gd_scene load_steps=2 format=3]\n[ext_resource type="Script" path="res://runner.gd" id="1"]\n[node name="TouchTests" type="Node"]\nprocess_mode = 3\nscript = ExtResource("1")\n'
    files['project.godot'] = files['project.godot'].replace(b'[application]', b'[application]\nrun/main_scene="res://Runner.tscn"')
    # This QA package must have separate data; never point it at the real game.
    files['project.godot'] = files['project.godot'].replace(b'config/use_custom_user_dir=true', b'config/use_custom_user_dir=false')
    files['.godot/global_script_class_cache.cfg'] = b'list=[]\n'
    entries = []
    for name, data in sorted(files.items()):
        path = ('res://' + name).encode() + b'\0'
        path += bytes(-len(path) % 4)
        entries.append((path, data))
    base = 100 + sum(4 + len(path) + 36 for path, _ in entries)
    base += -base % 16
    index = bytearray(struct.pack('<4sIIIIIQ', b'GDPC', 2, 4, 1, 4, 0, base) + bytes(64) + struct.pack('<I', len(entries)))
    body = bytearray()
    for path, data in entries:
        body += bytes(-len(body) % 16)
        index += struct.pack('<I', len(path)) + path + struct.pack('<QQ16sI', len(body), len(data), hashlib.md5(data).digest(), 0)
        body += data
    index += bytes(base - len(index))
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(index + body)
    print('Built synthetic Android runtime probe:', output)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--godot', type=pathlib.Path)
    p.add_argument('--android-libs', type=pathlib.Path)
    p.add_argument('--probe-pack', type=pathlib.Path, help='Build synthetic PCK for an isolated Android QA package')
    args = p.parse_args()
    if not args.godot and not args.probe_pack:
        p.error('Provide --godot to run tests or --probe-pack to build the Android test pack')
    project = prepare_project()
    if args.probe_pack:
        build_probe(project, args.probe_pack)
    if not args.godot:
        return
    env = os.environ.copy()
    # Isolate test preferences from both the app and developer's Godot config.
    data = project / 'userdata'
    data.mkdir(exist_ok=True)
    env['XDG_DATA_HOME'] = str(data)
    env['XDG_CONFIG_HOME'] = str(data)
    command = [str(args.godot.resolve())]
    if args.android_libs:
        command.insert(0, '/system/bin/linker64')
        env['LD_LIBRARY_PATH'] = str(args.android_libs.resolve())
    log = subprocess.run(command + ['--headless', '--path', str(project), '--script', 'runner.gd'], env=env,
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=90)
    (ROOT / 'build/touch-test-results.txt').write_text(log.stdout)
    print(log.stdout, end='')
    if log.returncode or 'SCRIPT ERROR' in log.stdout or 'ERROR:' in log.stdout or 'TOUCH TESTS PASSED' not in log.stdout:
        raise SystemExit(log.returncode or 1)

if __name__ == '__main__':
    main()
