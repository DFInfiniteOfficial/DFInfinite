"""Rule tests with recorded/synthetic log snippets. Run: python -m unittest discover -s tests   (from Source/logwatch)
Snippets marked REAL were copied from the live VPS logs on 2026-10-23; the others follow the exact format strings of
HostErrorPolicy.java / SaveRelay.java (see Source/server_host/src/dfhost)."""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
from dfwatch.rules import (Engine, Snapshot, parse_status, parse_backups, URGENT, WARNING, INFO, HOST_LOGS)  # noqa: E402

NOW = 1792724000
STATUS_OK = """ts=%d
host_time=2026-10-23 02:53:20 +0000
uptime_s=77000
mem_memtotal=24026876
mem_memavailable=16134860
mem_swaptotal=4194300
mem_swapfree=4186316
disk_root_total=206900281344
disk_root_used=43762315264
disk_root_avail=163121188864
svc_dfi=active
svc_dfi-master=active
svc_dfi-panel=active
""" % (NOW - 20) + "".join("proc_%s=pid:%d start:%d rss_kb:200000\n" % (r, 100 + i, NOW - 5000)
                           for i, r in enumerate(["frontend", "dbgate", "clanweb", "stats", "gl", "gld", "ai", "webgate"]))

ALIVE = "[host %7.3f t%d] alive: ticks=%d sent=0 unknownSent=0 queued msgs=0 | mcpos: calls=0 entries=0 sent=0 dropped=0 remoteMovesIn=0 | errors=%d distinct=%d"
# REAL
ALIVE_REAL = "[host 2482.418 t106501] alive: ticks=106500 sent=79675 unknownSent=0 queued msgs=0 | link frames out +62205 in +3684 (total out=4507174 in=289618) | mcpos: calls=12 entries=15 sent=15 dropped=0 remoteMovesIn=85 | errors=0 distinct=0"


def snap(status=STATUS_OK, logs=None, backups=None, deploys=None, deploy_text=None, ls=None, now=NOW):
    st = parse_status(status)
    if backups is None:
        backups = [("b%d.tar.gz" % i, 2000000, now - 1800 * (3 - i) - 100) for i in range(3)]
    sl = {}
    for n, t in (logs or {}).items():
        sl[n] = {"text": t, "mtime": now - 5, "stream": 1, "skipped": 0}
    if ls is None:
        ls = {f: (1000, now - 10, 1) for f in HOST_LOGS.values()}
    return Snapshot(now=now, status=st, backups=backups, deploys=deploys or {}, logs=sl, deploy_text=deploy_text or {}, ls=ls,
                    tz_offset_s=0)


def run(state, **kw):
    e = Engine(state)
    a = e.run(snap(**kw))
    return a, e


def keys(alerts):
    return [a.key for a in alerts]


def warmed(extra_logs=None):
    """state after a first (baseline) cycle with a quiet system"""
    st = {}
    logs = {f: "" for f in HOST_LOGS.values()}
    logs.update({"frontend_host.log": "", "clanweb.log": "", "dbgate.log": "", "backup.log": ""})
    logs["dfhost_gl_live.log"] = ALIVE_REAL + "\n"
    logs.update(extra_logs or {})
    run(st, logs=logs)
    return st


class StatusParsing(unittest.TestCase):
    def test_parse(self):
        s = parse_status(STATUS_OK)
        self.assertEqual(s["svc"]["dfi"], "active")
        self.assertEqual(s["proc"]["gl"]["pid"], 104)
        self.assertEqual(s["tz_offset_s"], 0)

    def test_backups(self):
        self.assertEqual(parse_backups("a.tar.gz 10 100\nb.tar.gz 20 200\n")[-1], ("b.tar.gz", 20, 200))


class QuietSystem(unittest.TestCase):
    def test_no_alerts_when_healthy(self):
        a, _ = run({}, logs={"dfhost_gl_live.log": ALIVE_REAL + "\n"})
        self.assertEqual(a, [])


