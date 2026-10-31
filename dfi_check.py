"""dfi_check - personal-data and portability check for what git commits.

    python dfi_check.py                 scan every file that would be committed (tracked + new, not ignored)
    python dfi_check.py --staged        scan the staged content only (what the pre-commit hook runs)
    python dfi_check.py --tracked       scan the files git tracks now (index)
    python dfi_check.py --history       scan every blob in every commit (personal data and secrets only)
    python dfi_check.py PATH ...        scan these files / folders (still only files git would commit)
    python dfi_check.py --fix           apply the mechanical replacements (see below), then scan again
    python dfi_check.py --install-hook  make git run "dfi_check.py --staged" before every commit (core.hooksPath=.githooks)
    options: --strict (also report every other drive path in active files), --quiet (counts only),
             --max N (findings shown per kind, default 200)

What it looks for
  ident   personal identifiers: every term in the scrub-terms file (owner names, e-mails, PC names, the server
          address, LAN addresses, account names, ...). The file is local and untracked so this checker holds none of
          them: local/scrub_terms.txt, or the file named by DFI_SCRUB_TERMS. Copy dfi_scrub_terms.example.txt to start.
          Terms are also searched inside binary files (images, audio tags) as ASCII and UTF-16.
  email   any e-mail address except reserved example domains (example.com/.org/.net, *.invalid, *.test, localhost)
          and no-reply style addresses
  ip      IPv4 addresses that are not loopback / unspecified / documentation (192.0.2.x, 198.51.100.x, 203.0.113.x)
          / multicast; private LAN ranges (10.x, 172.16-31.x, 192.168.x) included
  secret  private key blocks, well-known token formats (GitHub, AWS, Slack, Discord webhooks, OpenAI-style sk-...),
          and password/secret/token/api_key assignments with a literal value
  path    absolute machine paths in active files (scripts, sources, configs): the old roots and dump folders on any
          drive (C:\\DF..., D:/DF..., C:\\dump), their MSYS forms (/c/DF..., /mnt/c/DF..., /c/Users/...), and user-profile
          paths (C:\\Users\\<name>, also in docs). Docs, notes, Research and diffs are records: only user-profile paths.
  drive   (--strict only) any other drive path in active files, e.g. usage examples and test fixtures (C:\\patchroot).
          Generic Windows system folders (C:\\Windows, C:\\Program Files*, C:\\ProgramData) are never reported.
Exceptions: a line containing "dfi-check: ok" is skipped; dfi_check.allow lists path globs (and optional kinds) to skip.

--fix replaces: scrub terms that carry a " => replacement", and C:\\Users\\<name>\\ in docs/notes with C:\\Users\\<user>\\.
Path findings in code need a real fix (dfi_paths helpers, @DFI_GAME_ROOT@, DFI_VPS_HOST, ...); --fix leaves them.
Exit code: 0 = no findings, 1 = findings, 2 = usage error.
"""
import fnmatch
import ipaddress
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
_PRIV = Path(os.environ.get("DFI_PRIVATE_DIR", "").strip() or (ROOT.parent / "DFInfinite_Private"))
TERMS_FILE = Path(os.environ.get("DFI_SCRUB_TERMS", "") or (_PRIV / "scrub_terms.txt" if (_PRIV / "scrub_terms.txt").is_file()
                                                          else ROOT / "local" / "scrub_terms.txt"))
ALLOW_FILE = ROOT / "dfi_check.allow"
SELF = {"dfi_check.py", "dfi_check.allow", "dfi_scrub_terms.example.txt"}

DOC_EXT = {".md", ".txt", ".rst"}
BIG_TEXT = 40 * 1024 * 1024
MARK = "dfi-check: ok"
STRICT = False

EMAIL = re.compile(r"(?<![\w.+-])([A-Za-z0-9._%+-]+)@([A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,})\b")
EMAIL_OK_DOMAINS = re.compile(r"(?i)(^|\.)(example\.(com|org|net)|invalid|test|localhost|example)$")
EMAIL_OK_LOCAL = re.compile(r"(?i)^(no-?reply|noreply|user|someone|you|name|email|dev|admin|root|git|ubuntu|dfi)$")
IPV4 = re.compile(r"(?<![\w.])((?:\d{1,3}\.){3}\d{1,3})(?![\w.]*\d)")
SECRET_PATTERNS = [
    re.compile(r"-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----"),
    re.compile(r"\bgh[pousr]_[A-Za-z0-9]{30,}\b"),
    re.compile(r"\bgithub_pat_[A-Za-z0-9_]{40,}\b"),
    re.compile(r"\bAKIA[0-9A-Z]{16}\b"),
    re.compile(r"\bxox[abposr]-[A-Za-z0-9-]{10,}\b"),
    re.compile(r"https://(?:ptb\.|canary\.)?discord(?:app)?\.com/api/webhooks/\d+/[\w-]{20,}"),
    re.compile(r"\bsk-[A-Za-z0-9_-]{20,}\b"),
    re.compile(r"\bmsy_[A-Za-z0-9]{20,}\b"),
]
ASSIGN = re.compile(r"(?i)\b(password|passwd|pwd|secret|api[_-]?key|apikey|access[_-]?token|auth[_-]?token|private[_-]?key)"
                    r"\b\s*[\"']?\s*[:=]\s*[\"']([^\"'\s$%{}<>]{12,})[\"']")
