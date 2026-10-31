"""Darkfall Infinite - admin panel (separate service; Python standard library only).

    python admin_panel.py [--port 21090]

* Binds 127.0.0.1 only and refuses requests whose Host header is not 127.0.0.1/localhost:<port> (DNS rebinding).
* Login with the token in state\\admin_token.txt (created on first start); session cookie HttpOnly + SameSite=Strict;
  every POST needs the session's CSRF token in X-CSRF-Token and a same-origin Origin header.
* Reads the hosts' logs, the status file, the dbgate folder and Windows process / socket counters; controls only call
  the existing scripts (stack.ps1, backup_db.ps1, HoldingTool dump) and never touch a host's code or classes.
* Every control action is written to state\\audit.log (JSON lines).
"""
import argparse
import collections
import datetime
import hashlib
import hmac
import http.server
import io
import json
import os
import re
import secrets
import shutil
import socket
import socketserver
import ssl
import subprocess
import sys
import threading
import time
import traceback
import urllib.parse
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import authpw  # noqa: E402
import logparse  # noqa: E402

IS_WIN = os.name == "nt"
if IS_WIN:
    import winstats as osstats  # noqa: E402
else:
    import linstats as osstats  # noqa: E402

STATE = os.path.join(HERE, "state")
STATIC = os.path.join(HERE, "static")
if IS_WIN:   # workstation: paths from the workspace (dfi_paths.py at its root), JDK 8 from DFI_JDK8 or auto-detected
    import pathlib
    sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
    import dfi_paths as dfi  # noqa: E402
    JDK = os.path.join(dfi.jdk8() or dfi.require("DFI_JDK8"), "bin")
    EXE = ".exe"
else:   # the same Temurin 8 that linux/stack.sh picks
    import glob
    JDK = (sorted(glob.glob("/usr/lib/jvm/temurin-8-jdk*/bin")) or ["/usr/bin"])[0]
    EXE = ""
JAVA = os.path.join(JDK, "java" + EXE)
JSTAT = os.path.join(JDK, "jstat" + EXE)
JCMD = os.path.join(JDK, "jcmd" + EXE)
POWERSHELL = r"C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe"
NO_WINDOW = 0x08000000 if IS_WIN else 0
VERSION = "1.0"
STALE_REPORT_S = 150
GROUP = ["stats", "gl", "gld", "ai", "webgate"]
RESTART_GROUP = {"gl": GROUP, "gld": GROUP, "stats": GROUP}
HOST_ORDER = ["dbgate", "stats", "gl", "gld", "ai", "webgate", "clanweb", "frontend"]
HOST_LABEL = {"dbgate": "DB gate", "stats": "Stats node 102", "gl": "GameLogic 300", "gld": "Distributor 101",
              "ai": "AI node 400", "webgate": "WebGate 105", "clanweb": "Clan web / launcher API", "frontend": "Frontend"}

LIVE_ROOT = str(dfi.GAME32) if IS_WIN else ""         # game install root (data, Build)
LIVE_SH = str(dfi.DFHOST) if IS_WIN else ""            # the server host (old Source\server_host)
LIVE_DATA = LIVE_ROOT + r"\data"
# the map lab (a separate folder outside the workspace): DFI_MAPLAB_DIR = its root; unset = no map lab (shows as down)
ML = os.path.join(dfi.setting("DFI_MAPLAB_DIR", str(dfi.LOCAL / "maplab")), "server") if IS_WIN else ""

# Host definitions mirror the process matchers of 32bit\Server\dfhost\stack.ps1 and the map lab's server\maplab_stack.ps1
# (read here, never edited). Live matchers additionally exclude any JVM carrying the map lab marker.
ENVS = {
    "live": {
        "label": "Live (Darkfall Infinite)", "root": LIVE_ROOT, "readonly_files": False,
        "script": LIVE_SH + r"\stack.ps1",
        "logdir": LIVE_DATA, "archive": LIVE_DATA + r"\logs",
        "status_file": LIVE_DATA + r"\frontend_status.properties",
        "dbgate": LIVE_SH + r"\dbgate",
        "accounts": LIVE_SH + r"\accounts\accounts.properties",
        "backups": LIVE_SH + r"\backups",
        "deploys": LIVE_SH + r"\deployment_backups",
        "classes": LIVE_SH + r"\classes",
        "cp": LIVE_SH + r"\classes;" + LIVE_ROOT + r"\Build\All\test1048.jar",
        "news": LIVE_SH + r"\news.json",
        "git": str(dfi.ROOT) if IS_WIN else None, "git_server_host": "32bit/Server/dfhost",
        "exclude": r"dfhost\.maplab=1",
        "hosts": {
            "dbgate":   {"match": r"dfhost\.dbgate\.DbGateHost listen=31104", "log": "dbgate.log", "ports": [31104]},
            "stats":    {"match": r"dfhost\.nodeId=102 .*dfhost_gl102_live\.log", "log": "dfhost_gl102_live.log", "ports": [31102, 31103, 31105, 31108]},
            "gl":       {"match": r"dfhost\.nodeId=300 .*dfhost_gl_live\.log", "log": "dfhost_gl_live.log", "ports": [31300, 31301, 31302]},
            "gld":      {"match": r"dfhost\.nodeId=101 .*dfhost_gld_live\.log", "log": "dfhost_gld_live.log", "ports": [31101, 31106, 31109]},
            "ai":       {"match": r"dfhost\.nodeId=400 .*dfhost_ai_live\.log", "log": "dfhost_ai_live.log", "ports": []},
            "webgate":  {"match": r"dfhost\.nodeId=105 .*dfhost_webgate_live\.log", "log": "dfhost_webgate_live.log", "ports": [31107]},
            "clanweb":  {"match": r"dfhost\.webgate\.ClanWebHost", "log": "clanweb.log", "ports": [21080]},
            "frontend": {"match": r"dfhost\.frontend\.FrontendHost(?!.*clientPort=)", "log": "frontend_host.log", "ports": [21000, 31001, 31002, 31003]},
        },
        "console": lambda base: [base + "_console.log.err"],
        "client_port": 21000, "http_port": 21080, "public_ports": [21000, 21080, 21443],   # 21443 = HTTPS account API
    },
    "maplab": {
        "label": "Map lab (test stack)", "root": ML, "readonly_files": True,
        "script": ML + r"\maplab_stack.ps1",
        "logdir": ML + r"\logs", "archive": None,
        "status_file": ML + r"\logs\frontend_status_21500.properties",
        "dbgate": ML + r"\dbgate",
        "accounts": ML + r"\accounts.properties",
        "backups": os.path.join(STATE, "maplab_backups"),
        "deploys": None,
        "classes": ML + r"\classes",
        "cp": ML + r"\classes;" + ML + r"\lib\test1048.jar",
        "news": None, "git": None,
        "require": r"dfhost\.maplab=1",
        "hosts": {
            "dbgate":   {"match": r"dfhost\.dbgate\.DbGateHost listen=36104", "log": "maplab_dbgate.log", "ports": [36104]},
            "stats":    {"match": r"dfhost\.nodeId=102 ", "log": "maplab_stats.log", "ports": [36102, 36103, 36105, 36108]},
            "gl":       {"match": r"dfhost\.nodeId=300 ", "log": "maplab_gl.log", "ports": [36300, 36301, 36302]},
            "gld":      {"match": r"dfhost\.nodeId=101 ", "log": "maplab_gld.log", "ports": [36101, 36106, 36109]},
            "ai":       {"match": r"dfhost\.nodeId=400 ", "log": "maplab_ai.log", "ports": []},
            "webgate":  {"match": r"dfhost\.nodeId=105 ", "log": "maplab_webgate.log", "ports": [36107]},
            "clanweb":  {"match": r"MapLabClanWeb", "log": "maplab_clanweb.log", "ports": [21580]},
            "frontend": {"match": r"MapLabFrontend", "log": "maplab_frontend.log", "ports": [21500, 36001, 36002, 36003]},
        },
        "console": lambda base: [base + "_console.err"],
        "client_port": 21500, "http_port": 21580, "public_ports": [21500, 21580],
    },
}

# Linux server (VPS): one environment, the install the panel sits in (<root>/Source/admin_panel), driven by linux/stack.sh.
# Hosts are found by the -Ddfhost.stackId=dfi<offset>:<host> marker stack.sh gives every JVM.
if not IS_WIN:
    LROOT = os.environ.get("DFI_ROOT") or os.path.dirname(os.path.dirname(HERE))
    _sid = "dfi%s" % os.environ.get("DFI_PORT_OFFSET", "0")
    _sh = LROOT + "/Source/server_host"

    def _lh(name, log, ports):
        return {"match": r"-Ddfhost\.stackId=%s:%s( |$)" % (_sid, name), "log": log, "ports": ports}
    ENVS = {
        "live": {
            "label": "Live (Linux server)", "root": LROOT, "readonly_files": False,
            "script": LROOT + "/linux/stack.sh", "backup_script": LROOT + "/linux/backup_db.sh",
            "logdir": LROOT + "/data", "archive": LROOT + "/data/logs",
            "status_file": LROOT + "/data/frontend_status.properties",
            "dbgate": _sh + "/dbgate", "accounts": _sh + "/accounts/accounts.properties",
            "backups": _sh + "/backups", "deploys": LROOT + "/deployment_backups",
            "classes": _sh + "/classes", "cp": _sh + "/classes:" + LROOT + "/Build/All/test1048.jar",
            "news": _sh + "/news.json",
            "git": LROOT if os.path.isdir(os.path.join(LROOT, ".git")) else None,
            "hosts": {
                "dbgate":   _lh("dbgate", "dbgate.log", [31104]),
                "stats":    _lh("stats", "dfhost_gl102_live.log", [31102, 31103, 31105, 31108]),
                "gl":       _lh("gl", "dfhost_gl_live.log", [31300, 31301, 31302]),
                "gld":      _lh("gld", "dfhost_gld_live.log", [31101, 31106, 31109]),
                "ai":       _lh("ai", "dfhost_ai_live.log", []),
                "webgate":  _lh("webgate", "dfhost_webgate_live.log", [31107]),
                "clanweb":  _lh("clanweb", "clanweb.log", [21080]),
                "frontend": _lh("frontend", "frontend_host.log", [21000, 31001, 31002, 31003]),
            },
            "console": lambda base: [base + "_console.log.err"],
            "client_port": 21000, "http_port": 21080, "public_ports": [21000, 21080, 21443],
        },
    }


def stack_env():
    """Environment for linux/stack.sh started by the panel: the Environment= lines of the dfi.service unit (DFI_ROOT and
    the DFI_HEAP_* limits), so a host restarted from here gets exactly the heaps the service gives it."""
    env = dict(os.environ)
    if IS_WIN:
        return env
    env["DFI_ROOT"] = ENVS["live"]["root"]
    try:
        with open("/etc/systemd/system/dfi.service", "r", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line.startswith("Environment="):
                    for kv in line[len("Environment="):].split():
                        k, _, v = kv.strip('"').partition("=")
                        if re.fullmatch(r"DFI_[A-Z_]+", k):
                            env[k] = v
    except OSError:
        pass
    return env

PASSWORD_RE = re.compile(r"(?i)(password|pass|secret|token|key)=([^\s;]+)")
SECRET_FIELD_RE = re.compile(r"(?i)pass|hash|salt|secret|token|wire|key")


def redact(s):
    return PASSWORD_RE.sub(lambda m: m.group(1) + "=***", s or "")


def now():
    return time.time()


def fmt_ts(t):
    return datetime.datetime.fromtimestamp(t).strftime("%Y-%m-%d %H:%M:%S") if t else None


def read_json(path, default):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def write_json(path, obj):
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=1)
    os.replace(tmp, path)


def run_quiet(cmd, timeout=20, cwd=None):
    """Run a short command without a window; returns (rc, text)."""
    try:
        p = subprocess.run(cmd, capture_output=True, timeout=timeout, cwd=cwd, stdin=subprocess.DEVNULL,
                           creationflags=NO_WINDOW)
        return p.returncode, (p.stdout + p.stderr).decode("utf-8", "replace")
    except subprocess.TimeoutExpired:
        return -1, "timeout after %ss" % timeout
    except Exception as e:
        return -1, str(e)


