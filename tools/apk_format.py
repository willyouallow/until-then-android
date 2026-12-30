"""Small readers for the existing APK's binary XML, DEX class list and alignment.

No resource compilation: edit integers and equal-length manifest strings only.
"""
import re
import struct
import zipfile

def chunks(data):
    position = 8
    while position < len(data):
        kind, header, size = struct.unpack_from('<HHI', data, position)
        if size < header or position + size > len(data):
            raise ValueError('Invalid binary XML chunk')
        yield kind, header, size, position
        position += size

def strings(data, start):
    count, _, flags, offset, _ = struct.unpack_from('<IIIII', data, start + 8)
    result = []
    for i in range(count):
        position = start + offset + struct.unpack_from('<I', data, start + 28 + i * 4)[0]
        def length(unit):
            nonlocal position
            value = int.from_bytes(data[position:position + unit], 'little')
            position += unit
            flag = 1 << (unit * 8 - 1)
            if value & flag:
                value = ((value & (flag - 1)) << (unit * 8)) | int.from_bytes(data[position:position + unit], 'little')
                position += unit
            return value
        if flags & 256:
            length(1)
            size = length(1)
            result.append(data[position:position + size].decode('utf-8'))
        else:
            size = length(2)
            result.append(data[position:position + size * 2].decode('utf-16le'))
    return result

def manifest_attributes(data):
    pool = None
    for kind, header, size, position in chunks(data):
        if kind == 1:
            pool = strings(data, position)
        elif kind == 0x102:
            if pool is None:
                raise ValueError('XML has no string pool')
            element = pool[struct.unpack_from('<I', data, position + 20)[0]]
            start, stride, count = struct.unpack_from('<HHH', data, position + 24)
            for i in range(count):
                at = position + 16 + start + stride * i
                _, name, raw = struct.unpack_from('<III', data, at)
                value_type, value = data[at + 15], struct.unpack_from('<I', data, at + 16)[0]
                yield element, pool[name], pool[value] if value_type == 3 else value, value_type, at

ORIGINAL_PACKAGE = 'com.polychroma.untilthen'
RELEASE_PACKAGE = 'com.polychroma.untilport'
TEST_PACKAGE = 'com.polychroma.untiltest'

def update_manifest(data, version_code=None, test_package=False, version_name=None, application_id=None):
    output = bytearray(data)
    attrs = list(manifest_attributes(data))
    values = {(element, name): value for element, name, value, _, _ in attrs}
    base_package = values.get(('manifest', 'package'))
    if base_package not in (ORIGINAL_PACKAGE, RELEASE_PACKAGE, TEST_PACKAGE):
        raise ValueError('This builder expects the Until Then loader base APK')
    if test_package and application_id:
        raise ValueError('Choose either a test package or an application ID')
    target_package = TEST_PACKAGE if test_package else application_id or base_package
    if not re.fullmatch(r'[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*)+', target_package) or len(target_package) != len(base_package):
        raise ValueError('Application ID must be a valid equal-length package identifier')
    changes = {('manifest', 'versionCode'): version_code or int(values['manifest', 'versionCode']) + 1,
               ('uses-sdk', 'minSdkVersion'): max(24, int(values['uses-sdk', 'minSdkVersion']))}
    for element, name, value, kind, at in attrs:
        key = element, name
        if key in changes:
            if kind not in (16, 17) or data[at + 8:at + 12] != b'\xff' * 4:
                raise ValueError('Expected an integer manifest attribute: ' + name)
            struct.pack_into('<I', output, at + 16, changes.pop(key))
    if changes:
        raise ValueError('Required manifest attribute missing')
    # All imports go through ACTION_OPEN_DOCUMENT; broad storage access is unused.
    filtered = bytearray(output[:8])
    skip = False
    attributes = {at: (element, name, value) for element, name, value, _, at in attrs}
    for kind, header, size, position in chunks(output):
        if kind == 0x102:
            skip = any(element == 'uses-permission' and name == 'name' and value in
                       ['android.permission.READ_EXTERNAL_STORAGE', 'android.permission.WRITE_EXTERNAL_STORAGE',
                        'android.permission.MANAGE_EXTERNAL_STORAGE']
                       for at, (element, name, value) in attributes.items() if position <= at < position + size)
        if not skip:
            filtered.extend(output[position:position + size])
        if kind == 0x103:
            skip = False
    struct.pack_into('<I', filtered, 4, len(filtered))
    result = bytes(filtered)
    if version_name is not None:
        # Preserve the compiled resource layout for this loader base. Equal
        # UTF-8/UTF-16 lengths also preserve both string-pool length prefixes.
        old = values.get(('manifest', 'versionName'))
        if not isinstance(old, str) or not version_name:
            raise ValueError('Expected a non-empty versionName')
        changed = 0
        for encoding, terminator in [('utf-8', b'\0'), ('utf-16le', b'\0\0')]:
            before, after = old.encode(encoding) + terminator, version_name.encode(encoding) + terminator
            if len(before) != len(after):
                raise ValueError('versionName must have the same encoded length as the base APK')
            changed += result.count(before)
            result = result.replace(before, after)
        if changed != 1:
            raise ValueError('Unexpected versionName string pool')
    if target_package != base_package:
        # Equal-length identifiers preserve string-pool offsets and class names.
        for suffix in ['', '.fileprovider']:
            old = base_package + suffix
            new = target_package + suffix
            changed = 0
            for encoding, terminator in [('utf-8', b'\0'), ('utf-16le', b'\0\0')]:
                before, after = old.encode(encoding) + terminator, new.encode(encoding) + terminator
                changed += result.count(before)
                result = result.replace(before, after)
            if changed != 1:
                raise ValueError('Unexpected application ID string pool')
    # Equal-length Godot host activity swap: com.godot.game.GodotApp -> com.godot.game.PortHost
    old_host, new_host = 'com.godot.game.GodotApp', 'com.godot.game.PortHost'
    if old_host.encode('utf-8') in result or old_host.encode('utf-16le') in result:
        changed = 0
        for encoding, terminator in [('utf-8', b'\0'), ('utf-16le', b'\0\0')]:
            before, after = old_host.encode(encoding) + terminator, new_host.encode(encoding) + terminator
            changed += result.count(before)
            result = result.replace(before, after)
        if changed != 1:
            raise ValueError('Unexpected GodotApp host activity string pool')
    return result

