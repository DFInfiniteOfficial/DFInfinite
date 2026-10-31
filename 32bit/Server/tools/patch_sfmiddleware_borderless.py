r"""Borderless windowed ("windowed fullscreen") for the Darkfall client: a small, reversible byte patch of
Build\All\Bin\sfmiddleware.dll (the 32-bit native module the Java client loads). Analysis + test checklist:
Source\notes\client_window_size.md section 6.

Rule after the patch: **windowed at the desktop size = borderless**. Nothing else changes:
  * windowed smaller than the desktop  -> the normal framed window (unchanged code path)
  * windowed at the desktop size       -> no frame, no caption, window = client = backbuffer = the primary screen
                                          at 0,0 (same window style the engine already uses for exclusive fullscreen)
  * FullScreen=1                       -> exclusive fullscreen (unchanged)
So the existing stores carry it with no new flag: HKCU\Software\Aventurine\Darkfall Width/Height = desktop,
FullScreen=0, and gui_manager_persistence.xml MEMBER_VIDEO_RESOLUTION = desktop + MEMBER_VIDEO_FULLSCREEN = false.
In-game Options > Video "2560x1440, fullscreen off" now means borderless too.

Patch sites (VA with the DLL's preferred base 0x00a30000; file offset in brackets):
  A  SFDXDeviceManager first device (FUN_012c39e0), windowed size test "desktopW <= W || desktopH <= H -> pick
     a smaller mode" becomes "desktopW < W || desktopH < H":
       012c3b8d [0x892f8d]  76 -> 72   jbe -> jb
       012c3b96 [0x892f96]  77 -> 73   ja  -> jae
  B  the same test in ChangeWindowResolution (FUN_012c3250):
       012c34c6 [0x8928c6]  76 -> 72
       012c34cf [0x8928cf]  77 -> 73
  C  new helper "frameless?" in the zero padding at the end of .text (VA 0158a660 [0xb59a60], 0x4f bytes):
       true when FullScreen, or windowed with Width >= SM_CXSCREEN or Height >= SM_CYSCREEN.
       Position independent (GetSystemMetrics read through the IAT slot relative to EIP, no new relocation);
       preserves every register but EAX/ECX, exactly like the original 18-byte FUN_00a472f0 it stands in for.
     .text VirtualSize 0x00b5965c -> 0x00b596b0 (section header [0x238]) so the helper bytes are mapped.
  D  the 0xff42 handler (window proc FUN_00a478e0) picks the window style / ex-style with FUN_00a472f0
     ("fullscreen?"); the first two calls now call the helper (style WS_VISIBLE only, ex-style 0):
       00a47d05 [0x17105] rel32 e7f5ffff -> new
       00a47d2e [0x1712e] rel32 bef5ffff -> new
     (the third call, which un-topmosts a windowed window, keeps the original function.)
  E  FUN_00a482b0 (size the window) takes its "fullscreen" branch for the helper's true: SetWindowPos(0,0,W,H)
     of the whole window instead of client+frame at the current position:
       00a482d4 [0x176d4] 21 bytes "mov eax,[esi]; test; je; xor ecx,ecx; cmp [eax+1ec],cl; sete cl; test cl,cl; je"
                       -> "mov eax,esi; call helper; test al,al; je 00a48306; nop x10"

Usage (python -I, from anywhere):
  patch_sfmiddleware_borderless.py --status            what the DLL is (original / patched / unknown)
  patch_sfmiddleware_borderless.py --apply             patch in place (backup sfmiddleware_backup_pre_borderless.dll
                                                       next to it; excluded from patch manifests by *_backup*)
  patch_sfmiddleware_borderless.py --revert            byte-exact original again (SHA-256 checked)
  --dll PATH  another copy;  --out PATH  write the result elsewhere instead of in place.
Refuses anything that is not exactly the original or exactly the patched file (SHA-256).
"""
import argparse
import hashlib
import os
import struct
import sys

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
DEFAULT_DLL = str(dfi.GAME32 / "Build" / "All" / "Bin" / "sfmiddleware.dll")
BACKUP_NAME = "sfmiddleware_backup_pre_borderless.dll"

ORIGINAL_SHA256 = "910cec4b80c3ce8a73c43780b76662a7421e1d7961b4dd7e4c31eb3983557aed"
ORIGINAL_SIZE = 14093824