class HostRules(unittest.TestCase):
    def test_host_down_needs_two_snapshots(self):
        st = warmed()
        s1 = STATUS_OK.replace("proc_ai=pid:106", "x=")
        s1 = "\n".join(l for l in STATUS_OK.splitlines() if not l.startswith("proc_ai=")) + "\n"
        a, _ = run(st, status=s1)
        self.assertNotIn("down:ai", keys(a))
        s2 = s1.replace("ts=%d" % (NOW - 20), "ts=%d" % (NOW + 40))
        a, _ = run(st, status=s2, now=NOW + 60)
        self.assertIn("down:ai", keys(a))
        self.assertEqual([x for x in a if x.key == "down:ai"][0].sev, URGENT)

    def test_restart_detected_by_new_start_time(self):
        st = warmed()
        s = STATUS_OK.replace("proc_gl=pid:104 start:%d" % (NOW - 5000), "proc_gl=pid:999 start:%d" % (NOW - 30))
        a, _ = run(st, status=s)
        self.assertIn("restart:gl", keys(a))

    def test_service_not_active(self):
        a, _ = run({}, status=STATUS_OK.replace("svc_dfi-panel=active", "svc_dfi-panel=failed"))
        self.assertIn("svc:dfi-panel", keys(a))

    def test_silent_host_is_urgent(self):
        ls = {f: (1000, NOW - 10, 1) for f in HOST_LOGS.values()}
        ls["dfhost_ai_live.log"] = (1000, NOW - 400, 1)
        a, _ = run({}, ls=ls)
        self.assertIn("stall:ai", keys(a))

    def test_spawn_health(self):
        st = warmed({"dfhost_ai_live.log": ""})
        ok = "[host 600.0 t1] spawnhealth: spawnpoints=2198 players=1 {active=1, idle=1725, idle:linked=469} | failing now=0 {} | failure episodes since start=0 {} | monsters alive=4"
        a, _ = run(st, logs={"dfhost_ai_live.log": ok + chr(10)})
        self.assertFalse([x for x in a if x.key.startswith("spawn")])
        bad = ("[host 660.0 t2] spawnhealth: FAIL s30_spawns_01 cause=linked-rotation state=waiting:linked x" + chr(10) +
               "[host 661.0 t2] spawnhealth: spawnpoints=2198 players=1 {idle=1361, idle:sensor-WAITING_UNREG=366, waiting:linked=1} | failing now=3 {linked-rotation=3} | x")
        a, _ = run(st, logs={"dfhost_ai_live.log": bad + chr(10)})
        k = {x.key: x for x in a}
        self.assertEqual(k["spawn-failing"].sev, WARNING)
        self.assertIn("spawn-sensors-stuck", k)

    def test_errors_rising(self):
        st = warmed()
        l1 = ALIVE % (2500.0, 100001, 100000, 3, 1)
        a, _ = run(st, logs={"dfhost_gl_live.log": ALIVE % (2480, 99000, 99000, 0, 0) + "\n" + l1 + "\n"})
        k = [x for x in a if x.key == "errors-rising:gl"]
        self.assertEqual(len(k), 1)
        self.assertEqual(k[0].sev, WARNING)
        self.assertEqual(k[0].count, 3)

    def test_errors_storm_is_urgent(self):
        st = warmed()
        a, _ = run(st, logs={"dfhost_gl_live.log": ALIVE % (2500.0, 100001, 100000, 900, 2) + "\n"})
        self.assertEqual([x for x in a if x.key == "errors-rising:gl"][0].sev, URGENT)

    def test_counter_reset_after_restart_not_a_rise(self):
        st = warmed()
        run(st, logs={"dfhost_gl_live.log": ALIVE % (2500.0, 100001, 100000, 5, 1) + "\n"})
        a, _ = run(st, logs={"dfhost_gl_live.log": ALIVE % (30.0, 100001, 1000, 0, 0) + "\n"})
        self.assertNotIn("errors-rising:gl", keys(a))

    def test_fatal_and_exit_rc(self):
        st = warmed()
        log = "FATAL OutOfMemoryError ctx: java.lang.OutOfMemoryError: Java heap space - exiting so the stack restarts the host (error 1)\n[host 1.0 t5] dfhost exiting rc=4\n"
        a, _ = run(st, logs={"dfhost_gl_live.log": log})
        ks = keys(a)
        self.assertTrue(any(k.startswith("fatal:gl") for k in ks))
        self.assertTrue(all(x.sev == URGENT for x in a if x.key.startswith("fatal")))

    def test_new_error_signature_once(self):
        st = warmed()
        log = ("[host 100.0 t2500] ERROR #1 (new: java.lang.ClassCastException @ ewt.a(SourceFile:77)) [mode=9 tick=2500 loop=2500] - the host keeps running; repeats are summarised every 60 s\n"
               "java.lang.ClassCastException: x cannot be cast to y\n\tat ewt.a(SourceFile:77)\n\tat gcw.bbk(SourceFile:12)\n")
        a, _ = run(st, logs={"dfhost_gl_live.log": log})
        sig = [x for x in a if x.key.startswith("sig:")]
        self.assertEqual(len(sig), 1)
        self.assertTrue(sig[0].ai)
        self.assertIn("ewt.a", sig[0].key)
        self.assertTrue(any("ClassCastException" in e for e in sig[0].evidence))
        # same signature again (summary line): no new alert
        again = "[host 160.0 t4000] error summary: 48 x java.lang.ClassCastException @ ewt.a(SourceFile:77) in the last ~60 s (total 49, first 60 s ago) x\n"
        a, _ = run(st, logs={"dfhost_gl_live.log": again})
        self.assertEqual([x for x in a if x.key.startswith("sig:")], [])
        self.assertEqual(st["sigs"]["java.lang.ClassCastException @ ewt.a(SourceFile:77)"]["count"], 49)

    def test_baseline_signatures_are_silent(self):
        log = "[host 100.0 t2500] ERROR #1 (new: java.lang.ClassCastException @ ewt.a(SourceFile:77)) ctx - the host keeps running; repeats are summarised every 60 s\n\tat ewt.a(SourceFile:77)\n"
        a, e = run({}, logs={"dfhost_gl_live.log": log})
        self.assertEqual([x for x in a if x.key.startswith("sig:")], [])
        self.assertEqual(e.baseline_new, 1)

    def test_oom(self):
        st = warmed()
        a, _ = run(st, logs={"dfhost_ai_live.log": "java.lang.OutOfMemoryError: Java heap space\n"})
        self.assertIn("oom:ai", keys(a))

    def test_heap_near_limit(self):
        st = warmed()
        l = "[host 99.0 t1] static world: resident 0 level(s) | heap 5300/5461 MB | 6852 type\n"
        run(st, logs={"dfhost_gl_live.log": l})
        a, _ = run(st, logs={"dfhost_gl_live.log": l})
        self.assertIn("heap:gl", keys(a))

    def test_tick_lag(self):
        st = warmed()
        l = "   tick: 17.0 Hz measured (target 25, 2448 ticks in 98 s, work 1.7 ms/tick, mean lateness 0.3 ms, late 13, resyncs 2)\n"
        a, _ = run(st, logs={"dfhost_gl_live.log": l})
        self.assertEqual([x for x in a if x.key == "tick:gl"][0].sev, URGENT)
        # REAL healthy line
        st = warmed()
        ok = "   tick: 25.0 Hz measured (target 25, 14033 ticks in 561 s, work 1.7 ms/tick, mean lateness 0.3 ms, late 13, resyncs 2)\n"
        a, _ = run(st, logs={"dfhost_gl_live.log": ok})
        self.assertNotIn("tick:gl", keys(a))

    def test_stats_host_tick_jitter_is_only_info(self):
        st = warmed()
        # REAL line from the live stats host (work 0.0 ms, 18.7 Hz): timer jitter, not game lag
        l = "   tick: 18.7 Hz measured (target 25, 1337 ticks in 71 s, work 0.0 ms/tick, mean lateness 1.8 ms, late 1520, resyncs 221)\n"
        a, _ = run(st, logs={"dfhost_gl102_live.log": l})
        self.assertEqual([x.sev for x in a if x.key == "tick:stats"], [INFO])

    def test_backup_size_swing_is_normal(self):
        # REAL sizes from the live VPS: 0.69, 1.5, 1.8, 2.7, 0.78 MB are all normal
        b = [("a", 691015, NOW - 9000), ("b", 1557004, NOW - 7200), ("c", 1848637, NOW - 5400), ("d", 2706159, NOW - 3600), ("e", 785128, NOW - 100)]
        a, _ = run({}, backups=b)
        self.assertNotIn("backup:small", keys(a))

    def test_save_failure_and_slow(self):
        st = warmed()
        l = "[host 5.0 t9] saverelay: save-all FAILED token=3 result=TIMEOUT reason=gld silent at=2026-10-23 03:00:00 seconds=31.0\n"
        a, _ = run(st, logs={"dfhost_gld_live.log": l})
        self.assertEqual([x for x in a if x.key == "save:fail"][0].sev, URGENT)
        st = warmed()
        l = "[host 5.0 t9] saverelay: save-all OK token=4 result=OK at=2026-10-23 03:00:00 seconds=45.2\n"
        a, _ = run(st, logs={"dfhost_gld_live.log": l})
        self.assertIn("save:slow", keys(a))

    def test_real_save_lines_are_quiet(self):
        st = warmed()
        l = ("[java 2520.881 t108171] (3) [SFGLPersistenceManager] printStatus: Setup completed:true Starting up:false Startup completed:true Saving:false SaveAllWorker:lbj: Type GAMELOGIC_SERVER_SAVE_ALL Working false Completed true\n"
             "[java 2520.9 t108172] (6) [SFGLDPersistenceManager] handlePersistenceManagerSaveAllRequest(): Periodic save completed.\n"
             "[host 3.708 t2] saverelay: armed - request file /opt/dfi/data/dfhost_gld_live.saveall.request (interval now 300.0 s)\n")
        a, _ = run(st, logs={"dfhost_gld_live.log": l})
        self.assertEqual(a, [])

    def test_save_stale(self):
        st = warmed()
        st["save"]["last_ok"] = NOW - 3000
        a, _ = run(st)
        self.assertEqual([x for x in a if x.key == "save:stale"][0].sev, URGENT)

    def test_real_noise_lines_do_not_create_signatures(self):
        real = ("   navmesh queries: spawn-point requests=1 (empty=0, points=5) | inside=1 outside=0 | nav paths ready=3 noSource=0 noDest=0 noConnection=0 | random paths ready=5 failed=0\n"
                "   agc    seen=1401    answered=1401    nonOK=0       noResponse=0       unknown=0\n"
                "   shooter: active=0 launched=3 (physics=0 straight=3) errors=0 gravity=9.81\n")
        st = warmed()
        a, _ = run(st, logs={"dfhost_gl_live.log": real})
        self.assertEqual(a, [])


