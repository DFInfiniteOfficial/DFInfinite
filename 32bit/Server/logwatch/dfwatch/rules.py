"""Deterministic rules. No AI here. Input: a Snapshot of what the VPS dispatcher returned; output: a list of Alerts.

Two kinds of alerts:
  cond  - a condition that is true *now* (host down, disk low, backup missing). The engine reports it once when it
          appears, once when it clears, and (urgent only) repeats it at most every `repeat_urgent_s`.
  event - something that happened in the new log lines (FATAL, new error signature, save failed). Reported once,
          with a per-key cooldown.
Every alert carries raw evidence lines. State lives in a plain dict (state.json) so that tests can pass fixtures in.
"""
import re
import time
from dataclasses import dataclass, field

URGENT, WARNING, INFO = "urgent", "warning", "info"
SEV_ORDER = {INFO: 0, WARNING: 1, URGENT: 2}

# host role -> its log file (names as written by the mirror; *_live.log are the game hosts)
HOST_LOGS = {
    "gl": "dfhost_gl_live.log",
    "stats": "dfhost_gl102_live.log",
    "gld": "dfhost_gld_live.log",
    "ai": "dfhost_ai_live.log",
    "webgate": "dfhost_webgate_live.log",
}
EXPECTED_ROLES = ["dbgate", "stats", "gl", "gld", "ai", "webgate", "clanweb", "frontend"]
ERR_LOGS = [n.replace(".log", "_console.log.err") for n in HOST_LOGS.values()] + [
    "dbgate_console.log.err", "clanweb_console.log.err", "frontend_host_console.log.err"]

DEFAULTS = {
    "backup_warn_min": 45, "backup_urgent_min": 120, "backup_shrink_ratio": 0.2,
    "disk_warn_free_pct": 15, "disk_urgent_free_pct": 8,
    "mem_warn_avail_pct": 10, "mem_urgent_avail_pct": 5,
    "heap_warn": 0.92, "heap_urgent": 0.97,
    "tick_warn_ratio": 0.9, "tick_urgent_ratio": 0.7, "tick_late_ms": 20,
    "stall_s": 180, "snapshot_stale_s": 300, "down_debounce": 2,
    "save_warn_s": 1200, "save_urgent_s": 2400, "save_slow_s": 30,
    "errors_urgent_per_cycle": 600,
    "login_fail_warn": 5, "login_fail_urgent": 20,
    "disconnect_min": 3, "disconnect_ratio": 0.5, "link_down_warn": 5,
    "fe_report_silent_s": 300, "snapshot_stale_s_urgent": 900,
    "cooldown_s": 900, "repeat_urgent_s": 3600, "max_new_sigs_per_cycle": 8,
    "evidence_lines": 12, "evidence_chars": 300,
    # [spawn health 2026-10-23, Source/notes/spawn_health.md] AI node "spawnhealth:" lines
    "spawn_fail_warn": 2, "spawn_fail_urgent": 15, "spawn_stuck_warn": 20, "spawn_line_max_age_s": 600, "spawn_fail_burst": 5,
}


@dataclass
class Alert:
    key: str
    sev: str
    title: str
    detail: str = ""
    evidence: list = field(default_factory=list)
    kind: str = "event"           # "cond" | "event"
    ai: bool = False              # ask the local model for a plain-English summary of this one
    count: int = 1
    source: str = ""              # log / host the evidence came from


@dataclass
class Snapshot:
    now: float                    # VPS wall clock (epoch)
    status: dict                  # parse_status()
    backups: list                 # [(name, size, mtime)]
    deploys: dict                 # name -> (size, mtime)
    logs: dict                    # name -> {"text": str, "mtime": int, "stream": int, "skipped": int, "size": int}
    deploy_text: dict             # name -> text (only those fetched this cycle)
    ls: dict = field(default_factory=dict)   # name -> (size, mtime, stream)
    tz_offset_s: int = 0          # VPS timezone offset (seconds east of UTC)


# ---------------------------------------------------------------- parsing helpers

def parse_status(text):
    st = {"proc": {}, "svc": {}, "raw": text}
    for ln in text.splitlines():
        if ln.startswith("---"):
            break
        if "=" not in ln:
            continue
        k, v = ln.split("=", 1)
        if k.startswith("proc_"):
            d = {}
            for part in v.split():
                if ":" in part:
                    a, b = part.split(":", 1)
                    try:
                        d[a] = int(b)
                    except ValueError:
                        d[a] = b
            st["proc"][k[5:]] = d
        elif k.startswith("svc_"):
            st["svc"][k[4:]] = v.strip()
        else:
            try:
                st[k] = int(v)
            except ValueError:
                st[k] = v.strip()
    m = re.search(r"([+-])(\d\d)(\d\d)\s*$", st.get("host_time", ""))
    st["tz_offset_s"] = (1 if not m or m.group(1) == "+" else -1) * (int(m.group(2)) * 3600 + int(m.group(3)) * 60) if m else 0
    return st


def parse_backups(text):
    out = []
    for ln in text.splitlines():
        p = ln.split()
        if len(p) == 3 and p[1].isdigit() and p[2].isdigit():
            out.append((p[0], int(p[1]), int(p[2])))
    return sorted(out, key=lambda x: x[2])


