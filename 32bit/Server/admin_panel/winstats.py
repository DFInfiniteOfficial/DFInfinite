"""Windows process / network / memory statistics through ctypes only (no subprocess, no PowerShell window).

Everything here is read-only: it opens other processes with PROCESS_QUERY_LIMITED_INFORMATION and reads counters.
"""
import ctypes
import ctypes.wintypes as wt
import os
import socket
import struct
import time

k32 = ctypes.WinDLL("kernel32", use_last_error=True)
psapi = ctypes.WinDLL("psapi", use_last_error=True)
ntdll = ctypes.WinDLL("ntdll")
iphlp = ctypes.WinDLL("iphlpapi")

TH32CS_SNAPPROCESS = 0x2
PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
PROCESS_VM_READ = 0x0010
INVALID_HANDLE_VALUE = ctypes.c_void_p(-1).value
EPOCH_DIFF = 116444736000000000
NCPU = os.cpu_count() or 1


class PROCESSENTRY32W(ctypes.Structure):
    _fields_ = [("dwSize", wt.DWORD), ("cntUsage", wt.DWORD), ("th32ProcessID", wt.DWORD),
                ("th32DefaultHeapID", ctypes.c_size_t), ("th32ModuleID", wt.DWORD), ("cntThreads", wt.DWORD),
                ("th32ParentProcessID", wt.DWORD), ("pcPriClassBase", ctypes.c_long), ("dwFlags", wt.DWORD),
                ("szExeFile", ctypes.c_wchar * 260)]


class PROCESS_MEMORY_COUNTERS_EX(ctypes.Structure):
    _fields_ = [("cb", wt.DWORD), ("PageFaultCount", wt.DWORD), ("PeakWorkingSetSize", ctypes.c_size_t),
                ("WorkingSetSize", ctypes.c_size_t), ("QuotaPeakPagedPoolUsage", ctypes.c_size_t),
                ("QuotaPagedPoolUsage", ctypes.c_size_t), ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t),
                ("QuotaNonPagedPoolUsage", ctypes.c_size_t), ("PagefileUsage", ctypes.c_size_t),
                ("PeakPagefileUsage", ctypes.c_size_t), ("PrivateUsage", ctypes.c_size_t)]


class IO_COUNTERS(ctypes.Structure):
    _fields_ = [(n, ctypes.c_ulonglong) for n in ("ReadOperationCount", "WriteOperationCount", "OtherOperationCount",
                                                  "ReadTransferCount", "WriteTransferCount", "OtherTransferCount")]


class MEMORYSTATUSEX(ctypes.Structure):
    _fields_ = [("dwLength", wt.DWORD), ("dwMemoryLoad", wt.DWORD), ("ullTotalPhys", ctypes.c_ulonglong),
                ("ullAvailPhys", ctypes.c_ulonglong), ("ullTotalPageFile", ctypes.c_ulonglong),
                ("ullAvailPageFile", ctypes.c_ulonglong), ("ullTotalVirtual", ctypes.c_ulonglong),
                ("ullAvailVirtual", ctypes.c_ulonglong), ("ullAvailExtendedVirtual", ctypes.c_ulonglong)]


k32.CreateToolhelp32Snapshot.restype = wt.HANDLE
k32.CreateToolhelp32Snapshot.argtypes = [wt.DWORD, wt.DWORD]
k32.Process32FirstW.argtypes = [wt.HANDLE, ctypes.POINTER(PROCESSENTRY32W)]
k32.Process32NextW.argtypes = [wt.HANDLE, ctypes.POINTER(PROCESSENTRY32W)]
k32.OpenProcess.restype = wt.HANDLE
k32.OpenProcess.argtypes = [wt.DWORD, wt.BOOL, wt.DWORD]
k32.CloseHandle.argtypes = [wt.HANDLE]
k32.GetProcessTimes.argtypes = [wt.HANDLE] + [ctypes.POINTER(ctypes.c_ulonglong)] * 4
k32.GetProcessHandleCount.argtypes = [wt.HANDLE, ctypes.POINTER(wt.DWORD)]
k32.GetProcessIoCounters.argtypes = [wt.HANDLE, ctypes.POINTER(IO_COUNTERS)]
k32.GlobalMemoryStatusEx.argtypes = [ctypes.POINTER(MEMORYSTATUSEX)]
k32.GetSystemTimes.argtypes = [ctypes.POINTER(ctypes.c_ulonglong)] * 3
psapi.GetProcessMemoryInfo.argtypes = [wt.HANDLE, ctypes.POINTER(PROCESS_MEMORY_COUNTERS_EX), wt.DWORD]
ntdll.NtQueryInformationProcess.argtypes = [wt.HANDLE, ctypes.c_ulong, ctypes.c_void_p, ctypes.c_ulong,
                                            ctypes.POINTER(ctypes.c_ulong)]