# hard: paths that only exist on the owner's machines (old roots, dump folders, user profiles) - always reported
HARD_DRIVE = re.compile(r"(?i)(?<![\w%\\/])[A-Za-z]:[\\/]{1,2}(?:DF[A-Za-z0-9_.]*|dump(?:_agent)?)(?=[\\/\s\"';,)]|$)")
HARD_MSYS = re.compile(r"(?i)(?<![\w.:/-])/(?:mnt/)?[a-z]/(?:DF[A-Za-z0-9_.]*|dump(?:_agent)?|Users)(?=[/\s\"';,)]|$)")
USERPROFILE = re.compile(r"(?i)(?<![\w%\\/])[A-Za-z]:[\\/]{1,2}Users[\\/]{1,2}"
                         r"(?!(?:Public|Default|user|owner|you|name|USERNAME|me|someone)\b|<|%|\$|\{)([^\\/\s\"'<>]+)")
# strict (--strict): any other absolute drive path in active files (usage examples, test fixtures, ...)
DRIVE = re.compile(r"(?<![\w%\\/])([A-Za-z]):[\\/]{1,2}(?=[A-Za-z0-9_.$~-])")
GENERIC_WIN = re.compile(r"(?i)^[A-Za-z]:[\\/]{1,2}(windows|program ?files|programdata|progra~|\$recycle)")
RECORD_EXT = {".diff", ".patch"}


def git(*args, input_bytes=None):
    r = subprocess.run(["git", "-C", str(ROOT), *args], input=input_bytes, capture_output=True)
    if r.returncode:
        raise SystemExit(f"git {' '.join(args)} failed: {r.stderr.decode(errors='replace').strip()}")
    return r.stdout


def load_terms():
    terms = []
    if not TERMS_FILE.is_file():
        return terms
    for raw in TERMS_FILE.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        repl = None
        if " => " in line:
            line, repl = (s.strip() for s in line.split(" => ", 1))
        if line.startswith("re:"):
            rx = re.compile(line[3:], re.I)
            label = "re:" + line[3:]
        else:
            rx = re.compile(re.escape(line), re.I)
            label = line
        terms.append((label, rx, repl, line if not line.startswith("re:") else None))
    return terms


def load_allow():
    rules = []
    if ALLOW_FILE.is_file():
        for raw in ALLOW_FILE.read_text(encoding="utf-8").splitlines():
            line = raw.split("#", 1)[0].strip()
            if line:
                parts = line.split()
                rules.append((parts[0], set(parts[1:]) or None))
    return rules


def allowed(path, kind, rules):
    for glob, kinds in rules:
        if fnmatch.fnmatch(path, glob) and (kinds is None or kind in kinds):
            return True
    return False


def ip_bad(s):
    try:
        ip = ipaddress.IPv4Address(s)
    except ValueError:
        return False
    if any(int(o) > 255 or (len(o) > 1 and o[0] == "0") for o in s.split(".")):
        return False
    if ip.is_loopback or ip.is_unspecified or ip.is_multicast or ip.is_reserved or ip.is_link_local:
        return False
    if s.startswith("255.") or s.endswith(".255.255.255"):
        return False
    for net in ("192.0.2.0/24", "198.51.100.0/24", "203.0.113.0/24"):
        if ip in ipaddress.IPv4Network(net):
            return False
    o = [int(x) for x in s.split(".")]
    # version numbers such as 1.0.0.0, 2.1.0.12, 6.0.0.37: small first octet with zero middle octets
    if o[0] < 30 and (o[1] == 0 or o[2] == 0) and not ip.is_private:
        return False
    return True


def is_doc(path):
    p = path.lower()
    return Path(p).suffix in DOC_EXT or Path(p).suffix in RECORD_EXT or p.startswith("research/")


