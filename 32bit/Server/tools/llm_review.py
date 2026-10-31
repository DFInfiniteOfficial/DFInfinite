r"""Code review by the LOCAL model (LM Studio, gpt-oss-20b on 127.0.0.1:1234). Accuracy test: findings are only
collected, never acted on. Every chunk is sent with line numbers so each finding can be checked later.

    python -I llm_review.py [--out 32bit\Client\Game\data\llm_review] [--chunk-lines 700] [--effort medium]
"""
import argparse, json, os, re, sys, time, urllib.request

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.ROOT)
DIRS = ["32bit\\Server\\dfhost\\src", "32bit\\Client\\Source\\override_ui\\src", "32bit\\Client\\Launcher\\launcher_qt",
        "32bit\\Server\\admin_panel", "32bit\\Server\\master_list", "32bit\\Client\\Patcher", "32bit\\Server\\tools"]
API = "http://127.0.0.1:1234/v1/chat/completions"
SYSTEM = ("You are a senior engineer doing a careful code review of a game server emulator and its tools "
          "(Java 6/8 and Python 3). Report only REAL problems you can point to in the code shown: bugs, crashes, "
          "race conditions, resource leaks, security issues, data-loss risks, wrong error handling, logic errors. "
          "Do not report style, naming, missing comments or speculative issues about code you cannot see. "
          "For each finding output ONE line of JSON exactly like: "
          '{"line": <number from the listing>, "severity": "high|medium|low", "title": "...", "why": "..."} '
          "Output nothing else. If there are no real problems, output exactly: NONE")


def ask(text, effort, max_tokens=2500):
    body = {"model": "gpt-oss-20b", "temperature": 0.1, "max_tokens": max_tokens,
            "messages": [{"role": "system", "content": "Reasoning: %s\n%s" % (effort, SYSTEM)},
                         {"role": "user", "content": text}]}
    req = urllib.request.Request(API, data=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=1800) as r:
        return (json.loads(r.read().decode("utf-8", "replace"))["choices"][0]["message"].get("content") or "").strip()


def files():
    for d in DIRS:
        base = os.path.join(ROOT, d)
        for root, dirs, fs in os.walk(base):
            dirs[:] = [x for x in dirs if x not in ("build", "dist", "__pycache__", "classes", "upscale", "xstream_jvm_shadow")]
            for f in sorted(fs):
                if f.endswith((".java", ".py")) and not f.startswith("test_") and "Test" not in f:
                    yield os.path.join(root, f)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(dfi.GAME32 / "data" / "llm_review"))
    ap.add_argument("--chunk-lines", type=int, default=700)
    ap.add_argument("--effort", default="medium")
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    jsonl = os.path.join(a.out, "findings.jsonl")
    done = set()
    if os.path.exists(jsonl):
        for l in open(jsonl, encoding="utf-8"):
            try:
                done.add(json.loads(l)["_chunk"])
            except Exception:
                pass
    t0 = time.time(); n = 0
    with open(jsonl, "a", encoding="utf-8") as out:
        for path in files():
            lines = open(path, encoding="utf-8", errors="replace").read().splitlines()
            rel = os.path.relpath(path, ROOT)
            for start in range(0, max(1, len(lines)), a.chunk_lines):
                key = "%s:%d" % (rel, start + 1)
                if key in done:
                    continue
                part = lines[start:start + a.chunk_lines]
                listing = "\n".join("%5d  %s" % (start + i + 1, l) for i, l in enumerate(part))
                try:
                    ans = ask("File: %s (lines %d-%d of %d)\n\n%s" % (rel, start + 1, start + len(part), len(lines), listing), a.effort)
                except Exception as e:
                    ans = "ERROR " + type(e).__name__
                found = 0
                for l in ans.splitlines():
                    m = re.search(r"\{.*\}", l)
                    if not m:
                        continue
                    try:
                        f = json.loads(m.group(0))
                    except Exception:
                        continue
                    f.update({"file": rel, "_chunk": key}); out.write(json.dumps(f) + "\n"); found += 1
                if found == 0:
                    out.write(json.dumps({"file": rel, "_chunk": key, "none": True, "raw": ans[:200]}) + "\n")
                out.flush(); n += 1
                print("%6.0fs %-60s %d finding(s)" % (time.time() - t0, key[:60], found), flush=True)
    # markdown summary
    rows = [json.loads(l) for l in open(jsonl, encoding="utf-8")]
    real = [r for r in rows if not r.get("none")]
    sev = {"high": 0, "medium": 1, "low": 2}
    real.sort(key=lambda r: (sev.get(str(r.get("severity")).lower(), 3), r["file"], r.get("line", 0)))
    with open(os.path.join(a.out, "report.md"), "w", encoding="utf-8") as md:
        md.write("# Local LLM code review (gpt-oss-20b) - UNVERIFIED\n\n%d chunks reviewed, %d findings.\n\n" % (len(set(r["_chunk"] for r in rows)), len(real)))
        md.write("| # | severity | file:line | title | why |\n|---|---|---|---|---|\n")
        for i, r in enumerate(real, 1):
            md.write("| %d | %s | %s:%s | %s | %s |\n" % (i, r.get("severity"), r["file"], r.get("line"), str(r.get("title", "")).replace("|", "/"), str(r.get("why", "")).replace("|", "/")[:300]))
    print("done: %d findings -> %s" % (len(real), os.path.join(a.out, "report.md")))


if __name__ == "__main__":
    main()
