"""Linux process / network / memory statistics from /proc only (no subprocess) - the twin of winstats.py.

Same functions and the same dict keys as winstats, so admin_panel.py does not care which one it has:
    NCPU, list_processes, process_info, java_processes, memory_status, system_cpu_percent, tcp_connections, udp_endpoints
Linux meaning of the Windows names: ws = RSS, priv = RssAnon (anonymous memory, mostly heap), peak_ws = VmHWM,
handles = open file descriptors, io_read / io_write = /proc/<pid>/io read_bytes / write_bytes.
Run the panel as the same user as the JVMs (dfi): fd counts, io counters and the socket -> pid map need it.
Everything here is read-only.
"""
import os
import socket
import struct
import time

NCPU = os.cpu_count() or 1
CLK = os.sysconf("SC_CLK_TCK") if hasattr(os, "sysconf") else 100
PAGE = os.sysconf("SC_PAGE_SIZE") if hasattr(os, "sysconf") else 4096


def _read(path, mode="r"):
    try:
        with open(path, mode) as f:
            return f.read()
    except OSError:
        return None


def _boot_time():
    for line in (_read("/proc/stat") or "").splitlines():
        if line.startswith("btime "):
            return int(line.split()[1])
    return time.time() - float((_read("/proc/uptime") or "0 0").split()[0])


BOOT = _boot_time()


def _stat(pid):
    """(comm, fields after comm) of /proc/<pid>/stat; fields[0] = state (field 3)."""
    s = _read("/proc/%d/stat" % pid)
    if not s:
        return None, None
    l, r = s.find("("), s.rfind(")")
    return s[l + 1:r], s[r + 2:].split()


def list_processes():
    """[(pid, ppid, threads, exe)]"""
    out = []
    for d in os.listdir("/proc"):
        if not d.isdigit():
            continue
        comm, f = _stat(int(d))
        if f is None:
            continue
        out.append((int(d), int(f[1]), int(f[17]), comm))
    return out


_cmd_cache = {}   # (pid, starttime) -> cmdline


def process_info(pid, threads=None, exe=None):
    comm, f = _stat(pid)
    if f is None:
        return None
    start_ticks = int(f[19])
    key = (pid, start_ticks)
    cmd = _cmd_cache.get(key)
    if cmd is None:
        raw = _read("/proc/%d/cmdline" % pid, "rb") or b""
        cmd = raw.rstrip(b"\0").replace(b"\0", b" ").decode("utf-8", "replace")
        _cmd_cache[key] = cmd
    st = {}
    for line in (_read("/proc/%d/status" % pid) or "").splitlines():
        k, _, v = line.partition(":")
        st[k] = v.strip()

    def kb(name):
        try:
            return int(st.get(name, "0 kB").split()[0]) * 1024
        except (ValueError, IndexError):
            return 0
    try:
        handles = len(os.listdir("/proc/%d/fd" % pid))
    except OSError:
        handles = None
    io = {}
    for line in (_read("/proc/%d/io" % pid) or "").splitlines():
        k, _, v = line.partition(":")
        io[k] = int(v.strip() or 0)
    return {"pid": pid, "exe": exe or comm, "cmdline": cmd, "created": BOOT + start_ticks / float(CLK),
            "cpu_s": (int(f[11]) + int(f[12])) / float(CLK), "ws": kb("VmRSS"), "priv": kb("RssAnon"), "peak_ws": kb("VmHWM"),
            "handles": handles, "threads": threads if threads is not None else int(f[17]),
            "io_read": io.get("read_bytes", 0), "io_write": io.get("write_bytes", 0),
            "io_other": io.get("rchar", 0) + io.get("wchar", 0), "sampled": time.time()}


def java_processes():
    out = []
    for pid, ppid, thr, comm in list_processes():
        if comm == "java":
            info = process_info(pid, thr, "java")
            if info:
                info["ppid"] = ppid
                out.append(info)
    pids = {p["pid"] for p in out}
    for k in list(_cmd_cache):
        if k[0] not in pids:
            _cmd_cache.pop(k, None)
    return out


