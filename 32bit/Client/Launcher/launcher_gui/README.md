# Darkfall 1.0 owner's launcher (Phase 5, GUI half)

A Windows desktop launcher that replaces `SFLobby.exe`: log in, pick a server, patch the install from a
manifest you host, start the game client with the lobby shared-memory block filled in. Python 3 +
tkinter, standard library only, runs on the system Python the project already uses (3.12.1 checked).

| File | Role |
|---|---|
| `DarkfallLauncher.pyw` | the window (tkinter): Play / Patch / Settings tabs; a thin shell over `launcher_core` |
| `launcher_core.py` | all the logic, GUI-free and unit-tested: settings, DPAPI, server list, lobby block, java command line, client session, patch jobs; also a small CLI |
| `run_launcher.bat` | double-click starter (`pythonw -I DarkfallLauncher.pyw`, no console window) |
| `test_launcher.py` | 20 headless tests (never starts the game, never maps the real lobby name, never touches port 21000) |

## Run it

```
32bit\Client\Launcher\launcher_gui\run_launcher.bat
```
or, equivalently, `pythonw -I 32bit\Client\Launcher\launcher_gui\DarkfallLauncher.pyw` (use `python -I`
instead of `pythonw` if you want a console with tracebacks). Files it keeps, all in
`%APPDATA%\DarkfallLauncher\`: `settings.json`, `launcher.log`, `client_stdout.log` (the game's stdout/stderr,
appended per run with the command line), `serverlist.cache.json`. Set `DARKFALL_LAUNCHER_HOME` to move that folder.

Command-line helpers (same settings file):
```
python -I launcher_core.py --print-command          # the exact java command Play would run + install problems
python -I launcher_core.py --serverlist             # fetch + print the server list
python -I launcher_core.py --check                  # manifest version vs <install>\.patch_state.json
python -I launcher_core.py --block --account x      # hex dump of the lobby block it would write (nothing is mapped)
```

## What each tab does

**Play**
* Account + password (masked). "Remember account" stores the name in `settings.json`. "Remember password"
  stores it DPAPI-encrypted for the current Windows user (`CryptProtectData`, base64 in `password_dpapi`);
  with it off nothing is stored. The password is never logged and never on a command line: it only goes
  into lobby string C, which the client hashes (SHA-1) before anything leaves the machine.
* Server picker fed from `serverlist.json` (Settings > server list URL / path, default `<patch url>serverlist.json`).
  The built-in entry **"Local dev server 127.0.0.1:21000"** is always first. Offline, the last fetched list
  is used from `serverlist.cache.json` and the status line says so. Optional entry keys are honoured:
  `id_a`, `id_b` (override the lobby ids for that server; `id_b` = character id), `manifest` (that server's
  own manifest URL, used by Check/Update when the server is selected), `description`.
* Files: "Check for updates" fetches the manifest and compares its `version` with `<install>\.patch_state.json`
  ("up to date" / "update X -> Y"). "Update now" runs the patcher.
* **PLAY** is enabled only after a successful verify/update (exit code 0), or when the manifest version equals the
  installed one, or when "Skip patching (developer)" is on, or when no patch URL is configured. Play then:
  1. saves the settings, checks the install (java.exe, test1048.jar, sfmiddleware.dll, client.xml, override dir);
  2. creates the named mapping `SFLOBBY_LOGININFO_DATA` (272 bytes) + `MapViewOfFile`, writes the block
     (magic `0x00010000`, `id_a` @0x04, character id @0x08, AF_INET @0x10, port BE @0x12, IPv4 @0x14, port LE
     @0x18, token @0x1c, account @0x48, password @0xcc; byte-identical to `dflaunch.build_block`, tested),
     creates the manual-reset event `SFLOBBY_LOGININFO_EVENT` and `SetEvent`s it;
  3. starts the client **without a console window** (`CREATE_NO_WINDOW`), cwd = install root:
     `<root>/jre/bin/java.exe -Xmx160m -Xms160m -Djava.library.path=<root>/Build/All/Bin -cp [<override>;]<root>/Build/All/test1048.jar spenefett.SFMainClient`
  4. keeps mapping, view and event handles open until the client exits (a watcher thread polls every 0.5 s and
     logs the offsets the client zeroes), then releases them and shows "exited with code N". The launcher
     minimises while the client runs (Settings) and comes back when it exits.
  A warning is logged if the mapping already existed (another launcher/client holding it).

**Patch** - buttons map 1:1 to `patch_client.py` flags, run in a background thread inside the launcher process
(the module is imported; no console windows), output in the log pane, progress bar from its `verified N/M` /
`N/M files` lines:
* Check files = `--verify-only` (repair check, exit 1 if anything differs)
* Plan = `--dry-run`, Update = patch (+ `--prune` when the checkbox is on; default off, stray files are kept)
* Undo last patch = `--rollback latest` (asks first), List backups = `--list-backups`
* "Skip patching (developer)" - remembered; Play works without a green check and says "(unpatched)".
Update/rollback are refused while the client is running. Nothing is ever deleted: replaced files go to
`<install>\.patch_backup\<version>\`.

**Settings** - install root (default: the dev tree's `32bit\Client\Game`, found from the launcher's folder), java.exe (blank = bundled JRE), patch URL or
folder (holds `manifest.json` + `serverlist.json`), server list URL/path override, **override class folder**
(prepended to `-cp`, e.g. `32bit\Client\Source\override`; same idea as dflaunch's planned `--override`),
character id (lobby u32 @0x08; **0 = the game shows creation/selection**; after a character exists use the number
from `Source\server_host\accounts\accounts.properties`, `account.<name>.characters`; the Frontend refuses ids
below 50000 other than 0), `id_a`, token (string A, default `TOKEN-A`, free-form for dfhost), `-Xmx`/`-Xms`
(the 2015 160m defaults), extra java args (the spec lists no window options, so this is the passthrough),
patcher threads, minimise-on-play. "Show Play command" prints the exact command line into the Play log.

`settings.json` keys: `install_dir, java_path, patch_url, serverlist_url, override_dir, character_id, id_a, token,
account, remember_account, remember_password, password_dpapi, last_server, skip_patching, prune, workers, xmx,
xms, extra_java_args, minimize_on_play`. Unknown keys and wrong types are ignored with a log line.

## Accounts (dfhost Frontend)

The Frontend (`dfhost.frontend.FrontendHost`, port 21000) checks account name + password; with
`dfhost.autoCreateAccounts=true` (the default) an unknown account is created on first login with the password
used, into `Source\server_host\accounts\accounts.properties`. So for a new player: type a name and password,
character id 0, Play, create the character in game; then put the character id into Settings (or into the
server list entry as `id_b`).

## Publishing a server list and a build

Everything is the patcher's job (`Source\patcher\README.md` section 1); the launcher only needs GET on two
JSON files and the file bodies:

```powershell
# manifest of the install you ship
python -I 32bit\Client\Patcher\build_manifest.py --root 32bit\Client\Game --version 1048-2026.10.21 --out C:\patchroot\manifest.json
# server list (hand-edit later; name/host/port required, description/id_a/id_b/manifest optional)
python -I 32bit\Client\Patcher\serve_patches.py --root C:\patchroot --files-root 32bit\Client\Game --init-serverlist "Owner EU1" 192.0.2.10 21000 "Frontend on the LAN" --dry-run
# serve (or upload manifest.json, serverlist.json and files\ to any static host)
python -I 32bit\Client\Patcher\serve_patches.py --root C:\patchroot --files-root 32bit\Client\Game --bind 0.0.0.0 --port 8080
```
Players put `http://<your host>:8080/` into Settings > Patch URL. `serverlist.json` can also be a local path
(Settings > server list) for a LAN without a web server.

