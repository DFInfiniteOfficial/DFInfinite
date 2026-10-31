"""DFI logwatch entry point.
  python run.py            loop forever, one cycle per interval (what the scheduled task runs)
  python run.py --once     one cycle, print what was delivered
  python run.py --digest   write a digest now
"""
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from dfwatch.watcher import Watcher          # noqa: E402


def setting(name):
    """machine setting: environment variable, else dfi.local.env of the workspace when this copy sits in one
    (the deployed copy on the second PC has no workspace: set the variables there)"""
    v = os.environ.get(name, "").strip()
    if v:
        return v
    d = HERE
    while d and not os.path.isfile(os.path.join(d, "dfi_paths.py")):
        d = os.path.dirname(d) if os.path.dirname(d) != d else ""
    if d:
        sys.path.insert(0, d)
        import dfi_paths
        return dfi_paths.setting(name)
    return ""


def load_cfg():
    with open(os.path.join(HERE, "config.json"), encoding="utf-8") as f:
        cfg = json.load(f)
    # the VPS login is machine data, not part of the repo: empty values in config.json come from the settings
    v = cfg.setdefault("vps", {})
    for k, name in (("host", "DFI_VPS_HOST"), ("user", "DFI_WATCH_USER"), ("key", "DFI_WATCH_SSH_KEY")):
        if not v.get(k):
            v[k] = setting(name)
            if not v[k]:
                raise SystemExit("%s is not set (the watcher's VPS login): set it as an environment variable or in the "
                                 "workspace's dfi.local.env (see dfi.local.env.example)" % name)
    cfg.setdefault("discord_webhook", setting("DFI_DISCORD_WEBHOOK"))
    return cfg


def single_instance(data_dir):
    """hold an exclusive lock for the life of the process (Windows: msvcrt, else fcntl)"""
    os.makedirs(data_dir, exist_ok=True)
    f = open(os.path.join(data_dir, "watcher.lock"), "a+")
    try:
        if os.name == "nt":
            import msvcrt
            f.seek(0)
            msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
        else:
            import fcntl
            fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        return None
    return f


def main():
    cfg = load_cfg()
    w = Watcher(cfg, HERE)
    if "--digest" in sys.argv:
        import datetime
        snap = None
        print(w.write_digest(snap, datetime.datetime.now().astimezone()))
        w.save_state()
        return 0
    lock = single_instance(w.data)
    if lock is None:
        print("another watcher is already running")
        return 0
    if "--once" in sys.argv:
        out = w.cycle()
        for a in out:
            print("%-8s %s" % (a.sev.upper(), a.title))
        print("cycle done, %d alert(s) delivered" % len(out))
        return 0
    w.log("watcher started, interval %ss" % cfg.get("interval_s", 60))
    interval = cfg.get("interval_s", 60)
    while True:
        t0 = time.time()
        try:
            w.cycle()
        except Exception as e:                       # never die on one bad cycle
            import traceback
            w.log("cycle crashed: %r\n%s" % (e, traceback.format_exc()))
        time.sleep(max(5, interval - (time.time() - t0)))


if __name__ == "__main__":
    sys.exit(main())