def dir_size(path, limit_files=200000):
    total = files = 0
    for dp, dn, fn in os.walk(path):
        for f in fn:
            try:
                total += os.path.getsize(os.path.join(dp, f))
            except OSError:
                pass
            files += 1
            if files > limit_files:
                return total, files
    return total, files


def parse_properties(path):
    out = {}
    try:
        with open(path, "r", encoding="latin-1") as f:
            for line in f:
                line = line.strip()
                if not line or line[0] in "#!" or "=" not in line:
                    continue
                k, v = line.split("=", 1)
                out[k.strip()] = v.strip().replace("\\:", ":")
    except OSError:
        pass
    return out


def read_tsv(path, max_rows=2000):
    cols, rows = [], []
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            for line in f:
                line = line.rstrip("\r\n")
                if line.startswith("#cols"):
                    cols = [c.split(":")[0] for c in line.split("\t")[1:]]
                    continue
                if line.startswith("#") or not line:
                    continue
                if len(rows) < max_rows:
                    rows.append(line.split("\t"))
    except OSError:
        pass
    return cols, rows


def xmx_bytes(cmd):
    m = re.search(r"-Xmx(\d+)([kKmMgG]?)", cmd or "")
    if not m:
        return None
    n = int(m.group(1))
    return n * {"": 1, "k": 1024, "m": 2**20, "g": 2**30}[m.group(2).lower()]


