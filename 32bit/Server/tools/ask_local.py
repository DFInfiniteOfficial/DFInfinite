r"""Ask the LOCAL model (LM Studio, OpenAI-compatible API on 127.0.0.1:1234) about big files, so their bulk never
enters Claude's context. Map-reduce: each chunk is answered on its own, then the partial answers are merged.

    python -I ask_local.py "question" file1 [file2 ...] [--tail-mb 8] [--chunk-chars 60000] [--effort low|medium|high]
    python -I ask_local.py "question" -            (reads stdin)

Defaults: model gpt-oss-20b, reasoning effort low, the last 8 MB of each file (logs grow at the end).
Prints only the final merged answer. Standard library only.
"""
import argparse, json, sys, urllib.request

API = "http://127.0.0.1:1234/v1/chat/completions"


def ask(model, effort, system, user, max_tokens=1500):
    body = {"model": model, "messages": [{"role": "system", "content": ("Reasoning: %s\n" % effort) + system}, {"role": "user", "content": user}],
            "temperature": 0.2, "max_tokens": max_tokens}
    req = urllib.request.Request(API, data=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=900) as r:
        out = json.loads(r.read().decode("utf-8", "replace"))
    return (out["choices"][0]["message"].get("content") or "").strip()


def read(path, tail_mb):
    if path == "-":
        return sys.stdin.read()
    with open(path, "rb") as f:
        f.seek(0, 2)
        size = f.tell()
        f.seek(max(0, size - int(tail_mb * 1024 * 1024)))
        return f.read().decode("utf-8", "replace")


def main():
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser()
    ap.add_argument("question")
    ap.add_argument("files", nargs="+")
    ap.add_argument("--model", default="gpt-oss-20b")
    ap.add_argument("--effort", default="low")
    ap.add_argument("--tail-mb", type=float, default=8)
    ap.add_argument("--chunk-chars", type=int, default=60000)   # ~15k tokens; context is 32k
    a = ap.parse_args()
    sysmsg = ("You analyse server logs and data files for a game server operator. Be factual and terse. Quote exact "
              "message text and timestamps for anything important. Never invent lines that are not in the input. "
              "If the input does not contain the answer, say so.")
    partials = []
    for path in a.files:
        text = read(path, a.tail_mb)
        chunks = [text[i:i + a.chunk_chars] for i in range(0, len(text), a.chunk_chars)] or [""]
        for n, ch in enumerate(chunks, 1):
            partials.append("[%s part %d/%d]\n%s" % (path, n, len(chunks),
                            ask(a.model, a.effort, sysmsg, "Question: %s\n\nInput (%s, part %d of %d):\n%s"
                                % (a.question, path, n, len(chunks), ch))))
    if len(partials) == 1:
        print(partials[0].split("\n", 1)[1])
        return
    merged = "\n\n".join(partials)
    print(ask(a.model, a.effort, sysmsg, "Question: %s\n\nThese are answers about consecutive parts of the input. "
              "Merge them into one answer: combine counts, keep the earliest/latest times, drop duplicates.\n\n%s"
              % (a.question, merged[:a.chunk_chars])))


if __name__ == "__main__":
    main()