class FrontendRules(unittest.TestCase):
    def rep(self, n, t="02:47:56", links="node101 up in=1 out=75, node102 up in=4 out=14, node300 up in=14317 out=19278, node400 up in=0 out=78"):
        return "2026-10-23 %s.789 [fe] frontend report: %d client(s), links: %s\n" % (t, n, links)

    def test_disconnect_spike(self):
        st = warmed()
        run(st, logs={"frontend_host.log": self.rep(10)})
        a, _ = run(st, logs={"frontend_host.log": self.rep(3, "02:48:56")})
        self.assertIn("fe:disconnects", keys(a))

    def test_small_drop_is_quiet(self):
        st = warmed()
        run(st, logs={"frontend_host.log": self.rep(2)})
        a, _ = run(st, logs={"frontend_host.log": self.rep(1, "02:48:56")})
        self.assertNotIn("fe:disconnects", keys(a))

    def test_node_down_two_reports(self):
        st = warmed()
        down = "node101 down in=0 out=0, node300 up in=1 out=1"
        run(st, logs={"frontend_host.log": self.rep(1, links=down)})
        a, _ = run(st, logs={"frontend_host.log": self.rep(1, "02:48:56", links=down)})
        self.assertIn("fe:node101", keys(a))

    def cw(self, fails, rate=0, t="02:48:02"):
        return ("2026-10-23 %s.492 clanweb report: requests=3 answered=3 timeouts=0 doubles=0 links=node105 up in=3 out=3; "
                "accounts: registered=0 logins=1 loginFailures=%d passwordChanges=0 rateLimited=%d patchFiles=1\n" % (t, fails, rate))

    def test_login_failure_spike(self):
        st = warmed()
        run(st, logs={"clanweb.log": self.cw(0)})
        a, _ = run(st, logs={"clanweb.log": self.cw(25, 2, "02:49:02")})
        w = [x for x in a if x.key == "web:loginfail"]
        self.assertEqual(w[0].sev, URGENT)
        self.assertIn("web:ratelimit", keys(a))

    def test_real_clanweb_line_quiet(self):
        real = "2026-10-23 02:47:02.491 clanweb report: requests=3 answered=3 timeouts=0 doubles=0 links=node105 up in=3 out=3; accounts: registered=0 logins=1 loginFailures=0 passwordChanges=0 rateLimited=0 patchFil\n"
        # the live line is cut in the file listing above; the full line ends with patchFiles=...
        st = warmed()
        run(st, logs={"clanweb.log": real.replace("patchFil", "patchFiles=1")})
        a, _ = run(st, logs={"clanweb.log": real.replace("patchFil", "patchFiles=1")})
        self.assertEqual(a, [])


