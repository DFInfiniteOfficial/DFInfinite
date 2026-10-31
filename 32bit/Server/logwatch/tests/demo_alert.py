"""Demo / self test of the whole alert path with the REAL local model: injects recorded-format log lines (no VPS
contact), writes the report into a temp inbox and prints it. Run on the second PC: python tests/demo_alert.py"""
import json
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
sys.path.insert(0, HERE)
from dfwatch.watcher import Watcher                    # noqa: E402
import dfwatch.notify as notify                        # noqa: E402
from test_rules import snap, warmed, ALIVE, ALIVE_REAL, NOW, STATUS_OK   # noqa: E402
from dfwatch.rules import HOST_LOGS                    # noqa: E402

notify.toast = lambda *a, **k: True                    # no popups from a demo

with open(os.path.join(HERE, "..", "config.json"), encoding="utf-8") as f:
    cfg = json.load(f)
cfg["digest_time"] = "99:99"
d = tempfile.mkdtemp(prefix="dfw_demo_")
cfg["data_dir"] = "."
w = Watcher(cfg, d)

# cycle 1: quiet baseline
quiet = {f: "" for f in HOST_LOGS.values()}
quiet["dfhost_gl_live.log"] = ALIVE_REAL + "\n"
w.cycle(snapshot=snap(logs=quiet))

# cycle 2: a new exception signature + error counter rising + a failed deploy step
trace = ("[host 2600.1 t120000] ERROR #1 (new: java.lang.ClassCastException @ ewt.a(SourceFile:77)) "
         "[mode=9 tick=120000 loop=120000 messages(tick 120000): 3 msgs [cyp x2, hpk]] - the host keeps running; repeats are summarised every 60 s\n"
         "java.lang.ClassCastException: hpk cannot be cast to cyp\n\tat ewt.a(SourceFile:77)\n\tat gcw.bbk(SourceFile:12)\n"
         "\tat dfhost.HostBridge.run(HostBridge.java:120)\n"
         "[host 2610.0 t120250] error summary: 31 x java.lang.ClassCastException @ ewt.a(SourceFile:77) in the last ~60 s (total 32, first 60 s ago) java.lang.ClassCastException: hpk cannot be cast to cyp\n"
         + ALIVE % (2612.0, 120300, 120300, 32, 1) + "\n")
logs = dict(quiet)
logs["dfhost_gl_live.log"] = trace
deploys = {"20261023_demo.apply.log": (200, NOW - 60)}
dtext = {"20261023_demo.apply.log": "2026-10-23 04:10:01 stack check rc=2\n"}
out = w.cycle(snapshot=snap(logs=logs, deploys=deploys, deploy_text=dtext))
for a in out:
    print("=" * 78)
    print(open(a.path, encoding="utf-8").read())
print("delivered:", [(a.sev, a.title) for a in out])
