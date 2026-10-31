r"""Fill in the VPS address in server files before they go to the VPS (2026-10-30).

The repo holds no server address: configs and install scripts carry the token "@" + "DFI_VPS_HOST" + "@" (arena/vps/listing.properties,
listing.properties.example, the arena / staging / panel install scripts, linux/dfi-panel.service, ...). This tool replaces it in
a STAGE (a copy you are about to upload), never in the workspace's tracked files:

  python -I 32bit\Server\linux\render_vps_host.py <stage folder or file> [...]          render in place (the stage copy)
  python -I 32bit\Server\linux\render_vps_host.py --check <folder or file> [...]        list files that still hold the token

The address comes from DFI_VPS_HOST (environment, else dfi.local.env). Unset = exit 2 and nothing is changed. Exit 1 when a
file still holds the token after rendering. The install scripts on the VPS refuse to run with the token still in them unless
DFI_VPS_HOST is set there (the same value), so a forgotten render step fails loudly on both sides.
"""
import argparse
import os
import pathlib
import re
import sys

sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402

TOKEN = "@" + "DFI_VPS_HOST" + "@"
TEXT = (".sh", ".service", ".timer", ".properties", ".example", ".env", ".json", ".txt", ".md", ".py", ".conf", ".local", ".xml", "")


def files_of(paths):
    for p in paths:
        if os.path.isfile(p):
            yield p
        else:
            for dp, _dn, fns in os.walk(p):
                for fn in fns:
                    if os.path.splitext(fn)[1].lower() in TEXT:
                        yield os.path.join(dp, fn)


def holds(path):
    try:
        with open(path, "rb") as f:
            return TOKEN.encode() in f.read()
    except OSError:
        return False


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("paths", nargs="+")
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args(argv)
    if a.check:
        left = [p for p in files_of(a.paths) if holds(p)]
        for p in left:
            print(p)
        return 1 if left else 0
    host = (dfi.setting("DFI_VPS_HOST") or "").strip()
    if not host:
        print("DFI_VPS_HOST is not set: put DFI_VPS_HOST=<VPS IP or DNS name> into %s (nothing was rendered)" % (dfi.ROOT / "dfi.local.env"),
              file=sys.stderr)
        return 2
    if not re.match(r"^[A-Za-z0-9.:-]+$", host):
        print("DFI_VPS_HOST %r is not an IP address or DNS name" % host, file=sys.stderr)
        return 2
    n = 0
    for p in files_of(a.paths):
        with open(p, "rb") as f:
            b = f.read()
        if TOKEN.encode() in b:
            with open(p, "wb") as f:
                f.write(b.replace(TOKEN.encode(), host.encode()))
            n += 1
            print("rendered %s" % p)
    left = [p for p in files_of(a.paths) if holds(p)]
    if left:
        print("still holding the token: %s" % ", ".join(left), file=sys.stderr)
        return 1
    print("%d file(s) rendered" % n)
    return 0


if __name__ == "__main__":
    sys.exit(main())