class BackupDiskRules(unittest.TestCase):
    def test_backup_old(self):
        b = [("a", 2000000, NOW - 3000), ("b", 2000000, NOW - 2900)]
        a, _ = run({}, backups=b)
        x = [y for y in a if y.key == "backup:old"][0]
        self.assertEqual(x.sev, WARNING)
        b = [("a", 2000000, NOW - 9000), ("b", 2000000, NOW - 8000)]
        a, _ = run({}, backups=b)
        self.assertEqual([y for y in a if y.key == "backup:old"][0].sev, URGENT)

    def test_backup_ok_at_44_min(self):
        b = [("a", 2000000, NOW - 44 * 60)]
        a, _ = run({}, backups=b)
        self.assertNotIn("backup:old", keys(a))

    def test_backup_shrunk(self):
        b = [("a", 2000000, NOW - 5400), ("b", 2100000, NOW - 3600), ("c", 2200000, NOW - 1800), ("d", 90000, NOW - 60)]
        a, _ = run({}, backups=b)
        self.assertIn("backup:small", keys(a))

    def test_disk_low(self):
        s = STATUS_OK.replace("disk_root_avail=163121188864", "disk_root_avail=20000000000")
        a, _ = run({}, status=s)
        self.assertEqual([x for x in a if x.key == "disk:low"][0].sev, WARNING)
        s = STATUS_OK.replace("disk_root_avail=163121188864", "disk_root_avail=9000000000")
        a, _ = run({}, status=s)
        self.assertEqual([x for x in a if x.key == "disk:low"][0].sev, URGENT)

    def test_memory_low(self):
        s = STATUS_OK.replace("mem_memavailable=16134860", "mem_memavailable=900000")
        a, _ = run({}, status=s)
        self.assertEqual([x for x in a if x.key == "mem:low"][0].sev, URGENT)


