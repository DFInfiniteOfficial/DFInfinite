r"""Minimal Darkfall 1.0 launcher: fill the lobby shared-memory block and start the client.

Layout from Source/notes/lobby_shared_memory.md (272 bytes):
  0x00 u32 magic 0x00010000      0x04 u32 idA (-> app+0xb8)      0x08 u32 idB (-> app+0xb4, ConnectionSetupRequest u32)
  0x10 u16 AF_INET  0x12 u16 port (network order)  0x14 u32 IPv4 (network order)  0x18 u32 port (little-endian)
  0x1c  44 bytes string A = token (cut to 40 chars)   0x48 132 bytes string B = account name
  0xcc  68 bytes string C = password (the client hashes it: SECRET = upper-case hex SHA-1 of the password)
  (settled from the DLL by the transport analysis, see Source/notes/transport_impl.md)

Usage (PowerShell, from anywhere):
  python -I 32bit\Client\Launcher\launcher\dflaunch.py --host 127.0.0.1 --port 21000 --name tester --token abc
      [--exe 32bit\Client\Game\Build\All\Bin\SFClient.exe] [--no-start] [--hold 600]
      [--override 32bit\Client\Source\override | --override ""]
      [--ui]   = --override 32bit\Client\Source\override_ui (the UI overhaul tree, Source/notes/ui_overhaul.md)
The game folder is Client\Game and the override folders Client\Source\..., both found from this script's own folder.
--override DIR puts DIR first on the Java client's class path, so every recompiled class in it (Source/notes/
java_override_pipeline.md; the /admin menu, Source/notes/admin_menu.md) replaces the jar's copy. Default: Source\override
when that folder exists; pass --override "" to run the plain jar. The folder is ignored for --exe clients.
The script keeps the mapping alive (--hold seconds) so the client can read it; the client is the consumer.
NOTE: starting the client opens the game window - only do that when the screen is free.

Window size (Source/notes/client_window_size.md): the client ignores ResolutionWidth/Height in client.xml and
in the Java config. The native Windows module reads HKCU\Software\Aventurine\Darkfall Width/Height/FullScreen at
start, and after login the Java side re-applies MEMBER_VIDEO_RESOLUTION from
%APPDATA%\Darkfall\Character\<account>\<character>\gui_manager_persistence.xml. Both only accept a size the
display adapter enumerates (D3D9 display mode list), and a windowed size must be strictly smaller than the desktop.
      --list-modes                 print the adapter's sizes and which of them can be used windowed, then exit
      --window 1920x1200[@60]      write both stores (registry + persistence files, *.orig-2026-10-21 backups)
      --fullscreen WxH[@Hz]        same, but FullScreen=1 / MEMBER_VIDEO_FULLSCREEN=true
      --force-mode                 skip the display-mode check (the engine then falls back to 1024x768)
"""
import argparse, ctypes, ctypes.wintypes as wt, glob, os, re, shutil, socket, struct, subprocess, sys, time

k32 = ctypes.WinDLL("kernel32", use_last_error=True)
INVALID_HANDLE_VALUE = wt.HANDLE(-1).value
PAGE_READWRITE = 0x04
FILE_MAP_ALL_ACCESS = 0xF001F
ERROR_ALREADY_EXISTS = 0xB7
SIZE = 0x110

k32.CreateFileMappingA.restype = wt.HANDLE
k32.CreateFileMappingA.argtypes = [wt.HANDLE, wt.LPVOID, wt.DWORD, wt.DWORD, wt.DWORD, wt.LPCSTR]
k32.MapViewOfFile.restype = wt.LPVOID
k32.MapViewOfFile.argtypes = [wt.HANDLE, wt.DWORD, wt.DWORD, wt.DWORD, ctypes.c_size_t]
k32.CreateEventA.restype = wt.HANDLE
k32.CreateEventA.argtypes = [wt.LPVOID, wt.BOOL, wt.BOOL, wt.LPCSTR]
k32.SetEvent.argtypes = [wt.HANDLE]
k32.UnmapViewOfFile.argtypes = [wt.LPCVOID]
k32.CloseHandle.argtypes = [wt.HANDLE]


