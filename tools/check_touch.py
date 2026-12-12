#!/usr/bin/env python3
"""Run the production touch overlay in an isolated Godot project.

Uses a native Godot executable supplied by the developer, with --headless.
Optional --patched-pck adds local game handlers only in the temporary project.
"""
import argparse, hashlib, json, os, pathlib, shutil, struct, subprocess, tempfile
ROOT = pathlib.Path(__file__).resolve().parents[1]

def prepare_project(project):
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
signal will_change_scene()
var config = {"cursor_sensitivity": 1.0}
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
var pointer_events = []
var touch_cursor_visible := false
func get_game_cursor_position(): return get_viewport().get_mouse_position()
func parse_pointer_click(event): pointer_events.append(event)
func note_real_pointer(_position): touch_cursor_visible = false
func reset_game_cursor(): touch_cursor_visible = false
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
    tvm = project / 'scenes/_main/ch1sc1c/TvmScreen.gd'
    tvm.parent.mkdir(parents=True, exist_ok=True)
    tvm.write_text('extends Control\n')
    (project / 'HeadlessOverlay.gd').write_text('''extends "res://TouchOverlay.gd".TouchOverlayControl
func _dispatch_event(event: InputEvent):
    super._dispatch_event(event)
    Input.flush_buffered_events()
    get_viewport().push_input(event)
''')
    return project


def prepare_minigames(project, pack):
    """Use only local, patched code. These fixtures never enter the probe or APK."""
    from check_real_pack import index
    _, entries = index(pack)
    manifest = json.loads((ROOT / 'patches/manifest.json').read_text())
    hashes = {t['path']: {v['result_sha256'] for v in t['sources']} for t in manifest['targets']}

    def read(name):
        key = 'res://' + name
        _, offset, size, md5 = entries[key]
        with pack.open('rb') as stream:
            stream.seek(offset)
            data = stream.read(size)
        if hashlib.md5(data).digest() != md5 or (key in hashes and hashlib.sha256(data).hexdigest() not in hashes[key]):
            raise ValueError('Expected the current patched PCK for ' + name)
        return data.decode()

    def fixture(name, source):
        path = project / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source)

    for name in ['scenes/karaoke/InputHandler.gd', 'utils/RhythmGameConstants.gd']:
        name = 'modules/rhythm-minigame/' + name
        fixture(name, read(name))
    utils = read('Utils.gd')
    fixture('regression/Cursor.gd', 'extends Node\nvar joy_deadzone = 0.18\nvar joy_exponent = 1.0\n' +
            utils[utils.index('func get_cursor_input'):utils.index('const TOUCH_INPUT_DEVICE')])
    # Force just the platform predicate in the local fixture on desktop Godot.
    position = utils[utils.index('const TOUCH_INPUT_DEVICE'):].replace('OS.get_name()', '"Android"')
    fixture('regression/CursorPosition.gd', 'extends Node\n' + position)
    for name, path in [('TVM', 'scenes/_main/ch1sc1c/TvmScreen.gd'),
                       ('Bulletin', 'scenes/_main/ch1sc5a/minigame_bulletin_board/MinigameBulletinBoard.gd'),
                       ('Pointer', 'ui/components/Pointer/Pointer.gd')]:
        code = read(path)
        start = code.index('func _emulate_mouse(')
        fixture('regression/' + name + '.gd', 'extends Node\n' + code[start:code.index('\nfunc ', start)])
    board = read('scenes/_main/ch4sc1b/MinigameLabBoard/MinigameLabBoard.gd')
    fixture('regression/Board.gd', '''extends Node
var focus = {"active": true}
var _transitioning := false
var closed := 0
func disappear(): closed += 1
func _scroll_up(): pass
func _scroll_down(): pass
''' + board[board.index('func _input('):])


def build_probe(project, output):
    """Synthetic PCK for the exact engine in a disposable Android test package.

    Does not install anything or replace user files. Deploy only to an isolated
    QA package, preserving its original pack. No original game assets are used.
    """
    names = ['project.godot', 'Game.gd', 'Utils.gd', 'FocusManager.gd', 'Service.gd', 'TouchOverlay.gd', 'runner.gd']
    names += ['HeadlessOverlay.gd', 'scenes/_main/ch1sc1c/TvmScreen.gd']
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
    p.add_argument('--patched-pck', type=pathlib.Path, help='Exercise local game handlers from check_real_pack.py')
    p.add_argument('--godot', type=pathlib.Path)
    p.add_argument('--android-libs', type=pathlib.Path)
    p.add_argument('--probe-pack', type=pathlib.Path, help='Build synthetic PCK for an isolated Android QA package')
    args = p.parse_args()
    if not args.godot and not args.probe_pack:
        p.error('Provide --godot to run tests or --probe-pack to build the Android test pack')
    if args.patched_pck and not args.godot:
        p.error('--patched-pck requires --godot')
    (ROOT / 'build').mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=ROOT / 'build', prefix='touch-') as directory:
        run_checks(args, prepare_project(pathlib.Path(directory)))


def run_checks(args, project):
    if args.probe_pack:
        build_probe(project, args.probe_pack)
    if not args.godot:
        return
    if args.patched_pck:
        prepare_minigames(project, args.patched_pck)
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
    if log.returncode or 'FAIL:' in log.stdout or 'SCRIPT ERROR' in log.stdout or 'ERROR:' in log.stdout or 'TOUCH TESTS PASSED' not in log.stdout:
        raise SystemExit(log.returncode or 1)

if __name__ == '__main__':
    main()
