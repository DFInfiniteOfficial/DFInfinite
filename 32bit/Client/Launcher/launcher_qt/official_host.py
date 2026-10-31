"""The official server address the launcher talks to by default (patch gate, master list).

Not kept in the source: build_exe.bat writes official_host.txt (from DFI_VPS_HOST in the workspace's dfi.local.env)
into the frozen exe. A source checkout reads DFI_VPS_HOST from the environment. Empty = no official server built in
(the player enters a server address).
"""
import os
import sys


def _read():
    for d in (getattr(sys, "_MEIPASS", ""), os.path.dirname(os.path.abspath(__file__))):
        p = os.path.join(d, "official_host.txt") if d else ""
        if p and os.path.isfile(p):
            with open(p, encoding="utf-8") as f:
                return f.read().strip()
    return os.environ.get("DFI_VPS_HOST", "").strip()


HOST = _read()


def url(port, path="/"):
    """https://<HOST>:<port><path>, or "" when no official host is built in"""
    return f"https://{HOST}:{port}{path}" if HOST else ""
