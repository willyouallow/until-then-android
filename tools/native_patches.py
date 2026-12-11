"""Verified fixes for the native libraries supplied with the loader base."""
import hashlib

INK_LIBRARY = 'lib/arm64-v8a/libinkcpp.so'
INK_ORIGINAL_SHA256 = '2b49418f91ed2d09ebffae99e89dd33cb99f415f8790edd37779dfc43519c673'
INK_FIXED_SHA256 = 'b170fe95d2893a129d85b42d6969c1a91ba5ab42fd9537dd96f7fbdd6a873ca4'
INK_OFFSET = 0x7B6B0
INK_BEFORE = bytes.fromhex(
    'a0000036e00314aaf44f41a9fd7bc2a8ccb901142800805268622639f44f41a9fd7bc2a8c0035fd6')
INK_AFTER = bytes.fromhex(
    '60000036e00314aaceb901942800805268622639f44f41a9fd7bc2a8c0035fd61f2003d51f2003d5')


def fix_ink_globals(data):
    """Set _globals_initialized after the successful global-declaration run.

    globals_impl::initialize_globals(runner_impl*) at VA/file offset 0x7b67c:
    the original sets the flag only if move_to("global decl") fails. Otherwise
    it tail-calls getline_silent, leaving the flag false. Every subsequent
    runner replays the declarations and resets shared variables.

    Replace the final ten AArch64 instructions (same 40 bytes):
      tbz w0, #0, 0x7b6bc
      mov x0, x20
      bl 0xe9df0                  // existing getline_silent PLT entry
      mov w8, #1
      strb w8, [x19, #0x998]     // existing _globals_initialized field
      ldp x20, x19, [sp, #16]
      ldp x29, x30, [sp], #32
      ret
      nop
      nop
    Both paths now set the flag. The prologue, stack layout, relocation target,
    ELF sections and library length stay intact. Unknown builds are rejected.
    """
    sha = hashlib.sha256(data).hexdigest()
    if sha == INK_FIXED_SHA256:
        return data
    if sha != INK_ORIGINAL_SHA256 or data[INK_OFFSET:INK_OFFSET + 40] != INK_BEFORE:
        raise ValueError('Unsupported libinkcpp.so; refusing an unverified native patch')
    result = data[:INK_OFFSET] + INK_AFTER + data[INK_OFFSET + 40:]
    if hashlib.sha256(result).hexdigest() != INK_FIXED_SHA256:
        raise ValueError('Native Ink patch result hash mismatch')
    return result