class DeployRules(unittest.TestCase):
    D = {"20261023_x.apply.log": (100, NOW - 120)}

    def test_rc_nonzero(self):
        t = "2026-10-23 03:00:00 DONE check rc=0\n2026-10-23 03:01:00 stack check rc=2\n"
        a, _ = run({}, deploys=self.D, deploy_text={"20261023_x.apply.log": t})
        x = [y for y in a if y.key.startswith("deploy:")]
        self.assertEqual(len(x), 1)
        self.assertIn("rc=2", x[0].title)

    def test_rollback(self):
        t = "rolling back to 20261023_x\n"
        a, _ = run({}, deploys=self.D, deploy_text={"20261023_x.apply.log": t})
        self.assertTrue(any("rolled back" in y.title for y in a))

    def test_clean_deploy_quiet(self):
        t = ("2026-10-23 01:05:56 READY: all 8 hosts (30 s)\ndfhost/HostErrorPolicy.class: OK\n2026-10-23 01:06:41 DONE check rc=0\n")
        a, _ = run({}, deploys=self.D, deploy_text={"20261023_x.apply.log": t})
        self.assertEqual([y for y in a if y.key.startswith("deploy:")], [])

    def test_old_deploys_baselined_silently(self):
        d = {"old.apply.log": (100, NOW - 86400)}
        a, _ = run({}, deploys=d, deploy_text={"old.apply.log": "stack check rc=3\n"})
        self.assertEqual([y for y in a if y.key.startswith("deploy:")], [])

    def test_no_repeat_on_same_lines(self):
        st = {}
        t = "stack check rc=2\n"
        run(st, deploys=self.D, deploy_text={"20261023_x.apply.log": t})
        a, _ = run(st, deploys=self.D, deploy_text={"20261023_x.apply.log": t})
        self.assertEqual([y for y in a if y.key.startswith("deploy:")], [])


