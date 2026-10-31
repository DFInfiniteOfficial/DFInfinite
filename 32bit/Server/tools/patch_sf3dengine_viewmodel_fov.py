r"""Viewmodel FOV for the Darkfall client: the first-person hands / weapon keep the game's own 45 degree (vertical) field of
view while the world uses the player's Field of View option. A 5-byte, reversible patch of Build\All\Bin\SF3DEngine.dll.
Analysis: Source\notes\fov.md section 7.

The camera (SF3DEngine FUN_103c2be0, "update projection") builds two projections with D3DXMatrixPerspectiveFovLH:
  +0x1fc  fovY = camera FieldOfView (+0x390), near = camera near, far     -> the world (main pass)
  +0x2bc  fovY = camera FieldOfView (+0x390), near = 0.01,        far     -> the first-person pass (FUN_10078e90's second
          branch clears the z-buffer and draws the camera-attached hands with this matrix as the projection)
The patch makes the second call use the constant 0.7853982 (45 degrees, the game's own default FieldOfView) instead of
the camera's value, so the hands are drawn exactly as with the original FOV whatever the option says. At the original
FOV nothing changes at all (the camera's value IS 0.7853982 then).

Patch site (VA with the DLL's preferred base 0x10000000; file offset = RVA for this DLL):
  103c2c46 [0x3c2c46]  8b55fc 8b8290030000 50     mov edx,[ebp-4]; mov eax,[edx+0x390]; push eax   (10 bytes)
                    -> 68 db0f493f 90 90 90 90 90  push 0x3f490fdb; nop x5
  (no relocation entry in the range; edx / eax are not used after the call - the next instructions reload them)

Known side effect to check in game: the main pass also stores the +0x2bc matrix in a render state (FUN_1007acb0, +0x3c;
consumer not identified). With a custom FOV that consumer now gets the 45 degree near matrix; nothing changes at the
original FOV.

Usage (python -I, from anywhere):
  patch_sf3dengine_viewmodel_fov.py --status | --apply | --revert   [--dll PATH] [--out PATH]
--apply keeps SF3DEngine_backup_pre_viewmodelfov.dll next to the DLL (excluded from patch manifests by *_backup*).
Refuses anything that is not exactly the original or exactly the patched file (SHA-256).
"""
import argparse
import hashlib
import os
import sys

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
DEFAULT_DLL = str(dfi.GAME32 / "Build" / "All" / "Bin" / "SF3DEngine.dll")
BACKUP_NAME = "SF3DEngine_backup_pre_viewmodelfov.dll"

ORIGINAL_SHA256 = "d218d096899317dbcecbba6977572bff2ece3fa0da009fa79f2a60561f98e26a"
PATCHED_SHA256 = "f30fe94764512522615cf085b2a5796b0783ea2283095a398c9b26644aaa7ad7"
OFFSET = 0x3c2c46
ORIG = bytes.fromhex("8b55fc8b829003000050")
NEW = bytes.fromhex("68db0f493f9090909090")   # push 0x3f490fdb (0.7853982f = 45 degrees) ; nop x5


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def state(data):
    """-> 'original' | 'patched' | 'unknown'"""
    site = data[OFFSET:OFFSET + len(ORIG)]
    if site == ORIG:
        return "original"
    if site == NEW:
        return "patched"
    return "unknown"


def convert(data, to_patched):
    src, dst = (ORIG, NEW) if to_patched else (NEW, ORIG)
    if data[OFFSET:OFFSET + len(src)] != src:
        raise ValueError("unexpected bytes at 0x%x" % OFFSET)
    return data[:OFFSET] + dst + data[OFFSET + len(dst):]


def main(argv=None):
    ap = argparse.ArgumentParser(description="viewmodel FOV patch of SF3DEngine.dll (see the module docstring)")
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--status", action="store_true")
    g.add_argument("--apply", action="store_true")
    g.add_argument("--revert", action="store_true")
    ap.add_argument("--dll", default=DEFAULT_DLL)
    ap.add_argument("--out", default="")
    a = ap.parse_args(argv)
    with open(a.dll, "rb") as fh:
        data = fh.read()
    st, h = state(data), sha256(data)
    print("%s: %s (sha256 %s)" % (a.dll, st, h))
    if a.status:
        return 0 if st in ("original", "patched") else 1
    if a.apply:
        if st == "patched":
            print("already patched - nothing to do")
            return 0
        if h != ORIGINAL_SHA256:
            print("refused: not the known original SF3DEngine.dll")
            return 2
        new = convert(data, True)
        if sha256(new) != PATCHED_SHA256:
            print("refused: result hash %s is not the expected %s" % (sha256(new), PATCHED_SHA256))
            return 3
    else:
        if st == "original":
            print("already original - nothing to do")
            return 0
        if h != PATCHED_SHA256:
            print("refused: not the known patched SF3DEngine.dll")
            return 2
        new = convert(data, False)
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
