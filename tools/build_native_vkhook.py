#!/usr/bin/env python3
"""Build ARM64 Android Vulkan driver hook libraries (libadrenotools + JNI GOT hook).

Outputs 16 KiB aligned ARM64 shared libraries with zero RPATH/RUNPATH dependencies:
  - libhook_impl.so
  - libmain_hook.so
  - libfile_redirect_hook.so
  - libvkhook.so
"""
import argparse
import pathlib
import shutil
import struct
import subprocess

ROOT = pathlib.Path(__file__).resolve().parents[1]
NATIVE_DIR = ROOT / 'src/native'
ADRENO_DIR = NATIVE_DIR / 'adrenotools'
DEFAULT_OUT = NATIVE_DIR / 'prebuilt/arm64-v8a'


def strip_runpath(path: pathlib.Path) -> None:
    data = bytearray(path.read_bytes())
    e_phoff = struct.unpack_from('<Q', data, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from('<HH', data, 54)
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        p_type, _, p_offset, _, _, p_filesz, _, _ = struct.unpack_from('<IIQQQQQQ', data, off)
        if p_type != 2:  # PT_DYNAMIC
            continue
        pos = p_offset
        entries = []
        while pos < p_offset + p_filesz:
            tag, val = struct.unpack_from('<qQ', data, pos)
            pos += 16
            if tag == 0:
                break
            if tag in (15, 29):  # DT_RPATH, DT_RUNPATH
                continue
            entries.append((tag, val))
        pos = p_offset
        for tag, val in entries:
            struct.pack_into('<qQ', data, pos, tag, val)
            pos += 16
        while pos < p_offset + p_filesz:
            struct.pack_into('<qQ', data, pos, 0, 0)
            pos += 16
        path.write_bytes(data)
        return


def run(cmd):
    subprocess.run([str(c) for c in cmd], check=True)


def build(out_dir: pathlib.Path, clang: str = 'clang', clangxx: str = 'clang++'):
    obj_dir = ROOT / 'build/native-vkhook-obj'
    if obj_dir.exists():
        shutil.rmtree(obj_dir)
    obj_dir.mkdir(parents=True, exist_ok=True)
    out_dir.mkdir(parents=True, exist_ok=True)

    cflags = ['-O2', '-fPIC', '-march=armv8-a', '-fvisibility=hidden', '-Wall']
    cxxflags = ['-O2', '-fPIC', '-march=armv8-a', '-std=c++17', '-fvisibility=hidden',
                '-fno-exceptions', '-fno-rtti', '-Wall']
    ldflags = ['-shared', '-Wl,-z,max-page-size=16384', '-Wl,--build-id=sha1']

    ns_dir = ADRENO_DIR / 'lib/linkernsbypass'
    run([clangxx, *cxxflags, f'-I{ns_dir}', '-c', ns_dir / 'android_linker_ns.cpp', '-o', obj_dir / 'android_linker_ns.o'])
    run([clangxx, *cxxflags, f'-I{ns_dir}', '-c', ns_dir / 'elf_soname_patcher.cpp', '-o', obj_dir / 'elf_soname_patcher.o'])

    run([clangxx, *cxxflags, f'-I{ADRENO_DIR / "include"}', f'-I{ns_dir}', '-c',
         ADRENO_DIR / 'src/hook/hook_impl.cpp', '-o', obj_dir / 'hook_impl.o'])
    run([clangxx, *ldflags, '-Wl,-soname,libhook_impl.so',
         obj_dir / 'hook_impl.o', obj_dir / 'android_linker_ns.o', obj_dir / 'elf_soname_patcher.o',
         '-landroid', '-llog', '-ldl', '-o', out_dir / 'libhook_impl.so'])

    run([clang, *cflags, f'-I{ADRENO_DIR / "include"}', '-c',
         ADRENO_DIR / 'src/hook/main_hook.c', '-o', obj_dir / 'main_hook.o'])
    run([clang, *ldflags, '-Wl,-z,global', '-Wl,-soname,libmain_hook.so',
         obj_dir / 'main_hook.o', f'-L{out_dir}', '-lhook_impl', '-o', out_dir / 'libmain_hook.so'])

    run([clang, *cflags, f'-I{ADRENO_DIR / "include"}', '-c',
         ADRENO_DIR / 'src/hook/file_redirect_hook.c', '-o', obj_dir / 'file_redirect_hook.o'])
    run([clang, *ldflags, '-Wl,-z,global', '-Wl,-soname,libfile_redirect_hook.so',
         obj_dir / 'file_redirect_hook.o', f'-L{out_dir}', '-lhook_impl', '-o', out_dir / 'libfile_redirect_hook.so'])

    run([clangxx, *cxxflags, f'-I{ADRENO_DIR / "include"}', f'-I{ADRENO_DIR}', f'-I{ns_dir}', '-c',
         ADRENO_DIR / 'src/driver.cpp', '-o', obj_dir / 'driver.o'])
    run([clangxx, *cxxflags, f'-I{ADRENO_DIR / "include"}', f'-I{ADRENO_DIR}', f'-I{ns_dir}', '-c',
         ADRENO_DIR / 'src/bcenabler.cpp', '-o', obj_dir / 'bcenabler.o'])
    run([clangxx, *cxxflags, f'-I{ADRENO_DIR / "include"}', '-c',
         NATIVE_DIR / 'vkhook_jni.cpp', '-o', obj_dir / 'vkhook_jni.o'])
    run([clangxx, *ldflags, '-Wl,-soname,libvkhook.so', '-Wl,--exclude-libs,ALL',
         obj_dir / 'vkhook_jni.o', obj_dir / 'driver.o', obj_dir / 'bcenabler.o',
         obj_dir / 'android_linker_ns.o', obj_dir / 'elf_soname_patcher.o',
         '-landroid', '-llog', '-ldl', '-o', out_dir / 'libvkhook.so'])

    for name in ['libhook_impl.so', 'libmain_hook.so', 'libfile_redirect_hook.so', 'libvkhook.so']:
        strip_runpath(out_dir / name)

    shutil.rmtree(obj_dir, ignore_errors=True)
    print('Built native Vulkan hook libraries in:', out_dir)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--out', type=pathlib.Path, default=DEFAULT_OUT)
    parser.add_argument('--clang', default='clang')
    parser.add_argument('--clangxx', default='clang++')
    args = parser.parse_args()
    build(args.out, args.clang, args.clangxx)