class GenericErrors(unittest.TestCase):
    def test_real_stderr_trace_is_baselined_then_new_one_alerts(self):
        real = ("kfc: DocumentName='/opt/dfi/data/dev/./dfdata/xml-files/server/skillmeditation/skillmeditation.xml'\n"
                "\tat jqv.al(SourceFile:191)\n\tat jqv.pK(SourceFile:104)\n")
        st = {}
        a, e = run(st, logs={"dfhost_gl_live_console.log.err": real})
        self.assertEqual([x for x in a if x.key.startswith("sig:")], [])
        self.assertEqual(e.baseline_new, 1)
        a, _ = run(st, logs={"dfhost_gl_live_console.log.err": real})   # same again: still quiet
        self.assertEqual([x for x in a if x.key.startswith("sig:")], [])
        new = "kfc: DocumentName='/opt/dfi/data/dev/./dfdata/xml-files/server/other.xml'\n\tat zzz.q(SourceFile:1)\n"
        a, _ = run(st, logs={"dfhost_gl_live_console.log.err": new})
        self.assertEqual(len([x for x in a if x.key.startswith("sig:")]), 1)

    def test_router_encode_failures_collapse_to_one_signature(self):
        l = ("[host 26.328 t511] router: encode failed for cyp: dfhost.proxy.ProxyCodecException: no proxy for class cyp\n"
             "[host 26.328 t511] router: encode failed for hpk: dfhost.proxy.ProxyCodecException: no proxy for class hpk\n")
        st = warmed()
        a, _ = run(st, logs={"dfhost_gl_live.log": l})
        # host logs go through the policy parser; these two lines carry no 'ERROR #' marker, so they are not counted there
        self.assertEqual([x for x in a if x.key.startswith("sig:")], [])
        a, e = run({}, logs={"dbgate.log": l})
        self.assertLessEqual(e.baseline_new, 1)

    def test_dbgate_new_exception(self):
        st = {}
        run(st, logs={"dbgate.log": "2026-10-23 01:26:34.039 dbgate: synced 4 account(s)\n"})
        l = "2026-10-23 03:00:00.000 dbgate: write failed: java.io.IOException: No space left on device\n\tat java.io.FileOutputStream.write(Native Method)\n"
        a, _ = run(st, logs={"dbgate.log": l})
        self.assertTrue(any(x.key.startswith("sig:dbgate") for x in a))