def parse_listing(text, nfields):
    out = {}
    for ln in text.splitlines():
        p = ln.split()
        if len(p) == nfields + 1:
            try:
                out[p[0]] = tuple(int(x) for x in p[1:])
            except ValueError:
                pass
    return out


def clip(lines, cfg):
    n, w = cfg["evidence_lines"], cfg["evidence_chars"]
    res = [(l if len(l) <= w else l[:w] + " ...") for l in lines[:n]]
    if len(lines) > n:
        res.append("... (%d more lines not shown)" % (len(lines) - n))
    return res


def norm_line(line):
    """text with the volatile parts removed -> stable signature for lines that carry no exception class"""
    s = re.sub(r"^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d(\.\d+)?\s*", "", line)
    s = re.sub(r"^\[(host|java)\s+[\d.]+\s+t\d+\]\s*(\(\d+\)\s*)?", "", s)
    s = re.sub(r"no proxy for class \w+", "no proxy for class X", s)
    s = re.sub(r"encode failed for \w+", "encode failed for X", s)
    s = re.sub(r"'[^']*'", "'X'", s)                       # quoted names / file paths
    s = re.sub(r"(?:[A-Za-z]:)?(?:[./\\][\w.\-]+){2,}", "<path>", s)     # bare paths
    s = re.sub(r"0x[0-9a-fA-F]+|\b[0-9a-f]{8,}\b", "H", s)
    s = re.sub(r"\d+", "N", s)
    return s.strip()[:160]


def ts_of(line, tz_offset_s):
    m = re.match(r"(\d{4})-(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)", line)
    if not m:
        return None
    import calendar
    y, mo, d, h, mi, s = map(int, m.groups())
    return calendar.timegm((y, mo, d, h, mi, s)) - tz_offset_s


# ---------------------------------------------------------------- regexes

ALIVE = re.compile(r"^\[host\s+([\d.]+)\s+t(\d+)\]\s+alive: .*?errors=(\d+) distinct=(\d+)")
NEW_ERR = re.compile(r"ERROR #(\d+) \(new: (.+?)\) (.*?) - the host keeps running")
SUMMARY = re.compile(r"error summary: (\d+) x (.+?) in the last ~(\d+) s \(total (\d+)")
SUMMARY_OTHER = re.compile(r"error summary: (\d+) x other errors")
FATAL = re.compile(r"\bFATAL\b|dfhost exiting rc=(\d+)")
EXITRC = re.compile(r"dfhost exiting rc=(\d+)")
OOM = re.compile(r"OutOfMemoryError|GC overhead limit|Java heap space|unable to create (?:new )?native thread", re.I)
HEAP = re.compile(r"heap (\d+)/(\d+) MB|heap used (\d+) MB of (\d+)")
TICK = re.compile(r"tick: ([\d.]+) Hz measured \(target (\d+), (\d+) ticks in (\d+) s, work ([\d.]+) ms/tick, "
                  r"mean lateness ([\d.]+) ms, late (\d+), resyncs (\d+)\)")
SAVE_OK_LINE = re.compile(r"Periodic save completed|Save All completed")
SAVE_RESULT = re.compile(r"saverelay: save-all (\w+) token=(\d+) result=(\w+).*?seconds=([\d.]+)")
SAVE_FAIL = re.compile(r"(?i)(save|persist)[^\n]*\b(fail(?:ed|ure)?|exception|timed out|timeout|could not)\b")
SAVE_NOISE = re.compile(r"failed=\d+|errors=\d+ distinct|0 failed")
EXC = re.compile(r"(?<![\w.$])((?:[A-Za-z_][\w$]*\.)+[A-Za-z_][\w$]*(?:Exception|Error|Throwable)"
                 r"|[A-Z][\w$]*(?:Exception|Error))\b")
FRAME = re.compile(r"^\s+at\s+([\w.$<>]+)\(")
GENERIC_BAD = re.compile(r"(?i)\bsevere\b|encode failed|\bfailed\b|could not|cannot |unable to")
GENERIC_NOISE = re.compile(r"failed=\d|errors=\d+ distinct|\b0 refused|loginFailures=|link down|alive:|host error policy|"
                           r"nonOK=|noResponse=|unknown=|random paths ready|0 failed|failed 0")
FE_REPORT = re.compile(r"frontend report: (\d+) client\(s\), links: (.*)")
FE_LINK = re.compile(r"node(\d+) (up|down)")
FE_REFUSED = re.compile(r"(\d+) refused;")
CW_REPORT = re.compile(r"clanweb report: .*?timeouts=(\d+).*?registered=(\d+) logins=(\d+) loginFailures=(\d+) "
                       r"passwordChanges=(\d+) rateLimited=(\d+)")
LINK_DOWN = re.compile(r"link down")
BACKUP_BAD = re.compile(r"(?i)fail|error|no space|cannot|denied|empty|abort")
SPAWNH = re.compile(r"spawnhealth: spawnpoints=(\d+) players=(\d+) (\{[^}]*\}) \| failing now=(\d+) (\{[^}]*\})")
SPAWN_FAIL = re.compile(r"spawnhealth: FAIL (\S+) cause=(\S+)")
DEPLOY_RC = re.compile(r"\brc=([1-9]\d*)")
DEPLOY_ROLLBACK = re.compile(r"(?i)rolling back|rolled back|rollback (?:complete|done|performed|started|finished)|^ROLLBACK")
DEPLOY_FAIL = re.compile(r"\bFAILED\b|\bERROR\b|\bFATAL\b|MISMATCH|refus")


