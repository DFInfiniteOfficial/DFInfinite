# Darkfall Infinite launcher (Qt)

The player launcher: a frameless dark window (1000 x 620) with the Darkfall Infinite wordmark, night-sky art, a news
card, a server status pill and exactly three actions: **LOGIN**, **CREATE ACCOUNT**, **UPDATE**. Python 3 + PySide6,
shipped as a Windows exe (PyInstaller one-folder), so players need no Python. It replaces the tkinter launcher in the
player package (that one stays as the fallback, `PLAY_CLASSIC_LAUNCHER.bat`).

All the tested low-level logic is **reused, not rewritten**: `Source\launcher_gui\launcher_core.py` (settings file,
DPAPI, the 272-byte `SFLOBBY_LOGININFO_DATA` block, the exact java command line, `ClientSession`, `run_patch_client`),
`Source\patcher\patch_client.py`, `Source\launcher\dflaunch.py` (display modes, persistence rewrite) and
`Source\tools\player_package\player_setup.py`.

| File | Role |
|---|---|
| `launcher_app.py` | the window: layout, three actions, character picker, create-account dialog, Advanced drawer, status line; `main()` |
| `widgets.py` | theme (palette of `Source\override_ui\src\DfUiTheme.java`) + custom-painted widgets: animated buttons, toggle switch, status pill, segmented control, title bar, dialogs |
| `launch_logic.py` | GUI-free: extra settings keys, server address parsing, UI choice -> override folder, window size (dflaunch logic without `sys.exit`), live patch counters (`PatchProbe`, `PatchRun`), install discovery, first-run setup for the exe |
| `api_client.py` | the account/status API client (urllib, JSON) |
| `mock_server.py` | a mock of the web gate API + patch files (default `127.0.0.1:18090`) |
| `make_assets.py` | builds `assets\`: brand DDS -> PNG (via `Source\tools\dds_preview.py`), `mark_256.png`, `app.ico`, `hero.png`, `chevron_down.png` |
| `server_browser.py` | Server Browser logic (GUI-free): master list client (pinned), entry validation, ping, filters, favorites / recently played, per-server certificate pins |
| `delivery.py` | library mode: content-addressed store, hard-linked per-server play folders, signed base, data-only server content, GC, signed self-update (`docs\DELIVERY.md`) |
| `test_delivery.py` | 22 delivery tests (signatures, rules, store, two servers, malicious servers, self-update, the real web gate, the window) |
| `browser_page.py` | the SERVER BROWSER tab (title-bar tabs PLAY / SERVER BROWSER, table, details card, add-by-address dialog) |
| `test_launcher_qt.py` | 41 headless tests incl. the UI on Qt's offscreen platform; writes `screenshots\*.png` |
| `build_exe.bat` | PyInstaller build -> `dist\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe`, trims unused Qt parts, runs a self-test |

## Run it

```
python -I 32bit\Client\Launcher\launcher_qt\launcher_app.py                     (dev)
32bit\Client\Launcher\launcher_qt\dist\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe   (built)
```
Needs `pip install PySide6 pyinstaller pillow` (installed 2026-10-21: PySide6 6.12.0, PyInstaller 6.19.0, Pillow 11.3.0).
Files it keeps are the same as the tkinter launcher's: `%APPDATA%\DarkfallLauncher\settings.json` (shared, extra keys below),
`launcher.log`, `client_stdout.log` (both in the log folder, Advanced). `DARKFALL_LAUNCHER_HOME` moves that folder.

## What the window does

* **Server address** (`host` or `host:port`, default `127.0.0.1`, remembered): the port is the game (Frontend) port, default
  21000; the web/account/patch port is game port + 80 (21080) unless Advanced overrides it. All three actions use it.
* **Status pill**: `GET /api/status` on start, on address change and every 30 s -> ONLINE + players / OFFLINE. The news card
  and the message of the day come from `/api/news` and `/api/status`. The installed version (`<install>\.patch_state.json`)
  vs the server's `version` puts an orange dot on UPDATE when they differ.
* **LOGIN**: `POST /api/account/login`. Wrong password -> red field + status line. With characters -> a picker
  (each character, plus "Create a new character" = id 0); none -> id 0 straight away; Advanced > Character id (not 0)
  skips the picker. Then `launcher_core.ClientSession` exactly as before: lobby block (account, password, character id,
  server IPv4 + game port), `SetEvent`, java started with `CREATE_NO_WINDOW`, block held until the client exits. The
  button shows SIGNING IN / STARTING / PLAYING; the launcher minimises while the game runs (Advanced) and comes back with
  "Game closed" or the exit code. If the account API does not answer, a dialog offers **Play anyway** (the Frontend checks
  the password itself). Before starting, the install is checked (`check_install` + the UI folder) and the display mode is
  written first (`apply_display`: registry + every character's persistence, dflaunch's rules: adapter mode, windowed
  strictly smaller than the desktop, borderless = windowed at exactly the desktop size). [1.1.4] The client is started
  with `__COMPAT_LAYER=HighDpiAware` (`launcher_core.client_env`) so Windows scaling does not shrink its view of the screen.
* **CREATE ACCOUNT**: a dialog (username 3-16 letters/digits/_, password >= 8 and <= 64 (the lobby block holds 67 bytes),
  confirm, optional e-mail), validation inline under each field, then `POST /api/account/register`; the server's error
  (e.g. "already taken") is shown in a banner. On success the main fields are filled.
* **UPDATE**: `patch_client` (in-process, like the tkinter launcher) against `http://<host>:<web>/patch/manifest.json`
  (or Advanced > Patch URL) with a progress bar, files done / total, bytes, speed. Verify-only mode in Advanced. Results:
  "Up to date", "N files differ" (amber), "Update failed: <reason>" (red). Refused while the game runs.