def scan_text(path, text, terms, rules, history=False):
    out = []
    doc = is_doc(path)
    for no, line in enumerate(text.splitlines(), 1):
        if MARK in line:
            continue
        hits = []
        for label, rx, _repl, _lit in terms:
            if rx.search(line):
                hits.append(("ident", label))
        for m in EMAIL.finditer(line):
            local, dom = m.group(1), m.group(2)
            if not (EMAIL_OK_DOMAINS.search(dom) or EMAIL_OK_LOCAL.match(local) or dom.lower().endswith((".png", ".jpg", ".dds"))):
                hits.append(("email", m.group(0)))
        for m in IPV4.finditer(line):
            if ip_bad(m.group(1)):
                hits.append(("ip", m.group(1)))
        for rx in SECRET_PATTERNS:
            m = rx.search(line)
            if m:
                hits.append(("secret", m.group(0)[:24] + "..."))
        m = ASSIGN.search(line)
        if m and not re.search(r"(?i)(example|changeme|placeholder|dummy|test|xxxx|redacted|your[_-]|\.\.\.)", m.group(2)) \
                and re.search(r"\d", m.group(2)) and re.search(r"[A-Za-z]", m.group(2)):
            hits.append(("secret", m.group(1) + "=<value>"))
        if not history:
            m = USERPROFILE.search(line)
            if m:
                hits.append(("path", m.group(0)))
            elif not doc:
                m = HARD_DRIVE.search(line) or HARD_MSYS.search(line)
                if m:
                    hits.append(("path", m.group(0)))
                elif STRICT:
                    for m in DRIVE.finditer(line):
                        tail = line[m.start():m.start() + 40]
                        if not GENERIC_WIN.match(tail):
                            hits.append(("drive", tail.split('"')[0].split("'")[0].rstrip()))
                            break
        for kind, what in hits:
            if not allowed(path, kind, rules):
                out.append((kind, path, no, what, line.strip()[:160]))
    return out


def scan_binary(path, data, terms, rules):
    out = []
    low = data.lower()
    for label, _rx, _repl, lit in terms:
        if not lit:
            continue
        for enc in ("ascii", "utf-16-le"):
            try:
                needle = lit.lower().encode(enc)
            except UnicodeEncodeError:
                continue
            if needle in low and not allowed(path, "ident", rules):
                out.append(("ident", path, 0, label, f"(binary, {enc})"))
                break
    return out


def decode(data):
    for enc in ("utf-8", "cp1252"):
        try:
            return data.decode(enc)
        except UnicodeDecodeError:
            pass
    return data.decode("latin-1")


def is_binary(data):
    head = data[:8192]
    if head.startswith((b"\xff\xfe", b"\xfe\xff")):
        return False
    return b"\x00" in head


def scan_blob(path, data, terms, rules, history=False):
    if is_binary(data):
        return scan_binary(path, data, terms, rules)
    if data.startswith((b"\xff\xfe", b"\xfe\xff")):
        text = data.decode("utf-16", errors="replace")
    else:
        if len(data) > BIG_TEXT:
            return scan_binary(path, data, terms, rules)
        text = decode(data)
    return scan_text(path, text, terms, rules, history)


def commit_set(paths=None):
    """files git would commit: tracked (still present) + untracked not ignored"""
    args = ["ls-files", "-z", "-co", "--exclude-standard", "--"] + (paths or [])
    files = sorted({f for f in git(*args).decode("utf-8").split("\0") if f})
    return [f for f in files if (ROOT / f).is_file() and Path(f).name not in SELF]


def staged_set():
    out = git("diff", "--cached", "--name-only", "-z", "--diff-filter=ACMR")
    return [f for f in out.decode("utf-8").split("\0") if f and Path(f).name not in SELF]


def cat_blobs(shas):
    """contents of many blobs with one git process"""
    req = "".join(s + "\n" for s in shas).encode()
    buf = subprocess.run(["git", "-C", str(ROOT), "cat-file", "--batch"], input=req, capture_output=True).stdout
    out, i = [], 0
    for _ in shas:
        nl = buf.index(b"\n", i)
        header = buf[i:nl].split()
        i = nl + 1
        if len(header) < 3:
            out.append(b"")
            continue
        size = int(header[2])
        out.append(buf[i:i + size])
        i += size + 1
    return out


def staged_blobs(paths):
    """(path, staged content) for the given staged paths"""
    want = set(paths)
    shas = {}
    for rec in git("ls-files", "-s", "-z").decode("utf-8").split("\0"):
        if rec:
            meta, path = rec.split("\t", 1)
            if path in want:
                shas[path] = meta.split()[1]
    order = [p for p in paths if p in shas]
    return zip(order, cat_blobs([shas[p] for p in order]))


def history_blobs():
    objs = git("rev-list", "--objects", "--all").decode("utf-8", "replace").splitlines()
    pairs = [(l.split(" ", 1)[0], l.split(" ", 1)[1] if " " in l else "") for l in objs]
    shas = [p for p in pairs if p[1]]
    req = "".join(s + "\n" for s, _ in shas).encode()
    r = subprocess.run(["git", "-C", str(ROOT), "cat-file", "--batch"], input=req, capture_output=True)
    buf, i = r.stdout, 0
    for sha, name in shas:
        nl = buf.index(b"\n", i)
        header = buf[i:nl].split()
        i = nl + 1
        if len(header) < 3:
            continue
        size = int(header[2])
        data = buf[i:i + size]
        i += size + 1
        if header[1] == b"blob" and Path(name).name not in SELF:
            yield name, data


