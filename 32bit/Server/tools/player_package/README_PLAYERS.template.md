# Darkfall Infinite - player guide

Server: **@@SERVER_NAME@@**  (`@@HOST@@:@@PORT@@`)    Package build: @@BUILD@@    Content version: @@VERSION@@

This is a re-hosted Darkfall Online 1.0 world run by a private owner. It is a small package plus a one-time
content download (about @@CONTENT_SIZE@@, patched from the owner's patch server). Windows only.

**Quick start:** unzip to `C:\DarkfallInfinite` -> double-click `PLAY.bat` -> **UPDATE** (first time: the big download) ->
**CREATE ACCOUNT** -> **LOGIN**. The rest of this page explains each step and what to do when something fails.

## 1. What you need

* Windows 10 or 11, 64-bit, a graphics card with DirectX 9 support.
* Nothing else: the launcher is a normal Windows program (`Launcher\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe`)
  and the game's own Java is in the package. (Only the old launcher, `PLAY_CLASSIC_LAUNCHER.bat`, needs Python 3.)
* About @@DISK_SIZE@@ free disk space and a connection that can fetch @@CONTENT_SIZE@@ once.
* Outgoing access to `@@HOST@@` on TCP **@@PORT@@** (game), **@@WEBPORT@@** (clan window) and @@PATCH_PORT_TEXT@@ (account and
  patching, encrypted). Nothing has to be opened on your own router.

## 2. Install

1. Unzip the package to a short folder **without spaces**, for example `C:\DarkfallInfinite` (not Program Files, not OneDrive).
   Do not unzip over an older install into a different folder name - you would download the content twice.
2. Double-click **PLAY.bat** (it starts the launcher; you can also pin `Launcher\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe`
   to the taskbar). Every start fixes the file paths inside the game's `client.xml` for the folder you chose, so moving the
   folder later is fine.
3. The launcher opens with the server address **@@HOST@@** already filled in. The pill at the top shows whether the server is
   online and how many players are on.

## 3. First start: the content download

1. Press **UPDATE**. The first run downloads the game data (@@CONTENT_SIZE@@, about 100,000 files) with a progress bar, speed and
   file count. It can be stopped (close the launcher) and started again; it only fetches what is missing or different, and every
   file is checked by SHA-256 before it replaces anything. Replaced files go to `.patch_backup\` (nothing is deleted).
2. When it says *Up to date* you can log in. A small orange dot on UPDATE means the server has a newer version.
   Gear icon (Advanced) > "Update only verifies files" checks a damaged install without downloading.

## 4. Account and login

* **CREATE ACCOUNT**: pick a username (3-16 letters, digits or _), a password (at least 8 characters) and, if you like, an e-mail.
  Remember the password: there is no reset page yet. Accounts are NOT created by just logging in with a new name any more.
* The launcher sends your password only over an encrypted connection (HTTPS, port @@HTTPSPORT@@) and only to the server whose
  certificate it was shipped with. If it ever says *the server's identity check failed* or the pill shows **UNTRUSTED SERVER**,
  do not type your password anywhere else; ask the owner for a new package.
* In a browser you can also create an account or change the password at `https://@@HOST@@:@@HTTPSPORT@@/register` and
  `/account`. The server uses its own certificate, so the browser warns once; the fingerprint the package trusts is in
  `player_defaults.json` (`tls_pin`).
* **LOGIN** with that username and password. If your account has characters, a small window lets you pick one, or
  "Create a new character" (the game then opens character creation). Then the game starts.
* **Remember me** keeps the password encrypted for your Windows user only (never in plain text).
* The launcher minimises while the game runs and comes back when it closes.

## 5. Window size

The game does **not** use `client.xml` for its size. It reads `HKCU\Software\Aventurine\Darkfall` (Width, Height, FullScreen) and,
after you log in, your per-character file under `%APPDATA%\Darkfall\Character\`. The size must be one your graphics adapter lists,
and a windowed size must be smaller than your desktop. Easiest: launcher > gear icon (Advanced) > **Window size**: the list
shows exactly the sizes your adapter offers ("fullscreen only" ones are not smaller than your desktop), and the launcher writes
both places before the game starts. Or in game: **Options > Video**, choose a size, quit normally.

A size that is not in the list makes the engine fall back to 1024x768. A first start may open at 1024x768 for the same reason.

## 6. How patching works (short)

The owner publishes a **manifest** (list of every game file with its SHA-256 and, for big files, a hash per 4 MiB chunk).
The launcher fetches `@@PATCH_URL@@manifest.json`, compares it with your files, downloads only what differs (changed chunks of big
files by HTTP range), checks the hashes, moves replaced files into `.patch_backup\<version>\`, and records the version in
`.patch_state.json`. Files that are in your folder but not in the manifest are kept. Two files are local on purpose and are never
patched: `Build\All\Bin\client.xml` (your install path) and `data\dev\dfdata\xml-files\config\configuration_client_dfhost.xml`
(the clan-window address). @@OVERRIDE_NOTE@@

Command line, if you prefer: `python -I Launcher\patcher\patch_client.py @@PATCH_URL@@manifest.json --target . --tls-pin <tls_pin from player_defaults.json>`
(add `--verify-only` to only check, `--rollback latest` to undo).

## 7. If something goes wrong

* The status line at the bottom of the launcher says what went wrong in plain words.
* Logs: `%APPDATA%\DarkfallLauncher\launcher.log` and `client_stdout.log`; the game's own log is `data\client_<n>.log` in the install folder.
* OFFLINE pill: the server's account port @@HTTPSPORT@@ is not reachable from your connection (or the server is down). LOGIN then
  offers "Play anyway" - the game server checks your password itself.
* The game window never appears: check `client_stdout.log`, start the game from the launcher (it writes the client.xml paths), and that no other copy of the game or
  launcher is already running.
* Never send anyone your `%APPDATA%\DarkfallLauncher\settings.json` if you ticked "Remember me".

The game is Darkfall Online by Aventurine; this is an unofficial, non-commercial private server project.