IMAGE_BASE = 0x00a30000
TEXT_VA, TEXT_RAW = 0x1000, 0x400            # .text VirtualAddress / PointerToRawData
TEXT_HDR_VSIZE = 0x238                       # file offset of .text VirtualSize (e_lfanew 0x138 + 0x18 + 0xe0 + 8)

HELPER_VA = 0x0158a660
IAT_GETSYSTEMMETRICS = 0x0158b378           # USER32!GetSystemMetrics slot
ORIG_FUNC_00A472F0 = 0x00a472f0


def foff(va):
    return va - IMAGE_BASE - TEXT_VA + TEXT_RAW


def rel32(at_next, target):
    return struct.pack("<i", target - at_next)


def helper_bytes():
    """bool frameless(EAX = window manager object) - see the module docstring (C)."""
    c = bytearray()
    c += b"\x8b\x08"                          # +00 mov ecx,[eax]          ; the Windows module
    c += b"\x33\xc0"                          # +02 xor eax,eax
    c += b"\x85\xc9"                          # +04 test ecx,ecx
    c += b"\x74\x46"                          # +06 je  +4e (ret 0)
    c += b"\x38\x81\xec\x01\x00\x00"          # +08 cmp [ecx+1ec],al       ; windowed flag
    c += b"\x74\x3c"                          # +0e je  +4c (fullscreen -> 1)
    c += b"\x52"                              # +10 push edx
    c += b"\x51"                              # +11 push ecx
    c += b"\xe8\x00\x00\x00\x00"              # +12 call +17
    c += b"\x5a"                              # +17 pop edx                ; edx = HELPER_VA+17
    c += b"\x8b\x92" + struct.pack("<i", IAT_GETSYSTEMMETRICS - (HELPER_VA + 0x17))  # +18 mov edx,[edx+disp]
    c += b"\x52"                              # +1e push edx               ; keep &GetSystemMetrics
    c += b"\x6a\x00"                          # +1f push 0 (SM_CXSCREEN)
    c += b"\xff\xd2"                          # +21 call edx
    c += b"\x8b\x4c\x24\x04"                  # +23 mov ecx,[esp+4]
    c += b"\x39\x81\xe8\x01\x00\x00"          # +27 cmp [ecx+1e8],eax      ; Width >= screen width
    c += b"\x73\x16"                          # +2d jae +45
    c += b"\x6a\x01"                          # +2f push 1 (SM_CYSCREEN)
    c += b"\xff\x54\x24\x04"                  # +31 call [esp+4]
    c += b"\x8b\x4c\x24\x04"                  # +35 mov ecx,[esp+4]
    c += b"\x39\x81\xe4\x01\x00\x00"          # +39 cmp [ecx+1e4],eax      ; Height >= screen height
    c += b"\x73\x04"                          # +3f jae +45
    c += b"\x33\xc0"                          # +41 xor eax,eax
    c += b"\xeb\x03"                          # +43 jmp +48
    c += b"\x33\xc0"                          # +45 xor eax,eax
    c += b"\x40"                              # +47 inc eax
    c += b"\x5a"                              # +48 pop edx (drop fn ptr)
    c += b"\x59"                              # +49 pop ecx
    c += b"\x5a"                              # +4a pop edx
    c += b"\xc3"                              # +4b ret
    c += b"\xb0\x01"                          # +4c mov al,1
    c += b"\xc3"                              # +4e ret
    assert len(c) == 0x4f, hex(len(c))
    return bytes(c)


def site_e_bytes():
    va = 0x00a482d4
    b = b"\x8b\xc6" + b"\xe8" + rel32(va + 7, HELPER_VA) + b"\x84\xc0" + b"\x74" + bytes([0x00a48306 - (va + 11)])
    return b + b"\x90" * (21 - len(b))