ntdll.NtQueryInformationProcess.restype = ctypes.c_long


def list_processes():
    """[(pid, ppid, threads, exe)]"""
    out = []
    snap = k32.CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0)
    if not snap or snap == INVALID_HANDLE_VALUE:
        return out
    try:
        e = PROCESSENTRY32W()
        e.dwSize = ctypes.sizeof(PROCESSENTRY32W)
        ok = k32.Process32FirstW(snap, ctypes.byref(e))
        while ok:
            out.append((e.th32ProcessID, e.th32ParentProcessID, e.cntThreads, e.szExeFile))
            ok = k32.Process32NextW(snap, ctypes.byref(e))
    finally:
        k32.CloseHandle(snap)
    return out


def _open(pid):
    h = k32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION | PROCESS_VM_READ, False, pid)
    if not h:
        h = k32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, False, pid)
    return h


def _cmdline(h):
    size = 8192
    for _ in range(3):
        buf = ctypes.create_string_buffer(size)
        ret = ctypes.c_ulong(0)
        st = ntdll.NtQueryInformationProcess(h, 60, buf, size, ctypes.byref(ret))
        if st == 0:
            length = struct.unpack_from("<H", buf.raw, 0)[0]
            ptr = struct.unpack_from("<Q" if ctypes.sizeof(ctypes.c_void_p) == 8 else "<I", buf.raw,
                                     8 if ctypes.sizeof(ctypes.c_void_p) == 8 else 4)[0]
            if not ptr or not length:
                return ""
            return ctypes.wstring_at(ptr, length // 2)
        if ret.value > size:
            size = ret.value + 64
        else:
            size *= 4
    return ""


_cmd_cache = {}   # (pid, creation) -> cmdline


def process_info(pid, threads=None, exe=None):
    """dict with cmdline, created (unix), cpu seconds, memory, handles, io; None if it cannot be opened."""
    h = _open(pid)
    if not h:
        return None
    try:
        c, x, kt, ut = (ctypes.c_ulonglong() for _ in range(4))
        if not k32.GetProcessTimes(h, ctypes.byref(c), ctypes.byref(x), ctypes.byref(kt), ctypes.byref(ut)):
            return None
        created = (c.value - EPOCH_DIFF) / 1e7
        key = (pid, c.value)
        cmd = _cmd_cache.get(key)
        if cmd is None:
            cmd = _cmdline(h)
            _cmd_cache[key] = cmd
        pmc = PROCESS_MEMORY_COUNTERS_EX()
        pmc.cb = ctypes.sizeof(pmc)
        ws = priv = peak = 0
        if psapi.GetProcessMemoryInfo(h, ctypes.byref(pmc), pmc.cb):
            ws, priv, peak = pmc.WorkingSetSize, pmc.PrivateUsage, pmc.PeakWorkingSetSize
        hc = wt.DWORD(0)
        k32.GetProcessHandleCount(h, ctypes.byref(hc))
        io = IO_COUNTERS()
        k32.GetProcessIoCounters(h, ctypes.byref(io))
        return {"pid": pid, "exe": exe, "cmdline": cmd, "created": created,
                "cpu_s": (kt.value + ut.value) / 1e7, "ws": ws, "priv": priv, "peak_ws": peak,
                "handles": hc.value, "threads": threads,
                "io_read": io.ReadTransferCount, "io_write": io.WriteTransferCount, "io_other": io.OtherTransferCount,
                "sampled": time.time()}
    finally:
        k32.CloseHandle(h)


def java_processes():
    """Every java.exe / javaw.exe with its full info."""
    out = []
    for pid, ppid, thr, exe in list_processes():
        if exe.lower() in ("java.exe", "javaw.exe"):
            info = process_info(pid, thr, exe)
            if info:
                info["ppid"] = ppid
                out.append(info)
    pids = {p["pid"] for p in out}
    for k in list(_cmd_cache):
        if k[0] not in pids:
            _cmd_cache.pop(k, None)
    return out


def memory_status():
    m = MEMORYSTATUSEX()
    m.dwLength = ctypes.sizeof(m)
    k32.GlobalMemoryStatusEx(ctypes.byref(m))
    return {"total": m.ullTotalPhys, "avail": m.ullAvailPhys, "load": m.dwMemoryLoad,
            "commit_total": m.ullTotalPageFile, "commit_avail": m.ullAvailPageFile}


_last_sys = None


def system_cpu_percent():
    """Whole-machine CPU % since the previous call."""
    global _last_sys
    idle, kern, user = (ctypes.c_ulonglong() for _ in range(3))
    k32.GetSystemTimes(ctypes.byref(idle), ctypes.byref(kern), ctypes.byref(user))
    cur = (idle.value, kern.value, user.value)
    pct = None
    if _last_sys:
        di, dk, du = (cur[i] - _last_sys[i] for i in range(3))
        tot = dk + du
        if tot > 0:
            pct = max(0.0, min(100.0, (tot - di) * 100.0 / tot))
    _last_sys = cur
    return pct


# ---------------------------------------------------------------- TCP / UDP tables
TCP_STATES = {1: "CLOSED", 2: "LISTEN", 3: "SYN_SENT", 4: "SYN_RCVD", 5: "ESTABLISHED", 6: "FIN_WAIT1",
              7: "FIN_WAIT2", 8: "CLOSE_WAIT", 9: "CLOSING", 10: "LAST_ACK", 11: "TIME_WAIT", 12: "DELETE_TCB"}
iphlp.GetExtendedTcpTable.argtypes = [ctypes.c_void_p, ctypes.POINTER(wt.DWORD), wt.BOOL, wt.ULONG, ctypes.c_int, wt.ULONG]
iphlp.GetExtendedUdpTable.argtypes = [ctypes.c_void_p, ctypes.POINTER(wt.DWORD), wt.BOOL, wt.ULONG, ctypes.c_int, wt.ULONG]


def _table(fn, family, cls):
    size = wt.DWORD(0)
    fn(None, ctypes.byref(size), False, family, cls, 0)
    for _ in range(4):
        buf = ctypes.create_string_buffer(size.value + 4096)
        size = wt.DWORD(len(buf))
        r = fn(buf, ctypes.byref(size), False, family, cls, 0)
        if r == 0:
            return buf.raw
    return b""


def _port(dw):
    return socket.ntohs(dw & 0xFFFF)


def tcp_connections():
    """[{proto, local, lport, remote, rport, state, pid}] for IPv4 + IPv6."""
    out = []
    raw = _table(iphlp.GetExtendedTcpTable, socket.AF_INET, 5)
    if raw:
        n = struct.unpack_from("<I", raw, 0)[0]
        for i in range(n):
            st, la, lp, ra, rp, pid = struct.unpack_from("<6I", raw, 4 + i * 24)
            out.append({"proto": "tcp", "local": socket.inet_ntoa(struct.pack("<I", la)), "lport": _port(lp),
                        "remote": socket.inet_ntoa(struct.pack("<I", ra)), "rport": _port(rp),
                        "state": TCP_STATES.get(st, str(st)), "pid": pid})
    raw = _table(iphlp.GetExtendedTcpTable, socket.AF_INET6, 5)
    if raw:
        n = struct.unpack_from("<I", raw, 0)[0]
        for i in range(n):
            off = 4 + i * 56
            la = raw[off:off + 16]
            _, lp = struct.unpack_from("<II", raw, off + 16)
            ra = raw[off + 24:off + 40]
            _, rp, st, pid = struct.unpack_from("<IIII", raw, off + 40)
            out.append({"proto": "tcp6", "local": socket.inet_ntop(socket.AF_INET6, la), "lport": _port(lp),
                        "remote": socket.inet_ntop(socket.AF_INET6, ra), "rport": _port(rp),
                        "state": TCP_STATES.get(st, str(st)), "pid": pid})
    return out


def udp_endpoints():
    out = []
    raw = _table(iphlp.GetExtendedUdpTable, socket.AF_INET, 1)
    if raw:
        n = struct.unpack_from("<I", raw, 0)[0]
        for i in range(n):
            la, lp, pid = struct.unpack_from("<3I", raw, 4 + i * 12)
            out.append({"proto": "udp", "local": socket.inet_ntoa(struct.pack("<I", la)), "lport": _port(lp), "pid": pid})
    return out


if __name__ == "__main__":
    import json
    system_cpu_percent()
    for p in java_processes():
        print(p["pid"], p["threads"], p["ws"] // 2**20, "MB", p["cmdline"][:100])
    print(memory_status())
    c = tcp_connections()
    print(len(c), "tcp;", sum(1 for x in c if x["state"] == "LISTEN"), "listening")
    print(json.dumps([x for x in c if x["state"] == "LISTEN"][:5]))