class Lifecycle(unittest.TestCase):
    def test_condition_report_clear_cycle(self):
        import tempfile
        from dfwatch.watcher import Watcher
        d = tempfile.mkdtemp()
        w = Watcher({"data_dir": d, "llm": {"enabled": False}, "digest_time": "99:99"}, d)
        w.log = lambda m: None
        import dfwatch.notify as n
        n.toast = lambda *a, **k: True
        bad = STATUS_OK.replace("svc_dfi-panel=active", "svc_dfi-panel=failed")
        out = w.cycle(snapshot=snap(status=bad))
        self.assertEqual([a.sev for a in out if a.key == "svc:dfi-panel"], [URGENT])
        out = w.cycle(snapshot=snap(status=bad))                     # still bad: no repeat
        self.assertEqual(out, [])
        out = w.cycle(snapshot=snap())                              # fixed -> RESOLVED
        self.assertTrue(out and out[0].title.startswith("RESOLVED"))
        files = os.listdir(os.path.join(d, "inbox"))
        self.assertTrue(any("urgent" in f for f in files))
        self.assertIn("STATUS.md", files)
        txt = open(os.path.join(d, "inbox", [f for f in files if "urgent" in f][0])).read()
        self.assertIn("Raw log lines", txt)
        self.assertIn("svc_dfi-panel=failed", txt)


class WatchdogLog(unittest.TestCase):
    # REAL lines from the private-stack test of linux/watchdog.sh, 2026-10-23
    RESTART = ("2026-10-23 09:46:04 watchdog: dbgate DOWN (confirmed after 2 s); last log hint: none\n"
               "2026-10-23 09:46:04 watchdog: RESTART dbgate (stack.sh restarts: dbgate; restart dbgate=1/3 in 3600 s)\n"
               "    started dbgate   pid 714344\n"
               "2026-10-23 09:46:16 watchdog: restart rc=0; check: READY: all 8 hosts (30 s)\n")
    ALERT = ("2026-10-23 09:46:53 watchdog: ALERT dbgate is DOWN again after 3 restarts within 3600 s - HOLD, no more automatic "
             "restarts (sudo /usr/local/sbin/dfi-watchdog resume dbgate)\n")

    def test_restart_is_urgent(self):
        st = warmed({"watchdog.log": ""})
        a, _ = run(st, logs={"watchdog.log": self.RESTART})
        self.assertEqual([x.key for x in a if x.key.startswith("watchdog")], ["watchdog:restart:dbgate"])
        self.assertTrue(all(x.sev == URGENT for x in a if x.key.startswith("watchdog")))

    def test_alert_and_failed_check(self):
        st = warmed({"watchdog.log": ""})
        bad = "2026-10-23 10:00:00 watchdog: restart rc=0; check: NOT READY after 600 s: gl\n"
        a, _ = run(st, logs={"watchdog.log": self.ALERT + bad})
        ks = keys(a)
        self.assertIn("watchdog:alert:dbgate", ks)
        self.assertIn("watchdog:failed", ks)

    def test_quiet_lines_and_baseline(self):
        st = warmed({"watchdog.log": self.RESTART})           # old lines at first sight: silent
        quiet = ("2026-10-23 09:47:26 watchdog: all watched hosts up (dbgate stats gl gld ai webgate clanweb frontend) [dry-run]\n"
                 "2026-10-23 09:45:08 watchdog: skip: busy: deploy:20261023_x/deploy_x.sh\n"
                 "2026-10-23 09:45:07 watchdog: would run: stack.sh restart stats (stack.sh restarts: stats gl gld ai webgate) [dry-run]\n")
        a, _ = run(st, logs={"watchdog.log": quiet})
        self.assertFalse([k for k in keys(a) if k.startswith("watchdog")])


if __name__ == "__main__":
    unittest.main(verbosity=2)
