"""Incremental parsing of the dfhost log files (read-only).

A LogTracker follows one file by byte offset. Each poll reads only what was appended; a file that shrank or whose first
line changed (stack.ps1 rotates logs into data\\logs\\<run>\\ at every start) is re-read from the start. It keeps:
  * per-hour counts of errors / warnings (survive a rotation, 48 h),
  * the most frequent error / warning messages after normalisation (numbers, GUIDs, quoted strings -> placeholders),
  * recent exceptions with their stack-trace lines,
  * the latest parsed report lines (alive, tick, native services report, frontend / clanweb / dbgate reports,
    persistence status, periodic saves) and derived rates,
  * frontend sessions (login / gone) and dbgate SQL / storage-op statistics.
"""
import collections
import os
import re
import time

HOST_RE = re.compile(r"^\[(host|java)\s+([\d.]+) t(\d+)\] ?(?:\((\d+)\) )?(.*)$")
STAMP_RE = re.compile(r"^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)(?:\.(\d+))? (.*)$")
TRACE_RE = re.compile(r"^\s+at [\w$.<>/]+\(|^Caused by: |^\s+\.\.\. \d+ (more|common frames)")
EXC_RE = re.compile(r"\b((?:[a-zA-Z_$][\w$]*\.)+[A-Z][\w$]*(?:Exception|Error)|Exception in thread)\b")
ERR_RE = re.compile(r"(?i)exception|\berror\b|# ERROR|fatal|\bfailed\b|severe|outofmemory")
WARN_RE = re.compile(r"(?i)#WARNING|\bwarn(ing)?\b|link down|refused|timed? ?out|not implemented|undeliverable|"
                     r"could not|cannot|\bdropped\b(?!=)|\binvalid\b")
BENIGN_RE = re.compile(r"(?i)\b\w+=0\b.*\b\w+=0\b")   # counter lines such as 'errors=0 dropped=0'

ALIVE_RE = re.compile(r"alive: ticks=(\d+) sent=(\d+) unknownSent=(\d+) queued msgs=(\d+)"
                      r"(?: \| link frames out \+(\d+) in \+(\d+) \(total out=(\d+) in=(\d+)\))?"
                      r"(?: \| mcpos: calls=(\d+) entries=(\d+) sent=(\d+) dropped=(\d+) remoteMovesIn=(\d+))?")
TICK_RE = re.compile(r"tick: ([\d.]+) Hz measured \(target (\d+), (\d+) ticks in (\d+) s, work ([\d.]+) ms/tick, "
                     r"mean lateness ([\d.]+) ms, late (\d+), resyncs (\d+)\)")
TICK_TARGET_RE = re.compile(r"tick: (\d+) Hz target")
KV_RE = re.compile(r"([A-Za-z][\w()-]*)=(-?\d+(?:\.\d+)?)")
FE_REPORT_RE = re.compile(r"frontend report: (\d+) client\(s\), links: (.*)$")
FE_LINK_RE = re.compile(r"node(\d+) (up|down) in=(\d+) out=(\d+)")
FE_LOGIN_RE = re.compile(r"login '([^']*)' \(gP (\d+), M (\d+), home node (\d+)\) -> client node(\d+)")
FE_GONE_RE = re.compile(r"client node(\d+) \('([^']*)'.*?\) gone after (\d+) ms \((\d+) records in, (\d+) out\)")
FE_AUTH_OK_RE = re.compile(r"authentication ok for account '([^']*)'")
FE_AUTH_BAD_RE = re.compile(r"(?i)authentication (failed|refused|denied|wrong)[^']*'?([^']*)'?")
FE_CONN_RE = re.compile(r"^\[/([\d.]+):(\d+)\] connected, client NodeID (\d+)")
FE_TP_RE = re.compile(r"tp to \(([-\d.]+),([-\d.]+),([-\d.]+)\) client node(\d+)")
DB_REPORT_RE = re.compile(r"dbgate report: \{([^}]*)\} (.*)$")
DB_SQL_RE = re.compile(r"^sql \([^)]*\) \[([^\]#]+?)\s*#\d+\] (.*)$")
DB_OP_RE = re.compile(r"(read|write|delete) \((\d+),\d+,\d+\) (\w+) ->")
CW_REPORT_RE = re.compile(r"clanweb report: (.*)$")
GLP_RE = re.compile(r"\[SFGLPersistenceManager\] printStatus: (.*)$")
GLDP_RE = re.compile(r"\[SFGLDPersistenceManager\] printStatus\(\): (.*)$")
SAVE_START_RE = re.compile(r"Starting periodic save")
SAVE_DONE_RE = re.compile(r"Periodic save completed")
TABLES_RE = re.compile(r"^\s+tables \[(.*)\]")
TABLE_RE = re.compile(r"(\w+)\((\d+)\)")
STARTUP_RE = re.compile(r"Startup (worker )?completed|Startup completed:true")

