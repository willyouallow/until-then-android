#!/usr/bin/env python3
"""Run the APK's actual ARM64 Ink runtime on Android, without starting Godot.

The synthetic story is created here; it contains no game assets. --pck also
checks the user's chapter 2.5a story in memory. All PCK access is read-only.
Run the C++ ABI calls in this short-lived process, never inside an app process.
"""
import argparse
import ctypes as C
import hashlib
import pathlib
import platform
import struct
import zipfile
from native_patches import INK_LIBRARY, INK_FIXED_SHA256, fix_ink_globals

ROOT = pathlib.Path(__file__).resolve().parents[1]


def ink_hash(text):
    value = 37
    for char in text.encode():
        value = ((value * 54059) ^ (char * 76963)) & 0xFFFFFFFF
    return value


def fixture(with_globals=True):
    strings = b'flag=\0count=\0hello\0\0'
    def op(command, value=None, flag=0):
        return bytes([command, flag]) + (struct.pack('<I', value) if value is not None else b'')
    flag, count = ink_hash('completed'), ink_hash('count')
    blocks = {'main': op(15)}
    if with_globals:
        blocks['global decl'] = (op(21) + op(2, 0) + op(20, flag) +
                                 op(1, 0) + op(20, count) + op(22) + op(16))
        blocks['complete_action'] = (op(21) + op(2, 1) + op(20, flag, 1) +
                                     op(26, count) + op(1, 1) + op(36) +
                                     op(20, count, 1) + op(22) + op(15))
        blocks['inspect'] = (op(0, 0) + op(21) + op(26, flag) + op(23) + op(22) + op(7) +
                             op(0, 6) + op(21) + op(26, count) + op(23) + op(22) + op(7) + op(15))
    else:
        blocks['inspect'] = op(0, 13) + op(7) + op(15)
    code, table = b'', b''
    for name, block in blocks.items():
        table += struct.pack('<II', ink_hash(name), len(code))
        code += block
    # InkBIN v0: header, strings, no lists, no counted containers, path table, code.
    return (struct.pack('<HII', 1, 20, 0) + strings + struct.pack('<III', 0xFFFFFFFF, 0, 0xFFFFFFFF) +
            table + struct.pack('<I', 0xFFFFFFFF) + code)


class StoryPtr(C.Structure):
    _fields_ = [('story', C.c_void_p), ('instance', C.c_void_p), ('ptr', C.c_void_p)]


class NativeString(C.Structure):
    _fields_ = [('capacity', C.c_uint64), ('length', C.c_uint64), ('data', C.c_void_p)]


class Runtime:
    def __init__(self, library, cxx):
        self.cxx = C.CDLL(str(cxx), mode=C.RTLD_GLOBAL)
        self.lib = C.CDLL(str(library), mode=C.RTLD_GLOBAL)
        def bind(name, result, *arguments):
            function = getattr(self.lib, name)
            function.argtypes, function.restype = list(arguments), result
            return function
        self.open = bind('_ZN3ink7runtime5story11from_binaryEPhjb', C.c_void_p, C.c_void_p, C.c_uint, C.c_bool)
        self.globals = bind('_ZN3ink7runtime8internal10story_impl11new_globalsEv', StoryPtr, C.c_void_p)
        self.runner = bind('_ZN3ink7runtime8internal10story_impl10new_runnerENS0_9story_ptrINS0_17globals_interfaceEEE',
                           StoryPtr, C.c_void_p, C.POINTER(StoryPtr))
        self.move = bind('_ZN3ink7runtime8internal11runner_impl7move_toEj', C.c_bool, C.c_void_p, C.c_uint)
        self.can = bind('_ZNK3ink7runtime8internal11runner_impl12can_continueEv', C.c_bool, C.c_void_p)
        self.line = bind('_ZN3ink7runtime8internal11runner_impl7getlineEv', NativeString, C.c_void_p)
        self.delete = getattr(self.cxx, '_ZdlPv')
        self.delete.argtypes, self.delete.restype = [C.c_void_p], None
        self.keep = []

    def story(self, data):
        buffer = C.create_string_buffer(data)
        story = self.open(buffer, len(data), False)
        if not story:
            raise RuntimeError('Native story creation failed')
        self.keep.append(buffer)
        return story, self.globals(story)

    def run(self, story, globals, knot):
        # Non-trivial C++ value parameters are indirect. Retain all wrappers and
        # runners until process exit, avoiding cross-library destructor calls.
        argument = StoryPtr(globals.story, globals.instance, globals.ptr)
        runner = self.runner(story, C.byref(argument))
        self.keep.extend([argument, runner])
        if not runner.ptr or not self.move(runner.ptr, ink_hash(knot)):
            raise RuntimeError('Cannot enter native story knot: ' + knot)
        lines = []
        for _ in range(500):
            if not self.can(runner.ptr):
                return lines
            value = self.line(runner.ptr)
            raw = C.string_at(C.addressof(value), 24)
            if raw[0] & 1:
                text = C.string_at(value.data, value.length).decode()
                self.delete(value.data)
            else:
                text = raw[1:1 + (raw[0] >> 1)].decode()
            if text.strip():
                lines.append(text.strip())
        raise RuntimeError('Native story did not stop')