def build_block(host, port, id_a, id_b, str_a, str_b, str_c):
    ip = socket.inet_aton(socket.gethostbyname(host))
    blk = bytearray(SIZE)
    struct.pack_into("<I", blk, 0x00, 0x00010000)
    struct.pack_into("<I", blk, 0x04, id_a)
    struct.pack_into("<I", blk, 0x08, id_b)
    struct.pack_into("<H", blk, 0x10, 2)                 # AF_INET
    struct.pack_into(">H", blk, 0x12, port)              # sin_port, network order
    blk[0x14:0x18] = ip                                  # sin_addr, network order
    struct.pack_into("<I", blk, 0x18, port)              # port as the 1.0 client actually reads it
    for off, size, s in ((0x1c, 44, str_a), (0x48, 132, str_b), (0xcc, 68, str_c)):
        b = s.encode("utf-8")[: size - 1]
        blk[off:off + len(b)] = b
    return bytes(blk)


# ---------------------------------------------------------------- window size (see Source/notes/client_window_size.md)
REG_KEY = r"Software\Aventurine\Darkfall"          # native mode 1 (the Java client); mode 2 adds \Standalone
PERSIST_GLOB = os.path.join(os.environ.get("APPDATA", ""), "Darkfall", "Character", "*", "*",
                            "gui_manager_persistence.xml")
BACKUP_SUFFIX = ".orig-2026-10-21"


def persist_files(pattern=None):
    """Every gui_manager_persistence.xml matched by pattern (default PERSIST_GLOB) plus the per-server copies the New UI
    keeps in a srv-<server id> sub folder of each character folder (Source/notes/settings_persistence.md)."""
    pattern = pattern or PERSIST_GLOB
    per_server = os.path.join(os.path.dirname(pattern), "srv-*", os.path.basename(pattern))
    return sorted(set(glob.glob(pattern)) | set(glob.glob(per_server)))


class _DEVMODEW(ctypes.Structure):
    _fields_ = [("dmDeviceName", wt.WCHAR * 32), ("dmSpecVersion", wt.WORD), ("dmDriverVersion", wt.WORD),
                ("dmSize", wt.WORD), ("dmDriverExtra", wt.WORD), ("dmFields", wt.DWORD),
                ("dmPositionX", ctypes.c_long), ("dmPositionY", ctypes.c_long),
                ("dmDisplayOrientation", wt.DWORD), ("dmDisplayFixedOutput", wt.DWORD),
                ("dmColor", ctypes.c_short), ("dmDuplex", ctypes.c_short), ("dmYResolution", ctypes.c_short),
                ("dmTTOption", ctypes.c_short), ("dmCollate", ctypes.c_short), ("dmFormName", wt.WCHAR * 32),
                ("dmLogPixels", wt.WORD), ("dmBitsPerPel", wt.DWORD), ("dmPelsWidth", wt.DWORD),
                ("dmPelsHeight", wt.DWORD), ("dmDisplayFlags", wt.DWORD), ("dmDisplayFrequency", wt.DWORD),
                ("dmICMMethod", wt.DWORD), ("dmICMIntent", wt.DWORD), ("dmMediaType", wt.DWORD),
                ("dmDitherType", wt.DWORD), ("dmReserved1", wt.DWORD), ("dmReserved2", wt.DWORD),
                ("dmPanningWidth", wt.DWORD), ("dmPanningHeight", wt.DWORD)]