NORM_SUBS = [
    (re.compile(r"\[-?\d+,-?\d+,-?\d+\]"), "[G]"),
    (re.compile(r"\(-?\d+,-?\d+,-?\d+\)"), "(G)"),
    (re.compile(r"'[^']*'"), "'S'"),
    (re.compile(r"\"[^\"]*\""), "\"S\""),
    (re.compile(r"0x[0-9a-fA-F]+"), "0xH"),
    (re.compile(r"/\d+\.\d+\.\d+\.\d+(:\d+)?"), "/IP"),
    (re.compile(r"-?\d+(\.\d+)?"), "N"),
]


def normalise(msg):
    m = msg.strip()
    for rx, rep in NORM_SUBS:
        m = rx.sub(rep, m)
    return m[:220]


class LogTracker:
    MAX_FIRST_READ = 24 * 2**20

    def __init__(self, path, host=None, kind="main"):
        self.path = path
        self.host = host
        self.kind = kind
        self.offset = 0
        self.first_line = None
        self.partial = b""
        self.base = None            # wall time of host-second 0 (host/java lines)
        self.base_from_process = False
        self.max_secs = 0.0
        self.hourly = collections.defaultdict(lambda: [0, 0, 0])   # hour -> [errors, warnings, lines]
        self.top = {}                                              # (level, normalised) -> [count, last_ts, sample]
        self.exceptions = collections.deque(maxlen=40)
        self._cur_exc = None
        self.totals = {"E": 0, "W": 0, "I": 0}
        self.reset_count = 0
        self.last_line_ts = None
        self.latest = {}            # report name -> dict (includes 'ts')
        self.events = collections.deque(maxlen=200)   # notable lifecycle events
        self.sessions = {}          # client node -> session dict
        self.session_history = collections.deque(maxlen=100)
        self.auth = collections.deque(maxlen=100)
        self.sql = collections.Counter()
        self.ops = collections.Counter()
        self._block = None
        self._attach = None
        self._prev_alive = None
        self._prev_db = None
        self._prev_cw = None
        self.size = 0
        self.mtime = 0
        self.lock_reads = 0

    # ------------------------------------------------------------------ reading
    def set_process_start(self, created):
        if created and (not self.base_from_process or abs((self.base or 0) - created) > 1):
            self.base = created
            self.base_from_process = True

    def poll(self):
        try:
            st = os.stat(self.path)
        except OSError:
            return False
        self.mtime = st.st_mtime
        if st.st_size < self.offset or (self.offset and not self._same_head()):
            self._reset()
        self.size = st.st_size
        if st.st_size == self.offset:
            return False
        try:
            with open(self.path, "rb") as f:
                if self.offset == 0 and st.st_size > self.MAX_FIRST_READ:
                    head = f.readline()
                    self.first_line = head.rstrip(b"\r\n")[:200]
                    self.offset = st.st_size - self.MAX_FIRST_READ
                f.seek(self.offset)
                data = f.read(st.st_size - self.offset)
        except OSError:
            return False
        if self.offset == 0:
            self.first_line = data.split(b"\n", 1)[0].rstrip(b"\r")[:200]
        self.offset += len(data)
        data = self.partial + data
        lines = data.split(b"\n")
        self.partial = lines.pop()
        if len(self.partial) > 65536:
            lines.append(self.partial)
            self.partial = b""
        if self.base is None and not self.base_from_process:
            self.base = self.mtime   # refined after the batch (host files)
        for raw in lines:
            self._line(raw.decode("utf-8", "replace").rstrip("\r"))
        self._finish_block()
        if not self.base_from_process and self.max_secs:
            self.base = self.mtime - self.max_secs
        return True

    def _same_head(self):
        if self.first_line is None:
            return True
        try:
            with open(self.path, "rb") as f:
                return f.readline().rstrip(b"\r\n")[:200] == self.first_line
        except OSError:
            return True

    def _reset(self):
        self.offset = 0
        self.partial = b""
        self.first_line = None
        self.max_secs = 0.0
        self.base_from_process = False
        self.base = None
        self.latest = {}
        self.sessions = {}
        self._prev_alive = self._prev_db = self._prev_cw = None
        self._block = None
        self._cur_exc = None
        self.reset_count += 1
        self.events.append({"ts": time.time(), "what": "log restarted (host restart or rotation)"})

    # ------------------------------------------------------------------ one line
    def _wall(self, secs):
        return (self.base or time.time()) + secs

    def _line(self, line):
        if not line:
            self._finish_block()
            return
        ts = None
        level = "I"
        msg = line
        jlevel = None
        m = HOST_RE.match(line)
        if m:
            secs = float(m.group(2))
            if secs > self.max_secs:
                self.max_secs = secs
            ts = self._wall(secs)
            jlevel = m.group(4)
            msg = m.group(5)
            src = m.group(1)
            self._finish_block()
        else:
            m2 = STAMP_RE.match(line)
            if m2:
                try:
                    ts = time.mktime(time.strptime(m2.group(1), "%Y-%m-%d %H:%M:%S")) + float("0." + (m2.group(2) or "0"))
                except ValueError:
                    ts = None
                msg = m2.group(3)
                src = "stamp"
                self._finish_block()
            else:
                src = None
        if ts is None:
            # continuation: stack trace, report block, multi-line message
            if TRACE_RE.match(line):
                if self._cur_exc is not None and len(self._cur_exc["trace"]) < 60:
                    self._cur_exc["trace"].append(line.rstrip())
                return
            if self._block is not None:
                self._block["lines"].append(line)
                if line.lstrip().startswith("tick:"):
                    self._tick(line, self._block["ts"])
                return
            if line.startswith("native services report"):
                self._block = {"name": "services", "ts": self.last_line_ts or time.time(), "lines": [line]}
                return
            if self._attach and line[:1] in (" ", "\t") and self._attach in self.latest:
                rep = self.latest[self._attach]
                d = rep.setdefault("detail", [])
                if len(d) < 80:
                    d.append(line.rstrip())
                tb = TABLES_RE.match(line)
                if tb:
                    rep["tables"] = {n: int(c) for n, c in TABLE_RE.findall(tb.group(1))}
                return
            ts = self.last_line_ts or self.mtime or time.time()
            src = "cont"
        self.last_line_ts = ts
        if src != "cont":
            self._attach = None
        if jlevel is not None:
            lv = int(jlevel)
            level = "E" if lv >= 5 else ("W" if lv == 4 else "I")
        else:
            level = self._classify(msg)
        self._cur_exc = None
        if level != "I" or EXC_RE.search(msg):
            if EXC_RE.search(msg) and "ConnectException: Connection refused" not in msg:
                self._cur_exc = {"ts": ts, "msg": msg[:500], "trace": [], "level": level}
                self.exceptions.append(self._cur_exc)
        self._count(ts, level, msg)
        self._reports(ts, msg, src)

    def _classify(self, msg):
        if msg.startswith("[fe] "):
            msg = msg[5:]
        if msg.startswith(("alive:", "frontend report", "clanweb report", "dbgate report", "services:", "sensors:",
                           "relations:", "router: link node") ) and "link down" not in msg:
            return "I"
        if ERR_RE.search(msg) and not BENIGN_RE.search(msg):
            if "link down" in msg:
                return "W"
            return "E"
        if WARN_RE.search(msg) and not BENIGN_RE.search(msg):
            return "W"
        return "I"

    def _count(self, ts, level, msg):
        self.totals[level] += 1
        hour = int(ts // 3600) * 3600
        h = self.hourly[hour]
        h[2] += 1
        if level == "E":
            h[0] += 1
        elif level == "W":
            h[1] += 1
        if level != "I":
            key = (level, normalise(msg))
            t = self.top.get(key)
            if t:
                t[0] += 1
                t[1] = ts
                t[2] = msg[:300]
            elif len(self.top) < 4000:
                self.top[key] = [1, ts, msg[:300], ts]
        if len(self.hourly) > 60:
            for k in sorted(self.hourly)[:-48]:
                del self.hourly[k]

    def _finish_block(self):
        b = self._block
        if not b:
            return
        self._block = None
        kv = {}
        for ln in b["lines"]:
            words = ln.strip().split(" ", 1)
            prefix = words[0].rstrip(":") if words else ""
            if prefix == "native":
                prefix = "report"
            for k, v in KV_RE.findall(ln):
                kv.setdefault(prefix + "." + k, float(v))
        self.latest["services"] = {"ts": b["ts"], "text": "\n".join(b["lines"][:40]), "kv": kv}

    def _tick(self, line, ts):
        t = TICK_RE.search(line)
        if t:
            self.latest["tick"] = {"ts": ts, "hz": float(t.group(1)), "target": int(t.group(2)),
                                   "work_ms": float(t.group(5)), "lateness_ms": float(t.group(6)),
                                   "late": int(t.group(7)), "resyncs": int(t.group(8))}
        else:
            t2 = TICK_TARGET_RE.search(line)
            if t2:
                self.latest["tick_target"] = {"ts": ts, "target": int(t2.group(1))}

    def _reports(self, ts, msg, src):
        if msg.startswith("alive:"):
            a = ALIVE_RE.match(msg)
            if a:
                g = [int(x) if x is not None else None for x in a.groups()]
                cur = {"ts": ts, "ticks": g[0], "sent": g[1], "unknownSent": g[2], "queued": g[3],
                       "link_out_delta": g[4], "link_in_delta": g[5], "link_out_total": g[6], "link_in_total": g[7],
                       "mcpos_sent": g[10], "mcpos_dropped": g[11], "remote_moves_in": g[12],
                       "host_secs": self.max_secs}
                p = self._prev_alive
                if p and cur["host_secs"] > p["host_secs"]:
                    dt = cur["host_secs"] - p["host_secs"]
                    cur["tick_rate"] = (cur["ticks"] - p["ticks"]) / dt
                    cur["sent_rate"] = (cur["sent"] - p["sent"]) / dt
                    if cur["link_out_delta"] is not None:
                        cur["link_out_rate"] = cur["link_out_delta"] / dt
                        cur["link_in_rate"] = cur["link_in_delta"] / dt
                    cur["interval"] = dt
                self._prev_alive = cur
                self.latest["alive"] = cur
            return
        if msg.lstrip().startswith("tick:"):
            self._tick(msg, ts)
            return
        if "printStatus" in msg:
            g = GLP_RE.search(msg) or GLDP_RE.search(msg)
            if g:
                self.latest["persistence"] = {"ts": ts, "text": g.group(1)}
            return
        if SAVE_START_RE.search(msg):
            self.latest["save_start"] = {"ts": ts}
            return
        if SAVE_DONE_RE.search(msg):
            s = self.latest.get("save_start")
            self.latest["save_done"] = {"ts": ts, "duration": (ts - s["ts"]) if s and s["ts"] <= ts else None}
            self.events.append({"ts": ts, "what": "periodic save completed"})
            return
        if msg.startswith("dfhost starting"):
            self.events.append({"ts": ts, "what": msg[:160]})
            return
        if STARTUP_RE.search(msg) and "startup" not in self.latest:
            self.latest["startup"] = {"ts": ts, "text": msg[:200]}
            self.events.append({"ts": ts, "what": "startup completed"})
        fr = FE_REPORT_RE.search(msg)
        if fr:
            links = [{"node": int(n), "state": s, "in": int(i), "out": int(o)} for n, s, i, o in FE_LINK_RE.findall(fr.group(2))]
            self.latest["frontend"] = {"ts": ts, "clients": int(fr.group(1)), "links": links}
            self._attach = "frontend"
            return
        if src == "stamp" and "[fe]" in msg:
            lg = FE_LOGIN_RE.search(msg)
            if lg:
                node = int(lg.group(5))
                self.sessions[node] = {"node": node, "account": lg.group(1), "gP": int(lg.group(2)),
                                       "character": int(lg.group(3)), "home": int(lg.group(4)), "since": ts,
                                       "ip": None, "pos": None}
                for c in list(self.latest.get("_conn", {}).items()):
                    if c[0] == node:
                        self.sessions[node]["ip"] = c[1]
                return
            gn = FE_GONE_RE.search(msg)
            if gn:
                node = int(gn.group(1))
                s = self.sessions.pop(node, None) or {"node": node, "account": gn.group(2), "since": None}
                s.update({"gone": ts, "duration_ms": int(gn.group(3)), "records_in": int(gn.group(4)),
                          "records_out": int(gn.group(5))})
                self.session_history.append(s)
                return
            tp = FE_TP_RE.search(msg)
            if tp:
                node = int(tp.group(4))
                if node in self.sessions:
                    self.sessions[node]["pos"] = [float(tp.group(1)), float(tp.group(2)), float(tp.group(3))]
                    self.sessions[node]["pos_ts"] = ts
                return
        if src == "stamp":
            au = FE_AUTH_OK_RE.search(msg)
            if au:
                self.auth.append({"ts": ts, "ok": True, "account": au.group(1)})
                return
            ab = FE_AUTH_BAD_RE.search(msg)
            if ab:
                self.auth.append({"ts": ts, "ok": False, "account": ab.group(2)[:40], "text": msg[:200]})
            cn = FE_CONN_RE.search(msg) if msg.startswith("[/") else None
            if cn:
                self.latest.setdefault("_conn", {})[int(cn.group(3))] = cn.group(1)
        db = DB_REPORT_RE.search(msg)
        if db:
            kv = {}
            for part in db.group(1).split(","):
                part = part.strip()
                mm = re.match(r"(\d+) (\w+)=(\d+)", part)
                if mm:
                    kv[mm.group(2)] = int(mm.group(3))
            for k, v in KV_RE.findall(db.group(2)):
                kv[k] = int(float(v))
            cur = {"ts": ts, "kv": kv}
            p = self._prev_db
            if p and ts > p["ts"]:
                dt = ts - p["ts"]
                cur["rates"] = {k: (v - p["kv"].get(k, 0)) / dt for k, v in kv.items() if k in p["kv"] and v >= p["kv"][k]}
            self._prev_db = cur
            self.latest["dbgate"] = cur
            self._attach = "dbgate"
            return
        if msg.startswith("sql ("):
            s = DB_SQL_RE.match(msg)
            if s:
                self.sql[(s.group(1), normalise(s.group(2))[:160])] += 1
                if len(self.sql) > 3000:
                    self.sql = collections.Counter(dict(self.sql.most_common(1500)))
            return
        if msg.startswith("storage ("):
            for op, cat, cls in DB_OP_RE.findall(msg):
                self.ops[(op, int(cat), cls)] += 1
            return
        cw = CW_REPORT_RE.search(msg)
        if cw:
            kv = {k: float(v) for k, v in KV_RE.findall(cw.group(1))}
            cur = {"ts": ts, "kv": kv, "text": cw.group(1)[:400]}
            p = self._prev_cw
            if p and ts > p["ts"]:
                dt = ts - p["ts"]
                cur["rates"] = {k: (v - p["kv"].get(k, 0)) / dt for k, v in kv.items() if k in p["kv"] and v >= p["kv"][k]}
            self._prev_cw = cur
            self.latest["clanweb"] = cur
            self._attach = "clanweb"
            return
        if "navmesh spawn points" in msg:
            self.latest["spawnpoint_queries"] = {"ts": ts, "count": self.latest.get("spawnpoint_queries", {}).get("count", 0) + 1}

    # ------------------------------------------------------------------ views
    def last_report_ts(self):
        best = None
        for k in ("alive", "frontend", "dbgate", "clanweb"):
            v = self.latest.get(k)
            if v and (best is None or v["ts"] > best):
                best = v["ts"]
        return best

    def top_messages(self, n=25):
        items = sorted(self.top.items(), key=lambda kv: -kv[1][0])[:n]
        return [{"level": k[0], "pattern": k[1], "count": v[0], "last": v[1], "first": v[3], "sample": v[2]} for k, v in items]


def tail_lines(path, n=300, max_bytes=4 * 2**20):
    """Last n lines of a file (reads at most max_bytes from the end)."""
    try:
        size = os.path.getsize(path)
        with open(path, "rb") as f:
            start = max(0, size - max_bytes)
            f.seek(start)
            data = f.read()
    except OSError:
        return []
    lines = data.decode("utf-8", "replace").splitlines()
    if start > 0 and lines:
        lines = lines[1:]
    return lines[-n:]


def search_file(path, pattern, regex=False, max_results=500, level=None, max_bytes=200 * 2**20):
    """[(line_no, line)] matching a substring (case-insensitive) or a regex; optional level filter E/W."""
    out = []
    if regex:
        rx = re.compile(pattern, re.I)
        test = lambda s: rx.search(s) is not None
    else:
        p = pattern.lower()
        test = lambda s: p in s.lower()
    try:
        with open(path, "rb") as f:
            size = os.path.getsize(path)
            skipped = 0
            if size > max_bytes:
                f.seek(size - max_bytes)
                f.readline()
                skipped = 1
            for i, raw in enumerate(f, 1):
                s = raw.decode("utf-8", "replace").rstrip("\r\n")
                if pattern and not test(s):
                    continue
                if level and line_level(s) not in level:
                    continue
                out.append((i if not skipped else None, s[:2000]))
                if len(out) >= max_results:
                    break
    except OSError:
        pass
    return out


_lvl_tracker = LogTracker("")


def line_level(s):
    m = HOST_RE.match(s)
    if m:
        if m.group(4) is not None:
            lv = int(m.group(4))
            return "E" if lv >= 5 else ("W" if lv == 4 else "I")
        return _lvl_tracker._classify(m.group(5))
    m2 = STAMP_RE.match(s)
    if m2:
        return _lvl_tracker._classify(m2.group(3))
    if TRACE_RE.match(s):
        return "T"
    return _lvl_tracker._classify(s)
