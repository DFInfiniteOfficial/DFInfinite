# Tests that need the screen (run when the owner is not gaming, or when he says go)

Everything below opens a game window. In order of value; each is independent.

## 1. Baseline run + log (5 min)
* Double-click the Desktop shortcut **Darkfall Standalone** (or `32bit\Client\Game\RunStandalone_1048debug.bat`).
* Expect: game loads to the world (the two January stub XMLs that crashed startup are disabled).
* Play 2-3 minutes near the start (tile V20), then quit.
* Deliverable: `32bit\Client\Game\data\standalone_1.log` (newest `standalone_<n>.log`).
  Grep list for mobs is in `Source/notes/mob_spawn_trace.md` section 5.

## 2. Per-class override proof (10 min) - Phase 1 gate
* Follow `Source/ENABLE_OVERRIDE.md`: one-line class path change in `Build\All\Bin\standalone.xml`,
  `Source\build_override.ps1 -Classes esn -Disable` with a log line added to `esn.java` in `Source\java_merged`.
* Launch, quit, grep the log for `OVERRIDE`. Revert with `-Restore esn` if it breaks startup.

## 3. Navmesh generation for all of Agon (long: hours, unattended) - Phase 2 gate
* `32bit\Client\Worldbuilder\RunWorldbuilder_AllNavmeshes.bat` (uses the DRAFT
  `Build\All\Bin\worldbuilder.xml` + `configuration_worldbuilder_navmesh.xml`).
* Expect: a worldbuilder window cycling through levels; output in `data\dev\dfdata\pathgraphs\` (76 files
  today), log `data\wb_navmesh_1.log`. If it fails to start, compare with the 2015 `data\wb_1.log`.
* Try one tile first: `32bit\Client\Worldbuilder\RunWorldbuilder_Navmeshes_Tiles.bat t21`.

## 4. Client -> server-host handshake (15 min) - Phase 3 M2 gate (transport layer is built and self-tested)
* Terminal 1 (headless server, Ctrl+C stops it; logs to console and `data\frontend_net.log`):
  ```
  "<JDK 8 (DFI_JDK8)>\bin\java.exe" -cp "32bit\Server\dfhost\classes;32bit\Client\Game\Build\All\test1048.jar" dfhost.net.FrontendListener --password testpass
  ```
  (or `dfhost.frontend.FrontendHost` once the Frontend-host integration lands; same flags plus `-Ddfhost.peers=...`).
* Terminal 2 (fills the lobby block, then starts `Build\All\Bin\SFClient.exe` in client mode):
  ```
  python -I 32bit\Client\Launcher\launcher\dflaunch.py --host 127.0.0.1 --port 21000 --name tester --password testpass --token TOKEN-A
  ```
  `Build\All\Bin\client.xml` is what client mode reads: it must say `<Standalone>FALSE` and point at
  this install (the 2015 file is a developer's leftover with `O:\Games\...` paths - see
  `client_original_2015.xml` / the prepared `client.xml`).
* Expect in the server log, in order: connected; `>> 2000` then `<< 2000 Initialize{protocol=3,
  appVersion=0x25, appType=1}`; pings; `<< 2007 ConnectionSetupRequest{name='tester', token='TOKEN-A'}`
  (confirms the lobby block mapping); `>> 2009` / `<< 2010`; `authentication ok`; `>> 2008`; encrypted
  pings; 4 x `>> 2011` FileKey. If authentication fails, retry with `--key-order swapped`; if the client
  cannot read archives after login, retry with `--filekeys 32bit\Client\Game\Build\All\Bin\client.xml`.
  Expect in `data\client_1.log`: "My NodeID is 1024" and "Using token 'TOKEN-A'".

## Rules
Keep every original file; rename, never delete. Note results in STATE_OF_THE_WORK.md.