def encode_command_line(args):
    out = bytearray(struct.pack('<I', len(args)))
    for item in args:
        raw = item.encode('utf-8')
        out.extend(struct.pack('<I', len(raw)))
        out.extend(raw)
    return bytes(out)

def dex_classes(data):
    count, offset = struct.unpack_from('<II', data, 96)
    type_offset = struct.unpack_from('<I', data, 68)[0]
    string_offset = struct.unpack_from('<I', data, 60)[0]
    result = []
    for i in range(count):
        cls = struct.unpack_from('<I', data, offset + 32 * i)[0]
        name = struct.unpack_from('<I', data, type_offset + cls * 4)[0]
        at = struct.unpack_from('<I', data, string_offset + name * 4)[0]
        while data[at] & 128:
            at += 1
        at += 1
        result.append(data[at:data.index(0, at)].decode('utf-8'))
    return result

def aligned_entry(archive, name, data, compression=zipfile.ZIP_DEFLATED):
    info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
    info.compress_type = compression
    info.external_attr = 0o644 << 16
    if compression == zipfile.ZIP_STORED:
        alignment = 16384 if name.endswith('.so') else 4
        position = archive.fp.tell() + 30 + len(name.encode('utf-8'))
        padding = (-position) % alignment
        if padding:
            while padding < 4:
                padding += alignment
            info.extra = struct.pack('<HH', 0xD935, padding - 4) + bytes(padding - 4)
    archive.writestr(info, data)

def verify_alignment(path):
    with zipfile.ZipFile(path) as archive, open(path, 'rb') as raw:
        if archive.testzip() is not None:
            raise ValueError('APK CRC verification failed')
        for info in archive.infolist():
            if info.compress_type != zipfile.ZIP_STORED:
                continue
            raw.seek(info.header_offset + 26)
            name, extra = struct.unpack('<HH', raw.read(4))
            offset = info.header_offset + 30 + name + extra
            alignment = 16384 if info.filename.endswith('.so') else 4
            if offset % alignment:
                raise ValueError('Unaligned APK entry: ' + info.filename)


def small_page_libraries(path):
    """Report ARM64 ELF LOAD segments with alignment below 16 KiB."""
    with zipfile.ZipFile(path) as archive:
        for name in archive.namelist():
            if not name.startswith('lib/arm64-v8a/') or not name.endswith('.so'):
                continue
            with archive.open(name) as stream:
                header = stream.read(64)
                if header[:6] != b'\x7fELF\x02\x01':
                    raise ValueError('Expected little-endian ELF64: ' + name)
                offset = struct.unpack_from('<Q', header, 32)[0]
                size, count = struct.unpack_from('<HH', header, 54)
                stream.seek(offset)
                for _ in range(count):
                    segment = stream.read(size)
                    if struct.unpack_from('<I', segment)[0] == 1 and struct.unpack_from('<Q', segment, 48)[0] < 16384:
                        yield name
                        break