def fix(files, terms):
    repl_terms = [(rx, repl) for _l, rx, repl, _lit in terms if repl is not None]
    changed = 0
    for f in files:
        p = ROOT / f
        data = p.read_bytes()
        if is_binary(data) or data.startswith((b"\xff\xfe", b"\xfe\xff")):
            continue
        text = decode(data)
        new = text
        for rx, repl in repl_terms:
            new = rx.sub(lambda _m: repl, new)
        if is_doc(f):
            new = USERPROFILE.sub(lambda m: m.group(0)[:m.start(1) - m.start(0)] + "<user>", new)
        if new != text:
            enc = "utf-8"
            try:
                data.decode("utf-8")
            except UnicodeDecodeError:
                enc = "cp1252"
            p.write_bytes(new.encode(enc, errors="surrogateescape"))
            changed += 1
            print("fixed:", f)
    print(f"dfi_check --fix: {changed} file(s) changed")


def install_hook():
    hooks = ROOT / ".githooks"
    hooks.mkdir(exist_ok=True)
    hook = hooks / "pre-commit"
    if not hook.is_file():
        hook.write_text("#!/bin/sh\n# runs dfi_check on the staged content; bypass once with: git commit --no-verify\n"
                        "py=python; command -v python >/dev/null 2>&1 || py=python3\n"
                        "exec \"$py\" \"$(git rev-parse --show-toplevel)/dfi_check.py\" --staged --quiet-ok\n",
                        encoding="utf-8", newline="\n")
    git("config", "core.hooksPath", ".githooks")
    print("pre-commit hook active (core.hooksPath=.githooks)")


def main(argv):
    opts = {a for a in argv if a.startswith("--")}
    args = [a for a in argv if not a.startswith("--")]
    mx = 200
    if "--max" in argv:
        i = argv.index("--max")
        mx = int(argv[i + 1])
        args = [a for a in args if a != argv[i + 1]]
    global STRICT
    STRICT = "--strict" in opts
    if "--install-hook" in opts:
        install_hook()
        return 0
    terms, rules = load_terms(), load_allow()
    if not terms:
        print(f"note: no scrub terms file ({TERMS_FILE.relative_to(ROOT) if TERMS_FILE.is_relative_to(ROOT) else TERMS_FILE}); "
              "only generic patterns are checked. Copy dfi_scrub_terms.example.txt to local/scrub_terms.txt.",
              file=sys.stderr)
    findings = []
    if "--history" in opts:
        n = 0
        for name, data in history_blobs():
            n += 1
            findings += [f for f in scan_blob(name, data, terms, rules, history=True) if f[0] != "path"]
        scope = f"{n} blobs in history"
    elif "--staged" in opts:
        files = staged_set()
        for f, data in staged_blobs(files):
            findings += scan_blob(f, data, terms, rules)
        scope = f"{len(files)} staged file(s)"
    else:
        files = commit_set(args) if "--tracked" not in opts else [
            f for f in git("ls-files", "-z").decode("utf-8").split("\0") if f and (ROOT / f).is_file() and Path(f).name not in SELF]
        if "--fix" in opts:
            fix(files, terms)
        for f in files:
            findings += scan_blob(f, (ROOT / f).read_bytes(), terms, rules)
        scope = f"{len(files)} file(s)"
    by_kind = {}
    for k, *_ in findings:
        by_kind[k] = by_kind.get(k, 0) + 1
    if findings and "--quiet" not in opts:
        shown = {}
        for kind, path, no, what, line in sorted(findings, key=lambda x: (x[0], x[1], x[2])):
            shown[kind] = shown.get(kind, 0) + 1
            if shown[kind] <= mx:
                loc = f"{path}:{no}" if no else path
                # identifier hits never echo the term's surroundings twice; the term label is enough
                print(f"{kind:6} {loc}: {what}" + ("" if kind == "ident" else f"  | {line}"))
    summary = ", ".join(f"{k} {v}" for k, v in sorted(by_kind.items())) or "0 findings"
    if findings or "--quiet-ok" not in opts:
        print(f"dfi_check: {scope} scanned: {summary}")
    if findings and "--staged" in opts:
        print("commit blocked: fix the findings (python dfi_check.py --fix for the mechanical ones), mark a false "
              "positive with 'dfi-check: ok' or dfi_check.allow, or bypass once with git commit --no-verify")
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