## Rolling back

* A bad patch: Patch tab > "Undo last patch" (= `python -I Source\patcher\patch_client.py --target <install> --rollback latest`).
  Backups are undone newest first; repeat for older ones. The state version goes back to the previous one.
* The launcher itself: it writes nothing into the install except what the patcher does; delete
  `%APPDATA%\DarkfallLauncher\` to reset it. The old command-line launcher `Source\launcher\dflaunch.py` is untouched.

## Tests

`python -I 32bit\Client\Launcher\launcher_gui\test_launcher.py` - 20 tests, ~15 s, all passing 2026-10-20:
* lobby block bytes == `dflaunch.build_block` for 5 input sets (incl. truncation and UTF-8); layout, NUL
  termination, range checks;
* the real Win32 mapping/event path with a **private mapping name**: create, write, read back, a second opener
  sees `ERROR_ALREADY_EXISTS`, changed-offset detection, handle release;
* exact reference java command line, override dir first on `-cp`, extra args, install checks, patcher argv, progress parser;
* settings round trip, forget-account/password, bad-type tolerance, DPAPI round trip (+ garbage input);
* server list parsing (valid, 6 invalid shapes), built-in default merge, local file, cache fallback, unreachable URL;
* `ClientSession` against a fake `java` (.bat exiting 7): block held while it runs, released after, exit code reported,
  password not on the command line; server-list `id_a`/`id_b` override the settings;
* full patch flow against a scratch install served on `127.0.0.1:18081` by `serve_patches.py`: verify finds
  exactly the damage (20 ok, 1 missing, 3 changed, 1/4 chunks), dry run writes nothing, update repairs and
  reaches progress 1.0, re-verify clean + "up to date", list/rollback restores the damage, `--prune` + rollback,
  bad URL reported not raised, stdout/argv restored; scratch removed afterwards;
* the GUI headless: hidden `Tk` root, no mainloop, `startup()` pumped with `update()`: server list filled,
  manifest version shown, `collect_settings` incl. DPAPI, validation error, a verify job through the GUI's queue,
  skip-patching enables Play.

**Untested: the live GUI run** - opening the window for real, clicking Play and the real client reading the real
`SFLOBBY_LOGININFO_DATA` block from this launcher (the block bytes and the command line are identical to
`dflaunch.py`, which has driven the client successfully, but this program has not been run with the screen).
First real run: Settings tab, check the install root and (optionally) the patch URL, Save; Play tab, account +
password, server "Local dev server", PLAY. If nothing happens, read `%APPDATA%\DarkfallLauncher\launcher.log`
and `client_stdout.log`.
