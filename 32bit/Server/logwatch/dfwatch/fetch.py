"""Pull from the VPS through the forced-command key. One ssh round trip per cycle (two on the very first run)."""
import re
import subprocess
import sys

from .rules import Snapshot, parse_status, parse_backups, parse_listing

HDR = re.compile(rb"^#SECTION (\S+) (\S+) len=(\d+) ?(.*)$")


class FetchError(Exception):
    pass


def ssh_cmd(cfg, remote):
    v = cfg["vps"]
    import os
    key = os.path.expanduser(v["key"])
    return ["ssh", "-i", key, "-o", "IdentitiesOnly=yes", "-o", "BatchMode=yes", "-o", "ConnectTimeout=15",
            "-o", "ServerAliveInterval=10", "-o", "ServerAliveCountMax=3", "-o", "StrictHostKeyChecking=yes",
            "%s@%s" % (v["user"], v["host"]), remote]


DEBUG = []          # (seconds, bytes, remote) of the calls of this process, for diagnosing slow pulls


def run_ssh(cfg, remote, timeout=60):
    """Windows OpenSSH (9.5, this PC) has two problems with a Python parent: a Python pipe on its stdout stalls it, and
    for answers over ~10 KB it does not exit after the remote command has finished (all bytes arrive, then nothing).
    So: output goes to a temp file, every answer ends with the line '#END', and the process is killed once it is seen."""
    import tempfile
    import time as _t
    flags = 0x08000000 if sys.platform == "win32" else 0        # CREATE_NO_WINDOW
    t0 = _t.time()
    import os
    fd_o, path_o = tempfile.mkstemp(prefix="dfw_o_")
    fd_e, path_e = tempfile.mkstemp(prefix="dfw_e_")
    os.close(fd_o)
    os.close(fd_e)
    try:
        # the child gets its own handles; the parent polls the file through a SEPARATE handle (a shared handle
        # shares the file position, and seeking in it corrupts the child's output)
        with open(path_o, "wb") as fo, open(path_e, "wb") as fe:
            try:
                p = subprocess.Popen(ssh_cmd(cfg, remote), stdout=fo, stderr=fe, stdin=subprocess.PIPE, creationflags=flags)
            except OSError as e:
                raise FetchError("cannot run ssh: %s" % e)
            done = False
            stdin_open = True
            try:
                while _t.time() - t0 < timeout:
                    if stdin_open and _t.time() - t0 > 1.0:
                        # ssh.exe hangs at exit when its stdin is NUL/closed before the session is up (5/5 exits
                        # when the pipe is closed after ~1 s, 1/5 with NUL; measured 2026-10-22)
                        try:
                            p.stdin.close()
                        except OSError:
                            pass
                        stdin_open = False
                    if p.poll() is not None:
                        done = True
                        break
                    size = os.path.getsize(path_o)
                    if size >= 5:
                        with open(path_o, "rb") as rf:
                            rf.seek(size - 5)
                            if rf.read(5) == b"#END\n":
                                done = True
                                break
                    _t.sleep(0.05)
            finally:
                if p.poll() is None:
                    p.kill()
                    try:
                        p.wait(5)
                    except Exception:
                        pass
        with open(path_o, "rb") as rf:
            out = rf.read()
        with open(path_e, "rb") as rf:
            err = rf.read()
    finally:
        for pth in (path_o, path_e):
            try:
                os.unlink(pth)
            except OSError:
                pass
    DEBUG.append((round(_t.time() - t0, 1), len(out) if done else -1, remote[:900]))
    if not done:
        raise FetchError("ssh timed out after %d s (calls before: %s)" % (timeout, DEBUG[-6:]))
    if out.endswith(b"#END\n"):
        return out[:-5]
    if p.returncode not in (0, None):
        raise FetchError("ssh rc=%s: %s" % (p.returncode, err.decode("utf-8", "replace").strip()[:300]))
    return out


def parse_sections(data):
    """-> list of (kind, name, dict(extra), bytes)"""
    out, pos = [], 0
    while pos < len(data):
        nl = data.find(b"\n", pos)
        if nl < 0:
            break
        m = HDR.match(data[pos:nl])
        if not m:
            raise FetchError("bad section header: %r" % data[pos:pos + 80])
        kind, name, n = m.group(1).decode(), m.group(2).decode(), int(m.group(3))
        extra = {}
        for kv in m.group(4).decode().split():
            if "=" in kv:
                k, v = kv.split("=", 1)
                extra[k] = int(v) if v.lstrip("-").isdigit() else v
        body = data[nl + 1:nl + 1 + n]
        if extra.get("z") and body:
            import zlib
            body = zlib.decompress(body)
        out.append((kind, name, extra, body))
        pos = nl + 1 + n + 1
    return out


def pull(cfg, log_offsets, deploy_names):
    """log_offsets: {name: offset}; returns raw sections list"""
    args = ["log:%s:%d" % (n, o) for n, o in sorted(log_offsets.items())] + ["deploy:%s" % d for d in deploy_names]
    last = None
    for attempt in range(3):             # a damaged answer (seen once, cause unknown) is simply asked for again
        raw = run_ssh(cfg, "pull " + " ".join(args))
        try:
            return parse_sections(raw)
        except Exception as e:           # FetchError or zlib.error
            last = FetchError("damaged answer (%d bytes, tail %r): %s" % (len(raw), raw[-30:], e))
    raise last


def build_snapshot(sections, wall_now):
    status, backups, deploys, ls, logs, deploy_text = {}, [], {}, {}, {}, {}
    vps_now = None
    for kind, name, extra, body in sections:
        txt = body.decode("utf-8", "replace")
        if kind == "status":
            status = parse_status(txt)
        elif kind == "backups":
            backups = parse_backups(txt)
        elif kind == "deploys":
            deploys = {k: (v[0], v[1]) for k, v in parse_listing(txt, 2).items()}
        elif kind == "ls":
            ls = parse_listing(txt, 3)
        elif kind == "log":
            logs[name] = dict(text=txt, **extra)
            vps_now = extra.get("now", vps_now)
        elif kind == "deploy":
            deploy_text[name] = txt
    if vps_now is None:
        vps_now = status.get("ts", wall_now) + 30 if status.get("ts") else wall_now
    return Snapshot(now=vps_now, status=status, backups=backups, deploys=deploys, logs=logs, deploy_text=deploy_text,
                    ls=ls, tz_offset_s=status.get("tz_offset_s", 0))