def display_modes():
    """(desktop (w, h), {(w, h): [hz, ...]}) of the primary display, 32 bpp - the same list D3D9
    EnumAdapterModes gives the client (SFDXDevice.cpp), which it checks every requested size against."""
    u32 = ctypes.WinDLL("user32", use_last_error=True)
    u32.EnumDisplaySettingsW.argtypes = [wt.LPCWSTR, wt.DWORD, ctypes.POINTER(_DEVMODEW)]
    dm = _DEVMODEW(); dm.dmSize = ctypes.sizeof(_DEVMODEW)
    modes = {}
    i = 0
    while u32.EnumDisplaySettingsW(None, i, ctypes.byref(dm)):
        if dm.dmBitsPerPel == 32:
            modes.setdefault((dm.dmPelsWidth, dm.dmPelsHeight), []).append(dm.dmDisplayFrequency)
        i += 1
    dm = _DEVMODEW(); dm.dmSize = ctypes.sizeof(_DEVMODEW)
    u32.EnumDisplaySettingsW(None, 0xFFFFFFFF, ctypes.byref(dm))        # ENUM_CURRENT_SETTINGS
    return (dm.dmPelsWidth, dm.dmPelsHeight), modes


def parse_mode(text):
    m = re.fullmatch(r"\s*(\d+)\s*[xX]\s*(\d+)\s*(?:@\s*(\d+))?\s*", text or "")
    if not m:
        sys.exit("bad size %r - use WIDTHxHEIGHT or WIDTHxHEIGHT@HZ" % (text,))
    return int(m.group(1)), int(m.group(2)), int(m.group(3) or 0)


def list_modes():
    desktop, modes = display_modes()
    print("desktop %dx%d; adapter sizes (32 bpp):" % desktop)
    for (w, h) in sorted(modes):
        ok = w < desktop[0] and h < desktop[1]
        print("  %5dx%-5d @ %-28s %s" % (w, h, ",".join(str(z) for z in sorted(set(modes[(w, h)]))),
                                         "windowed ok" if ok else "fullscreen only (not smaller than the desktop)"))


def patch_persistence_file(path, w, h, hz, fullscreen, backup=True):
    """Set MEMBER_VIDEO_RESOLUTION / MEMBER_VIDEO_FULLSCREEN in one gui_manager_persistence.xml.
    Returns (changed, old_resolution, old_fullscreen)."""
    with open(path, "r", encoding="utf-8", errors="surrogateescape", newline="") as f:
        text = f.read()
    res_re = re.compile(r'(<MEMBER_VIDEO_RESOLUTION>\s*<Value Value=")([^"]*)(")')
    fs_re = re.compile(r'(<MEMBER_VIDEO_FULLSCREEN>\s*<Value Value=")([^"]*)(")')
    m1, m2 = res_re.search(text), fs_re.search(text)
    if not m1 or not m2:
        return False, None, None
    old_res, old_fs = m1.group(2), m2.group(2)
    new_res, new_fs = "%dx%d@%d" % (w, h, hz), "true" if fullscreen else "false"
    if old_res == new_res and old_fs == new_fs:
        return False, old_res, old_fs
    text = res_re.sub(lambda m: m.group(1) + new_res + m.group(3), text, count=1)
    text = fs_re.sub(lambda m: m.group(1) + new_fs + m.group(3), text, count=1)
    try:                                   # a torn file (client killed mid-save) is left alone: the client restores it
        import xml.etree.ElementTree as ET  # from its .bak (Source/notes/settings_persistence.md)
        ET.fromstring(text.encode("utf-8", "surrogateescape"))
    except Exception:
        return False, old_res, old_fs
    if backup and not os.path.exists(path + BACKUP_SUFFIX):
        shutil.copy2(path, path + BACKUP_SUFFIX)
    # [settings 2026-10-23] never torn: the whole new file goes to a temp file first, then replaces the old one in one step
    tmp = path + ".launcher.tmp"
    with open(tmp, "w", encoding="utf-8", errors="surrogateescape", newline="") as f:
        f.write(text)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)
    return True, old_res, old_fs