def memory_status():
    m = {}
    for line in (_read("/proc/meminfo") or "").splitlines():
        k, _, v = line.partition(":")
        try:
            m[k] = int(v.split()[0]) * 1024
        except (ValueError, IndexError):
            pass
    total = m.get("MemTotal", 0)
    avail = m.get("MemAvailable", m.get("MemFree", 0))
    limit = m.get("CommitLimit", 0)
    return {"total": total, "avail": avail, "load": int(round((total - avail) * 100.0 / total)) if total else 0,
            "commit_total": limit, "commit_avail": max(0, limit - m.get("Committed_AS", 0)),
            "swap_total": m.get("SwapTotal"), "swap_free": m.get("SwapFree")}


_last_sys = None


def system_cpu_percent():
    global _last_sys
    line = (_read("/proc/stat") or "cpu 0 0 0 0").splitlines()[0].split()
    v = [int(x) for x in line[1:]]
    idle = v[3] + (v[4] if len(v) > 4 else 0)
    tot = sum(v[:8])
    pct = None
    if _last_sys:
        dt, di = tot - _last_sys[0], idle - _last_sys[1]
        if dt > 0:
            pct = max(0.0, min(100.0, (dt - di) * 100.0 / dt))
    _last_sys = (tot, idle)
    return pct


# ---------------------------------------------------------------- TCP / UDP tables
TCP_STATES = {1: "ESTABLISHED", 2: "SYN_SENT", 3: "SYN_RCVD", 4: "FIN_WAIT1", 5: "FIN_WAIT2", 6: "TIME_WAIT",
              7: "CLOSED", 8: "CLOSE_WAIT", 9: "LAST_ACK", 10: "LISTEN", 11: "CLOSING"}


def _inode_pids():
    """socket inode -> pid, for every process this user may look into (the dfi JVMs)."""
    out = {}
    for d in os.listdir("/proc"):
        if not d.isdigit():
            continue
        fd = "/proc/%s/fd" % d
        try:
            names = os.listdir(fd)
        except OSError:
            continue
        for n in names:
            try:
                t = os.readlink(fd + "/" + n)
            except OSError:
                continue
            if t.startswith("socket:["):
                out[t[8:-1]] = int(d)
    return out


def _addr(hexaddr, v6):
    a, p = hexaddr.split(":")
    raw = bytes.fromhex(a)
    if not v6:
        ip = socket.inet_ntoa(struct.pack("<I", struct.unpack(">I", raw)[0]))
    else:
        raw = b"".join(struct.pack("<I", struct.unpack(">I", raw[i:i + 4])[0]) for i in range(0, 16, 4))
        ip = socket.inet_ntop(socket.AF_INET6, raw)
        if ip.startswith("::ffff:") and "." in ip:      # IPv4-mapped (Java listens on tcp6 sockets): show as IPv4
            ip = ip[7:]
    return ip, int(p, 16)


def _proc_net(name, v6, proto, inodes):
    out = []
    txt = _read("/proc/net/" + name)
    if not txt:
        return out
    for line in txt.splitlines()[1:]:
        f = line.split()
        if len(f) < 10:
            continue
        la, lp = _addr(f[1], v6)
        ra, rp = _addr(f[2], v6)
        st = int(f[3], 16)
        out.append({"proto": proto, "local": la, "lport": lp, "remote": ra, "rport": rp,
                    "state": TCP_STATES.get(st, str(st)) if proto.startswith("tcp") else None,
                    "pid": inodes.get(f[9], 0)})
    return out


def tcp_connections():
    inodes = _inode_pids()
    return _proc_net("tcp", False, "tcp", inodes) + _proc_net("tcp6", True, "tcp6", inodes)


def udp_endpoints():
    inodes = _inode_pids()
    return [{k: v for k, v in c.items() if k in ("proto", "local", "lport", "pid")}
            for c in _proc_net("udp", False, "udp", inodes) + _proc_net("udp6", True, "udp6", inodes)]


if __name__ == "__main__":
    import json
    system_cpu_percent()
    for p in java_processes():
        print(p["pid"], p["threads"], p["ws"] // 2**20, "MB", p["handles"], "fds", p["cmdline"][:100])
    print(memory_status())
    time.sleep(0.5)
    print("cpu", system_cpu_percent())
    c = tcp_connections()
    print(len(c), "tcp;", sum(1 for x in c if x["state"] == "LISTEN"), "listening")
    print(json.dumps([x for x in c if x["state"] == "LISTEN"][:8]))