def _st(state):
    for k, v in (("logs", {}), ("hosts", {}), ("sigs", {}), ("active", {}), ("cool", {}), ("fe", {}), ("save", {}),
                 ("deploys", {}), ("backups", {}), ("down", {}), ("heap", {}), ("counts", {}), ("proc", {})):
        state.setdefault(k, v)
    return state


class Engine:
    def __init__(self, state, cfg=None):
        self.s = _st(state)
        self.cfg = dict(DEFAULTS)
        if cfg:
            self.cfg.update(cfg)
        self.alerts = []
        self.baseline_new = 0

    # ------------------------------------------------------------ helpers
    def cooldown_ok(self, key, now, secs=None):
        secs = self.cfg["cooldown_s"] if secs is None else secs
        last = self.s["cool"].get(key, 0)
        if now - last < secs:
            return False
        self.s["cool"][key] = now
        return True

    def add(self, **kw):
        a = Alert(**kw)
        a.evidence = clip(a.evidence, self.cfg)
        self.alerts.append(a)
        return a

    def event(self, key, sev, title, detail, evidence, now, cooldown=None, **kw):
        n = self.s["counts"].setdefault(key, 0)
        self.s["counts"][key] = n + 1
        if self.cooldown_ok(key, now, cooldown):
            return self.add(key=key, sev=sev, title=title, detail=detail, evidence=evidence, kind="event", **kw)
        return None

    def cond(self, key, sev, title, detail="", evidence=(), **kw):
        return self.add(key=key, sev=sev, title=title, detail=detail, evidence=list(evidence), kind="cond", **kw)

    # ------------------------------------------------------------ main entry
    def run(self, snap):
        first = not self.s.get("started")
        self.first = first
        self.restarted_roles = []
        self.deploy_recent = any(snap.now - m < 600 for (_, m) in snap.deploys.values())
        self.check_snapshot_age(snap)
        self.check_services_and_procs(snap)
        self.check_resources(snap)
        self.check_backups(snap)
        for name, chunk in snap.logs.items():
            self.scan_log(name, chunk, snap)
        self.check_stalls(snap)
        self.check_save_age(snap)
        self.check_deploys(snap)
        self.check_frontend_state(snap)
        self.check_spawns(snap)
        self.s["started"] = True
        return self.alerts

    # ------------------------------------------------------------ snapshot / services / processes
    def check_snapshot_age(self, snap):
        ts = snap.status.get("ts")
        if ts is None:
            self.cond("collector:missing", WARNING, "VPS status snapshot missing",
                      "dfiwatch-collect on the VPS produced no status.txt")
            return
        age = snap.now - ts
        if age > self.cfg["snapshot_stale_s_urgent"]:
            self.cond("collector:stale", URGENT, "VPS status snapshot is %d min old" % (age // 60),
                      "the root cron job dfiwatch-collect stopped writing, or the VPS is hung", [snap.status.get("host_time", "")])
        elif age > self.cfg["snapshot_stale_s"]:
            self.cond("collector:stale", WARNING, "VPS status snapshot is %d min old" % (age // 60),
                      "the root cron job dfiwatch-collect is late", [snap.status.get("host_time", "")])

    def check_services_and_procs(self, snap):
        st = snap.status
        if "ts" not in st:
            return
        for svc, val in sorted(st["svc"].items()):
            if val != "active":
                self.cond("svc:" + svc, URGENT, "systemd service %s is %s" % (svc, val),
                          "systemctl is-active %s answered '%s'" % (svc, val), ["svc_%s=%s" % (svc, val)])
        procs = st["proc"]
        prev = self.s["proc"]
        stale_snapshot = snap.now - st["ts"] > self.cfg["snapshot_stale_s"]
        for role in EXPECTED_ROLES:
            p = procs.get(role)
            key = "down:" + role
            if p is None:
                if stale_snapshot:
                    continue
                n = self.s["down"].get(key, {"n": 0, "ts": 0})
                if n["ts"] != st["ts"]:
                    n = {"n": n["n"] + 1, "ts": st["ts"]}
                self.s["down"][key] = n
                if n["n"] >= self.cfg["down_debounce"]:
                    sev = WARNING if self.deploy_recent else URGENT
                    self.cond(key, sev, "host %s is not running" % role,
                              "no java process with stackId dfi0:%s for %d snapshots in a row%s" % (
                                  role, n["n"], " (a deploy log changed in the last 10 min, probably a restart)" if self.deploy_recent else ""),
                              ["last known: %s" % prev.get(role, "never seen")], source=role)
                continue
            self.s["down"].pop(key, None)
            old = prev.get(role)
            if old and abs(old.get("start", 0) - p.get("start", 0)) > 5:
                self.restarted_roles.append(role)
                self.event("restart:" + role, INFO if self.deploy_recent else WARNING,
                           "host %s restarted" % role,
                           "pid %s -> %s, started %s%s" % (old.get("pid"), p.get("pid"),
                                                          time.strftime("%F %T", time.gmtime(p["start"] + st.get("tz_offset_s", 0))),
                                                          "; a deploy was running, so this is probably expected" if self.deploy_recent else
                                                          "; no deploy in the last 10 min, so this may be a crash/restart"),
                           ["old %s" % old, "new %s" % p], snap.now, cooldown=60, source=role)
            prev[role] = dict(p)

    def check_resources(self, snap):
        st, c = snap.status, self.cfg
        if "ts" not in st:
            return
        tot, av = st.get("mem_memtotal"), st.get("mem_memavailable")
        if tot and av is not None:
            pct = 100.0 * av / tot
            if pct < c["mem_urgent_avail_pct"]:
                self.cond("mem:low", URGENT, "VPS memory almost gone: %.1f%% available" % pct, "", ["MemAvailable=%d kB of %d kB" % (av, tot)])
            elif pct < c["mem_warn_avail_pct"]:
                self.cond("mem:low", WARNING, "VPS memory low: %.1f%% available" % pct, "", ["MemAvailable=%d kB of %d kB" % (av, tot)])
        total, avail = st.get("disk_root_total"), st.get("disk_root_avail")
        if total and avail is not None:
            free = 100.0 * avail / total
            ev = ["root disk: %.1f GB free of %.1f GB (%.1f%% free)" % (avail / 1e9, total / 1e9, free)]
            if free < c["disk_urgent_free_pct"]:
                self.cond("disk:low", URGENT, "VPS disk almost full: %.1f%% free" % free, "", ev)
            elif free < c["disk_warn_free_pct"]:
                self.cond("disk:low", WARNING, "VPS disk low: %.1f%% free" % free, "", ev)
        if st.get("mem_swaptotal"):
            used = 1 - st.get("mem_swapfree", 0) / st["mem_swaptotal"]
            if used > 0.5:
                self.cond("swap:high", WARNING, "VPS swap %.0f%% used" % (used * 100), "memory pressure", [])

    def check_backups(self, snap):
        c = self.cfg
        if "ts" not in snap.status:
            return
        if not snap.backups:
            self.cond("backup:none", URGENT, "no database backup files found", "backups folder is empty or unreadable", [])
            return
        name, size, mtime = snap.backups[-1]
        age_min = (snap.now - mtime) / 60.0
        ev = ["newest: %s  %d bytes  %s  (%.0f min ago)" % (name, size, time.strftime("%F %T", time.gmtime(mtime + snap.tz_offset_s)), age_min)]
        if age_min > c["backup_urgent_min"]:
            self.cond("backup:old", URGENT, "newest backup is %.0f min old" % age_min, "cron should make one every 30 min", ev)
        elif age_min > c["backup_warn_min"]:
            self.cond("backup:old", WARNING, "newest backup is %.0f min old" % age_min, "cron should make one every 30 min", ev)
        if len(snap.backups) >= 3:
            prev = [b[1] for b in snap.backups[-6:-1]]
            avg = sum(prev) / len(prev)
            if avg > 0 and size < avg * c["backup_shrink_ratio"]:
                self.cond("backup:small", WARNING, "newest backup is much smaller than usual",
                          "%d bytes vs average %d of the 5 before (backup sizes legitimately vary 0.7-2.7 MB; this fires below 20%%)" % (size, avg), ev)

    # ------------------------------------------------------------ log scanning
    def scan_log(self, name, chunk, snap):
        text = chunk.get("text", "")
        ls = self.s["logs"].setdefault(name, {})
        baseline = not ls.get("seen")
        ls["seen"] = True
        lines = [l for l in text.splitlines() if not l.startswith("#DFW-MIRROR")]
        if chunk.get("skipped"):
            self.event("skipped:" + name, WARNING, "watcher fell behind on %s" % name,
                       "%d bytes were skipped (log grew faster than the pull)" % chunk["skipped"], [], snap.now)
        role = next((r for r, f in HOST_LOGS.items() if f == name), None)
        if role:
            self.scan_host(role, name, lines, snap, baseline)
        elif name == "frontend_host.log":
            self.scan_frontend(lines, snap, baseline)
        elif name == "clanweb.log":
            self.scan_clanweb(lines, snap, baseline)
        elif name == "backup.log":
            self.scan_backup_log(lines, snap, baseline)
        elif name == "watchdog.log":
            self.scan_watchdog_log(lines, snap, baseline)
        elif name == "dbgate.log":
            self.scan_generic(name, "dbgate", lines, snap, baseline)
        elif name.endswith(".log.err"):
            self.scan_err_file(name, lines, snap, baseline)

    def scan_host(self, role, name, lines, snap, baseline):
        c, h = self.cfg, self.s["hosts"].setdefault(role, {})
        now = snap.now
        # ---- alive / error counters
        alive = [(i, ALIVE.match(l)) for i, l in enumerate(lines)]
        alive = [(i, m) for i, m in alive if m]
        if alive:
            _, m = alive[-1]
            errs, dist, upt = int(m.group(3)), int(m.group(4)), float(m.group(1))
            h["last_alive"] = lines[alive[-1][0]]
            h["last_alive_seen"] = now
            prev_e, prev_u = h.get("errors"), h.get("uptime")
            if prev_u is not None and upt < prev_u:         # host restarted: counters start again
                prev_e = 0
            if prev_e is not None and errs > prev_e and not baseline:
                delta = errs - prev_e
                sev = URGENT if delta >= c["errors_urgent_per_cycle"] else WARNING
                summ = [l for l in lines if "error summary:" in l][-4:]
                self.event("errors-rising:" + role, sev, "%s: error counter rising (+%d, total %d, %d distinct)" % (role, delta, errs, dist),
                           "errors=%d distinct=%d in the host's own alive line (policy: a failed tick is logged and the host keeps going)" % (errs, dist),
                           [lines[alive[-1][0]]] + summ, now, cooldown=600, source=name, count=delta)
            h["errors"], h["distinct"], h["uptime"] = errs, dist, upt
        # ---- exception signatures, FATAL, OOM, ticks, heap, save
        new_sigs = []
        i = 0
        while i < len(lines):
            l = lines[i]
            m = NEW_ERR.search(l)
            if m:
                trace = [l]
                j = i + 1
                while j < len(lines) and (lines[j][:1] in " \t" or lines[j].startswith(("Caused by", "java.", "\tat"))) and j - i < 14:
                    trace.append(lines[j])
                    j += 1
                self.note_sig(m.group(2), name, trace, snap, baseline, new_sigs, count=1)
                i = j
                continue
            m = SUMMARY.search(l)
            if m:
                self.note_sig(m.group(2).strip(), name, [l], snap, baseline, new_sigs, count=int(m.group(1)))
            elif SUMMARY_OTHER.search(l) and not baseline:
                self.event("sig-overflow:" + role, WARNING, "%s: errors beyond the tracked sites" % role,
                           "more than 200 distinct error sites; only counted", [l], snap.now, source=name)
            if FATAL.search(l) and "host error policy" not in l:
                mm = EXITRC.search(l)
                rc = mm.group(1) if mm else None
                why = {"3": "old fatal-on-any-error path", "4": "OutOfMemoryError / InternalError", "5": "error storm (>20 errors/s for 10 s), a save-all was attempted"}.get(rc, "")
                if not baseline:
                    self.event("fatal:%s:%s" % (role, rc or "x"), URGENT, "%s: FATAL%s" % (role, " (exit rc=%s)" % rc if rc else ""),
                               why, lines[max(0, i - 2):i + 2], snap.now, cooldown=300, source=name, ai=True)
            elif OOM.search(l) and "host error policy" not in l and not baseline:
                self.event("oom:" + role, URGENT, "%s: out of memory" % role, "OutOfMemoryError / heap exhausted", [l], snap.now, cooldown=600, source=name)
            hm = HEAP.search(l)
            if hm:
                used, mx = (hm.group(1), hm.group(2)) if hm.group(1) else (hm.group(3), hm.group(4))
                ratio = int(used) / max(1, int(mx))
                hist = self.s["heap"].setdefault(role, [])
                hist.append(round(ratio, 3))
                del hist[:-3]
                h["heap_line"] = l
            tm = TICK.search(l)
            if tm and not baseline:
                hz, target, late, work = float(tm.group(1)), int(tm.group(2)), float(tm.group(6)), float(tm.group(5))
                r = hz / target if target else 1
                if role not in ("gl", "ai"):
                    # stats / gld / webgate tick with ~0 ms of work; a low Hz there is timer jitter on the VPS, not game lag
                    if r < c["tick_warn_ratio"]:
                        self.event("tick:" + role, INFO, "%s: tick rate %.1f Hz of %d (host does no game work)" % (role, hz, target),
                                   "non-gameplay host; informational", [l], snap.now, cooldown=21600, source=name)
                elif r < c["tick_urgent_ratio"]:
                    self.event("tick:" + role, URGENT, "%s: tick rate %.1f Hz of %d target" % (role, hz, target), "the game is running slow", [l], snap.now, source=name)
                elif r < c["tick_warn_ratio"] or late > c["tick_late_ms"] or work > 0.8 * 1000.0 / max(1, target):
                    self.event("tick:" + role, WARNING, "%s: tick lag (%.1f Hz of %d, lateness %.1f ms, work %.1f ms)" % (role, hz, target, late, work),
                               "", [l], snap.now, source=name)
            sm = SAVE_RESULT.search(l)
            if sm:
                res, secs = sm.group(3), float(sm.group(4))
                if res != "OK" and not baseline:
                    self.event("save:fail", URGENT, "save-all FAILED (%s)" % role, "result=%s after %.1f s" % (res, secs), [l], snap.now, cooldown=300, source=name, ai=True)
                elif secs > c["save_slow_s"] and not baseline:
                    self.event("save:slow", WARNING, "save-all slow: %.1f s (%s)" % (secs, role), "", [l], snap.now, source=name)
                else:
                    self.s["save"]["last_ok"] = snap.now
            elif SAVE_OK_LINE.search(l):
                self.s["save"]["last_ok"] = snap.now
            elif SAVE_FAIL.search(l) and not SAVE_NOISE.search(l) and not NEW_ERR.search(l) and "saverelay: requests=" not in l and not baseline:
                self.event("save:fail-line", URGENT, "possible save failure (%s)" % role, "", [l], snap.now, cooldown=300, source=name, ai=True)
            i += 1
        self.emit_new_sigs(new_sigs, snap, baseline)
        if role == "ai":
            self.scan_spawn_lines(lines, name, snap, baseline, h)
        hist = self.s["heap"].get(role)
        if hist:
            n = len(hist)
            if n >= 3 and min(hist) >= c["heap_urgent"]:
                self.cond("heap:" + role, URGENT, "%s: heap %.0f%% full on 3 samples in a row" % (role, hist[-1] * 100), "", [h.get("heap_line", "")], source=name)
            elif n >= 2 and min(hist[-2:]) >= c["heap_warn"]:
                self.cond("heap:" + role, WARNING, "%s: heap %.0f%% full" % (role, hist[-1] * 100), "", [h.get("heap_line", "")], source=name)
        # link flapping on game hosts is covered by frontend / dbgate rules

    # ------------------------------------------------------------ spawn health (AI node)
    def scan_spawn_lines(self, lines, name, snap, baseline, h):
        fails = [l for l in lines if SPAWN_FAIL.search(l)]
        for l in reversed(lines):
            m = SPAWNH.search(l)
            if m:
                states = {k.strip(): int(v) for k, v in re.findall(r"([^{},=]+)=(\d+)", m.group(3))}
                stuck = sum(v for k, v in states.items() if "WAITING_UNREG" in k or "WAITING_REG" in k)
                h["spawn"] = {"at": snap.now, "points": int(m.group(1)), "players": int(m.group(2)), "failing": int(m.group(4)),
                              "causes": m.group(5), "stuck": stuck, "line": l}
                break
        if len(fails) >= self.cfg["spawn_fail_burst"] and not baseline:
            self.event("spawn-fail-burst", WARNING, "ai: %d spawnpoints failed this cycle (player in range, no monsters for 3 min)" % len(fails),
                       "causes: " + ", ".join(sorted(set(SPAWN_FAIL.search(l).group(2) for l in fails))), fails, snap.now, source=name)

    def check_spawns(self, snap):
        c = self.cfg
        sp = self.s["hosts"].get("ai", {}).get("spawn")
        if not sp or snap.now - sp["at"] > c["spawn_line_max_age_s"]:
            return
        if sp["failing"] >= c["spawn_fail_urgent"]:
            self.cond("spawn-failing", URGENT, "ai: %d spawnpoints have a player in range but no monsters" % sp["failing"],
                      "causes " + sp["causes"] + "; /spawninfo in game shows the ones near you", [sp["line"]], source="dfhost_ai_live.log")
        elif sp["failing"] >= c["spawn_fail_warn"]:
            self.cond("spawn-failing", WARNING, "ai: %d spawnpoints have a player in range but no monsters" % sp["failing"],
                      "causes " + sp["causes"] + "; /spawninfo in game shows the ones near you", [sp["line"]], source="dfhost_ai_live.log")
        if sp["stuck"] >= c["spawn_stuck_warn"]:
            self.cond("spawn-sensors-stuck", WARNING, "ai: %d spawnpoint sensors stuck (WAITING_REG / WAITING_UNREG)" % sp["stuck"],
                      "spawnpoints whose sensor never finished (de)registering never see players again", [sp["line"]], source="dfhost_ai_live.log")

    def note_sig(self, sig, logname, evidence, snap, baseline, new_sigs, count=1):
        sigs = self.s["sigs"]
        e = sigs.get(sig)
        if e is None:
            e = sigs[sig] = {"first": snap.now, "count": 0, "log": logname, "baseline": baseline, "example": clip(evidence, self.cfg)}
            if not baseline:
                new_sigs.append((sig, evidence, count))
            else:
                self.baseline_new += 1
        e["count"] += count
        e["last"] = snap.now

    def emit_new_sigs(self, new_sigs, snap, baseline):
        cap = self.cfg["max_new_sigs_per_cycle"]
        done = getattr(self, "_sig_emitted", 0)
        for sig, ev, count in new_sigs:
            if done >= cap:
                self.event("sig-flood", WARNING, "many new error signatures at once", "more than %d new signatures in one cycle; see the events log" % cap, [sig], snap.now, cooldown=300)
                break
            self.add(key="sig:" + sig, sev=WARNING, title="New error signature: %s" % sig[:140], detail="first time this exact class + top frame is seen",
                     evidence=ev, kind="event", ai=True, count=count, source=self.s["sigs"][sig]["log"])
            done += 1
        self._sig_emitted = done

    def scan_generic(self, name, label, lines, snap, baseline):
        new_sigs = []
        i = 0
        while i < len(lines):
            l = lines[i]
            if "alive:" in l or "host error policy" in l or "link down" in l:
                i += 1
                continue
            m = EXC.search(l)
            if m and not GENERIC_NOISE.search(l):
                frame = None
                for j in range(i + 1, min(len(lines), i + 8)):
                    fm = FRAME.match(lines[j])
                    if fm:
                        frame = fm.group(1)
                        break
                    if lines[j][:1] not in " \t":
                        break
                sig = "%s @ %s" % (m.group(1).split(".")[-1], frame) if frame else "%s: %s" % (m.group(1).split(".")[-1], norm_line(l.split(m.group(1), 1)[-1]))
                self.note_sig("%s: %s" % (label, sig), name, lines[i:i + 8], snap, baseline, new_sigs)
            elif GENERIC_BAD.search(l) and not GENERIC_NOISE.search(l):
                self.note_sig("%s: %s" % (label, norm_line(l)), name, [l], snap, baseline, new_sigs)
            if FATAL.search(l) and not baseline and "host error policy" not in l:
                self.event("fatal:" + label, URGENT, "%s: FATAL line" % label, "", [l], snap.now, cooldown=300, source=name, ai=True)
            i += 1
        self.emit_new_sigs(new_sigs, snap, baseline)

    def scan_err_file(self, name, lines, snap, baseline):
        """stderr of a host: a trace is a non-indented first line followed by '\tat' frames"""
        new_sigs = []
        for i, l in enumerate(lines):
            if l[:1] in " \t" or not l.strip() or l.startswith(("Caused by", "Suppressed", "...")):
                continue
            frame = None
            for j in range(i + 1, min(len(lines), i + 6)):
                fm = FRAME.match(lines[j])
                if fm:
                    frame = fm.group(1)
                    break
            if frame:
                self.note_sig("stderr %s: %s @ %s" % (name.split("_console")[0], norm_line(l)[:100], frame), name, lines[i:i + 8], snap, baseline, new_sigs)
        self.emit_new_sigs(new_sigs, snap, baseline)

    def scan_backup_log(self, lines, snap, baseline):
        for l in lines:
            if BACKUP_BAD.search(l) and not l.startswith(("backup ", "pruned ")) and not baseline:
                self.event("backup:log", URGENT, "backup job reported a problem", "", [l], snap.now, cooldown=1800, source="backup.log", ai=True)

    def scan_watchdog_log(self, lines, snap, baseline):
        """linux/watchdog.sh (Source/notes/stats_oom_watchdog.md): RESTART / ALERT (host held) / failed check are urgent"""
        if baseline:
            return
        for l in lines:
            if "[dry-run]" in l:
                continue
            m = re.search(r"watchdog: RESTART (\S+(?: \S+)*?) \(", l)
            if m:
                self.event("watchdog:restart:" + m.group(1).replace(" ", ","), URGENT, "watchdog restarted %s" % m.group(1),
                           "a host was DOWN and was restarted automatically", [l], snap.now, cooldown=60, source="watchdog.log", ai=True)
            elif "watchdog: ALERT" in l:
                m2 = re.search(r"ALERT (\S+)", l)
                h = m2.group(1) if m2 else "?"
                self.event("watchdog:alert:" + h, URGENT, "watchdog gave up on %s (held, needs a human)" % h, "", [l],
                           snap.now, cooldown=1800, source="watchdog.log")
            elif "watchdog: restart rc=" in l and ("NOT READY" in l or not re.search(r"rc=0;", l)):
                self.event("watchdog:failed", URGENT, "watchdog restart did not come up cleanly", "", [l], snap.now,
                           cooldown=300, source="watchdog.log")

    # ------------------------------------------------------------ frontend / clanweb
    def scan_frontend(self, lines, snap, baseline):
        c, fe = self.cfg, self.s["fe"]
        reports = []
        link_downs = []
        refused = None
        for l in lines:
            m = FE_REPORT.search(l)
            if m:
                reports.append((l, int(m.group(1)), dict((n, s) for n, s in FE_LINK.findall(m.group(2)))))
            m = FE_REFUSED.search(l)
            if m and "services:" in l:
                refused = int(m.group(1))
            if LINK_DOWN.search(l) and "node link" in l:
                link_downs.append(l)
        if refused is not None:
            prev = fe.get("refused")
            if prev is not None and refused > prev and not baseline:
                self.event("fe:refused", WARNING, "frontend refused %d connection(s)/login(s)" % (refused - prev), "", [l for l in lines if "refused;" in l][-2:], snap.now, source="frontend_host.log")
            fe["refused"] = refused
        prev_clients = fe.get("clients")
        for l, n, links in reports:
            if prev_clients is not None and not baseline:
                drop = prev_clients - n
                if drop >= max(c["disconnect_min"], int(prev_clients * c["disconnect_ratio"] + 0.999)):
                    self.event("fe:disconnects", WARNING, "player disconnect spike: %d -> %d clients" % (prev_clients, n),
                               "clients online fell by %d between two frontend reports" % drop, [l], snap.now, cooldown=300, source="frontend_host.log")
            prev_clients = n
            fe["last_report_ts"] = ts_of(l, snap.tz_offset_s) or snap.now
            fe["last_report"] = l
            for node, st in links.items():
                k = "node" + node
                self.s["down"]["fe-" + k] = self.s["down"].get("fe-" + k, 0) + 1 if st == "down" else 0
        if reports:
            fe["clients"] = reports[-1][1]
            fe["peak"] = max(fe.get("peak", 0), reports[-1][1])
        if len(link_downs) >= c["link_down_warn"] and not baseline and not self.restarted_roles:
            self.event("fe:links", WARNING, "frontend node links dropping (%d in this cycle)" % len(link_downs), "", link_downs[-4:], snap.now, cooldown=600, source="frontend_host.log")

    def check_frontend_state(self, snap):
        fe, c = self.s["fe"], self.cfg
        for k, v in list(self.s["down"].items()):
            if k.startswith("fe-node") and v >= 2:
                # node101/102/300/400 are game hosts; the frontend reports them 'down' while they restart
                self.cond("fe:" + k[3:], WARNING if self.deploy_recent else URGENT, "frontend sees %s down (%d reports in a row)" % (k[3:], v), "", [fe.get("last_report", "")], source="frontend_host.log")
        if fe.get("last_report_ts") and snap.status.get("proc", {}).get("frontend"):
            if snap.now - fe["last_report_ts"] > c["fe_report_silent_s"]:
                self.cond("fe:silent", WARNING, "frontend has not printed its 60-s report for %d min" % ((snap.now - fe["last_report_ts"]) // 60), "", [fe.get("last_report", "")], source="frontend_host.log")

    def scan_clanweb(self, lines, snap, baseline):
        c, fe = self.cfg, self.s["fe"]
        last = None
        for l in lines:
            m = CW_REPORT.search(l)
            if m:
                last = (l, [int(x) for x in m.groups()])
        if not last:
            return
        l, (timeouts, registered, logins, fails, pwch, rate) = last
        cur = {"timeouts": timeouts, "fails": fails, "rate": rate, "logins": logins, "registered": registered}
        prev = fe.get("cw")
        if prev and not baseline:
            def d(k):
                return cur[k] - prev[k] if cur[k] >= prev[k] else cur[k]     # counter reset after a restart
            if d("fails") >= c["login_fail_urgent"]:
                self.event("web:loginfail", URGENT, "login failure spike: +%d on the web gate" % d("fails"), "possible password guessing", [l], snap.now, cooldown=600, source="clanweb.log")
            elif d("fails") >= c["login_fail_warn"]:
                self.event("web:loginfail", WARNING, "login failures: +%d on the web gate" % d("fails"), "", [l], snap.now, cooldown=600, source="clanweb.log")
            if d("rate") >= 1:
                self.event("web:ratelimit", WARNING, "web gate rate limiter fired (+%d)" % d("rate"), "someone is hammering registration/login", [l], snap.now, cooldown=600, source="clanweb.log")
            if d("timeouts") >= 1:
                self.event("web:timeouts", WARNING, "web gate requests timed out (+%d)" % d("timeouts"), "", [l], snap.now, cooldown=600, source="clanweb.log")
        fe["cw"] = cur
        fe["cw_line"] = l
        self.scan_generic("clanweb.log", "clanweb", [x for x in lines if "clanweb report" not in x], snap, baseline)

    # ------------------------------------------------------------ cross checks
    def check_stalls(self, snap):
        c = self.cfg
        if "ts" not in snap.status or snap.now - snap.status["ts"] > c["snapshot_stale_s"]:
            return
        for role, fname in HOST_LOGS.items():
            if role not in snap.status["proc"]:
                continue
            info = snap.ls.get(fname)
            if not info:
                continue
            quiet = snap.now - info[1]
            if quiet > c["stall_s"]:
                self.cond("stall:" + role, URGENT, "host %s is running but silent for %d s" % (role, quiet),
                          "no log output; the 'alive:' line should come every 30 s. The process may be hung or in a long GC.",
                          [self.s["hosts"].get(role, {}).get("last_alive", "(no alive line seen)")], source=fname)

    def check_save_age(self, snap):
        c = self.cfg
        last = self.s["save"].get("last_ok")
        gld = snap.status.get("proc", {}).get("gld")
        if not last or not gld or "ts" not in snap.status:
            return
        if snap.now - gld.get("start", 0) < 900:
            return
        age = snap.now - last
        if age > c["save_urgent_s"]:
            self.cond("save:stale", URGENT, "no completed save-all for %d min" % (age // 60), "periodic save should complete every 5 min", [])
        elif age > c["save_warn_s"]:
            self.cond("save:stale", WARNING, "no completed save-all for %d min" % (age // 60), "periodic save should complete every 5 min", [])

    def check_deploys(self, snap):
        d = self.s["deploys"]
        for name, (size, mtime) in snap.deploys.items():
            old = d.get(name)
            text = snap.deploy_text.get(name)
            if text is None:
                continue
            lines = text.splitlines()
            baseline = old is None
            if baseline and snap.now - mtime > 6 * 3600:
                d[name] = {"mtime": mtime, "nlines": len(lines)}
                continue
            start = 0 if baseline else old["nlines"]
            new = lines[start:] if start <= len(lines) else lines
            for l in new:
                rc = DEPLOY_RC.search(l)
                kind = None
                if rc:
                    kind = "rc=" + rc.group(1)
                elif DEPLOY_ROLLBACK.search(l):
                    kind = "rollback"
                elif DEPLOY_FAIL.search(l):
                    kind = "fail"
                if kind:
                    title = "deploy %s: %s" % (name.split(".")[0], "rolled back" if kind == "rollback" else (
                        "script finished with " + kind if kind.startswith("rc") else "error reported"))
                    self.event("deploy:%s:%s" % (name, kind), URGENT, title, "from the deploy script's own log", [l], snap.now,
                               cooldown=3600, source=name, ai=True)
            d[name] = {"mtime": mtime, "nlines": len(lines)}

    def deploys_to_fetch(self, snap):
        out = []
        for name, (size, mtime) in snap.deploys.items():
            old = self.s["deploys"].get(name)
            if old is None or old.get("mtime") != mtime:
                out.append(name)
        return out[:6]
