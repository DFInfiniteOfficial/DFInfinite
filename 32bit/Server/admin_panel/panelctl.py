"""Start / stop / status of the admin panel (hidden, detached; no console window).

    python panelctl.py start [--open]   start pythonw admin_panel.py in the background (--open: open the browser)
    python panelctl.py stop
    python panelctl.py status
    python panelctl.py token            print the login token
    python panelctl.py set-password [--save-copy]
                                        set the admin password (read from stdin / typed without echo); stored only as a
                                        salted scrypt hash in state/admin_password.json. --save-copy also keeps the
                                        plain text in state/admin_password.txt (mode 0600) for the owner.
On the Linux server the panel runs as the systemd unit dfi-panel (linux/dfi-panel.service); start/stop it with systemctl.
"""
import os
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
STATE = os.path.join(HERE, "state")
PIDF = os.path.join(STATE, "panel.pid")
PORT = 21090
URL = "http://127.0.0.1:%d/" % PORT
DETACHED = 0x00000008
NEW_GROUP = 0x00000200
NO_WINDOW = 0x08000000


def pid_alive(pid):
    if os.name != "nt":
        try:
            os.kill(pid, 0)
            return True
        except OSError:
            return False
    import ctypes
    h = ctypes.windll.kernel32.OpenProcess(0x1000, False, pid)
    if not h:
        return False
    code = ctypes.c_ulong()
    ctypes.windll.kernel32.GetExitCodeProcess(h, ctypes.byref(code))
    ctypes.windll.kernel32.CloseHandle(h)
    return code.value == 259


def running():
    try:
        pid = int(open(PIDF).read().strip())
    except (OSError, ValueError):
        return None
    return pid if pid_alive(pid) else None


def responds():
    try:
        urllib.request.urlopen(URL, timeout=2).read(16)
        return True
    except Exception:
        return False


def start(open_browser):
    pid = running()
    if pid:
        print("already running, pid %d - %s" % (pid, URL))
    else:
        exe = os.path.join(os.path.dirname(sys.executable), "pythonw.exe")
        if not os.path.isfile(exe):
            exe = sys.executable
        os.makedirs(STATE, exist_ok=True)
        out = open(os.path.join(STATE, "panel_console.log"), "ab")
        subprocess.Popen([exe, os.path.join(HERE, "admin_panel.py"), "--port", str(PORT)], cwd=HERE,
                         stdin=subprocess.DEVNULL, stdout=out, stderr=out, close_fds=True,
                         creationflags=DETACHED | NEW_GROUP | NO_WINDOW)
        for _ in range(40):
            time.sleep(0.25)
            if responds():
                break
        print("started, pid %s - %s" % (running(), URL) if responds() else "did not answer yet - see state\\panel_console.log")
    tok = os.path.join(STATE, "admin_token.txt")
    if os.path.isfile(tok):
        print("login token: " + open(tok).read().strip())
    if open_browser:
        os.startfile(URL)


def stop():
    pid = running()
    if not pid:
        print("not running")
        return
    subprocess.run(["taskkill", "/PID", str(pid), "/F"], capture_output=True, creationflags=NO_WINDOW)
    time.sleep(0.5)
    try:
        os.remove(PIDF)
    except OSError:
        pass
    print("stopped pid %d" % pid)


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "status"
    if cmd == "start":
        start("--open" in sys.argv)
    elif cmd == "stop":
        stop()
    elif cmd == "restart":
        stop()
        start("--open" in sys.argv)
    elif cmd == "set-password":
        import getpass
        sys.path.insert(0, HERE)
        import authpw
        pw = getpass.getpass("new admin password: ") if sys.stdin.isatty() else sys.stdin.readline().strip()
        if len(pw) < 12:
            sys.exit("refused: use at least 12 characters")
        old = os.umask(0o077) if os.name != "nt" else None
        os.makedirs(STATE, exist_ok=True)
        authpw.save(os.path.join(STATE, "admin_password.json"), authpw.hash_password(pw))
        if "--save-copy" in sys.argv:
            p = os.path.join(STATE, "admin_password.txt")
            fd = os.open(p, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(fd, "w") as f:
                f.write(pw + "\n")
        if old is not None:
            os.umask(old)
        print("admin password set (hash in %s); the running panel uses it from the next login" % os.path.join(STATE, "admin_password.json"))
    elif cmd == "token":
        print(open(os.path.join(STATE, "admin_token.txt")).read().strip())
    else:
        pid = running()
        print(("running, pid %d, %s, answers: %s" % (pid, URL, responds())) if pid else "not running")
