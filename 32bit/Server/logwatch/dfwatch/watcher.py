"""The watcher: one cycle = pull -> rules -> reports/notifications -> (AI addendum) -> status page."""
import datetime
import json
import os
import re
import sys
import time

from . import fetch, llm, notify
from .rules import (Engine, Alert, HOST_LOGS, URGENT, WARNING, INFO, SEV_ORDER, EXPECTED_ROLES, ERR_LOGS)

AI_MARK = "<!--AI-->"


class Watcher:
    def __init__(self, cfg, base_dir):
        self.cfg = cfg
        self.data = os.path.join(base_dir, cfg.get("data_dir", "../data"))
        self.data = os.path.abspath(self.data)
        self.inbox = os.path.join(self.data, "inbox")
        os.makedirs(self.inbox, exist_ok=True)
        os.makedirs(os.path.join(self.data, "state"), exist_ok=True)
        self.state_path = os.path.join(self.data, "state", "state.json")
        self.state = self.load_state()
        self.logf = os.path.join(self.data, "watcher.log")

    # ------------------------------------------------------------ small utils
    def log(self, msg):
        line = "%s %s\n" % (time.strftime("%Y-%m-%d %H:%M:%S"), msg)
        try:
            if os.path.exists(self.logf) and os.path.getsize(self.logf) > 2_000_000:
                os.replace(self.logf, self.logf + ".1")
            with open(self.logf, "a", encoding="utf-8") as f:
                f.write(line)
        except OSError:
            pass

    def load_state(self):
        try:
            with open(self.state_path, encoding="utf-8") as f:
                return json.load(f)
        except (OSError, ValueError):
            return {}

    def save_state(self):
        tmp = self.state_path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(self.state, f)
        os.replace(tmp, self.state_path)

    def fmt_time(self, epoch, tz=0):
        return time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(epoch + tz))

    # ------------------------------------------------------------ one cycle
    def cycle(self, now_wall=None, snapshot=None):
        """snapshot can be injected by tests; returns the list of alerts that were delivered"""
        now_wall = now_wall or time.time()
        st = self.state
        st.setdefault("fail", 0)
        delivered = []
        if snapshot is None:
            try:
                snapshot = self.fetch_snapshot(now_wall)
                if st.get("unreach"):
                    self.log("VPS reachable again")
                st["fail"] = 0
            except fetch.FetchError as e:
                st["fail"] += 1
                self.log("fetch failed (%d): %s" % (st["fail"], e))
                alerts = []
                if st["fail"] >= 3:
                    alerts.append(Alert(key="vps:unreachable", sev=URGENT, kind="cond",
                                        title="cannot read the VPS for %d minutes" % st["fail"],
                                        detail="the watcher's ssh pull keeps failing: the VPS, the network or this PC's connection may be down",
                                        evidence=[str(e)]))
                    st["unreach"] = True
                delivered = self.lifecycle(alerts, now_wall, engine_ran=False)
                self.write_status(None, delivered)
                self.save_state()
                return delivered
        st["unreach"] = False
        eng = Engine(st, self.cfg.get("thresholds"))
        alerts = eng.run(snapshot)
        for e in alerts:
            e.evidence = [self.scrub(x) for x in e.evidence]
        delivered = self.lifecycle(alerts, snapshot.now, engine_ran=True)
        self.advance_offsets(snapshot)
        if eng.baseline_new:
            self.log("baseline: %d known error signatures recorded without alerting" % eng.baseline_new)
        self.ai_pass(delivered)
        self.write_status(snapshot, delivered)
        self.maybe_digest(snapshot)
        self.save_state()
        return delivered

    def scrub(self, line):
        return re.sub(r"(?i)((?:password|secret|token|key)\w*[=:]\s*)\S+", r"\1REDACTED", line)

    def fetch_snapshot(self, now_wall):
        st = self.state
        logs = st.setdefault("logs", {})
        want = list(HOST_LOGS.values()) + ["dbgate.log", "clanweb.log", "frontend_host.log", "backup.log", "watchdog.log"] + ERR_LOGS
        offsets = {n: logs[n]["off"] for n in want if n in logs and "off" in logs[n]}
        absent = st.setdefault("absent", {})          # logs the VPS does not have (yet); looked for again every 30 min
        missing = [n for n in want if n not in offsets and now_wall - absent.get(n, 0) > 1800]
        sections = None
        if missing:
            # first sight of these logs: ask what exists, then start 'baseline_bytes' before the end
            ls_sections = fetch.pull(self.cfg, {}, [])
            ls = {}
            for kind, _name, _extra, body in ls_sections:
                if kind == "ls":
                    ls.update(fetch_ls(body))
            for n in missing:
                if n in ls:
                    offsets[n] = max(0, ls[n][0] - self.cfg.get("baseline_bytes", 300000))
                    absent.pop(n, None)
                else:
                    absent[n] = now_wall
        engine_probe = Engine(st, self.cfg.get("thresholds"))
        snap = None
        for _ in range(30):                      # a catch-up needs several answers (each one is size-limited)
            snap_i = fetch.build_snapshot(fetch.pull(self.cfg, offsets, []), now_wall)
            if snap is None:
                snap = snap_i
            else:
                for n, c in snap_i.logs.items():
                    if n in snap.logs:
                        snap.logs[n]["text"] += c["text"]
                        snap.logs[n]["to"] = c["to"]
                    else:
                        snap.logs[n] = c
                snap.status, snap.ls, snap.now = snap_i.status, snap_i.ls, snap_i.now
            more = any(n not in snap_i.logs for n in offsets)
            for n, c in snap_i.logs.items():
                offsets[n] = c["to"]
                if c["size"] - c["to"] > 5000:
                    more = True
            if not more:
                break
        deploy_names = engine_probe.deploys_to_fetch(snap)
        if deploy_names:
            snap2 = fetch.build_snapshot(fetch.pull(self.cfg, {}, deploy_names), now_wall)
            snap.deploy_text.update(snap2.deploy_text)
        # a stream id change means the mirror was rebuilt: offsets are meaningless, restart that log at its base
        for n, c in list(snap.logs.items()):
            old = logs.get(n, {})
            if old.get("stream") not in (None, c.get("stream")):
                self.log("mirror stream of %s changed; restarting at the top" % n)
                logs[n] = {"stream": c.get("stream"), "off": 0}
                del snap.logs[n]
        return snap

    def advance_offsets(self, snap):
        logs = self.state.setdefault("logs", {})
        for n, c in snap.logs.items():
            e = logs.setdefault(n, {})
            e["off"] = c.get("to", e.get("off", 0))
            e["stream"] = c.get("stream")

    # ------------------------------------------------------------ alert lifecycle and delivery
    def lifecycle(self, alerts, now, engine_ran):
        st = self.state
        active = st.setdefault("active", {})
        repeat = self.cfg.get("thresholds", {}).get("repeat_urgent_s", 3600)
        out = []
        cur = {}
        for a in alerts:
            if a.kind == "cond":
                cur[a.key] = a
                p = active.get(a.key)
                if p is None:
                    active[a.key] = {"sev": a.sev, "title": a.title, "since": now, "notified": now}
                    out.append(a)
                elif SEV_ORDER[a.sev] > SEV_ORDER[p["sev"]]:
                    p.update(sev=a.sev, title=a.title, notified=now)
                    out.append(a)
                elif a.sev == URGENT and now - p["notified"] > repeat:
                    p["notified"] = now
                    a.title = "STILL: " + a.title
                    out.append(a)
                else:
                    p["title"], p["sev"] = a.title, a.sev
            else:
                out.append(a)
        if engine_ran:
            for key in list(active):
                if key not in cur:
                    p = active.pop(key)
                    r = Alert(key="resolved:" + key, sev=INFO, kind="event", title="RESOLVED: " + p["title"],
                              detail="condition cleared after %d min" % ((now - p["since"]) // 60), evidence=[])
                    out.append(r)
        for a in out:
            self.deliver(a, now)
        return out

    def slug(self, s):
        return re.sub(r"[^A-Za-z0-9]+", "-", s).strip("-").lower()[:50] or "alert"

    def deliver(self, a, now):
        local = datetime.datetime.now().astimezone()
        fname = "%s_%s_%s.md" % (local.strftime("%Y-%m-%d_%H%M%S"), a.sev, self.slug(a.title))
        path = os.path.join(self.inbox, fname)
        n = 1
        while os.path.exists(path):
            n += 1
            path = os.path.join(self.inbox, fname.replace(".md", "-%d.md" % n))
        a.path = path
        body = self.render_alert(a, local, now)
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            f.write(body)
        rec = {"ts": int(time.time()), "vps_ts": int(now), "sev": a.sev, "key": a.key, "title": a.title, "detail": a.detail,
               "evidence": a.evidence[:6], "count": a.count, "file": os.path.basename(path), "source": a.source}
        with open(os.path.join(self.data, "events.jsonl"), "a", encoding="utf-8") as f:
            f.write(json.dumps(rec) + "\n")
        self.log("%s: %s -> %s" % (a.sev.upper(), a.title, os.path.basename(path)))
        # delivery channels
        if a.sev == URGENT:
            notify.toast("DFI server: urgent", a.title, self.log)
        url = notify.webhook_url(self.data, self.cfg.get("discord_webhook", ""))
        min_sev = self.cfg.get("discord_min_severity", URGENT)
        if url and SEV_ORDER[a.sev] >= SEV_ORDER[min_sev]:
            ev = "\n".join(a.evidence[:5])
            txt = "**[%s] %s**\n%s\n```\n%s\n```" % (a.sev.upper(), a.title, a.detail, ev[:1200])
            notify.discord(url, txt, self.log)

    def render_alert(self, a, local, now):
        lines = ["# [%s] %s" % (a.sev.upper(), a.title), "",
                 "- when: %s local (VPS clock %s UTC)" % (local.strftime("%Y-%m-%d %H:%M:%S"), self.fmt_time(now)),
                 "- rule key: `%s`   kind: %s   count: %s   source: %s" % (a.key, a.kind, a.count, a.source or "-"), "",
                 "## What the rules saw", a.detail or "(see title)", "", "## Raw log lines (the evidence)", "```"]
        lines += a.evidence or ["(no raw lines; this is a status condition)"]
        lines += ["```", ""]
        if a.ai:
            lines += ["## AI summary (local model, unverified - the raw lines above are the evidence)", AI_MARK + " pending", ""]
        return "\n".join(lines) + "\n"

    # ------------------------------------------------------------ AI addendum (second, never the only evidence)
    def ai_pass(self, delivered):
        c = self.cfg.get("llm", {})
        todo = [a for a in delivered if a.ai and getattr(a, "path", None)]
        if not todo or not c.get("enabled", True):
            return
        done = self.state.setdefault("ai_done", {})
        n = 0
        for a in todo:
            if n >= c.get("max_per_cycle", 3):
                break
            if a.key in done:
                text = done[a.key]
            else:
                if not llm.available(c["url"]):
                    self.set_ai(a, "AI unavailable (model server not answering) - rules and raw lines above are complete.")
                    continue
                try:
                    t0 = time.time()
                    text = llm.summarize_alert(self.cfg, {"title": a.title, "detail": a.detail, "evidence": a.evidence, "count": a.count})
                    self.log("AI summary for %s in %.1f s" % (a.key[:60], time.time() - t0))
                    done[a.key] = text
                    n += 1
                except Exception as e:
                    self.log("AI error: %r" % e)
                    self.set_ai(a, "AI call failed (%s) - rules and raw lines above are complete." % e.__class__.__name__)
                    continue
            self.set_ai(a, text)

    def set_ai(self, a, text):
        try:
            with open(a.path, encoding="utf-8") as f:
                s = f.read()
            s = re.sub(re.escape(AI_MARK) + r" pending", lambda m: AI_MARK + " " + text.replace("\n", "\n"), s)
            with open(a.path, "w", encoding="utf-8", newline="\n") as f:
                f.write(s)
        except OSError as e:
            self.log("cannot update %s: %r" % (a.path, e))

    # ------------------------------------------------------------ status page
    def write_status(self, snap, delivered):
        st = self.state
        local = datetime.datetime.now().astimezone()
        L = ["# DFI server status", "",
             "Updated %s local by logwatch (every ~60 s). Rules decide; AI text elsewhere is only a helper." % local.strftime("%Y-%m-%d %H:%M:%S"), ""]
        active = st.get("active", {})
        L.append("## Active problems (%d)" % len(active))
        if active:
            for k, p in sorted(active.items(), key=lambda kv: -SEV_ORDER[kv[1]["sev"]]):
                L.append("- **%s** %s (since %s UTC)" % (p["sev"].upper(), p["title"], self.fmt_time(p["since"])))
        else:
            L.append("- none")
        L.append("")
        if st.get("unreach"):
            L += ["**VPS NOT REACHABLE from the watcher right now** (last good data below)", ""]
        if snap and snap.status.get("ts"):
            s = snap.status
            L += ["## Hosts", "", "| host | pid | up since (UTC) | RSS MB | errors/distinct | last alive |", "|---|---|---|---|---|---|"]
            for role in EXPECTED_ROLES:
                p = s["proc"].get(role)
                h = st.get("hosts", {}).get(role, {})
                if p:
                    ed = "%s/%s" % (h.get("errors", "-"), h.get("distinct", "-")) if role in HOST_LOGS else "-"
                    al = ("%ds ago" % (snap.now - h["last_alive_seen"])) if h.get("last_alive_seen") else "-"
                    L.append("| %s | %s | %s | %d | %s | %s |" % (role, p.get("pid"), self.fmt_time(p.get("start", 0), s.get("tz_offset_s", 0)), p.get("rss_kb", 0) // 1024, ed, al))
                else:
                    L.append("| %s | **DOWN** | - | - | - | - |" % role)
            L += ["", "## Machine", ""]
            L.append("- services: " + ", ".join("%s=%s" % kv for kv in sorted(s["svc"].items())))
            if s.get("disk_root_total"):
                L.append("- disk: %.1f GB free of %.1f GB" % (s["disk_root_avail"] / 1e9, s["disk_root_total"] / 1e9))
            if s.get("mem_memtotal"):
                L.append("- memory: %.1f GB available of %.1f GB; load %s" % (s["mem_memavailable"] / 1e6, s["mem_memtotal"] / 1e6, s.get("loadavg", "?")))
            if snap.backups:
                n, sz, mt = snap.backups[-1]
                L.append("- newest backup: %s (%.1f MB), %d min ago; %d kept" % (n, sz / 1e6, (snap.now - mt) // 60, len(snap.backups)))
            fe = st.get("fe", {})
            if fe.get("last_report"):
                L.append("- players online (frontend): %s (peak seen %s)" % (fe.get("clients"), fe.get("peak")))
            if fe.get("cw_line"):
                L.append("- web gate: `%s`" % fe["cw_line"][:200])
        sigs = st.get("sigs", {})
        L += ["", "## Known error signatures (%d)" % len(sigs), ""]
        for sig, e in sorted(sigs.items(), key=lambda kv: -kv[1]["count"])[:15]:
            L.append("- %dx `%s` %s" % (e["count"], sig[:110], "(already present when the watcher started)" if e.get("baseline") else ""))
        L += ["", "## Latest alerts delivered this cycle", ""] + (["- %s: %s" % (a.sev, a.title) for a in delivered] or ["- none"])
        with open(os.path.join(self.inbox, "STATUS.md"), "w", encoding="utf-8", newline="\n") as f:
            f.write("\n".join(L) + "\n")
        with open(os.path.join(self.data, "heartbeat.txt"), "w") as f:
            f.write("%d\n" % time.time())

    # ------------------------------------------------------------ daily digest
    def maybe_digest(self, snap):
        hhmm = self.cfg.get("digest_time", "08:00")
        local = datetime.datetime.now().astimezone()
        today = local.strftime("%Y-%m-%d")
        if self.state.get("last_digest") == today or local.strftime("%H:%M") < hhmm:
            return
        self.state["last_digest"] = today
        self.write_digest(snap, local)

    def write_digest(self, snap, local, force_hours=24):
        since = time.time() - force_hours * 3600
        ev = []
        try:
            with open(os.path.join(self.data, "events.jsonl"), encoding="utf-8") as f:
                for line in f:
                    try:
                        r = json.loads(line)
                    except ValueError:
                        continue
                    if r["ts"] >= since:
                        ev.append(r)
        except OSError:
            pass
        by = {URGENT: 0, WARNING: 0, INFO: 0}
        for r in ev:
            by[r["sev"]] = by.get(r["sev"], 0) + 1
        L = ["# Daily digest %s" % local.strftime("%Y-%m-%d"), "",
             "Covers the last %d h. Counts: **%d urgent, %d warning, %d info**." % (force_hours, by[URGENT], by[WARNING], by[INFO]), "",
             "## Events (rules)", ""]
        raw_for_ai = []
        for r in ev:
            L.append("- %s `%s` [%s] %s  (%s)" % (time.strftime("%H:%M", time.localtime(r["ts"])), r["sev"], r["key"][:40], r["title"], r["file"]))
            raw_for_ai.append("%s [%s] %s | %s" % (r["sev"], r["key"][:40], r["title"], " / ".join(r.get("evidence", [])[:2])[:300]))
        if not ev:
            L.append("- nothing happened")
        sigs = self.state.get("sigs", {})
        L += ["", "## Error signatures seen (all-time counts)", ""]
        for sig, e in sorted(sigs.items(), key=lambda kv: -kv[1]["count"])[:20]:
            L.append("- %dx `%s`" % (e["count"], sig[:120]))
        if snap and snap.status.get("ts"):
            s = snap.status
            L += ["", "## Snapshot at digest time", "",
                  "- hosts running: %s" % ", ".join(sorted(s["proc"])),
                  "- players online now: %s" % self.state.get("fe", {}).get("clients"),
                  "- backups kept: %d, newest %d min old" % (len(snap.backups), (snap.now - snap.backups[-1][2]) // 60 if snap.backups else -1),
                  "- disk free: %.1f GB" % (s.get("disk_root_avail", 0) / 1e9)]
        ai_text = None
        c = self.cfg.get("llm", {})
        if c.get("enabled", True) and ev and llm.available(c["url"]):
            try:
                ai_text = llm.summarize_digest(self.cfg, "\n".join(raw_for_ai[-60:]))
            except Exception as e:
                self.log("digest AI error: %r" % e)
        L += ["", "## AI summary (local model, unverified - the event list above is the evidence)", "",
              ai_text or "(no AI summary: %s)" % ("model server down" if ev else "no events")]
        path = os.path.join(self.inbox, "digest_%s.md" % local.strftime("%Y-%m-%d"))
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            f.write("\n".join(L) + "\n")
        self.log("digest written: %s" % os.path.basename(path))
        url = notify.webhook_url(self.data, self.cfg.get("discord_webhook", ""))
        if url and self.cfg.get("digest_to_discord", True):
            notify.discord(url, "**Daily digest** %s: %d urgent, %d warning, %d info. %s" % (local.strftime("%Y-%m-%d"), by[URGENT], by[WARNING], by[INFO], (ai_text or "")[:900]), self.log)
        self.prune()
        return path

    def prune(self):
        cutoff = time.time() - self.cfg.get("keep_days", 30) * 86400
        for fn in os.listdir(self.inbox):
            p = os.path.join(self.inbox, fn)
            try:
                if fn != "STATUS.md" and os.path.getmtime(p) < cutoff:
                    os.remove(p)
            except OSError:
                pass


def fetch_ls(body):
    from .rules import parse_listing
    return parse_listing(body.decode("utf-8", "replace"), 3)