# ====================================================================================== monitor
class EnvMonitor:
    def __init__(self, name, cfg):
        self.name = name
        self.cfg = cfg
        self.lock = threading.RLock()
        self.trackers = {}
        self.err_trackers = {}
        for h, hc in cfg["hosts"].items():
            path = os.path.join(cfg["logdir"], hc["log"])
            self.trackers[h] = logparse.LogTracker(path, h)
            base = os.path.splitext(path)[0]
            self.err_trackers[h] = [logparse.LogTracker(p, h, "err") for p in cfg["console"](base)]
        self.procs = {h: [] for h in cfg["hosts"]}
        self.prev = {}                 # pid -> (cpu_s, io_r, io_w, t)
        self.stats = {}                # host -> current derived stats
        self.jvm = {}                  # host -> jstat derived
        self.jvm_flags = {}            # pid -> flags dict
        self.net = {}                  # host -> socket summary
        self.net_all = {}
        self.slow = {}
        self.holdings = read_json(os.path.join(STATE, "holdings_%s.json" % name), None)
        self.hist5 = collections.deque(maxlen=720)
        self.hist1m = collections.deque(maxlen=1440)
        self._minute_acc = []
        self._last_minute = int(now() // 60)
        self._err_prev = {}
        self.restarts_file = os.path.join(STATE, "restarts_%s.json" % name)
        self.restarts = read_json(self.restarts_file, {"pids": {}, "events": []})
        self.hist_file = os.path.join(STATE, "history_%s.jsonl" % name)
        self._load_history()

    # ---------------------------------------------------------------- history ring on disk
    def _load_history(self):
        cut = now() - 86400
        pts = []
        try:
            with open(self.hist_file, "r", encoding="utf-8") as f:
                for line in f:
                    try:
                        p = json.loads(line)
                        if p.get("t", 0) >= cut:
                            pts.append(p)
                    except ValueError:
                        pass
        except OSError:
            pass
        self.hist1m.extend(pts[-1440:])
        try:
            with open(self.hist_file, "w", encoding="utf-8") as f:
                for p in self.hist1m:
                    f.write(json.dumps(p, separators=(",", ":")) + "\n")
        except OSError:
            pass

    def _append_minute(self, p):
        self.hist1m.append(p)
        try:
            with open(self.hist_file, "a", encoding="utf-8") as f:
                f.write(json.dumps(p, separators=(",", ":")) + "\n")
            if os.path.getsize(self.hist_file) > 12 * 2**20:
                self._load_history()
        except OSError:
            pass

    # ---------------------------------------------------------------- matching
    def match(self, procs):
        cfg = self.cfg
        out = {h: [] for h in cfg["hosts"]}
        for p in procs:
            cmd = p["cmdline"] or ""
            if cfg.get("exclude") and re.search(cfg["exclude"], cmd, re.I):
                continue
            if cfg.get("require") and not re.search(cfg["require"], cmd, re.I):
                continue
            for h, hc in cfg["hosts"].items():
                if re.search(hc["match"], cmd, re.I):
                    out[h].append(p)
                    break
        return out

    # ---------------------------------------------------------------- 5 s sample
    def sample(self, procs, sysinfo):
        t = now()
        matched = self.match(procs)
        point_h = {}
        with self.lock:
            self.procs = matched
            for h in self.cfg["hosts"]:
                ps = matched[h]
                st = {"up": bool(ps), "pids": [p["pid"] for p in ps]}
                if ps:
                    p = ps[0]
                    prev = self.prev.get(p["pid"])
                    cpu = ior = iow = None
                    if prev and p["sampled"] > prev[3]:
                        dt = p["sampled"] - prev[3]
                        cpu = max(0.0, (p["cpu_s"] - prev[0]) / dt)
                        ior = max(0.0, (p["io_read"] - prev[1]) / dt)
                        iow = max(0.0, (p["io_write"] - prev[2]) / dt)
                    self.prev[p["pid"]] = (p["cpu_s"], p["io_read"], p["io_write"], p["sampled"])
                    st.update({"pid": p["pid"], "created": p["created"], "uptime": t - p["created"],
                               "cores": cpu, "cpu": (cpu * 100.0 / osstats.NCPU) if cpu is not None else None,
                               "ws": p["ws"], "priv": p["priv"], "peak_ws": p["peak_ws"], "threads": p["threads"],
                               "handles": p["handles"], "io_r": ior, "io_w": iow, "cmdline": redact(p["cmdline"]),
                               "xmx": xmx_bytes(p["cmdline"])})
                    # restart bookkeeping (pid change seen by the panel)
                    old = self.restarts["pids"].get(h)
                    if old and old != p["pid"]:
                        self.restarts["events"].append({"ts": t, "host": h, "old": old, "new": p["pid"]})
                        self.restarts["events"] = self.restarts["events"][-500:]
                    if old != p["pid"]:
                        self.restarts["pids"][h] = p["pid"]
                        try:
                            write_json(self.restarts_file, self.restarts)
                        except OSError:
                            pass
                tr = self.trackers[h]
                if ps:
                    try:
                        if os.path.getmtime(tr.path) >= ps[0]["created"] - 5:
                            tr.set_process_start(ps[0]["created"])
                    except OSError:
                        pass
                tr.poll()
                for et in self.err_trackers[h]:
                    et.poll()
                lr = tr.last_report_ts()
                st["last_report"] = lr
                st["report_age"] = (t - lr) if lr else None
                st["stale"] = bool(ps) and (lr is None or t - lr > STALE_REPORT_S) and (st.get("uptime") or 0) > STALE_REPORT_S
                alive = tr.latest.get("alive")
                if alive:
                    st["tick_rate"] = alive.get("tick_rate")
                    st["sent_rate"] = alive.get("sent_rate")
                    st["link_in_rate"] = alive.get("link_in_rate")
                    st["link_out_rate"] = alive.get("link_out_rate")
                    st["queued"] = alive.get("queued")
                    st["ticks"] = alive.get("ticks")
                if ps:
                    mt = re.search(r"-Ddfhost\.maxTicks=(\d+)", ps[0]["cmdline"] or "")
                    st["max_ticks"] = int(mt.group(1)) if mt and int(mt.group(1)) > 0 else None
                    if st["max_ticks"]:
                        rate = st.get("tick_rate") or 40.0
                        done = st.get("ticks")
                        if done is None:
                            done = (st.get("uptime") or 0) * rate
                        st["stop_eta"] = max(0.0, (st["max_ticks"] - done) / rate)
                tick = tr.latest.get("tick")
                if tick:
                    st["tick_hz"] = tick["hz"]
                    st["tick_target"] = tick["target"]
                    st["tick_work_ms"] = tick["work_ms"]
                    st["tick_lateness_ms"] = tick["lateness_ms"]
                    st["tick_ts"] = tick["ts"]
                errs = tr.totals["E"] + sum(e.totals["E"] for e in self.err_trackers[h])
                warns = tr.totals["W"] + sum(e.totals["W"] for e in self.err_trackers[h])
                pe = self._err_prev.get(h)
                st["err_rate"] = ((errs - pe[0]) * 60.0 / (t - pe[2])) if pe and errs >= pe[0] else None
                st["warn_rate"] = ((warns - pe[1]) * 60.0 / (t - pe[2])) if pe and warns >= pe[1] else None
                self._err_prev[h] = (errs, warns, t)
                st["errors_total"], st["warnings_total"] = errs, warns
                j = self.jvm.get(h)
                if j and ps and j.get("pid") == ps[0]["pid"]:
                    st["heap_used"] = j.get("heap_used")
                    st["gc_ms_rate"] = j.get("gc_ms_rate")
                n = self.net.get(h)
                if n:
                    st["established"] = n.get("established")
                self.stats[h] = st
                if ps:
                    point_h[h] = {"cpu": _r(st.get("cpu")), "ws": _r(st["ws"] / 2**20), "priv": _r(st["priv"] / 2**20),
                                  "thr": st.get("threads"), "hnd": st.get("handles"),
                                  "ior": _r((st.get("io_r") or 0) / 1024), "iow": _r((st.get("io_w") or 0) / 1024),
                                  "heap": _r(st["heap_used"] / 2**20) if st.get("heap_used") else None,
                                  "gc": _r(st.get("gc_ms_rate")), "tick": _r(st.get("tick_rate")),
                                  "sent": _r(st.get("sent_rate")), "lin": _r(st.get("link_in_rate")),
                                  "lout": _r(st.get("link_out_rate")), "q": st.get("queued"),
                                  "err": _r(st.get("err_rate")), "warn": _r(st.get("warn_rate")),
                                  "conn": st.get("established")}
            stack = self.stack_metrics()
            stack["syscpu"] = _r(sysinfo.get("cpu"))
            stack["memused"] = _r((sysinfo["mem"]["total"] - sysinfo["mem"]["avail"]) / 2**30)
            point = {"t": round(t, 1), "h": point_h, "s": stack}
            self.hist5.append(point)
            self._minute_acc.append(point)
            minute = int(t // 60)
            if minute != self._last_minute and self._minute_acc:
                self._append_minute(_avg_points(self._minute_acc, self._last_minute * 60 + 30))
                self._minute_acc = []
                self._last_minute = minute

    def stack_metrics(self):
        s = {}
        fe = self.trackers["frontend"].latest.get("frontend")
        status = self.status_file()
        s["players"] = status.get("online") if status.get("fresh") else (fe["clients"] if fe else None)
        db = self.trackers["dbgate"].latest.get("dbgate")
        if db and db.get("rates"):
            r = db["rates"]
            s["sql"] = _r(r.get("sql"))
            s["ops"] = _r(r.get("ops"))
            s["reads"] = _r(r.get("reads"))
            s["writes"] = _r(r.get("writes"))
        if db:
            s["objects"] = db["kv"].get("objects")
        cw = self.trackers["clanweb"].latest.get("clanweb")
        if cw and cw.get("rates"):
            s["cwreq"] = _r((cw["rates"].get("requests") or 0) * 60)
        est = sum((self.net.get(h) or {}).get("established") or 0 for h in self.cfg["hosts"])
        s["tcp"] = est
        s["clients_tcp"] = self.net_all.get("client_conns")
        return s

    def status_file(self):
        p = parse_properties(self.cfg["status_file"])
        out = {"exists": bool(p)}
        if p:
            try:
                ts = int(p.get("time", "0")) / 1000.0
                iv = int(p.get("intervalMs", "10000")) / 1000.0
            except ValueError:
                ts, iv = 0, 10
            out.update({"online": _int(p.get("online")), "accounts": _int(p.get("accounts")), "up": p.get("up") == "true",
                        "time": ts, "age": now() - ts if ts else None, "interval": iv,
                        "fresh": bool(ts) and now() - ts < max(3 * iv, 30), "clientPort": p.get("clientPort")})
        return out

    # ---------------------------------------------------------------- 30 s JVM sample
    def sample_jvm(self):
        t = now()
        for h in self.cfg["hosts"]:
            ps = self.procs.get(h) or []
            if not ps:
                continue
            pid = ps[0]["pid"]
            rc, out = run_quiet([JSTAT, "-gc", str(pid)], timeout=15)
            lines = [l.split() for l in out.strip().splitlines() if l.strip()]
            if rc != 0 or len(lines) < 2 or len(lines[0]) != len(lines[1]):
                with self.lock:
                    self.jvm[h] = {"pid": pid, "error": out.strip()[:300], "ts": t}
                continue
            d = dict(zip(lines[0], (float(x) for x in lines[1])))
            kb = 1024
            j = {"pid": pid, "ts": t, "raw": d,
                 "heap_used": (d["S0U"] + d["S1U"] + d["EU"] + d["OU"]) * kb,
                 "heap_cap": (d["S0C"] + d["S1C"] + d["EC"] + d["OC"]) * kb,
                 "eden_used": d["EU"] * kb, "eden_cap": d["EC"] * kb,
                 "old_used": d["OU"] * kb, "old_cap": d["OC"] * kb,
                 "meta_used": d.get("MU", 0) * kb, "meta_cap": d.get("MC", 0) * kb,
                 "ygc": int(d["YGC"]), "ygct": d["YGCT"], "fgc": int(d["FGC"]), "fgct": d["FGCT"], "gct": d["GCT"]}
            if pid not in self.jvm_flags:
                rc2, fl = run_quiet([JCMD, str(pid), "VM.flags"], timeout=15)
                flags = {}
                for m in re.finditer(r"-XX:([+-]?)(\w+)(?:=(\S+))?", fl):
                    flags[m.group(2)] = m.group(3) if m.group(3) is not None else (m.group(1) == "+")
                self.jvm_flags[pid] = {"flags": flags, "text": fl.strip()[:4000]}
            fl = self.jvm_flags[pid]["flags"]
            try:
                j["max_heap"] = int(fl.get("MaxHeapSize")) if fl.get("MaxHeapSize") else None
            except (TypeError, ValueError):
                j["max_heap"] = None
            j["gc"] = next((g for g in ("UseG1GC", "UseParallelGC", "UseConcMarkSweepGC", "UseSerialGC") if fl.get(g) is True), "?")
            with self.lock:
                prev = self.jvm.get(h)
                if prev and prev.get("pid") == pid and "gct" in prev and t > prev["ts"]:
                    dt = t - prev["ts"]
                    j["gc_ms_rate"] = max(0.0, (j["gct"] - prev["gct"]) * 1000.0 / dt)
                    j["gc_overhead"] = j["gc_ms_rate"] / 10.0      # % of wall time
                    j["fgc_new"] = j["fgc"] - prev["fgc"]
                    j["alloc_rate"] = None
                hist = (prev or {}).get("hist", []) if prev and prev.get("pid") == pid else []
                hist = (hist + [[round(t), round(j["heap_used"] / 2**20, 1), round(j["old_used"] / 2**20, 1)]])[-240:]
                j["hist"] = hist
                self.jvm[h] = j
        for pid in list(self.jvm_flags):
            if all(pid != (ps[0]["pid"] if ps else None) for ps in self.procs.values()):
                self.jvm_flags.pop(pid, None)

    # ---------------------------------------------------------------- 15 s socket sample
    def sample_net(self, conns):
        by_pid = collections.defaultdict(list)
        for c in conns:
            by_pid[c["pid"]].append(c)
        out = {}
        client_conns = 0
        clients = []
        for h, ps in self.procs.items():
            if not ps:
                continue
            cs = by_pid.get(ps[0]["pid"], [])
            listen = sorted({(c["local"], c["lport"]) for c in cs if c["state"] == "LISTEN"}, key=lambda x: x[1])
            est = [c for c in cs if c["state"] == "ESTABLISHED"]
            states = collections.Counter(c["state"] for c in cs)
            peers = collections.Counter("%s:%s" % (c["remote"], c["rport"]) if c["remote"] not in ("127.0.0.1", "::1") else
                                        "loopback:%s" % c["rport"] for c in est)
            out[h] = {"listen": [{"addr": a, "port": p, "public": a in ("0.0.0.0", "::")} for a, p in listen],
                      "established": len(est), "states": dict(states), "peers": peers.most_common(20)}
            if h == "frontend":
                cp = self.cfg["client_port"]
                for c in est:
                    if c["lport"] == cp:
                        client_conns += 1
                        clients.append({"remote": c["remote"], "rport": c["rport"]})
        with self.lock:
            self.net = out
            self.net_all = {"client_conns": client_conns, "clients": clients}

    # ---------------------------------------------------------------- 120 s slow sample
    def sample_slow(self):
        cfg = self.cfg
        s = {"ts": now()}
        try:
            du = shutil.disk_usage(cfg["root"])
            s["disk"] = {"total": du.total, "free": du.free, "used": du.used, "drive": os.path.splitdrive(cfg["root"])[0] or cfg["root"]}
        except OSError:
            pass
        sizes = {}
        for key in ("dbgate", "backups", "deploys", "archive", "logdir"):
            p = cfg.get(key)
            if p and os.path.isdir(p):
                if key == "logdir":
                    tot = 0
                    n = 0
                    for e in os.scandir(p):
                        if e.is_file():
                            tot += e.stat().st_size
                            n += 1
                    sizes[key] = {"path": p, "bytes": tot, "files": n}
                else:
                    b, n = dir_size(p)
                    sizes[key] = {"path": p, "bytes": b, "files": n}
        s["sizes"] = sizes
        # classes: newest file
        newest, count = 0, 0
        if cfg.get("classes") and os.path.isdir(cfg["classes"]):
            for dp, dn, fn in os.walk(cfg["classes"]):
                for f in fn:
                    try:
                        m = os.path.getmtime(os.path.join(dp, f))
                    except OSError:
                        continue
                    count += 1
                    if m > newest:
                        newest = m
        s["classes"] = {"newest": newest, "count": count}
        if cfg.get("git"):
            rc, out = run_quiet(["git", "-C", cfg["git"], "log", "-1", "--format=%h%x09%H%x09%ci%x09%an%x09%s"], timeout=20)
            if rc == 0 and out.strip():
                parts = out.strip().split("\t")
                if len(parts) >= 5:
                    s["git"] = {"short": parts[0], "hash": parts[1], "date": parts[2], "author": parts[3], "subject": parts[4]}
            rc, out = run_quiet(["git", "-C", cfg["git"], "rev-parse", "--abbrev-ref", "HEAD"], timeout=10)
            if rc == 0:
                s.setdefault("git", {})["branch"] = out.strip()
            rc, out = run_quiet(["git", "-C", cfg["git"], "status", "--porcelain", "-uno", "--", cfg.get("git_server_host", "Source/server_host")], timeout=40)
            if rc == 0:
                s.setdefault("git", {})["dirty_server_host"] = len([l for l in out.splitlines() if l.strip()])
        s["backups"] = self.list_backups()
        s["deploys"] = self.list_deploys()
        s["runs"] = self.list_runs()
        with self.lock:
            self.slow = s

    def list_backups(self):
        p = self.cfg["backups"]
        out = []
        if p and os.path.isdir(p):
            for e in os.scandir(p):
                if e.is_file() and e.name.endswith((".zip", ".tar.gz")):
                    st = e.stat()
                    out.append({"name": e.name, "bytes": st.st_size, "mtime": st.st_mtime})
        return sorted(out, key=lambda x: -x["mtime"])

    def list_deploys(self):
        p = self.cfg.get("deploys")
        out = []
        if p and os.path.isdir(p):
            for e in os.scandir(p):
                st = e.stat()
                out.append({"name": e.name, "dir": e.is_dir(), "mtime": st.st_mtime})
        return sorted(out, key=lambda x: -x["mtime"])

    def list_runs(self):
        p = self.cfg.get("archive")
        out = []
        if p and os.path.isdir(p):
            for e in os.scandir(p):
                if e.is_dir():
                    out.append({"name": e.name, "mtime": e.stat().st_mtime})
        return sorted(out, key=lambda x: x["name"], reverse=True)

    # ---------------------------------------------------------------- views
    def host_rows(self):
        rows = []
        slow = self.slow
        newest_class = (slow.get("classes") or {}).get("newest") or 0
        cut = now() - 86400
        for h in HOST_ORDER:
            st = dict(self.stats.get(h) or {"up": False})
            st["name"] = h
            st["label"] = HOST_LABEL[h]
            st["ports"] = self.cfg["hosts"][h]["ports"]
            st["log"] = self.cfg["hosts"][h]["log"]
            st["restarts_24h"] = sum(1 for e in self.restarts["events"] if e["host"] == h and e["ts"] >= cut)
            st["older_than_classes"] = bool(st.get("up") and newest_class and st.get("created") and newest_class > st["created"] + 2)
            tr = self.trackers[h]
            st["persistence"] = tr.latest.get("persistence")
            st["startup"] = tr.latest.get("startup")
            st.pop("cmdline", None)
            rows.append(st)
        return rows

    def alerts(self, sysinfo):
        a = []
        t = now()

        def add(sev, text, area="stack"):
            a.append({"sev": sev, "text": text, "area": area})
        rows = self.host_rows()
        for r in rows:
            h = r["name"]
            if not r.get("up"):
                add("crit", "%s (%s) is DOWN" % (h, r["label"]), "hosts")
                continue
            if len(r.get("pids") or []) > 1:
                add("warn", "%s has %d processes (%s) - duplicate start?" % (h, len(r["pids"]), r["pids"]), "hosts")
            if r.get("stale"):
                add("warn", "%s: no report line for %s while the process is up (hung, or log not written)" % (
                    h, _age(r.get("report_age"))), "hosts")
            if r.get("queued"):
                add("warn", "%s: %d messages queued (alive line)" % (h, r["queued"]), "perf")
            if r.get("tick_hz") and r.get("tick_target") and r["tick_hz"] < 0.8 * r["tick_target"] and t - r.get("tick_ts", 0) < 600:
                add("warn", "%s: tick %.1f Hz below target %d" % (h, r["tick_hz"], r["tick_target"]), "perf")
            if r.get("stop_eta") is not None and r["stop_eta"] < 3 * 3600:
                add("crit" if r["stop_eta"] < 1800 else "warn",
                    "%s will EXIT on its own in ~%s: -Ddfhost.maxTicks=%d run-loop budget (HostBridge leaves the loop and System.exit) - plan a restart or raise maxTicks (Staged #0)" % (
                        h, _age(r["stop_eta"]), r["max_ticks"]), "hosts")
            if r.get("older_than_classes"):
                add("info", "%s runs classes older than Source\\server_host\\classes (started %s, classes changed later) - a restart picks them up" % (
                    h, fmt_ts(r.get("created"))), "build")
            j = self.jvm.get(h)
            if j and j.get("max_heap") and j.get("old_used") is not None:
                frac = j["heap_used"] / j["max_heap"]
                if frac > 0.85:
                    add("warn", "%s: heap %.0f%% of max (%s of %s)" % (h, frac * 100, _mb(j["heap_used"]), _mb(j["max_heap"])), "jvm")
                if j.get("fgc_new"):
                    add("info", "%s: %d full GC(s) in the last 30 s" % (h, j["fgc_new"]), "jvm")
            if (r.get("err_rate") or 0) > 30:
                add("warn", "%s: %.0f errors/min in its log right now" % (h, r["err_rate"]), "logs")
        fe = self.trackers["frontend"].latest.get("frontend")
        if fe and self.stats.get("frontend", {}).get("up"):
            for l in fe["links"]:
                if l["state"] != "up":
                    add("warn", "Frontend link to node%d is %s" % (l["node"], l["state"]), "network")
        sf = self.status_file()
        if self.stats.get("frontend", {}).get("up"):
            if not sf.get("exists"):
                add("warn", "status file %s missing" % self.cfg["status_file"], "players")
            elif not sf.get("fresh"):
                add("warn", "status file not rewritten for %s (Frontend writes it every %ss)" % (_age(sf.get("age")), sf.get("interval")), "players")
        gld = self.trackers["gld"]
        if self.stats.get("gld", {}).get("up") and (self.stats["gld"].get("uptime") or 0) > 1500:
            sd = gld.latest.get("save_done")
            if not sd or t - sd["ts"] > 1500:
                add("warn", "gld periodic save-all overdue (last %s; expected every 1200 s)" % (fmt_ts(sd["ts"]) if sd else "never this run"), "persistence")
        slow = self.slow
        bks = slow.get("backups") or []
        if self.name == "live":
            if not bks:
                add("crit", "no database backup in %s" % self.cfg["backups"], "backups")
            elif t - bks[0]["mtime"] > 86400:
                add("warn", "newest backup is %s old" % _age(t - bks[0]["mtime"]), "backups")
        d = slow.get("disk")
        if d:
            free = d["free"] / d["total"]
            if free < 0.10:
                add("crit", "disk %s only %.0f%% free (%s)" % (d["drive"], free * 100, _gb(d["free"])), "disk")
            elif free < 0.20:
                add("warn", "disk %s %.0f%% free (%s)" % (d["drive"], free * 100, _gb(d["free"])), "disk")
        mem = sysinfo.get("mem") or {}
        if mem and mem["avail"] / mem["total"] < 0.10:
            add("warn", "machine RAM almost full: %s free of %s" % (_gb(mem["avail"]), _gb(mem["total"])), "machine")
        for h, n in self.net.items():
            for l in n.get("listen", []):
                if l["public"] and l["port"] not in self.cfg["public_ports"]:
                    add("warn", "%s listens on %s:%d (all interfaces) - internal node port reachable from the network; firewall it (docs/OPS_SECURITY.md)" % (
                        h, l["addr"], l["port"]), "security")
        sev = {"crit": 0, "warn": 1, "info": 2}
        return sorted(a, key=lambda x: sev[x["sev"]])


def _r(v, nd=2):
    if v is None:
        return None
    try:
        return round(float(v), nd)
    except (TypeError, ValueError):
        return None


def _int(v):
    try:
        return int(v)
    except (TypeError, ValueError):
        return None


def _age(s):
    if s is None:
        return "?"
    s = int(s)
    if s < 120:
        return "%ds" % s
    if s < 7200:
        return "%dm" % (s // 60)
    if s < 172800:
        return "%.1fh" % (s / 3600.0)
    return "%.1fd" % (s / 86400.0)


def _mb(b):
    return "%.0f MB" % (b / 2**20) if b is not None else "?"


def _gb(b):
    return "%.1f GB" % (b / 2**30) if b is not None else "?"


def _avg_points(points, t):
    out = {"t": t, "h": {}, "s": {}}
    hosts = set()
    for p in points:
        hosts.update(p["h"].keys())
    for h in hosts:
        acc = collections.defaultdict(list)
        for p in points:
            for k, v in (p["h"].get(h) or {}).items():
                if v is not None:
                    acc[k].append(v)
        out["h"][h] = {k: round(sum(v) / len(v), 2) for k, v in acc.items()}
    acc = collections.defaultdict(list)
    for p in points:
        for k, v in p["s"].items():
            if v is not None:
                acc[k].append(v)
    out["s"] = {k: round(sum(v) / len(v), 2) for k, v in acc.items()}
    return out


# ====================================================================================== collector
class Collector(threading.Thread):
    def __init__(self, monitors):
        super().__init__(daemon=True, name="collector")
        self.monitors = monitors
        self.sysinfo = {"cpu": None, "mem": osstats.memory_status(), "others": []}
        self.errors = collections.deque(maxlen=50)
        self.t_jvm = self.t_net = self.t_slow = 0
        self.started = now()
        self.cycle_ms = None

    def run(self):
        osstats.system_cpu_percent()
        for m in self.monitors.values():
            self._safe(m.sample_slow)
        while True:
            t0 = now()
            try:
                self.tick()
            except Exception:
                self.errors.append({"ts": now(), "err": traceback.format_exc()[-1500:]})
            self.cycle_ms = (now() - t0) * 1000
            time.sleep(max(0.5, 5.0 - (now() - t0)))

    def _safe(self, fn, *a):
        try:
            fn(*a)
        except Exception:
            self.errors.append({"ts": now(), "err": traceback.format_exc()[-1500:]})

    def tick(self):
        procs = osstats.java_processes()
        self.sysinfo = {"cpu": osstats.system_cpu_percent(), "mem": osstats.memory_status(), "ts": now(),
                        "ncpu": osstats.NCPU}
        claimed = set()
        for m in self.monitors.values():
            self._safe(m.sample, procs, self.sysinfo)
            for ps in m.procs.values():
                claimed.update(p["pid"] for p in ps)
        self.sysinfo["others"] = [{"pid": p["pid"], "ws": p["ws"], "priv": p["priv"], "threads": p["threads"],
                                   "created": p["created"], "xmx": xmx_bytes(p["cmdline"]),
                                   "cmdline": redact(p["cmdline"])[:400]} for p in procs if p["pid"] not in claimed]
        self.sysinfo["java_total_ws"] = sum(p["ws"] for p in procs)
        self.sysinfo["java_total_xmx"] = sum(xmx_bytes(p["cmdline"]) or 0 for p in procs)
        t = now()
        if t - self.t_net > 15:
            self.t_net = t
            try:
                conns = osstats.tcp_connections()
                states = collections.Counter(c["state"] for c in conns)
                self.sysinfo["tcp_states"] = dict(states)
                for m in self.monitors.values():
                    self._safe(m.sample_net, conns)
            except Exception:
                self.errors.append({"ts": now(), "err": traceback.format_exc()[-1500:]})
        if t - self.t_jvm > 30:
            self.t_jvm = t
            threading.Thread(target=lambda: [self._safe(m.sample_jvm) for m in self.monitors.values()], daemon=True).start()
        if t - self.t_slow > 120:
            self.t_slow = t
            threading.Thread(target=lambda: [self._safe(m.sample_slow) for m in self.monitors.values()], daemon=True).start()


# ====================================================================================== actions / jobs
class Jobs:
    def __init__(self):
        self.lock = threading.Lock()
        self.jobs = collections.OrderedDict()
        self.running_stack = {}
        os.makedirs(os.path.join(STATE, "jobs"), exist_ok=True)

    def add(self, env, kind, title, cmd, dry, runner=None, cwd=None, penv=None):
        jid = datetime.datetime.now().strftime("%Y%m%d_%H%M%S_") + secrets.token_hex(3)
        out = os.path.join(STATE, "jobs", jid + ".log")
        job = {"id": jid, "env": env, "kind": kind, "title": title, "cmd": cmd if isinstance(cmd, str) else subprocess.list2cmdline(cmd),
               "dry": dry, "started": now(), "finished": None, "rc": None, "state": "running", "out": out}
        with self.lock:
            self.jobs[jid] = job
            while len(self.jobs) > 200:
                self.jobs.popitem(last=False)
        if dry:
            with open(out, "w", encoding="utf-8") as f:
                f.write("DRY RUN - nothing was executed. The panel would run:\n\n" + job["cmd"] + "\n")
            job.update({"finished": now(), "rc": 0, "state": "dry-run"})
            return job
        threading.Thread(target=self._run, args=(job, cmd, runner, cwd, penv), daemon=True).start()
        return job

    def _run(self, job, cmd, runner, cwd, penv=None):
        try:
            if runner:
                with open(job["out"], "w", encoding="utf-8") as f:
                    rc = runner(f)
            else:
                # output goes to a FILE, never a pipe: java hosts started by stack.ps1 inherit the handle
                with open(job["out"], "wb") as f:
                    f.write(("> " + job["cmd"] + "\n\n").encode())
                    f.flush()
                    p = subprocess.Popen(cmd, stdout=f, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                                         creationflags=NO_WINDOW, cwd=cwd, env=penv, start_new_session=not IS_WIN,
                                         preexec_fn=None if IS_WIN else _child_umask)
                    rc = p.wait(timeout=900)
            job.update({"rc": rc, "state": "ok" if rc == 0 else "failed"})
        except Exception as e:
            try:
                with open(job["out"], "a", encoding="utf-8") as f:
                    f.write("\npanel error: %s\n" % e)
            except OSError:
                pass
            job.update({"rc": -1, "state": "failed"})
        job["finished"] = now()
        audit("job-finished", job["env"], {"id": job["id"], "title": job["title"], "rc": job["rc"]}, False, job["state"])

    def view(self, jid, tail=200):
        j = self.jobs.get(jid)
        if not j:
            return None
        v = dict(j)
        v["output"] = "\n".join(logparse.tail_lines(j["out"], tail))
        v.pop("out", None)
        return v

    def list(self, env=None):
        out = []
        for j in reversed(list(self.jobs.values())):
            if env and j["env"] != env:
                continue
            v = dict(j)
            v.pop("out", None)
            out.append(v)
        return out[:60]

    def busy(self, env):
        for j in self.jobs.values():
            if j["env"] == env and j["kind"] == "stack" and j["state"] == "running":
                return j
        return None


def _child_umask():
    os.umask(0o022)     # the panel itself runs with 077; hosts / backups it starts get the normal mask


_audit_lock = threading.Lock()


def audit(action, env, params, dry, result, client=None):
    rec = {"ts": fmt_ts(now()), "t": now(), "env": env, "action": action, "params": params, "dry_run": dry,
           "result": result, "client": client}
    with _audit_lock:
        with open(os.path.join(STATE, "audit.log"), "a", encoding="utf-8") as f:
            f.write(json.dumps(rec) + "\n")


def read_audit(n=300):
    lines = logparse.tail_lines(os.path.join(STATE, "audit.log"), n)
    out = []
    for l in lines:
        try:
            out.append(json.loads(l))
        except ValueError:
            pass
    return list(reversed(out))


# ====================================================================================== the app
class App:
    def __init__(self, port):
        self.port = port
        os.makedirs(STATE, exist_ok=True)
        os.makedirs(os.path.join(STATE, "diag"), exist_ok=True)
        self.token = self._token()
        self.sessions_file = os.path.join(STATE, "sessions.json")
        self.sessions = {k: v for k, v in read_json(self.sessions_file, {}).items()
                         if isinstance(v, dict) and session_alive(v)}
        self.fails = {}            # ip -> [failure times] inside the window
        self.locks = {}            # ip -> {"until": t, "level": n}
        self.auth_lock = threading.Lock()
        self.pw_file = os.path.join(STATE, "admin_password.json")
        self.scrypt_sem = threading.BoundedSemaphore(2)    # a login flood cannot pile up 32 MB scrypt calls
        self.monitors = {n: EnvMonitor(n, c) for n, c in ENVS.items()}
        self.collector = Collector(self.monitors)
        self.jobs = Jobs()
        self.settings_file = os.path.join(STATE, "settings.json")
        self.settings = read_json(self.settings_file, {"live_dry_run": True})
        self.holdings_lock = threading.Lock()
        self.started = now()

    def _token(self):
        p = os.path.join(STATE, "admin_token.txt")
        if os.path.isfile(p):
            with open(p, "r", encoding="utf-8") as f:
                t = f.read().strip()
            if len(t) >= 16:
                return t
        t = secrets.token_urlsafe(24)
        with open(p, "w", encoding="utf-8") as f:
            f.write(t + "\n")
        return t

    def save_sessions(self):
        try:
            write_json(self.sessions_file, self.sessions)
        except OSError:
            pass

    def save_settings(self):
        write_json(self.settings_file, self.settings)

    def dry(self, env):
        return env == "live" and bool(self.settings.get("live_dry_run", True))

    def mon(self, env):
        m = self.monitors.get(env)
        if not m:
            raise ApiError(400, "unknown environment")
        return m

    # ---------------------------------------------------------------- read endpoints
    def overview(self, env):
        m = self.mon(env)
        si = self.collector.sysinfo
        with m.lock:
            rows = m.host_rows()
            alerts = m.alerts(si)
            sf = m.status_file()
            fe = m.trackers["frontend"].latest.get("frontend")
            gld = m.trackers["gld"].latest
            slow = m.slow
        bks = slow.get("backups") or []
        return {
            "env": env, "label": m.cfg["label"], "now": now(), "hosts": rows, "alerts": alerts,
            "players": {"status": sf, "frontend_report": fe, "sessions": list(m.trackers["frontend"].sessions.values())},
            "build": {"git": slow.get("git"), "classes": slow.get("classes"),
                      "last_deploy": (slow.get("deploys") or [None])[0]},
            "backups": {"count": len(bks), "newest": bks[0] if bks else None, "bytes": sum(b["bytes"] for b in bks)},
            "disk": slow.get("disk"), "sizes": slow.get("sizes"),
            "save": {"last": gld.get("save_done"), "persistence": gld.get("persistence"), "startup": gld.get("startup"),
                     "gl_persistence": m.trackers["gl"].latest.get("persistence")},
            "machine": {"cpu": si.get("cpu"), "mem": si.get("mem"), "ncpu": osstats.NCPU,
                        "java_total_ws": si.get("java_total_ws"), "java_total_xmx": si.get("java_total_xmx"),
                        "tcp_states": si.get("tcp_states")},
            "dry_run": self.dry(env), "readonly_files": m.cfg["readonly_files"],
            "panel": {"started": self.started, "cycle_ms": self.collector.cycle_ms,
                      "errors": list(self.collector.errors)[-5:]},
        }

    def perf(self, env):
        m = self.mon(env)
        with m.lock:
            rows = []
            for h in HOST_ORDER:
                st = dict(m.stats.get(h) or {"up": False})
                st["name"] = h
                st["label"] = HOST_LABEL[h]
                tr = m.trackers[h]
                st["alive"] = tr.latest.get("alive")
                st["tick"] = tr.latest.get("tick")
                st["services"] = tr.latest.get("services")
                rows.append(st)
            return {"env": env, "hosts": rows, "stack": m.stack_metrics(), "machine": self.collector.sysinfo,
                    "dbgate": m.trackers["dbgate"].latest.get("dbgate"),
                    "clanweb": m.trackers["clanweb"].latest.get("clanweb"),
                    "frontend": m.trackers["frontend"].latest.get("frontend")}

    def history(self, env, rng):
        m = self.mon(env)
        with m.lock:
            pts = list(m.hist5) if rng == "1h" else list(m.hist1m)
        if rng == "1h":
            pts = [p for p in pts if p["t"] >= now() - 3600]
        elif rng == "6h":
            pts = [p for p in list(m.hist1m) if p["t"] >= now() - 6 * 3600]
        maxn = 400
        if len(pts) > maxn:
            step = len(pts) / float(maxn)
            buckets = []
            i = 0.0
            while int(i) < len(pts):
                chunk = pts[int(i):int(i + step) or int(i) + 1]
                buckets.append(_avg_points(chunk, chunk[len(chunk) // 2]["t"]))
                i += step
            pts = buckets
        t = [p["t"] for p in pts]
        hosts = {}
        keys = set()
        for p in pts:
            for h, d in p["h"].items():
                keys.update(d.keys())
        for h in HOST_ORDER:
            hosts[h] = {k: [((p["h"].get(h) or {}).get(k)) for p in pts] for k in keys}
        skeys = set()
        for p in pts:
            skeys.update(p["s"].keys())
        stack = {k: [p["s"].get(k) for p in pts] for k in skeys}
        return {"t": t, "hosts": hosts, "stack": stack, "range": rng}

    def jvm(self, env):
        m = self.mon(env)
        si = self.collector.sysinfo
        with m.lock:
            rows = []
            for h in HOST_ORDER:
                j = dict(m.jvm.get(h) or {})
                st = m.stats.get(h) or {}
                j.pop("raw", None)
                j["name"] = h
                j["label"] = HOST_LABEL[h]
                j["up"] = st.get("up")
                j["xmx_flag"] = st.get("xmx")
                j["uptime"] = st.get("uptime")
                fl = m.jvm_flags.get(j.get("pid")) or {}
                j["flags"] = fl.get("flags")
                j["recommendations"] = self._jvm_recs(h, st, j, fl.get("flags") or {}, si)
                rows.append(j)
        return {"env": env, "hosts": rows, "machine": {"mem": si.get("mem"), "java_total_xmx": si.get("java_total_xmx"),
                                                        "java_total_ws": si.get("java_total_ws")},
                "others": si.get("others")}

    def _jvm_recs(self, h, st, j, flags, si):
        recs = []
        if not st.get("up"):
            return recs
        if not st.get("xmx"):
            mh = j.get("max_heap")
            recs.append("No -Xmx: the JVM default max heap is 1/4 of RAM (%s). Add e.g. -Xmx512m to its args in stack.ps1 so a leak cannot eat the machine." % (_gb(mh) if mh else "?"))
        if not flags.get("HeapDumpOnOutOfMemoryError"):
            recs.append("-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<game>\\data\\dumps : a heap dump if it ever runs out of memory (no cost until then).")
        if not flags.get("PrintGCDetails") and not flags.get("PrintGC"):
            recs.append("GC log: -Xloggc:<game>\\data\\gc_%s.log -XX:+PrintGCDetails -XX:+PrintGCDateStamps -XX:+UseGCLogFileRotation -XX:NumberOfGCLogFiles=5 -XX:GCLogFileSize=20M (pause history for lag hunts)." % h)
        if "NativeMemoryTracking" not in flags:
            recs.append("-XX:NativeMemoryTracking=summary lets the panel run `jcmd VM.native_memory summary` (off-heap / thread stacks), ~2% overhead.")
        if j.get("gc") == "UseParallelGC" and h in ("gl", "ai"):
            recs.append("Parallel GC (JDK 8 default) pauses the whole tick for a full GC of a %s heap; -XX:+UseG1GC -XX:MaxGCPauseMillis=50 keeps pauses short for a 25 Hz game loop." % (_gb(st.get("xmx")) if st.get("xmx") else "large"))
        return recs

    def logs_list(self, env):
        m = self.mon(env)
        cfg = m.cfg
        files = []
        for h in HOST_ORDER:
            base = os.path.splitext(cfg["hosts"][h]["log"])[0]
            cands = [cfg["hosts"][h]["log"], base + "_prev.log"] + [os.path.basename(p) for p in cfg["console"](os.path.join(cfg["logdir"], base))]
            cands.append(base + "_console.log")
            for c in cands:
                p = os.path.join(cfg["logdir"], c)
                if os.path.isfile(p):
                    st = os.stat(p)
                    files.append({"id": "cur:" + c, "host": h, "name": c, "bytes": st.st_size, "mtime": st.st_mtime})
        runs = []
        for r in (m.slow.get("runs") or [])[:12]:
            d = os.path.join(cfg["archive"], r["name"])
            items = []
            try:
                for e in os.scandir(d):
                    if e.is_file():
                        items.append({"id": "run:%s/%s" % (r["name"], e.name), "name": e.name, "bytes": e.stat().st_size})
            except OSError:
                pass
            runs.append({"run": r["name"], "files": sorted(items, key=lambda x: x["name"])})
        return {"files": files, "runs": runs}

    def resolve_log(self, env, fid):
        m = self.mon(env)
        cfg = m.cfg
        if fid.startswith("cur:"):
            name = fid[4:]
            if not re.fullmatch(r"[\w.\-]+", name):
                raise ApiError(400, "bad file")
            ok = any(f["id"] == fid for f in self.logs_list(env)["files"])
            if not ok:
                raise ApiError(404, "not a known log of this environment")
            return os.path.join(cfg["logdir"], name)
        if fid.startswith("run:") and cfg.get("archive"):
            rest = fid[4:]
            mm = re.fullmatch(r"(\d{8}_\d{4})/([\w.\-]+)", rest)
            if not mm:
                raise ApiError(400, "bad file")
            p = os.path.join(cfg["archive"], mm.group(1), mm.group(2))
            if not os.path.isfile(p):
                raise ApiError(404, "no such file")
            return p
        raise ApiError(400, "bad file id")

    def logs_tail(self, env, fid, n, level, q):
        p = self.resolve_log(env, fid)
        n = max(10, min(int(n or 400), 5000))
        if q or level:
            lv = set(level) if level else None
            res = logparse.search_file(p, q or "", regex=False, max_results=n * 4, level=lv)
            lines = [{"n": i, "text": s, "lv": logparse.line_level(s)} for i, s in res][-n:]
            return {"file": fid, "lines": lines, "filtered": True}
        lines = logparse.tail_lines(p, n)
        return {"file": fid, "lines": [{"text": s, "lv": logparse.line_level(s)} for s in lines], "filtered": False,
                "bytes": os.path.getsize(p)}

    def logs_search(self, env, fid, q, regex, level, maxn):
        if not q and not level:
            raise ApiError(400, "empty search")
        if regex:
            try:
                re.compile(q)
            except re.error as e:
                raise ApiError(400, "bad regex: %s" % e)
        ids = [fid] if fid and fid != "all" else [f["id"] for f in self.logs_list(env)["files"] if not f["name"].endswith("_console.log")]
        out = []
        for i in ids:
            p = self.resolve_log(env, i)
            for n, s in logparse.search_file(p, q or "", regex=regex, max_results=maxn, level=set(level) if level else None):
                out.append({"file": i, "n": n, "text": s, "lv": logparse.line_level(s)})
            if len(out) >= maxn:
                break
        return {"results": out[:maxn], "truncated": len(out) >= maxn}

    def logs_stats(self, env):
        m = self.mon(env)
        with m.lock:
            hourly = {}
            top = []
            exc = []
            for h in HOST_ORDER:
                trs = [m.trackers[h]] + m.err_trackers[h]
                hh = collections.defaultdict(lambda: [0, 0, 0])
                for tr in trs:
                    for k, v in tr.hourly.items():
                        for i in range(3):
                            hh[k][i] += v[i]
                    for t in tr.top_messages(40):
                        t["host"] = h
                        t["file"] = os.path.basename(tr.path)
                        top.append(t)
                    for e in tr.exceptions:
                        exc.append({"host": h, "file": os.path.basename(tr.path), "ts": e["ts"], "msg": e["msg"],
                                    "trace": e["trace"][:40], "level": e["level"]})
                hourly[h] = sorted([[k] + v for k, v in hh.items()])[-48:]
                tot = trs[0].totals
            top.sort(key=lambda x: -x["count"])
            exc.sort(key=lambda x: -x["ts"])
            totals = {h: {"E": sum(t.totals["E"] for t in [m.trackers[h]] + m.err_trackers[h]),
                          "W": sum(t.totals["W"] for t in [m.trackers[h]] + m.err_trackers[h]),
                          "lines": sum(sum(t.totals.values()) for t in [m.trackers[h]] + m.err_trackers[h]),
                          "resets": m.trackers[h].reset_count} for h in HOST_ORDER}
        return {"hourly": hourly, "top": top[:60], "exceptions": exc[:40], "totals": totals}

    def players(self, env):
        m = self.mon(env)
        cfg = m.cfg
        chars = {}
        cols, rows = read_tsv(os.path.join(cfg["dbgate"], "sql", "login_characters.tsv"))
        characters = [dict(zip(cols, r)) for r in rows]
        for c in characters:
            chars[_int(c.get("CharacterID"))] = (c.get("FirstName", "") + " " + c.get("LastName", "")).strip()
        props = parse_properties(cfg["accounts"])
        accts = collections.OrderedDict()
        for k, v in props.items():
            mm = re.match(r"account\.(.+)\.(\w+)$", k)
            if not mm:
                continue
            name, field = mm.group(1), mm.group(2)
            if SECRET_FIELD_RE.search(field):
                accts.setdefault(name, {"name": name})["has_" + ("password" if "pass" in field.lower() else field)] = True
                continue
            accts.setdefault(name, {"name": name})[field] = v
        for a in accts.values():
            ids = [x for x in re.split(r"[,; ]+", a.get("characters", "")) if x]
            a["character_names"] = [chars.get(_int(x), "?") for x in ids]
        with m.lock:
            fe = m.trackers["frontend"]
            sessions = [dict(s, character_name=chars.get(s.get("character"))) for s in fe.sessions.values()]
            history = [dict(s, character_name=chars.get(s.get("character"))) for s in list(fe.session_history)[-50:]]
            auth = list(fe.auth)[-50:]
            ai = m.trackers["ai"].latest.get("services")
            gl = m.trackers["gl"].latest.get("services")
            ai_alive = m.trackers["ai"].latest.get("alive")
            spq = m.trackers["ai"].latest.get("spawnpoint_queries")
            clients = m.net_all.get("clients")
        clans_c, clans_r = read_tsv(os.path.join(cfg["dbgate"], "sql", "clan_info.tsv"))
        clans = [{k: v for k, v in zip(clans_c, r) if k in ("ClanName", "ClanMotto", "ClanGUID", "AcceptMembers", "ScheduledForRemoval")} | {"created": r[-1] if r else None} for r in clans_r]
        pi_c, pi_r = read_tsv(os.path.join(cfg["dbgate"], "sql", "player_info.tsv"))
        pinfo = [dict(zip(pi_c, r)) for r in pi_r]
        for p in pinfo:
            p["name"] = chars.get(_int(p.get("CharacterID")))
        return {"status": m.status_file(), "sessions": sessions, "history": list(reversed(history)), "auth": list(reversed(auth)),
                "client_sockets": clients, "accounts": list(accts.values()), "characters": characters, "clans": clans,
                "player_info": pinfo, "ai": ai, "gl_services": gl, "ai_alive": ai_alive, "spawnpoint_queries": spq,
                "holdings": self.holdings_view(env)}

    def holdings_view(self, env):
        h = self.mon(env).holdings
        if not h:
            return None
        return {k: v for k, v in h.items() if k != "raw"} | {"raw_head": h.get("raw", "")[:3000]}

    def database(self, env):
        m = self.mon(env)
        cfg = m.cfg
        files = []
        for sub in ("sql", "storage", ""):
            d = os.path.join(cfg["dbgate"], sub) if sub else cfg["dbgate"]
            try:
                for e in os.scandir(d):
                    if e.is_file():
                        st = e.stat()
                        rows = None
                        if e.name.endswith(".tsv") and st.st_size < 20 * 2**20:
                            with open(e.path, "rb") as f:
                                rows = sum(1 for l in f if l.strip() and not l.startswith(b"#"))
                        files.append({"name": (sub + "/" if sub else "") + e.name, "bytes": st.st_size, "mtime": st.st_mtime, "rows": rows})
            except OSError:
                pass
        with m.lock:
            tr = m.trackers["dbgate"]
            db = tr.latest.get("dbgate")
            sql = [{"db": k[0], "stmt": k[1], "count": v} for k, v in tr.sql.most_common(30)]
            ops = [{"op": k[0], "category": k[1], "cls": k[2], "count": v} for k, v in tr.ops.most_common(40)]
            slow = m.slow
        events = logparse.tail_lines(os.path.join(cfg["dbgate"], "events.log"), 40)
        return {"report": db, "files": sorted(files, key=lambda f: f["name"]), "sql": sql, "ops": ops,
                "events": list(reversed(events)), "backups": slow.get("backups") or [], "deploys": (slow.get("deploys") or [])[:30],
                "sizes": slow.get("sizes"), "backup_dir": cfg["backups"]}

    def network(self, env):
        m = self.mon(env)
        with m.lock:
            rows = []
            for h in HOST_ORDER:
                n = m.net.get(h) or {}
                rows.append({"name": h, "label": HOST_LABEL[h], "up": (m.stats.get(h) or {}).get("up"),
                             "expected": m.cfg["hosts"][h]["ports"], **n})
            fe = m.trackers["frontend"].latest.get("frontend")
            return {"hosts": rows, "frontend": fe, "clients": m.net_all.get("clients"),
                    "tcp_states": self.collector.sysinfo.get("tcp_states"),
                    "client_port": m.cfg["client_port"], "http_port": m.cfg["http_port"]}

    # ---------------------------------------------------------------- actions
    def describe_stack(self, env, action, only):
        m = self.mon(env)
        names = only or list(HOST_ORDER)
        for n in names:
            if n not in m.cfg["hosts"]:
                raise ApiError(400, "unknown host %s" % n)
        sel = set()
        for n in names:
            sel.add(n)
            sel.update(RESTART_GROUP.get(n, []))
        affected = [h for h in HOST_ORDER if h in sel]
        sf = m.status_file()
        players = sf.get("online") if sf.get("fresh") else None
        if players is None:
            fe = m.trackers["frontend"].latest.get("frontend")
            players = fe["clients"] if fe else 0
        effect = []
        if action in ("stop", "restart"):
            up = [h for h in affected if (m.stats.get(h) or {}).get("up")]
            effect.append("%s: %s" % ("Stops" if action == "stop" else "Stops then starts again", ", ".join(affected)))
            if "frontend" in affected and players:
                effect.append("%d player(s) online will be DISCONNECTED (the Frontend goes down)." % players)
            elif set(affected) & set(GROUP) and players:
                effect.append("%d player(s) online lose the world (GameLogic group goes down); they must log in again." % players)
            elif players == 0:
                effect.append("No players are online.")
            if action == "stop":
                effect.append("Hosts stay DOWN until you start them again.")
            if set(affected) & {"gl", "gld", "stats"} and action == "restart":
                effect.append("Restart order is the script's: stats 102 -> GL 300 -> gld 101 -> AI -> webgate, 4 s apart; the AI node needs a few minutes to load its navmeshes.")
            if not up:
                effect.append("(none of these is running right now)")
        else:
            down = [h for h in affected if not (m.stats.get(h) or {}).get("up")]
            effect.append("Starts the hosts that are not running: %s" % (", ".join(down) or "none (all up - nothing happens)"))
            if m.name == "live":
                effect.append("stack.ps1 rotates the previous logs of the started hosts into data\\logs\\<run>.")
        script = m.cfg["script"]
        if not IS_WIN:
            cmd = ["/bin/bash", script, action] + list(only)
            return {"affected": affected, "players": players, "effect": effect, "cmd": cmd, "cmdline": " ".join(cmd)}
        cmdtxt = "& '%s' %s%s" % (script, action, (" -Only " + ",".join(only)) if only else "")
        cmd = [POWERSHELL, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
               "-Command", cmdtxt]
        return {"affected": affected, "players": players, "effect": effect, "cmd": cmd, "cmdline": subprocess.list2cmdline(cmd)}

    def action(self, env, name, params, preview, client):
        m = self.mon(env)
        params = params or {}
        dry = self.dry(env)
        if name in ("start", "stop", "restart"):
            only = params.get("only") or []
            if isinstance(only, str):
                only = [only]
            d = self.describe_stack(env, name, only)
            title = "%s %s%s" % (env, name, (" -Only " + ",".join(only)) if only else " (whole stack)")
            if preview:
                return {"title": title, "effect": d["effect"], "cmdline": d["cmdline"], "dry_run": dry,
                        "danger": name != "start"}
            if self.jobs.busy(env):
                raise ApiError(409, "a stack job is still running for %s" % env)
            job = self.jobs.add(env, "stack", title, d["cmd"], dry, cwd=os.path.dirname(m.cfg["script"]), penv=stack_env())
            audit(name, env, {"only": only, "affected": d["affected"], "players": d["players"]}, dry, job["state"], client)
            return {"job": job["id"], "dry_run": dry}
        if name == "backup":
            penv = None
            if env == "live" and not IS_WIN:
                cmd = ["/bin/bash", m.cfg["backup_script"]]
                eff = ["Packs Source/server_host/dbgate + accounts + news/listing into Source/server_host/backups/<time>.tar.gz (keeps the newest 20).",
                       "Safe while the stack runs; no host is touched."]
                runner = None
                penv = stack_env()
            elif env == "live":
                cmd = [POWERSHELL, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
                       "-File", LIVE_SH + r"\tools\backup_db.ps1"]
                eff = ["Zips 32bit\\Server\\dfhost\\dbgate + accounts into 32bit\\Server\\dfhost\\backups\\<time>.zip (keeps the newest 20).",
                       "Safe while the stack runs; no host is touched."]
                runner = None
            else:
                cmd = "panel-native zip of %s + %s -> %s" % (m.cfg["dbgate"], m.cfg["accounts"], m.cfg["backups"])
                eff = ["Zips the map lab dbgate folder and accounts file into the panel's own state\\maplab_backups (reads the map lab folder only)."]
                runner = lambda f: self._maplab_backup(f)
                dry = False
            if preview:
                return {"title": "Backup now (%s)" % env, "effect": eff, "cmdline": cmd if isinstance(cmd, str) else subprocess.list2cmdline(cmd),
                        "dry_run": dry, "danger": False}
            job = self.jobs.add(env, "backup", "backup " + env, cmd, dry, runner=runner, penv=penv)
            audit("backup", env, {}, dry, job["state"], client)
            return {"job": job["id"], "dry_run": dry}
        if name == "holdings":
            # the live classes carry HoldingTool (the map lab copy does not); dump only reads a temp copy of objects.dat
            cmd = [JAVA, "-cp", ENVS["live"]["cp"], "dfhost.holdings.HoldingTool", "dump", m.cfg["dbgate"]]
            if not IS_WIN:   # Linux: pass the data / config paths explicitly, as stack.sh does
                r = ENVS["live"]["root"]
                cmd[1:1] = ["-Ddfhost.dataRoot=%s/data/dev/dfdata" % r, "-Ddfhost.basePath=%s/data/dev" % r,
                            "-Ddfhost.configDir=%s/Build/All/Bin" % r, "-Ddfhost.proxy.catalogDir=%s/Source/catalog" % r,
                            "-Djava.awt.headless=true", "-Dfile.encoding=Cp1252"]
            eff = ["Runs HoldingTool dump: it copies storage\\objects.dat to a temp file and lists every city/hamlet (owner, built elements). Read-only."]
            if preview:
                return {"title": "Holdings dump (%s)" % env, "effect": eff, "cmdline": subprocess.list2cmdline(cmd), "dry_run": False, "danger": False}
            job = self.jobs.add(env, "holdings", "holdings dump " + env, cmd, False, runner=lambda f: self._holdings(env, cmd, f))
            audit("holdings-dump", env, {}, False, job["state"], client)
            return {"job": job["id"], "dry_run": False}
        if name == "diag":
            if preview:
                return {"title": "Diagnostics bundle (%s)" % env, "effect": ["Zips the last 5 MB of every host log + console errors, the status file, and the panel's snapshots (overview, performance, JVM, network, processes). Read-only."],
                        "cmdline": "panel-native", "dry_run": False, "danger": False}
            job = self.jobs.add(env, "diag", "diagnostics bundle " + env, "panel-native zip", False, runner=lambda f: self._diag(env, f))
            audit("diag-bundle", env, {}, False, job["state"], client)
            return {"job": job["id"], "dry_run": False}
        if name == "open_folder":
            key = params.get("folder")
            paths = {"logs": m.cfg["logdir"], "archive": m.cfg.get("archive"), "backups": m.cfg["backups"], "dbgate": m.cfg["dbgate"],
                     "panel": STATE}
            p = paths.get(key)
            if not IS_WIN:
                raise ApiError(400, "opening a folder only works on the Windows server (here: ssh in; the folder is %s)" % p)
            if not p or not os.path.isdir(p):
                raise ApiError(400, "unknown folder")
            if preview:
                return {"title": "Open folder", "effect": ["Opens %s in Explorer." % p], "cmdline": "explorer " + p, "dry_run": False, "danger": False}
            os.startfile(p)
            audit("open-folder", env, {"folder": p}, False, "ok", client)
            return {"ok": True}
        if name == "jcmd":
            host = params.get("host")
            cmdname = params.get("command")
            allowed = {"Thread.print": "thread dump (pauses the JVM at a safepoint for a few ms)", "VM.flags": "JVM flags",
                       "VM.uptime": "uptime", "VM.version": "version", "VM.command_line": "command line (passwords redacted)",
                       "GC.class_stats": None}
            if cmdname not in allowed or not allowed[cmdname]:
                raise ApiError(400, "command not allowed")
            ps = m.procs.get(host) or []
            if not ps:
                raise ApiError(400, "host not running")
            pid = ps[0]["pid"]
            cmd = [JCMD, str(pid), cmdname]
            if preview:
                return {"title": "jcmd %s on %s" % (cmdname, host), "effect": ["Runs " + allowed[cmdname] + "; read-only."],
                        "cmdline": subprocess.list2cmdline(cmd), "dry_run": False, "danger": False}
            rc, out = run_quiet(cmd, timeout=60)
            out = redact(out)
            fn = "jcmd_%s_%s_%s_%s.txt" % (env, host, cmdname.replace(".", "_"), datetime.datetime.now().strftime("%Y%m%d_%H%M%S"))
            with open(os.path.join(STATE, "diag", fn), "w", encoding="utf-8") as f:
                f.write(out)
            audit("jcmd", env, {"host": host, "command": cmdname, "pid": pid}, False, "rc=%s" % rc, client)
            summary = None
            if cmdname == "Thread.print":
                states = collections.Counter(re.findall(r"java\.lang\.Thread\.State: (\w+)", out))
                summary = {"threads": len(re.findall(r'^"', out, re.M)), "states": dict(states),
                           "deadlock": "Found one Java-level deadlock" in out}
            return {"rc": rc, "output": out[:400000], "file": fn, "summary": summary}
        if name == "motd":
            if env != "live" or not m.cfg.get("news"):
                raise ApiError(400, "the launcher message of the day exists only for the live stack (map lab files are read-only here)")
            text = str(params.get("motd", ""))[:300]
            eff = ["Sets the launcher's message of the day (news.json 'motd'); the clan web host re-reads the file on change.",
                   "Shown in the launcher (GET /api/status). It does NOT reach players already in the game (no in-game broadcast path yet - see Staged).",
                   "New text: " + text]
            if preview:
                return {"title": "Launcher message of the day", "effect": eff, "cmdline": "edit " + m.cfg["news"], "dry_run": dry, "danger": False}
            if dry:
                audit("motd", env, {"motd": text}, True, "dry-run", client)
                job = self.jobs.add(env, "motd", "set launcher motd", "write motd=%r into %s" % (text, m.cfg["news"]), True)
                return {"job": job["id"], "dry_run": True}
            self._set_motd(m.cfg["news"], text)
            audit("motd", env, {"motd": text}, False, "ok", client)
            return {"ok": True}
        if name == "settings":
            v = bool(params.get("live_dry_run"))
            if preview:
                return {"title": "Live controls", "effect": ["Live stack controls will %s." % ("only show the command (dry run)" if v else "REALLY run (stop/restart the live hosts players use)")],
                        "cmdline": "", "dry_run": False, "danger": not v}
            self.settings["live_dry_run"] = v
            self.save_settings()
            audit("settings", env, {"live_dry_run": v}, False, "ok", client)
            return {"ok": True, "live_dry_run": v}
        if name in ("broadcast", "kick", "save_all"):
            raise ApiError(501, "needs a server-side admin path that does not exist yet - see the Staged page")
        raise ApiError(400, "unknown action")

    def _set_motd(self, path, text):
        os.makedirs(os.path.join(STATE, "news_backups"), exist_ok=True)
        data = read_json(path, None)
        if data is None:
            raise ApiError(500, "news.json is not valid JSON - not touched")
        shutil.copy2(path, os.path.join(STATE, "news_backups", "news_%s.json" % datetime.datetime.now().strftime("%Y%m%d_%H%M%S")))
        if isinstance(data, list):
            data = {"motd": text, "items": data}
        else:
            data["motd"] = text
        tmp = path + ".panel.tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, ensure_ascii=False)
            f.write("\n")
        os.replace(tmp, path)

    def _maplab_backup(self, f):
        cfg = ENVS["maplab"]
        os.makedirs(cfg["backups"], exist_ok=True)
        stamp = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
        out = os.path.join(cfg["backups"], stamp + ".zip")
        n = 0
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
            for dp, dn, fn in os.walk(cfg["dbgate"]):
                for name in fn:
                    p = os.path.join(dp, name)
                    try:
                        with open(p, "rb") as src:     # copy the bytes first: the gate may rewrite a file meanwhile
                            data = src.read()
                    except OSError as e:
                        f.write("skip %s: %s\n" % (p, e))
                        continue
                    z.writestr("dbgate/" + os.path.relpath(p, cfg["dbgate"]).replace("\\", "/"), data)
                    n += 1
            if os.path.isfile(cfg["accounts"]):
                with open(cfg["accounts"], "rb") as src:
                    z.writestr("accounts/accounts.properties", src.read())
                n += 1
        f.write("backup %s (%d files, %d bytes)\n" % (out, n, os.path.getsize(out)))
        old = sorted([x for x in os.listdir(cfg["backups"]) if x.endswith(".zip")], reverse=True)[20:]
        for o in old:
            os.remove(os.path.join(cfg["backups"], o))
            f.write("pruned %s\n" % o)
        self.monitors["maplab"].sample_slow()
        return 0

    def _holdings(self, env, cmd, f):
        with self.holdings_lock:
            rc, out = run_quiet(cmd, timeout=180, cwd=ENVS["live"]["root"])
        f.write(out)
        rx = re.compile(r"^(.+?)\s+key \((\d+),(\d+),(\d+)\) city \[([^\]]+)\] type (\d+) power (-?\d+) owner (\S+) '([^']*)' elements (\d+) built (-?\d+)")
        rows = []
        for line in out.splitlines():
            mm = rx.match(line)
            if mm:
                rows.append({"name": mm.group(1).strip(), "key": "%s,%s,%s" % mm.group(2, 3, 4), "guid": mm.group(5),
                             "type": "city" if mm.group(6) == "1" else ("hamlet" if mm.group(6) == "2" else mm.group(6)),
                             "power": int(mm.group(7)), "owner_guid": None if mm.group(8) == "null" else mm.group(8),
                             "owner": None if mm.group(9) == "null" else mm.group(9), "elements": int(mm.group(10)),
                             "built": int(mm.group(11))})
        self.monitors[env].holdings = {"ts": now(), "rc": rc, "rows": rows, "raw": out[:20000],
                                       "owned": sum(1 for r in rows if r["owner"]), "count": len(rows)}
        try:
            write_json(os.path.join(STATE, "holdings_%s.json" % env), self.monitors[env].holdings)
        except OSError:
            pass
        return rc

    def _diag(self, env, f):
        m = self.mon(env)
        stamp = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
        name = "diag_%s_%s.zip" % (env, stamp)
        out = os.path.join(STATE, "diag", name)
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
            for fl in self.logs_list(env)["files"]:
                if fl["name"].endswith("_console.log"):
                    continue
                p = self.resolve_log(env, fl["id"])
                try:
                    with open(p, "rb") as src:
                        size = os.path.getsize(p)
                        if size > 5 * 2**20:
                            src.seek(size - 5 * 2**20)
                        z.writestr("logs/" + fl["name"], redact(src.read().decode("utf-8", "replace")))
                    f.write("log %s\n" % fl["name"])
                except OSError as e:
                    f.write("skip %s: %s\n" % (fl["name"], e))
            if os.path.isfile(m.cfg["status_file"]):
                z.write(m.cfg["status_file"], "status/" + os.path.basename(m.cfg["status_file"]))
            for key, fn in (("overview", self.overview), ("perf", self.perf), ("jvm", self.jvm), ("network", self.network),
                            ("database", self.database), ("logstats", self.logs_stats)):
                try:
                    z.writestr("panel/%s.json" % key, json.dumps(fn(env), indent=1, default=str))
                except Exception as e:
                    z.writestr("panel/%s.error.txt" % key, str(e))
            z.writestr("panel/history_1h.json", json.dumps(self.history(env, "1h")))
            z.writestr("panel/processes.json", json.dumps({h: [{k: (redact(v) if k == "cmdline" else v) for k, v in p.items()} for p in ps]
                                                           for h, ps in m.procs.items()}, indent=1, default=str))
            z.writestr("panel/other_java.json", json.dumps(self.collector.sysinfo.get("others"), indent=1, default=str))
            z.writestr("panel/audit_tail.json", json.dumps(read_audit(100), indent=1))
        f.write("bundle %s (%d bytes)\nDOWNLOAD:%s\n" % (out, os.path.getsize(out), name))
        old = sorted([x for x in os.listdir(os.path.join(STATE, "diag")) if x.startswith("diag_")], reverse=True)[10:]
        for o in old:
            os.remove(os.path.join(STATE, "diag", o))
        return 0


class ApiError(Exception):
    def __init__(self, code, msg):
        super().__init__(msg)
        self.code = code
        self.msg = msg


# ====================================================================================== HTTP
STATIC_FILES = {"/": ("index.html", "text/html; charset=utf-8"), "/app.js": ("app.js", "text/javascript; charset=utf-8"),
                "/app.css": ("app.css", "text/css; charset=utf-8"), "/favicon.svg": ("favicon.svg", "image/svg+xml")}
SESSION_TTL = 7 * 86400

# Set by main(). Local mode (the default, Windows home panel): 127.0.0.1 only, plain HTTP, 7-day sessions.
# Public mode (--public, the VPS): HTTPS only, extra allowed Host names, 12 h sessions with 1 h idle, per-IP lockout.
CONF = {"public": False, "tls": False, "port": 21090, "hosts": set(), "origins": set(),
        "session_abs": SESSION_TTL, "session_idle": SESSION_TTL,
        "fail_window": 300, "fail_max": 10, "lock_base": 300}


def session_alive(s):
    t = now()
    return t - s.get("last", 0) < CONF["session_idle"] and t - s.get("created", 0) < CONF["session_abs"]


def auth_log(line):
    """One line per failed / refused login, for fail2ban (state/auth.log). Never contains what was typed."""
    try:
        with _audit_lock, open(os.path.join(STATE, "auth.log"), "a", encoding="utf-8") as f:
            f.write("%s %s\n" % (fmt_ts(now()), line))
    except OSError:
        pass


class Handler(http.server.BaseHTTPRequestHandler):
    server_version = "dfadmin/" + VERSION
    sys_version = ""
    app = None   # set in main
    timeout = 30  # a slow or idle client cannot hold a thread
    MAX_BODY = 65536

    def log_message(self, fmt, *args):
        pass

    # ------------------------------------------------------------ helpers
    def _host_ok(self):
        return (self.headers.get("Host") or "").lower() in CONF["hosts"]

    def _send(self, code, body, ctype="application/json; charset=utf-8", extra=None):
        if isinstance(body, (dict, list)):
            body = json.dumps(body, default=str, separators=(",", ":")).encode()
        elif isinstance(body, str):
            body = body.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Cross-Origin-Opener-Policy", "same-origin")
        self.send_header("Cross-Origin-Resource-Policy", "same-origin")
        self.send_header("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
        if CONF["tls"]:
            self.send_header("Strict-Transport-Security", "max-age=31536000")
        self.send_header("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                         "img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _cookie(self, sid, max_age):
        return "dfadmin=%s; HttpOnly; SameSite=Strict; Path=/; Max-Age=%d%s" % (sid, max_age, "; Secure" if CONF["tls"] else "")

    def _session(self):
        c = self.headers.get("Cookie") or ""
        m = re.search(r"(?:^|;\s*)dfadmin=([\w-]+)", c)
        if not m:
            return None
        s = self.app.sessions.get(m.group(1))
        if not s:
            return None
        if not session_alive(s):
            self.app.sessions.pop(m.group(1), None)
            return None
        s["last"] = now()
        return s

    def _ip(self):
        ip = self.client_address[0]
        return ip[7:] if ip.startswith("::ffff:") else ip

    def _client(self):
        return "%s:%s" % (self._ip(), self.client_address[1])

    # ------------------------------------------------------------ GET
    def do_GET(self):
        if not self._host_ok():
            return self._send(421, {"error": "bad host header"})
        u = urllib.parse.urlsplit(self.path)
        q = {k: v[-1] for k, v in urllib.parse.parse_qs(u.query).items()}
        if u.path in STATIC_FILES:
            fn, ct = STATIC_FILES[u.path]
            try:
                with open(os.path.join(STATIC, fn), "rb") as f:
                    return self._send(200, f.read(), ct)
            except OSError:
                return self._send(404, {"error": "missing"})
        if not u.path.startswith("/api/"):
            return self._send(404, {"error": "not found"})
        if u.path == "/api/session":
            s = self._session()
            if not s:
                return self._send(401, {"error": "login"})
            return self._send(200, {"ok": True, "csrf": s["csrf"], "envs": {k: v["label"] for k, v in ENVS.items()},
                                    "live_dry_run": self.app.settings.get("live_dry_run", True), "version": VERSION,
                                    "platform": "windows" if IS_WIN else "linux"})
        s = self._session()
        if not s:
            return self._send(401, {"error": "login"})
        try:
            env = q.get("env", "live")
            a = self.app
            p = u.path
            if p == "/api/overview":
                r = a.overview(env)
            elif p == "/api/perf":
                r = a.perf(env)
            elif p == "/api/history":
                r = a.history(env, q.get("range", "1h"))
            elif p == "/api/jvm":
                r = a.jvm(env)
            elif p == "/api/logs/list":
                r = a.logs_list(env)
            elif p == "/api/logs/tail":
                r = a.logs_tail(env, q.get("file", ""), q.get("n"), q.get("level", ""), q.get("q", ""))
            elif p == "/api/logs/search":
                r = a.logs_search(env, q.get("file", "all"), q.get("q", ""), q.get("regex") == "1", q.get("level", ""),
                                  max(10, min(int(q.get("max", "300")), 3000)))
            elif p == "/api/logs/stats":
                r = a.logs_stats(env)
            elif p == "/api/players":
                r = a.players(env)
            elif p == "/api/database":
                r = a.database(env)
            elif p == "/api/network":
                r = a.network(env)
            elif p == "/api/jobs":
                r = {"jobs": a.jobs.list(q.get("env"))}
            elif p == "/api/job":
                r = a.jobs.view(q.get("id", ""))
                if r is None:
                    raise ApiError(404, "no such job")
            elif p == "/api/audit":
                r = {"entries": read_audit(400)}
            elif p == "/api/staged":
                try:
                    with open(os.path.join(HERE, "STAGED_SERVER_CHANGES.md"), "r", encoding="utf-8") as f:
                        r = {"text": f.read()}
                except OSError:
                    r = {"text": "(missing)"}
            elif p == "/api/download":
                name = q.get("file", "")
                if not re.fullmatch(r"(diag_|jcmd_)[\w.\-]+\.(zip|txt)", name):
                    raise ApiError(400, "bad name")
                path = os.path.join(STATE, "diag", name)
                if not os.path.isfile(path):
                    raise ApiError(404, "gone")
                with open(path, "rb") as f:
                    data = f.read()
                return self._send(200, data, "application/zip" if name.endswith(".zip") else "text/plain; charset=utf-8",
                                  {"Content-Disposition": 'attachment; filename="%s"' % name})
            else:
                raise ApiError(404, "unknown endpoint")
            return self._send(200, r)
        except ApiError as e:
            return self._send(e.code, {"error": e.msg})
        except Exception as e:
            self.app.collector.errors.append({"ts": now(), "err": traceback.format_exc()[-1500:]})
            return self._send(500, {"error": "panel error: %s" % e})

    do_HEAD = do_GET

    # ------------------------------------------------------------ login (per-IP lockout)
    def _login(self, body):
        a = self.app
        ip = self._ip()
        t = now()
        with a.auth_lock:
            lk = a.locks.get(ip)
            if lk and t < lk["until"]:
                wait = int(lk["until"] - t) + 1
                auth_log("dfadmin login refused (locked) from %s" % ip)
                return self._send(429, {"error": "too many failed logins from your address; try again in %d min" % (wait // 60 + 1)},
                                  extra={"Retry-After": str(wait)})
        secret = str(body.get("token", "") or body.get("password", ""))[:256].strip()
        with a.scrypt_sem:
            ok_pw = authpw.verify_password(secret, authpw.load(a.pw_file)) if secret else False
        ok_tok = hmac.compare_digest(hashlib.sha256(secret.encode()).digest(), hashlib.sha256(a.token.encode()).digest())
        if not secret or not (ok_pw or ok_tok):
            with a.auth_lock:
                fl = [x for x in a.fails.get(ip, []) if t - x < CONF["fail_window"]] + [t]
                msg = "wrong password"
                if len(fl) >= CONF["fail_max"]:
                    lvl = (a.locks.get(ip) or {}).get("level", 0) + 1
                    dur = min(CONF["lock_base"] * 2 ** (lvl - 1), 86400)
                    a.locks[ip] = {"until": t + dur, "level": lvl}
                    fl = []
                    msg = "wrong password - your address is now locked out for %d min" % (dur // 60)
                    audit("login-lockout", None, {"minutes": dur // 60, "level": lvl}, False, "locked", self._client())
                a.fails[ip] = fl
                if len(a.fails) > 5000:   # bound the table under a spray from many addresses
                    for k in list(a.fails)[:2500]:
                        a.fails.pop(k, None)
            time.sleep(1.0)
            auth_log("dfadmin login failed from %s" % ip)
            audit("login-failed", None, {}, False, "refused", self._client())
            return self._send(403, {"error": msg})
        with a.auth_lock:
            a.fails.pop(ip, None)
            a.locks.pop(ip, None)
            sid = secrets.token_urlsafe(32)
            a.sessions[sid] = {"csrf": secrets.token_urlsafe(24), "created": t, "last": t, "ip": ip,
                               "how": "password" if ok_pw else "token"}
            for k in [k for k, v in a.sessions.items() if not session_alive(v)]:
                a.sessions.pop(k, None)
        a.save_sessions()
        audit("login", None, {"with": "password" if ok_pw else "token"}, False, "ok", self._client())
        return self._send(200, {"ok": True}, extra={"Set-Cookie": self._cookie(sid, CONF["session_abs"])})

    # ------------------------------------------------------------ POST
    def do_POST(self):
        # read the (bounded) body first: answering and closing with unread bytes makes TCP reset the connection,
        # and the client then never sees the refusal
        try:
            n = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            n = -1
        if n < 0 or n > self.MAX_BODY:
            self.close_connection = True
            return self._send(413, {"error": "too big"})
        raw = self.rfile.read(n) if n else b""
        if not self._host_ok():
            return self._send(421, {"error": "bad host header"})
        origin = self.headers.get("Origin")
        if origin and origin.lower() not in CONF["origins"]:
            return self._send(403, {"error": "cross-origin request refused"})
        if (self.headers.get("Sec-Fetch-Site") or "same-origin") not in ("same-origin", "none"):
            return self._send(403, {"error": "cross-site request refused"})
        if not (self.headers.get("Content-Type") or "application/json").lower().startswith("application/json"):
            return self._send(415, {"error": "JSON only"})
        try:
            body = json.loads(raw.decode() or "{}") if raw else {}
        except ValueError:
            return self._send(400, {"error": "bad json"})
        if not isinstance(body, dict):
            return self._send(400, {"error": "bad json"})
        u = urllib.parse.urlsplit(self.path)
        a = self.app
        if u.path == "/api/login":
            return self._login(body)
        s = self._session()
        if not s:
            return self._send(401, {"error": "login"})
        if not hmac.compare_digest(str(self.headers.get("X-CSRF-Token") or ""), s["csrf"]):
            return self._send(403, {"error": "CSRF token missing or wrong - reload the page"})
        if u.path == "/api/logout":
            c = re.search(r"dfadmin=([\w-]+)", self.headers.get("Cookie") or "")
            if c:
                a.sessions.pop(c.group(1), None)
                a.save_sessions()
            return self._send(200, {"ok": True}, extra={"Set-Cookie": self._cookie("", 0)})
        if u.path == "/api/action":
            try:
                env = body.get("env", "live")
                if env not in ENVS:
                    raise ApiError(400, "unknown environment")
                r = a.action(env, str(body.get("action", "")), body.get("params") or {}, bool(body.get("preview")), self._client())
                return self._send(200, r)
            except ApiError as e:
                return self._send(e.code, {"error": e.msg})
            except Exception as e:
                a.collector.errors.append({"ts": now(), "err": traceback.format_exc()[-1500:]})
                return self._send(500, {"error": "panel error: %s" % e})
        return self._send(404, {"error": "unknown endpoint"})


class Server(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = not IS_WIN   # Linux: rebind through TIME_WAIT after a restart (on Windows it would allow port theft)
    request_queue_size = 64
    ssl_ctx = None
    slots = threading.BoundedSemaphore(64)     # at most 64 connections at once; more are dropped

    def process_request(self, request, client_address):
        if not self.slots.acquire(blocking=False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except Exception:
            self.slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.slots.release()

    def finish_request(self, request, client_address):
        if not self.ssl_ctx:
            return super().finish_request(request, client_address)
        request.settimeout(15)
        try:
            first = request.recv(1, socket.MSG_PEEK)
        except OSError:
            return
        if not first:
            return
        if first[0] != 0x16:       # not a TLS ClientHello: plain HTTP on the HTTPS port
            self._plain_http(request)
            return
        try:
            tls = self.ssl_ctx.wrap_socket(request, server_side=True)
        except (ssl.SSLError, OSError):
            return
        try:
            self.RequestHandlerClass(tls, client_address, self)
        finally:
            try:
                tls.close()
            except OSError:
                pass

    def _plain_http(self, request):
        """http:// on this port: redirect to https:// for a known Host, otherwise refuse. Nothing else is served."""
        data = b""
        try:
            while b"\r\n\r\n" not in data and len(data) < 8192:
                chunk = request.recv(2048)
                if not chunk:
                    break
                data += chunk
        except OSError:
            pass
        m = re.search(rb"\r\nhost:\s*([^\r\n]+)", data, re.I)
        host = m.group(1).strip().decode("latin-1").lower() if m else ""
        if host in CONF["hosts"]:
            msg = b"This panel only answers over HTTPS.\n"
            resp = (b"HTTP/1.1 301 Moved Permanently\r\nLocation: https://" + host.encode() + b"/\r\n")
        else:
            msg = b"This port only speaks HTTPS.\n"
            resp = b"HTTP/1.1 400 Bad Request\r\n"
        resp += b"Content-Type: text/plain\r\nConnection: close\r\nCache-Control: no-store\r\nContent-Length: %d\r\n\r\n" % len(msg) + msg
        try:
            request.sendall(resp)
        except OSError:
            pass


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=21090)
    ap.add_argument("--bind", default="127.0.0.1", help="listen address (default 127.0.0.1; anything else needs --public)")
    ap.add_argument("--public", action="store_true",
                    help="internet-facing mode: HTTPS required, 12 h sessions / 1 h idle, 5 failed logins per 15 min per address")
    ap.add_argument("--tls-cert", help="PEM certificate (chain) for HTTPS")
    ap.add_argument("--tls-key", help="PEM private key for HTTPS")
    ap.add_argument("--allow-host", action="append", default=[],
                    help="extra name or IP the browser may use in the address bar (repeatable), e.g. the VPS address")
    args = ap.parse_args()
    if not IS_WIN:
        os.umask(0o077)                    # token, sessions, logs, password hash: readable by the panel's user only
    os.makedirs(STATE, exist_ok=True)
    if not IS_WIN:
        os.chmod(STATE, 0o700)
    tls = bool(args.tls_cert and args.tls_key)
    if args.bind not in ("127.0.0.1", "::1", "localhost") and not (args.public and tls):
        sys.exit("refusing to listen on %s: a non-loopback address needs --public with --tls-cert/--tls-key" % args.bind)
    if args.public and not tls:
        sys.exit("--public needs --tls-cert and --tls-key")
    names = ["127.0.0.1", "localhost"] + [h.strip().lower() for h in args.allow_host if h.strip()]
    CONF.update({"public": args.public, "tls": tls, "port": args.port,
                 "hosts": {"%s:%d" % (h, args.port) for h in names} | ({"%s" % h for h in names} if tls and args.port == 443 else set()),
                 "origins": {"%s://%s:%d" % ("https" if tls else "http", h, args.port) for h in names}})
    if args.public:
        CONF.update({"session_abs": 12 * 3600, "session_idle": 3600, "fail_window": 900, "fail_max": 5, "lock_base": 900})
    app = App(args.port)
    Handler.app = app
    srv = Server((args.bind, args.port), Handler)
    if tls:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(args.tls_cert, args.tls_key)
        srv.ssl_ctx = ctx
    with open(os.path.join(STATE, "panel.pid"), "w") as f:
        f.write(str(os.getpid()))
    app.collector.start()
    log = os.path.join(STATE, "panel.log")
    with open(log, "a", encoding="utf-8") as f:
        f.write("%s admin panel %s on %s://%s:%d/ pid %d%s (hosts: %s; token in %s)\n" % (
            fmt_ts(now()), VERSION, "https" if tls else "http", args.bind, args.port, os.getpid(),
            " PUBLIC" if args.public else "", ", ".join(sorted(CONF["hosts"])), os.path.join(STATE, "admin_token.txt")))
    try:
        srv.serve_forever(poll_interval=0.5)
    finally:
        try:
            os.remove(os.path.join(STATE, "panel.pid"))
        except OSError:
            pass


if __name__ == "__main__":
    main()