* **Remember me**: the username is always kept; the password only with Remember me, DPAPI-encrypted for the Windows user
  (`password_dpapi`), never in plain text (tested: the settings file does not contain it).
* **Advanced** (gear icon, slides in over the panel): install folder, java path (blank = bundled JRE), [1.1.4] **Display mode** Windowed / Borderless (fills
  screen) / Fullscreen (default Borderless; an older launcher's window size keeps its mode) + **Resolution** (the
  adapter's modes from `EnumDisplaySettings`: windowed = smaller than the desktop, fullscreen = all, borderless = the
  desktop only; Source/notes/client_window_size.md section 6), character id, game/web port overrides, patch URL, verify-only, minimise while playing,
  log folder. [1.1.2] There is no interface choice: the game always runs with the New UI (`<install>\Source\override_ui`
  on the owner's tree, else `<install>\override`); without it the game does not start.

Extra `settings.json` keys (added to `launcher_core.DEFAULT_SETTINGS` at import, so the file stays one file):
`server_address, game_port_override, web_port_override, patch_url_override, display_mode, window_mode, window_fullscreen,
character_override, log_dir, verify_only`.

## API (built against; the server side lives on the web gate)

All JSON over HTTP, UTF-8, on `http://<server>:21080`:

| Call | Answer |
|---|---|
| `GET /api/status` | `{"ok":true,"name":"Darkfall Infinite","version":"...","online":N,"motd":"..."}` |
| `GET /api/news` | `{"ok":true,"items":[{"date":"2026-10-21","title":"...","body":"..."}]}` |
| `POST /api/account/register` `{"username","password","email"}` | `{"ok":true}` or `{"ok":false,"error":"..."}` (username 3-16 `[A-Za-z0-9_]`, password >= 8) |
| `POST /api/account/login` `{"username","password"}` | `{"ok":true,"account":"...","characters":[{"id":50000,"name":"..."}]}` or `{"ok":false,"error":"..."}` |
| `GET /patch/manifest.json`, `GET /patch/files/<path>` | the `serve_patches.py` layout, single `Range` |

The real side landed while this was built (`Source\server_host\src\dfhost\webgate\AccountWeb.java`, commit 2033b02); read
against its source (not called - the live gate was not touched) it matches this contract and adds `"frontend":"up"|"down"`
to `/api/status`, which the pill shows as GAME SERVER DOWN. A gate that answers without the API shows NO ACCOUNT API.
`{"ok":false,...}` may come with HTTP 4xx; the client reads the JSON body either way and shows `error` to the player.
The game login itself still goes through the Frontend on 21000 with the same username/password (the lobby block).

## Mock server

```
python -I 32bit\Client\Launcher\launcher_qt\mock_server.py [--port 18090] [--patch-root DIR] [--throttle KBps] [--accounts FILE]
```
Seeded accounts: `coronn` / `password123` (character 50000 "Coronn Frostrow"), `newbie` / `password123` (no characters).
To point the launcher at it: server address `127.0.0.1:18010`, Advanced > Web port `18090`. It refuses ports 21000/21080/31xxx.

## Tests

`python -I 32bit\Client\Launcher\launcher_qt\test_launcher_qt.py` - 27 tests, ~50 s, all passing 2026-10-21:
* API client against the mock: status/news, register (rules, duplicate), login (characters, none, wrong password = 401),
  offline (connection refused), a non-API answer (HTML page);
* address parsing (defaults, `host:port`, overrides, pasted URLs, 10 bad inputs) and the validation rules;
* reuse: the session's lobby block is byte-identical to `launcher_core.build_lobby_block` and `dflaunch.build_block`; the
  exact reference java command line; the New UI override folder always first on `-cp` (1.1.2: no Classic / Plain), the package
  layout; `ClientSession` with a fake `java.bat` (exits 7) and a **private** mapping name: block held while it runs,
  released after, password not on the command line;
* window size: refused sizes write nothing; a valid one writes a **private** registry key
  (`HKCU\Software\DarkfallInfiniteLauncherTest`, deleted afterwards) and a scratch persistence file; adapter list readable;
* patch run on a scratch manifest (built by `build_manifest.py`) served by the mock: verify (exit 1, counts), update
  (all bytes counted), re-verify (exit 0), probe uninstalled afterwards;
* the UI on `QT_QPA_PLATFORM=offscreen` against the mock: startup online + news, offline pill, create account (validation,
  taken name, success), login -> picker -> fake client running -> exited (block bytes checked, DPAPI-only password,
  restored on a new window), login without characters and with the Advanced id override, wrong password, account API
  offline -> Play anyway / Cancel, missing install refused, update with live progress (throttled mock) -> up to date ->
  verify-only finds a damaged file -> unreachable patch URL fails cleanly, Advanced drawer saves, package first-run defaults.

Screenshots of every state, made by the tests (`QWidget.grab()`, dialogs composited over the dimmed window):
`screenshots\01_main_online.png` ... `14_advanced.png`.

## Build the exe

```
32bit\Client\Launcher\launcher_qt\build_exe.bat
```
-> `dist\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe` + `_internal\` (65 MB, starts instantly; one-folder
because one-file unpacks 60 MB on every start). The script deletes Qt parts a widgets app does not need (Quick, QML, PDF,
SVG, Network, OpenGL, virtual keyboard, translations) and then runs `DarkfallInfiniteLauncher.exe --selftest
build\selftest.png` offscreen (no network, scratch settings home) - the build fails if the trimmed exe cannot render.
`--selftest` also runs the first-run setup when the exe sits in a player package (used to check the package below).

## Player package

`Source\tools\build_player_package.py` now ships `dist\DarkfallInfiniteLauncher\` as `Launcher\DarkfallInfiniteLauncher\`
(build the exe first; `--no-qt-launcher` ships only the old one). `PLAY.bat` starts the exe; the tkinter launcher stays in
`Launcher\launcher_gui` with `PLAY_CLASSIC_LAUNCHER.bat`. The default patch URL is now `http://<server-host>:<web-port>/patch/`
(the web gate) instead of `:8080/`; `PUBLISH.txt` explains both ways. On every start the exe finds its install (the folder
above `Launcher\`), runs `setup_player.py`'s logic in-process (client.xml from its template, `data\`, settings seed),
takes the server address from `player_defaults.json` and picks New UI when the package has `override\`.
`player_setup.main()` got `root`/`check` parameters for that (CLI behaviour unchanged). `README_PLAYERS` describes the new launcher.

Checked 2026-10-21: `build_player_package.py --server-host 192.0.2.10 --no-manifest --ui` into the scratchpad -> package
check OK (804 entries, 101 MB ZIP); unzipped, the packaged exe's `--selftest` found the install, rendered `client.xml`,
set server `192.0.2.10`, New UI = `<install>\override`, patch `http://192.0.2.10:21080/patch/manifest.json`.

## Not verified

* **Never opened on the real screen**: dragging, minimise, the DPI-scaled look, the taskbar icon. Everything was rendered
  offscreen. First real run: start the exe, check the address, Advanced > install folder, LOGIN.
* **Never started the real game client** or wrote the real lobby mapping / real registry key (by rule). The bytes and the
  command line are the tested `launcher_core` ones.
* **The real account API** does not exist yet on the web gate (another agent builds it); until then the pill says OFFLINE
  and LOGIN offers "Play anyway" (character id from Advanced, or 0).

## Release changes (2026-10-22)

* **HTTPS + pinning**: the account API and the patches go to `https://<host>:<game port + 443>/` (21443; Advanced > HTTPS port).
  The certificate is checked by its SHA-256 (`tls_pin` setting, filled from the package's `player_defaults.json`; Advanced >
  Server certificate), not by a CA. Empty pin = trust on first use (`known_servers.json` in the launcher folder; a changed
  certificate is refused). A wrong certificate: pill **UNTRUSTED SERVER**, login refused without "Play anyway", nothing sent
  (`Source\patcher\tlspin.py`, shared with patch_client `--tls-pin`). `use_https=false` (settings file only) goes back to plain HTTP for
  an old gate.
* **SFBASE**: the client is started with `SFBASE=<install>` (launcher_core.client_env). The engine reads its data root from
  `%SFBASE%\Data\Dev\`; without it a fresh PC looked in `\Data\Dev\` of the current drive, and an SFBASE of another install
  (the owner's own machine) silently loaded that install's data.
* `--dry-launch OUT.txt`: what LOGIN would start (command, cwd, SFBASE, API/manifest URL, pin, problems), runs the first-run
  setup, starts nothing. `check_gate.py`: the launcher's own client code against a real gate (HTTPS status, HTTP refusal, wrong
  pin, manifest, optional login / register / verify-only).
* Tests: 32 (mock + HTTPS twin on port + 400 with a throwaway openssl certificate; TLS pin / TOFU / patch with a wrong pin;
  SFBASE in the client environment; untrusted-certificate UI).

## Server Browser (2026-10-22)

Title-bar tabs **PLAY** | **SERVER BROWSER**. The browser reads the master server list (`Source\master_list\README.md`):
`https://@DFI_VPS_HOST@:21900/`, certificate pinned (`0C6D5C97...BE53A5`, built in as `server_browser.DEFAULT_MASTER_PIN`;
settings `master_url` / `master_pin`; an empty pin = a master with a public CA certificate).
* Table: star, name, region, players / max, version (amber = not your installed version), **ping** (TCP connect time to the
  server's HTTPS port, measured by the launcher), click a header to sort; full rows amber, offline rows grey "offline".
* Filters: search, **All servers / Favorites / Recently played**, hide full, hide offline, "My version". REFRESH + auto-refresh
  every 60 s while the tab is open.
* **Favorites**: star on a row or in the details card; ADD BY ADDRESS adds a server that is not on the list (private /
  unlisted). **Recently played**: written when the game starts (server, time, account), newest first with "2 h ago - coronn"
  in a LAST PLAYED column and "Last played 2 h ago as coronn" in the details. Favorites and recent servers are shown even when
  they are not on the master list (asked directly; grey "offline" when they do not answer). Both live in `settings.json`
  (`browser_favourites`, `browser_recent`, max 12), so they survive restarts and exe updates.
* Details: description, the server's OWN message of the day + news (HTTPS, pinned to the listed certificate), certificate
  fingerprint, website / discord, FAVORITE, **CONNECT**.
* CONNECT: first time (or a changed certificate) a "Trust this server?" dialog shows the SHA-256; then the login view gets the
  address, port overrides and the pin. Pins are kept **per server** (`server_pins`): typing another address uses that server's
  pin (or trust-on-first-use), typing the old one back restores its pin. The single-server flow is unchanged.
* Everything from the list or a server is shown as plain text (never HTML); the status line, news card and message of the
  day became plain text too.
Screenshots: `15_server_browser.png` (list incl. a private favorite and two offline servers), `16_favourites.png`,
`17_recently_played.png`, `18_server_details.png`, `19_trust_server.png`, `20_connected_from_browser.png`, `21_add_server.png`.
`--selftest` also renders the tab (`build\selftest_browser.png`).

## Delivery / library mode (2026-10-22, launcher 1.1.0)

`docs\DELIVERY.md` has the full description. Advanced > **Game files**: *Library* (each server gets its own game folder,
built by hard links from one shared store of the OFFICIAL, signed files plus that server's data-only content; LOGIN/PLAY
syncs first, UPDATE = sync + repair) or *Install folder* (as before). "auto" = Library only for the launcher-only download
(frozen exe with no game install near it). Settings: `delivery_mode`, `library_dir` (default
`%LOCALAPPDATA%\DarkfallInfinite\Library`), `official_url` / `official_pin` (the VPS patch service), `launcher_updates`.
Signed launcher updates: checked 3 s after start, downloaded into `<launcher folder>\..ersions\<version>\`, verified, and
started by the next launch.

## Launcher 1.1.6: servers with their own data from an install folder (2026-10-23, arena)
LOGIN on a REMOTE server that publishes data (`/content/manifest.json` with files, e.g. the arena @DFI_VPS_HOST@:22000) now
always plays that server's own play folder in the library (signed official base + the server's data), also for an
install-folder launcher (the owner's dev tree, old packages); the New UI then comes from that install (`Source\override_ui`
on the dev tree). Local / LAN servers and servers without data keep the install folder, whose client config BrowserUrlBase
is now rewritten to the selected server before every start. `delivery.launch_mode`, `is_local_host`, `server_has_content`,
`render_install_client_cfg`; tests test_delivery SyncTests 8 + 9. See Source/notes/arena_server_vps.md 11.

## 64-bit servers (2026-10-30, for launcher 1.2)

One launcher plays both: a server whose `/api/status` "client" says `"type":"x64"` gets its own signed 64-bit package
(Modern = Java client + Unity mirror player; Classic hidden behind the setting `x64_classic`), installed on the first PLAY into
`<library>\servers\<server>\client64\` and started by `client64.py`. Missing type = the 32-bit client, as before.
Design, package layout, publishing (`Patcher\publish_client64.py`, `publish_patch.py --client x64`) and what is still open:
`DESIGN_64BIT.md`. Tests: `test_client64.py` (+ `test_client64.py E2E`, the real package against the private server).

## Launcher 1.2.0 release notes (2026-10-30)

For players:
* **64-bit servers.** A server that runs the 64-bit game ("64-BIT" in the server details and the Server Browser) is played
  with the 64-bit Modern client. The launcher downloads it from that server on the first PLAY (about 16 GB, once; files
  shared with other servers are stored only once) and keeps it up to date like the 32-bit game. UPDATE and Settings > Repair
  check every file of it again.
* Your Display settings (window / borderless / fullscreen, resolution) also apply to the 64-bit client.
* 32-bit servers play exactly as before.
* Launchers before 1.2.0 refuse a 64-bit server cleanly ("This server needs a different game client ... Update the
  launcher") before any password is sent; 1.1.x launchers update themselves to 1.2.0.

For server hosts / the owner:
* The 64-bit package is signed with the official key only (signature kind `client64-manifest`); a server's own key is never
  accepted for it. Publishing: `Patcher\publish_client64.py` (the admin window never ships: see DESIGN_64BIT.md 5.3).
* Built with `build_exe.bat` (`DFI_VPS_HOST` baked in, `DFI_DIST` = the output folder); tests: `test_launcher_qt.py`,
  `test_delivery.py`, `test_client64.py`.