def apply_window_size(w, h, hz, fullscreen, force=False):
    """Write the two places the client takes its window size from (nothing else works, see the note):
    HKCU\\Software\\Aventurine\\Darkfall Width/Height/FullScreen (read by the native Windows module at start)
    and MEMBER_VIDEO_RESOLUTION/_FULLSCREEN in every per-character gui_manager_persistence.xml (re-applied by
    the Java options manager after login)."""
    import winreg
    desktop, modes = display_modes()
    if (w, h) not in modes:
        msg = ("%dx%d is not a display mode of this adapter; the engine would fall back to 1024x768 "
               "(SFDXDeviceManager.cpp:691). Add it as a custom resolution in the driver's control panel first, "
               "or pick one from --list-modes." % (w, h))
        if not force:
            sys.exit(msg)
        print("WARNING:", msg)
    elif not fullscreen and not (w < desktop[0] and h < desktop[1]):
        msg = ("%dx%d windowed is not strictly smaller than the %dx%d desktop; the engine would pick the next "
               "smaller mode itself." % (w, h, desktop[0], desktop[1]))
        if not force:
            sys.exit(msg)
        print("WARNING:", msg)
    if hz == 0 and (w, h) in modes:
        hz = max(modes[(w, h)])
    key = winreg.CreateKeyEx(winreg.HKEY_CURRENT_USER, REG_KEY, 0, winreg.KEY_READ | winreg.KEY_WRITE)
    try:
        old = {}
        for name in ("Width", "Height", "FullScreen"):
            try:
                old[name] = winreg.QueryValueEx(key, name)[0]
            except OSError:
                old[name] = None
        winreg.SetValueEx(key, "Width", 0, winreg.REG_DWORD, w)
        winreg.SetValueEx(key, "Height", 0, winreg.REG_DWORD, h)
        winreg.SetValueEx(key, "FullScreen", 0, winreg.REG_DWORD, 1 if fullscreen else 0)
    finally:
        winreg.CloseKey(key)
    print("registry HKCU\\%s: Width/Height/FullScreen %s -> %dx%d/%d" % (
        REG_KEY, "%s/%s/%s" % (old["Width"], old["Height"], old["FullScreen"]), w, h, 1 if fullscreen else 0))
    files = persist_files()
    for path in files:
        changed, old_res, old_fs = patch_persistence_file(path, w, h, hz, fullscreen)
        print("%s: %s (was %s, fullscreen %s)" % (path, "updated" if changed else
                                                  ("unchanged" if old_res else "no VideoOptions block"),
                                                  old_res, old_fs))
    if not files:
        print("no gui_manager_persistence.xml under %s (first login writes one)" % os.path.dirname(PERSIST_GLOB))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=21000)
    ap.add_argument("--id-a", type=int, default=1)
    ap.add_argument("--id-b", type=int, default=1)
    ap.add_argument("--token", default="TOKEN-A", help="string block A (40 chars max)")
    ap.add_argument("--name", default="tester", help="account name (string block B)")
    ap.add_argument("--str-c", "--password", dest="str_c", default="test", help="password (string block C)")
    ap.add_argument("--exe", default="", help="alternative client executable; default = the Java client main (SFMainClient) on the bundled JRE")
    ap.add_argument("--no-start", action="store_true", help="only create the block, do not start the client")
    ap.add_argument("--hold", type=int, default=600, help="seconds to keep the mapping alive")
    ap.add_argument("--override", default=None, metavar="DIR",
                    help="class folder put FIRST on the client's class path (recompiled game classes, the /admin menu); "
                         "default Client/Source/override when it exists, \"\" for none")
    ap.add_argument("--ui", action="store_true",
                    help="convenience for the UI overhaul: same as --override Client/Source/override_ui "
                         "(ignored when --override is given explicitly; see Source/notes/ui_overhaul.md)")
    ap.add_argument("--list-modes", action="store_true", help="print the display adapter's sizes and exit")
    ap.add_argument("--window", default=None, metavar="WxH[@Hz]",
                    help="set the client's windowed size (registry + per-character persistence) before starting")
    ap.add_argument("--fullscreen", default=None, metavar="WxH[@Hz]", help="like --window, fullscreen")
    ap.add_argument("--force-mode", action="store_true",
                    help="write a size the adapter does not list (the engine then falls back to 1024x768)")
    a = ap.parse_args()

    if a.list_modes:
        list_modes()
        return
    if a.window and a.fullscreen:
        sys.exit("use either --window or --fullscreen")
    if a.window or a.fullscreen:
        w, hgt, hz = parse_mode(a.window or a.fullscreen)
        apply_window_size(w, hgt, hz, fullscreen=bool(a.fullscreen), force=a.force_mode)

    h = k32.CreateFileMappingA(INVALID_HANDLE_VALUE, None, PAGE_READWRITE, 0, SIZE, b"SFLOBBY_LOGININFO_DATA")
    if not h:
        sys.exit("CreateFileMappingA failed: %d" % ctypes.get_last_error())
    existed = ctypes.get_last_error() == ERROR_ALREADY_EXISTS
    view = k32.MapViewOfFile(h, FILE_MAP_ALL_ACCESS, 0, 0, SIZE)
    if not view:
        sys.exit("MapViewOfFile failed: %d" % ctypes.get_last_error())
    blk = build_block(a.host, a.port, a.id_a, a.id_b, a.token, a.name, a.str_c)
    ctypes.memmove(view, blk, SIZE)
    ev = k32.CreateEventA(None, True, False, b"SFLOBBY_LOGININFO_EVENT")
    k32.SetEvent(ev)
    print("lobby block %s (%d bytes) -> %s:%d  existed_before=%s" % ("written", SIZE, a.host, a.port, existed))
    print("hex:", blk[:0x1c].hex(" "))

    proc = None
    if not a.no_start:
        here = os.path.dirname(os.path.abspath(__file__))
        root = os.path.normpath(os.path.join(here, "..", "..", "Game")).replace("\\", "/")      # Client\Game
        src = os.path.normpath(os.path.join(here, "..", "..", "Source")).replace("\\", "/")     # Client\Source
        if a.exe:
            if not os.path.isfile(a.exe):
                sys.exit("client not found: " + a.exe)
            cmd = [a.exe]; cwd = os.path.dirname(a.exe)
        else:
            # The game client is the Java entry point spenefett.SFMainClient (native run mode 1 -> reads
            # Build/All/Bin/client.xml next to sfmiddleware.dll). SFClient.exe is only an engine test tool.
            override = a.override if a.override is not None else (src + "/override_ui" if a.ui else src + "/override")
            cp = root + "/Build/All/test1048.jar"
            if override and os.path.isdir(override):
                # a directory in front of the jar wins for the classes it contains (plain JVM class path, no
                # NativeClassLoader here: this JVM loads the unencrypted jar directly)
                cp = os.path.abspath(override) + os.pathsep + cp
                print("class override folder:", os.path.abspath(override))
            elif override:
                print("override folder not found, running the plain jar:", override)
            java = root + ("/jre/bin/java_laa.exe" if os.path.isfile(root + "/jre/bin/java_laa.exe") else "/jre/bin/java.exe")   # [1.1.10] 4 GB copy
            cmd = [java, "-Xmx160m", "-Xms160m",
                   "-Djava.library.path=" + root + "/Build/All/Bin",
                   "-cp", cp, "spenefett.SFMainClient"]
            cwd = root
        print("starting:", " ".join(cmd))
        proc = subprocess.Popen(cmd, cwd=cwd)
    try:
        t0 = time.time()
        while time.time() - t0 < a.hold:
            if proc is not None and proc.poll() is not None:
                print("client exited with", proc.returncode)
                break
            time.sleep(0.5)
            cur = ctypes.string_at(view, SIZE)
            if cur != blk:
                # the client zeroes scratch fields when it has read the block
                changed = [i for i in range(SIZE) if cur[i] != blk[i]]
                print("block changed by client at offsets:", changed[:16], "..." if len(changed) > 16 else "")
                blk = cur
    finally:
        k32.UnmapViewOfFile(view)
        k32.CloseHandle(h)
        k32.CloseHandle(ev)


if __name__ == "__main__":
    main()
