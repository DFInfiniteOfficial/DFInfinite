"""Test-phase helper: attach the private JDK's jdb to the client JVM on 127.0.0.1:8787 (launch_client64.ps1 -Jdwp),
set the breakpoints listed in a script file (one jdb command per line, e.g. "stop in bcs.Jn"), and on every hit log
"where" plus optional "print" expressions, then continue. Loopback only; read-only observation of the Java client.

Usage: python -I jdb_trace.py <script> <log> [max_hits]
Script lines starting with "print " are evaluated at every hit (errors are logged and ignored).
"""
import subprocess, sys, threading, time, queue
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
JDB = (dfi.REBUILD64 / 'toolchain/jdk8/bin/jdb.exe')


def main():
    script = [l.strip() for l in Path(sys.argv[1]).read_text().splitlines() if l.strip() and not l.startswith('#')]
    log = open(sys.argv[2], 'w', encoding='utf-8', buffering=1)
    max_hits = int(sys.argv[3]) if len(sys.argv) > 3 else 300
    for l in script:
        if l.startswith("#max "):
            max_hits = int(l.split()[1])
    stops = [l for l in script if not l.startswith('print ')]
    prints = [l for l in script if l.startswith('print ')]
    for attempt in range(60):
        p = subprocess.Popen([str(JDB), '-connect', 'com.sun.jdi.SocketAttach:hostname=127.0.0.1,port=8787'],
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
        time.sleep(3)
        if p.poll() is None:
            break
        log.write('attach failed: %s\n' % p.stdout.read())
        time.sleep(2)
    else:
        return 1
    hits = queue.Queue()

    def reader():
        for line in p.stdout:
            log.write('%s %s' % (time.strftime('%H:%M:%S'), line))
            if 'Breakpoint hit:' in line:
                hits.put(line)
    threading.Thread(target=reader, daemon=True).start()

    def send(cmd):
        p.stdin.write(cmd + '\n')
        p.stdin.flush()
    for s in stops:
        send(s)
    count = 0
    while p.poll() is None:
        try:
            hits.get(timeout=1.0)
        except queue.Empty:
            continue
        count += 1
        time.sleep(0.2)
        send('where')
        time.sleep(0.2)
        for pr in prints:
            send(pr)
            time.sleep(0.15)
        send('cont')
        time.sleep(0.05)
        if count >= max_hits:
            log.write('max hits reached: clearing breakpoints\n')
            for s in stops:
                if s.startswith('stop in '):
                    send('clear ' + s[len('stop in '):])
            send('cont')
            break
    while p.poll() is None:
        time.sleep(1)
    return 0


if __name__ == '__main__':
    sys.exit(main())
