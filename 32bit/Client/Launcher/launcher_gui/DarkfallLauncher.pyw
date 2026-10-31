r"""Darkfall 1.0 owner's launcher - tkinter window over launcher_core.py.

Open it with run_launcher.bat, or:  pythonw -I 32bit\Client\Launcher\launcher_gui\DarkfallLauncher.pyw
Settings + log: %APPDATA%\DarkfallLauncher\ (settings.json, launcher.log, client_stdout.log, serverlist.cache.json).

Tabs: Play (login, server, patch state, Play), Patch (check / update / undo, progress, log), Settings.
All work (server list, manifest check, patching, the running client) happens in background threads
that post to a queue; the window drains it with after(). Nothing here talks to Win32 or the
patcher directly - that is launcher_core, which is unit-tested headless.
"""
import logging
import os
import queue
import sys
import threading
import tkinter as tk
from tkinter import ttk, messagebox, filedialog

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import launcher_core as core  # noqa: E402

log = logging.getLogger(core.APP_NAME)


class LauncherApp:
    """The window. root is a tk.Tk (or any Tk root; the tests pass a withdrawn one and never mainloop)."""

    def __init__(self, root, settings=None, autostart=True):
        self.root = root
        self.s = settings if settings is not None else core.load_settings()
        self.q = queue.Queue()
        self.servers = core.merge_default_server([])
        self.patch_ok = False          # the green light for Play
        self.patch_job = None
        self.session = None
        self.remote_version = None
        root.title("Darkfall Infinite")
        root.minsize(640, 520)
        root.protocol("WM_DELETE_WINDOW", self.on_close)
        self._build()
        self._load_settings_into_widgets()
        self._refresh_play_state()
        root.after(100, self._drain)
        if autostart:
            root.after(200, self.startup)

    # ------------------------------------------------------------------ widgets
    def _build(self):
        nb = self.nb = ttk.Notebook(self.root)
        nb.pack(fill="both", expand=True, padx=6, pady=6)
        self.tab_play, self.tab_patch, self.tab_settings = (ttk.Frame(nb, padding=8) for _ in range(3))
        nb.add(self.tab_play, text="Play")
        nb.add(self.tab_patch, text="Patch")
        nb.add(self.tab_settings, text="Settings")
        self._build_play()
        self._build_patch()
        self._build_settings()
        self.status = tk.StringVar(value="ready")
        ttk.Label(self.root, textvariable=self.status, anchor="w", relief="sunken").pack(fill="x", padx=6, pady=(0, 6))

    def _build_play(self):
        f = self.tab_play
        lf = ttk.LabelFrame(f, text="Login", padding=8)
        lf.pack(fill="x")
        self.v_account = tk.StringVar()
        self.v_password = tk.StringVar()
        self.v_remember = tk.BooleanVar()
        self.v_remember_pw = tk.BooleanVar()
        ttk.Label(lf, text="Account").grid(row=0, column=0, sticky="w")
        ttk.Entry(lf, textvariable=self.v_account, width=32).grid(row=0, column=1, sticky="we", padx=4)
        ttk.Label(lf, text="Password").grid(row=1, column=0, sticky="w")
        ttk.Entry(lf, textvariable=self.v_password, show="*", width=32).grid(row=1, column=1, sticky="we", padx=4)
        ttk.Checkbutton(lf, text="Remember account", variable=self.v_remember).grid(row=0, column=2, sticky="w", padx=8)
        ttk.Checkbutton(lf, text="Remember password (encrypted with Windows DPAPI for this user)",
                        variable=self.v_remember_pw).grid(row=1, column=2, sticky="w", padx=8)
        lf.columnconfigure(1, weight=1)

        sf = ttk.LabelFrame(f, text="Server", padding=8)
        sf.pack(fill="x", pady=(8, 0))
        self.v_server = tk.StringVar()
        self.cb_server = ttk.Combobox(sf, textvariable=self.v_server, state="readonly", width=60)
        self.cb_server.grid(row=0, column=0, sticky="we")
        self.cb_server.bind("<<ComboboxSelected>>", lambda e: self._on_server_pick())
        ttk.Button(sf, text="Refresh list", command=self.refresh_serverlist).grid(row=0, column=1, padx=6)
        self.v_server_desc = tk.StringVar()
        ttk.Label(sf, textvariable=self.v_server_desc, foreground="#555").grid(row=1, column=0, columnspan=2, sticky="w")
        sf.columnconfigure(0, weight=1)

        pf = ttk.LabelFrame(f, text="Files", padding=8)
        pf.pack(fill="x", pady=(8, 0))
        self.v_patch_state = tk.StringVar(value="not checked")
        ttk.Label(pf, textvariable=self.v_patch_state).grid(row=0, column=0, sticky="w")
        ttk.Button(pf, text="Check for updates", command=self.check_updates).grid(row=0, column=1, padx=4)
        ttk.Button(pf, text="Update now", command=lambda: self.run_patch("update")).grid(row=0, column=2, padx=4)
        pf.columnconfigure(0, weight=1)

        bf = ttk.Frame(f)
        bf.pack(fill="x", pady=(12, 0))
        self.btn_play = ttk.Button(bf, text="PLAY", command=self.play, width=18)
        self.btn_play.pack(side="left")
        self.v_client_state = tk.StringVar(value="client: not running")
        ttk.Label(bf, textvariable=self.v_client_state).pack(side="left", padx=12)

        self.play_log = tk.Text(f, height=10, wrap="word", state="disabled")
        self.play_log.pack(fill="both", expand=True, pady=(8, 0))

    def _build_patch(self):
        f = self.tab_patch
        top = ttk.Frame(f)
        top.pack(fill="x")
        ttk.Button(top, text="Check files (verify only)", command=lambda: self.run_patch("verify")).pack(side="left")
        ttk.Button(top, text="Plan (dry run)", command=lambda: self.run_patch("dry-run")).pack(side="left", padx=4)
        ttk.Button(top, text="Update", command=lambda: self.run_patch("update")).pack(side="left", padx=4)
        ttk.Button(top, text="Undo last patch", command=self.undo_patch).pack(side="left", padx=4)
        ttk.Button(top, text="List backups", command=lambda: self.run_patch("list-backups")).pack(side="left", padx=4)
        opts = ttk.Frame(f)
        opts.pack(fill="x", pady=(6, 0))
        self.v_skip = tk.BooleanVar()
        self.v_prune = tk.BooleanVar()
        ttk.Checkbutton(opts, text="Skip patching (developer: Play without a green check)", variable=self.v_skip,
                        command=self._skip_changed).pack(side="left")
        ttk.Checkbutton(opts, text="Prune stray files into the backup (--prune)", variable=self.v_prune,
                        command=lambda: self._set("prune", self.v_prune.get())).pack(side="left", padx=12)
        self.progress = ttk.Progressbar(f, mode="determinate", maximum=1000)
        self.progress.pack(fill="x", pady=(8, 0))
        self.patch_log = tk.Text(f, height=18, wrap="none", state="disabled", font=("Consolas", 9))
        self.patch_log.pack(fill="both", expand=True, pady=(6, 0))

    def _build_settings(self):
        f = self.tab_settings
        self.sv = {}
        rows = [
            ("install_dir", "Install root", "dir"),
            ("java_path", "java.exe (blank = <install>\\jre\\bin\\java.exe)", "file"),
            ("patch_url", "Patch URL / folder (holds manifest.json + serverlist.json)", None),
            ("serverlist_url", "Server list URL / path (blank = <patch url>serverlist.json)", None),
            ("override_dir", "Override class folder (first on -cp; blank = none)", "dir"),
            ("character_id", "Character id (lobby u32 @0x08; 0 = create/select in game)", None),
            ("id_a", "id_a (lobby u32 @0x04)", None),
            ("token", "Login token (lobby string A, max 40 chars)", None),
            ("xmx", "Java -Xmx", None),
            ("xms", "Java -Xms", None),
            ("extra_java_args", "Extra java args (space separated; the spec lists no window options)", None),
            ("workers", "Patcher threads", None),
        ]
        for i, (key, label, kind) in enumerate(rows):
            ttk.Label(f, text=label).grid(row=i, column=0, sticky="w", pady=2)
            v = tk.StringVar()
            self.sv[key] = v
            ttk.Entry(f, textvariable=v, width=52).grid(row=i, column=1, sticky="we", padx=4)
            if kind == "dir":
                ttk.Button(f, text="...", width=3, command=lambda v=v: self._browse_dir(v)).grid(row=i, column=2)
            elif kind == "file":
                ttk.Button(f, text="...", width=3, command=lambda v=v: self._browse_file(v)).grid(row=i, column=2)
        self.v_minimize = tk.BooleanVar()
        ttk.Checkbutton(f, text="Minimise the launcher while the client runs", variable=self.v_minimize).grid(
            row=len(rows), column=0, columnspan=2, sticky="w", pady=4)
        bf = ttk.Frame(f)
        bf.grid(row=len(rows) + 1, column=0, columnspan=3, sticky="w", pady=8)
        ttk.Button(bf, text="Save settings", command=self.save_settings).pack(side="left")
        ttk.Button(bf, text="Show Play command", command=self.show_command).pack(side="left", padx=6)
        ttk.Button(bf, text="Open settings folder", command=lambda: os.startfile(core.app_dir())).pack(side="left", padx=6)
        ttk.Label(f, text="Settings file: " + core.settings_path(), foreground="#555").grid(
            row=len(rows) + 2, column=0, columnspan=3, sticky="w")
        f.columnconfigure(1, weight=1)

    # ------------------------------------------------------------------ settings <-> widgets
    def _load_settings_into_widgets(self):
        s = self.s
        for key, v in self.sv.items():
            val = s.get(key, core.DEFAULT_SETTINGS[key])
            v.set(" ".join(val) if isinstance(val, list) else str(val))
        self.v_minimize.set(bool(s.get("minimize_on_play", True)))
        self.v_account.set(s.get("account", "") if s.get("remember_account") else "")
        self.v_remember.set(bool(s.get("remember_account", True)))
        self.v_remember_pw.set(bool(s.get("remember_password", False)))
        if s.get("remember_password") and s.get("password_dpapi"):
            self.v_password.set(core.unprotect_password(s["password_dpapi"]))
        self.v_skip.set(bool(s.get("skip_patching", False)))
        self.v_prune.set(bool(s.get("prune", False)))

    def collect_settings(self):
        """Widgets -> a settings dict (validated). Raises ValueError with a message for the user."""
        s = dict(self.s)
        for key, v in self.sv.items():
            raw = v.get().strip()
            default = core.DEFAULT_SETTINGS[key]
            if isinstance(default, bool):
                s[key] = raw.lower() in ("1", "true", "yes", "on")
            elif isinstance(default, int):
                try:
                    s[key] = int(raw or 0)
                except ValueError:
                    raise ValueError("%s must be a whole number" % key)
            elif isinstance(default, list):
                s[key] = raw.split()
            else:
                s[key] = raw
        if not 0 <= s["character_id"] <= 0xFFFFFFFF or not 0 <= s["id_a"] <= 0xFFFFFFFF:
            raise ValueError("character id / id_a must be 0..4294967295")
        if len(s["token"].encode("utf-8")) > 43:
            raise ValueError("token must fit in 43 bytes")
        s["minimize_on_play"] = bool(self.v_minimize.get())
        s["remember_account"] = bool(self.v_remember.get())
        s["remember_password"] = bool(self.v_remember_pw.get())
        s["account"] = self.v_account.get().strip() if s["remember_account"] else ""
        s["password_dpapi"] = core.protect_password(self.v_password.get()) if s["remember_password"] else ""
        s["skip_patching"] = bool(self.v_skip.get())
        s["prune"] = bool(self.v_prune.get())
        s["last_server"] = self.v_server.get()
        return s

    def save_settings(self, quiet=False):
        try:
            self.s = self.collect_settings()
        except ValueError as ex:
            if not quiet:
                messagebox.showerror("Settings", str(ex))
            return False
        try:
            path = core.save_settings(self.s)
        except OSError as ex:
            if not quiet:
                messagebox.showerror("Settings", "could not write settings: %s" % ex)
            return False
        self.set_status("settings saved to " + path)
        return True

    def _set(self, key, value):
        self.s[key] = value
        try:
            core.save_settings(self.s)
        except OSError as ex:
            log.warning("save failed: %s", ex)

    def _skip_changed(self):
        self._set("skip_patching", bool(self.v_skip.get()))
        self._refresh_play_state()

    def _browse_dir(self, var):
        d = filedialog.askdirectory(initialdir=var.get() or self.s["install_dir"])
        if d:
            var.set(os.path.normpath(d))

    def _browse_file(self, var):
        p = filedialog.askopenfilename(initialdir=os.path.dirname(var.get()) or self.s["install_dir"])
        if p:
            var.set(os.path.normpath(p))

    # ------------------------------------------------------------------ queue plumbing
    def post(self, fn, *args):
        """Called from worker threads: run fn(*args) on the Tk thread."""
        self.q.put((fn, args))

    def _drain(self):
        try:
            while True:
                fn, args = self.q.get_nowait()
                try:
                    fn(*args)
                except Exception:
                    log.exception("ui callback failed")
        except queue.Empty:
            pass
        self.root.after(100, self._drain)

    def set_status(self, text):
        self.status.set(text)
        log.info("status: %s", text)

    def _append(self, widget, line):
        widget.configure(state="normal")
        widget.insert("end", line + "\n")
        widget.see("end")
        widget.configure(state="disabled")

    def play_log_line(self, line):
        self._append(self.play_log, line)

    def patch_log_line(self, line):
        self._append(self.patch_log, line)

    # ------------------------------------------------------------------ startup sequence (spec 3.2)
    def startup(self):
        self.play_log_line("install: %s (version %s)" % (self.s["install_dir"], core.read_install_version(self.s["install_dir"])))
        for p in core.check_install(self.s):
            self.play_log_line("problem: " + p)
        self.refresh_serverlist()
        if self.s.get("patch_url") and not self.s.get("skip_patching"):
            self.check_updates()
        elif not self.s.get("patch_url"):
            self.v_patch_state.set("no patch URL configured (Settings) - patching disabled")
        self._refresh_play_state()

    def refresh_serverlist(self):
        url = core.serverlist_url_for(self.s)
        self.set_status("loading server list...")

        def work():
            servers, status = core.load_serverlist(url)
            self.post(self._serverlist_loaded, servers, status)
        threading.Thread(target=work, daemon=True).start()

    def _serverlist_loaded(self, servers, status):
        self.servers = servers
        labels = [core.server_label(s) for s in servers]
        self.cb_server["values"] = labels
        want = self.s.get("last_server") or ""
        pick = next((l for l in labels if l == want or l.startswith(want + "  (")), labels[0])
        self.v_server.set(pick)
        self._on_server_pick()
        self.set_status(status)
        self.play_log_line(status)

    def current_server(self):
        label = self.v_server.get()
        for s in self.servers:
            if core.server_label(s) == label:
                return s
        return self.servers[0]

    def _on_server_pick(self):
        s = self.current_server()
        extra = []
        if "id_b" in s:
            extra.append("character id from list: %d" % s["id_b"])
        if s.get("manifest"):
            extra.append("own manifest: " + s["manifest"])
        self.v_server_desc.set("; ".join([s.get("description", "")] + extra).strip("; "))
        self.s["last_server"] = self.v_server.get()

    def check_updates(self):
        url = self.current_server().get("manifest") or core.manifest_url_for(self.s)
        if not url:
            self.v_patch_state.set("no patch URL configured (Settings) - patching disabled")
            return
        self.v_patch_state.set("checking %s ..." % url)

        def work():
            try:
                remote, local, msg = core.check_manifest_version(url, self.s["install_dir"])
                self.post(self._version_checked, remote, local, msg)
            except Exception as ex:
                self.post(self._version_checked, None, None, "manifest check failed: %s" % ex)
        threading.Thread(target=work, daemon=True).start()

    def _version_checked(self, remote, local, msg):
        self.remote_version = remote
        self.v_patch_state.set(msg)
        self.play_log_line(msg)
        if remote is not None and remote == local and not self.patch_ok:
            # same version string as the last successful patch: trust the state file, offer verify
            self.patch_ok = True
        self._refresh_play_state()

    # ------------------------------------------------------------------ patching
    def run_patch(self, mode):
        if self.patch_job is not None and self.patch_job.is_alive():
            messagebox.showinfo("Patch", "a patch job is already running")
            return
        if self.session is not None and self.session.running() and mode in ("update", "rollback"):
            messagebox.showwarning("Patch", "close the game client before changing files")
            return
        try:
            url = self.current_server().get("manifest") or None
            argv = core.patch_argv(self.s, mode, url)
        except ValueError as ex:
            messagebox.showerror("Patch", str(ex))
            return
        self.nb.select(self.tab_patch)
        self.patch_log_line("> patch_client %s" % " ".join(argv))
        self.progress["value"] = 0
        if mode in ("update", "rollback"):
            self.patch_ok = False
            self._refresh_play_state()
        self.patch_job = core.PatchJob(
            argv,
            on_line=lambda line: self.post(self.patch_log_line, line),
            on_progress=lambda p: self.post(self.progress.configure, {"value": int(p * 1000)}),
            on_done=lambda rc: self.post(self._patch_done, mode, rc))
        self.set_status("patch job running: " + mode)
        self.patch_job.start()

    def _patch_done(self, mode, rc):
        self.progress["value"] = 1000
        text = {"verify": "verify", "update": "update", "dry-run": "dry run", "rollback": "rollback", "list-backups": "list"}[mode]
        self.patch_log_line("< %s finished with exit code %d" % (text, rc))
        if mode in ("verify", "update"):
            self.patch_ok = rc == 0
            if rc == 0:
                self.v_patch_state.set("files OK (version %s)" % core.read_install_version(self.s["install_dir"]))
            else:
                self.v_patch_state.set("%s failed (exit %d) - see the Patch tab" % (text, rc))
        elif mode == "rollback":
            self.patch_ok = False
            self.v_patch_state.set("rolled back to version %s - check files again" % core.read_install_version(self.s["install_dir"]))
        self.set_status("%s: exit code %d" % (text, rc))
        self._refresh_play_state()

    def undo_patch(self):
        if not messagebox.askyesno("Undo last patch", "Move the files of the newest backup back into the install "
                                   "(patch_client --rollback latest)?"):
            return
        self.run_patch("rollback")

    # ------------------------------------------------------------------ play
    def _refresh_play_state(self):
        running = self.session is not None and self.session.running()
        ok = self.patch_ok or bool(self.s.get("skip_patching")) or not self.s.get("patch_url")
        self.btn_play.configure(state="normal" if (ok and not running) else "disabled")
        if not ok:
            self.btn_play.configure(text="PLAY (check files first)")
        else:
            self.btn_play.configure(text="PLAY" + (" (unpatched)" if self.s.get("skip_patching") and self.s.get("patch_url") else ""))

    def play(self):
        if self.patch_job is not None and self.patch_job.is_alive():
            messagebox.showwarning("Play", "wait for the patch job to finish")
            return
        if not self.save_settings():
            return
        account, password = self.v_account.get().strip(), self.v_password.get()
        if not account:
            messagebox.showerror("Play", "enter an account name")
            return
        probs = core.check_install(self.s)
        if probs:
            messagebox.showerror("Play", "\n".join(probs))
            return
        server = self.current_server()
        self.play_log_line("starting client -> %s (%s:%d), character id %d" % (
            server["name"], server["host"], server["port"], server.get("id_b", self.s["character_id"])))
        try:
            self.session = core.ClientSession(self.s, server, account, password, self._client_event).start()
        except Exception as ex:
            log.exception("start failed")
            messagebox.showerror("Play", "could not start the client: %s" % ex)
            self.session = None
            return
        self.v_client_state.set("client: running (pid %d)" % self.session.proc.pid)
        self._refresh_play_state()
        if self.s.get("minimize_on_play"):
            self.root.iconify()

    def _client_event(self, kind, text):
        self.post(self._client_event_ui, kind, text)

    def _client_event_ui(self, kind, text):
        self.play_log_line(text)
        if kind == "exited":
            self.v_client_state.set("client: " + text)
            self.set_status("client " + text)
            self.root.deiconify()
            self._refresh_play_state()

    def show_command(self):
        try:
            s = self.collect_settings()
        except ValueError as ex:
            messagebox.showerror("Settings", str(ex))
            return
        cmd, cwd = core.command_from_settings(s)
        self.nb.select(self.tab_play)
        self.play_log_line("cwd: " + cwd)
        self.play_log_line(" ".join(cmd))

    def on_close(self):
        if self.session is not None and self.session.running():
            if not messagebox.askyesno("Quit", "The game client is running. Closing the launcher releases the lobby "
                                       "block (harmless after login). Quit anyway?"):
                return
        self.save_settings(quiet=True)
        self.root.destroy()


def main():
    core.setup_logging()
    log.info("launcher starting (python %s)", sys.version.split()[0])
    root = tk.Tk()
    try:
        ttk.Style().theme_use("vista")
    except tk.TclError:
        pass
    LauncherApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