def check_synthetic(runtime, expect_bug):
    story, shared = runtime.story(fixture())
    assert runtime.run(story, shared, 'inspect') == ['flag=false', 'count=0']
    runtime.run(story, shared, 'complete_action')
    runtime.run(story, shared, 'complete_action')
    result = runtime.run(story, shared, 'inspect')
    expected = ['flag=false', 'count=0'] if expect_bug else ['flag=true', 'count=2']
    assert result == expected, (result, expected)
    separate = runtime.globals(story)
    assert runtime.run(story, separate, 'inspect') == ['flag=false', 'count=0']
    assert runtime.run(story, shared, 'inspect') == expected
    plain, no_globals = runtime.story(fixture(False))
    assert runtime.run(plain, no_globals, 'inspect') == ['hello']
    assert runtime.run(plain, no_globals, 'inspect') == ['hello']
    print('PASS synthetic:', 'original reset reproduced' if expect_bug else
          'shared flag + counter persist; separate globals isolated; no-globals path works')


def check_game(runtime, pck, expect_bug):
    from check_real_pack import index
    _, entries = index(pck)
    _, offset, size, _ = entries['res://assets/story/2/5a/$.inkb']
    with pck.open('rb') as stream:
        stream.seek(offset)
        data = stream.read(size)
    story, shared = runtime.story(data)
    runtime.run(story, shared, 'take_out_garbage')
    # No presenter/UI is needed to exercise these remaining one-shot actions.
    unlocked = []
    for knot in ['bills', 'after_interact', 'after_interact', 'after_interact', 'after_interact']:
        unlocked.extend(runtime.run(story, shared, knot))
    blocked = runtime.run(story, shared, 'block_hallway')
    if expect_bug:
        assert not any('allow_goto_hallway true' in line for line in unlocked)
        assert any('garbage' in line or 'kitchen' in line or 'worms' in line for line in blocked), blocked
    else:
        assert any('allow_goto_hallway true' in line for line in unlocked), unlocked
        assert not any('garbage' in line or 'kitchen' in line or 'worms' in line for line in blocked), blocked
    print('PASS chapter 2.5a:', 'original softlock reproduced' if expect_bug else
          'garbage completion survives new runners; sixth action unlocks hallway')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--apk', type=pathlib.Path, default=ROOT / 'UntilThen-Loader.apk')
    parser.add_argument('--pck', type=pathlib.Path)
    parser.add_argument('--original', action='store_true', help='Reproduce the unfixed reset instead of applying the fix')
    parser.add_argument('--require-fixed', action='store_true', help='Require that the APK already contains the fixed library')
    args = parser.parse_args()
    if platform.machine() != 'aarch64' or C.sizeof(C.c_void_p) != 8 or not pathlib.Path('/system/bin/linker64').exists():
        parser.error('This native runtime check requires Android ARM64')
    directory = ROOT / 'build/native-ink-check'
    directory.mkdir(parents=True, exist_ok=True)
    library, cxx = directory / 'libinkcpp.so', directory / 'libc++_shared.so'
    with zipfile.ZipFile(args.apk) as apk:
        data = apk.read(INK_LIBRARY)
        if args.require_fixed and hashlib.sha256(data).hexdigest() != INK_FIXED_SHA256:
            parser.error('APK does not contain the fixed Ink library')
        library.write_bytes(data if args.original else fix_ink_globals(data))
        cxx.write_bytes(apk.read('lib/arm64-v8a/libc++_shared.so'))
    runtime = Runtime(library.resolve(), cxx.resolve())
    check_synthetic(runtime, args.original)
    if args.pck:
        check_game(runtime, args.pck, args.original)


if __name__ == '__main__':
    main()