# (name, file offset, original bytes, patched bytes)
def patches():
    return [
        ("A1 first device: width test jbe->jb", foff(0x012c3b8d), b"\x76", b"\x72"),
        ("A2 first device: height test ja->jae", foff(0x012c3b96), b"\x77", b"\x73"),
        ("B1 change resolution: width test jbe->jb", foff(0x012c34c6), b"\x76", b"\x72"),
        ("B2 change resolution: height test ja->jae", foff(0x012c34cf), b"\x77", b"\x73"),
        ("C  helper in .text padding", foff(HELPER_VA), b"\x00" * 0x4f, helper_bytes()),
        ("C' .text VirtualSize", TEXT_HDR_VSIZE, struct.pack("<I", 0x00b5965c), struct.pack("<I", 0x00b596b0)),
        ("D1 0xff42 style call", foff(0x00a47d05), rel32(0x00a47d09, ORIG_FUNC_00A472F0), rel32(0x00a47d09, HELPER_VA)),
        ("D2 0xff42 ex-style call", foff(0x00a47d2e), rel32(0x00a47d32, ORIG_FUNC_00A472F0), rel32(0x00a47d32, HELPER_VA)),
        ("E  window sizing branch", foff(0x00a482d4),
         bytes.fromhex("8b0685c0742c33c93888ec0100000f94c184c9741d"), site_e_bytes()),
    ]


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def state(data):
    """-> 'original' | 'patched' | 'mixed' | 'unknown'"""
    if len(data) != ORIGINAL_SIZE:
        return "unknown"
    orig = all(data[o:o + len(a)] == a for _, o, a, _b in patches())
    new = all(data[o:o + len(b)] == b for _, o, _a, b in patches())
    if orig:
        return "original"
    if new:
        return "patched"
    if any(data[o:o + len(b)] == b for _, o, _a, b in patches()):
        return "mixed"
    return "unknown"


def apply_patches(data, to_patched=True):
    out = bytearray(data)
    for _name, o, a, b in patches():
        src, dst = (a, b) if to_patched else (b, a)
        if out[o:o + len(src)] != src:
            raise ValueError("unexpected bytes at 0x%x: %s (wanted %s)" % (o, out[o:o + len(src)].hex(), src.hex()))
        out[o:o + len(dst)] = dst
    return bytes(out)


# the patched file (tests check that apply(original) hashes to exactly this)
PATCHED_SHA256 = "88240af25bb3a26d794fcd4c033460e83b2f7c6013edb506347fe4d551a51892"


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--status", action="store_true")
    g.add_argument("--apply", action="store_true")
    g.add_argument("--revert", action="store_true")
    ap.add_argument("--dll", default=DEFAULT_DLL)
    ap.add_argument("--out", default="")
    a = ap.parse_args(argv)
    with open(a.dll, "rb") as fh:
        data = fh.read()
    st = state(data)
    h = sha256(data)
    print("%s: %s (sha256 %s)" % (a.dll, st, h))
    if st == "original" and h != ORIGINAL_SHA256:
        print("  note: the patch sites match but the file hash is not the known original")
    if st == "patched" and h != PATCHED_SHA256:
        print("  note: the patch sites match but the file hash is not the known patched file")
    if a.status:
        return 0 if st in ("original", "patched") else 1
    if a.apply:
        if st == "patched":
            print("already patched - nothing to do")
            return 0
        if st != "original" or h != ORIGINAL_SHA256:
            print("refused: not the known original sfmiddleware.dll")
            return 2
        new = apply_patches(data, True)
        if sha256(new) != PATCHED_SHA256:
            print("refused: patched result hash %s is not the expected %s" % (sha256(new), PATCHED_SHA256))
            return 3
    else:
        if st == "original":
            print("already original - nothing to do")
            return 0
        if st != "patched" or h != PATCHED_SHA256:
            print("refused: not the known patched sfmiddleware.dll")
            return 2
        new = apply_patches(data, False)
        if sha256(new) != ORIGINAL_SHA256:
            print("refused: reverted hash %s is not the original" % sha256(new))
            return 3
    out = a.out or a.dll
    tmp = out + ".patchtmp"
    with open(tmp, "wb") as fh:
        fh.write(new)
    try:
        os.replace(tmp, out)
    except PermissionError:
        os.remove(tmp)
        print("refused: %s is in use - a running game client has it loaded; close the game and run this again" % out)
        return 4
    if not a.out and a.apply:
        bak = os.path.join(os.path.dirname(a.dll), BACKUP_NAME)
        if not os.path.exists(bak):
            with open(bak, "wb") as fh:
                fh.write(data)
            print("backup: %s" % bak)
    print("wrote %s: %s (sha256 %s)" % (out, state(new), sha256(new)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
