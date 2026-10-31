# One launcher for 32-bit and 64-bit servers (design, 2026-10-30)

Owner decisions: ONE launcher (this Qt launcher). The owner ships the launcher; every SERVER ships the game client the
launcher downloads from it (patch root, signed manifest, verify and repair, as for the 32-bit client). A server says which
client it needs. 64-bit servers offer "64-bit Modern" (Java client + Unity mirror player) and later "64-bit Classic" (the
native x64 renderer). For now only Modern is offered (Classic's ocean is flat: an advantage). Client CODE is only ever the
owner's signed official build.

## 1. What a server says (backward compatible: missing = 32-bit)

`GET /api/status` already carries `"client"` (launcher 1.1.7). A 64-bit server's web gate adds two fields and uses its own
protocol number:

```
"client": {"protocol": 64048, "delivery": 2, "base": "x64-2026.10.30", "base_sha256": "<sha256 of manifest.json>",
           "type": "x64", "clients": ["modern"]}
```

* `type` missing or not `"x64"` = the 32-bit client (every existing server). Nothing changes for them.
* `clients` = the 64-bit variants the package carries AND the server allows (gate option `clients64=`, default `modern`).
  Missing list = Modern only.
* `protocol` 64048 (not 1048): launchers up to 1.1.11 refuse the server cleanly before any password is sent ("This server
  needs a different game client ... Update the launcher") instead of trying to sync a 64-bit package as a 32-bit base.
* Source: the patch root's own `manifest.json` (`"client_type": "x64"`, `"protocol"`, `launch.variants`), read by
  `AccountWeb.clientRequirement` (64-bit server source only; the 32-bit gate is unchanged and keeps answering protocol 1048).
* Master list: optional heartbeat field `"client": "x86" | "x64"` (default x86; `MasterAnnouncer` sends it from the status,
  the master prefers the verified status). The launcher's `ServerEntry.client` shows "64-BIT" in the server details. The
  status of the server itself is what PLAY uses; the list entry is only a display hint.

## 2. The 64-bit client package

One signed manifest per server patch root, the same format 1 as the 32-bit base (`build_manifest.py`: size, SHA-256, chunk
hashes, packs of the small files) plus:

```
"client_type": "x64", "package": "dfi-client64-1", "protocol": 64048,
"launch": {"java", "classpath": [...], "entry": ["df64.VendorCompatMain", "spenefett.SFMainClient"], "jvm_args": [...],
           "natives", "sfbase": "Client", "cwd": "Client/rebuild64", "tmp", "reports", "writable": [...], "token": "df64",
           "env": {"DF64_RENDER_BACKEND": "dx11", ...}, "env_paths": {"DF64_COLLISION_OVERLAY": ..., "DF64_COLLISION_CATALOG": ...},
           "variants": {"modern": {"env": {"DF64_UNITY_MIRROR": "1", "DF64_UNITY_MIRROR_ONLY": "1"},
                                   "env_paths": {"DF64_UNITY_PLAYER": "UnityClient/Builds/<player>/DFMirror.exe"},
                                   "files": ["UnityClient", "<modern natives>"], "natives": "Client/rebuild64/out/native_unity26/Release"},
                        "classic": {"env": {}, "files": ["Client/rebuild64/assets_enhanced", "<classic natives>"],
                                    "natives": "Client/rebuild64/out/native_display/Release"}},
           "build": {"player", "native", "java"}}
```

Signature: `manifest.sig.json`, Ed25519, kind **`client64-manifest`**, the OFFICIAL key only. The 32-bit base may since 1.1.8
be signed by a server's own key (trust on first use); the 64-bit package is all client code (exe, dll, jar, class), so the
launcher never accepts a server key for it. The separate kind means a 64-bit manifest is never valid as a 32-bit base and
the other way round.

### Files (Modern, from the WAVES build pointer; ~16 GB, ~111,000 files)

Paths are relative to the workspace's `64bit` folder, so the player's play folder is a small "64bit" tree with the same
relative layout the client already uses (`client` = `Client`, `port` = `Client\rebuild64`):

| Package path | From | Why |
|---|---|---|
| `Client/Build/All/test1048.jar` | 64bit\Client | the game classes |
| `Client/Source/override_ui` (no `src`, no `.java`) | 64bit\Client | the New UI (on the class path, as `-OverrideUi`) |
| `Client/data/dev/dfdata` (no dfdata.7z, pathgraphs_generated, worldbuilder, *.orig / *.bak) | 64bit\Client | game data (SFBASE) |
| `Client/data_trees_v1` | pointer `collision=` | tree collision overlay (DF64_COLLISION_OVERLAY) |
| `Client/rebuild64/toolchain/jdk8/jre` | rebuild64 | the x64 Java 8 runtime (JRE only, not the JDK) |
| `Client/rebuild64/out/<native>/Release/*.dll, SFBrowser.exe, client.xml, standalone.xml` | pointer `native=` (now native_unity26) | Modern natives, variant **modern** (no test exes, .lib, .pdb) |
| `Client/rebuild64/out/native_display/Release/...` (same rule) | `--classic-native` (default native_display) | Classic natives, variant **classic** |
| `Client/rebuild64/out/java_launcher, java_compat_ui, java_compat`, pointer `java=` folder | rebuild64\out | Java layers, class path order as launch_client64_unity.ps1 |
| `Client/rebuild64/out/assets`, `out/assets_trees_v1/world_collision.bin` | rebuild64\out | the natives' catalogs |
| `Client/rebuild64/config` | rebuild64 | client config overlay (configuration_client_df64private.xml) |
| `Client/rebuild64/dx11_dev/out*` (no `reports`) | rebuild64 | compiled shader / effect packs |
| `UnityClient/Builds/<player>` (no `*_BurstDebugInformation_DoNotShip`) | pointer `player=` | variant **modern** only |
| `Client/rebuild64/assets_enhanced` | rebuild64 | variant **classic** only (published with `--variants modern,classic`) |

Install layout on the player's PC (the launcher's library; nothing in any developer folder):

```
%LOCALAPPDATA%\DarkfallInfinite\Library\
  store\ab\<sha256>                      every file once (shared by all servers and by the 32-bit and 64-bit clients)
  x64\<10 hex>\                          the server's 64-bit play folder (hard links into the store). Short on purpose:
      Client\...  UnityClient\Builds\<player>\...   the deepest package path is 168 characters, so a folder named after the
      Client\rebuild64\tmp, reports, userdata     server already broke Windows' 260 limit; a library folder that is still too
                                                 deep is refused before any download. tmp / reports / userdata are written
                                                 by the client and never removed by a sync.
  servers\<host_port>\state64.json       what the folder holds, package version + SHA, variant, launch block
  servers\<host_port>\game\ + state.json the 32-bit play folder of the same server, if any (unchanged)
```

## 3. Publishing (server side)

```
python -I 32bit\Client\Patcher\publish_client64.py [--variants modern] [--pointer 64bit\UnityClient\WAVES_BUILD.txt]
       [--patchroot 64bit\Client\Publish\patchroot] [--version x64-YYYY.MM.DD[.N]] [--no-copy] [--key FILE] [--dry-run]
python -I 32bit\Client\Patcher\publish_patch.py --client x64 ...      (the same)
python -I 32bit\Client\Patcher\dfi_sign.py sign-client64 --patchroot DIR   (sign again / later)
```

* Own patch root per client type: 32-bit `32bit\Client\Publish\patchroot`, 64-bit `64bit\Client\Publish\patchroot`. A server
  runs one client type, so its web gate's `/patch/` serves that type's root: 64-bit gate `patchRoot=<64-bit root>`
  (`clients64=modern` restricts the variants). `--no-copy` writes only manifest + packs; the gate then serves the bodies from
  the build folder with the existing `patchFilesRoot=<64bit folder>` (manifest-listed paths only).
* The build is read from the pointer file (player=, native=, java=, env=, collision=, collision_catalog=); the publisher checks
  the pieces exist (SFMiddleWare.dll, DFMirror.exe, fr.class, java_compat without a stale gze.class, jre\bin\java.exe), refuses
  to publish a launch block the launcher would refuse, re-hashes only changed files, keeps history\ and signs with the
  official key (no key = unsigned = every launcher refuses it).

## 4. Launcher (`client64.py`, wired into `launcher_app.py`)

* PLAY: `/api/status` -> `client64.server_client()`. `x86` -> everything as before. `x64` -> `choose_variant()` (server's
  `clients` AND the launcher's offer: Modern always, Classic only with setting `x64_classic` = true, hidden by default) ->
  `sync_client64()` (installs on the first PLAY, updates when the server published a new package, core + chosen variant only,
  switching variant removes the other variant's files) -> the same account API sign-in and character picker -> launch.
* Per-server memory: `x64_variants` {"host:port": "modern" | "classic"}. The Modern / Classic switch under the account fields is
  shown only when more than one variant is offered (screenshots 60, 61, 62).
* UPDATE / Settings > Repair on a 64-bit server = sync with verify (every store object re-hashed). The 32-bit first-run install
  is skipped when the chosen server is 64-bit. The store's garbage collection keeps files referenced by `state64.json`.
* Launch (`Client64Session`, a `launcher_core.ClientSession` with its own `command()` / `environment()`): the same 272-byte lobby
  block (token `df64`, character id), `java.exe` of the package, `-Djava.library.path=<natives>`, tmp / hs_err in the play
  folder, cwd `Client\rebuild64`; environment = ours minus every `DF64_*`, `SFBASE`, `JAVA_TOOL_OPTIONS`, `_JAVA_OPTIONS`,
  `JDK_JAVA_OPTIONS`, `CLASSPATH`, `JAVA_HOME`, plus exactly the package's variables (absolute paths inside the play folder) and
  `SFBASE=<play>\Client`. After the client exits, a `DFMirror.exe` that is a child of OUR JVM and runs from OUR play folder is
  stopped (never any other player).
* Display options (`client64.display_env`): the launcher's existing Settings > Display (the 32-bit client's settings, same UI)
  drive the 64-bit client too: `display_mode` (windowed / borderless / fullscreen; `resizable` accepted from the settings file),
  `window_mode` (WxH, fitted to the desktop exactly as for the 32-bit client by `launch_logic.plan_display`) and `monitor`
  (0 = primary; settings file only for now). They go to the client as `DF64_DISPLAY_MODE` / `DF64_WINDOW_MODE` /
  `DF64_MONITOR` for that launch (= `launch_client64.ps1 -DisplayOnce`), so the launcher's choice wins at every start as it
  does for the 32-bit client; the client's own `userdata\display.properties` is not rewritten. Needs native_unity26 /
  native_display or newer. A monitor picker in Settings (filled from `launch_client64.ps1 -ListDisplayModes` data, i.e.
  EnumDisplaySettings per monitor) is not built yet; the resolution list is the primary monitor's, as for the 32-bit client.
* Safety checks on the package (`dfi_client64.check_launch`): every path relative, inside the package and listed (java must be a
  listed `java.exe`, natives must hold `SFMiddleWare.dll`), entry classes from a fixed set, JVM options from a fixed pattern
  (no agents, debuggers, class-path options), env names `DF64_*` only, variants only modern / classic.

## 5. Not done / needed before the owner can ship it

1. **Natives only run in the folder they were built in (the main blocker).** `df64_paths.hpp` compiles the rebuild64 folder in
   (`DF64_PORT_DIR`): assets, shader packs, config overlay, logs and userdata come from there, not from the play folder, and
   `sfjniutils64.cpp getDFBasePath` throws `SecurityException` unless `SFBASE` is exactly that compiled-in `64bit\Client`
   (the Java client then dies with `ExceptionInInitializerError` at "Initializing gamelogic" - what the first e2e runs hit).
   Needed: a runtime root for release natives (read `DF64_PORT_DIR` / `SFBASE` from the environment, or derive it from
   SFMiddleWare.dll's folder `<dll>\..\..\..`) and the guard relaxed to "SFBASE = that root". The launcher already sets
   `SFBASE=<play>\Client` and `DF64_PORT_DIR=<play>\Client\rebuild64`.
   **FIXED 2026-10-30 in native_unity27 (Modern) / native_display2 (Classic):** `df64_paths.hpp` resolves the root at run
   time (env `DF64_PORT_DIR`, else `<dll>\..\..\..` when its parent holds `data\dev\dfdata`, else the build default) and
   `getDFBasePath` accepts exactly `<root>\..` as SFBASE. The E2E run (no workspace override) reached `state asRun` with
   every path in the play folder (log line `Application: root <play>\Client\rebuild64 (from DF64_PORT_DIR)`).
2. **Natives refuse a non-loopback Frontend** (`mw_net.cpp`: "lobby Frontend address is not loopback: refused (rebuild64
   isolation)"). A public 64-bit server needs that guard dropped in a release build.
   **FIXED 2026-10-30 (same builds):** any unicast IPv4 from the lobby block is accepted (the launcher resolves DNS names);
   loopback-only is now the developer opt-in `DF64_LOOPBACK_ONLY=1` (also gates the config file's IP audit).
3. **Admin classes ship.** The 64-bit `override_ui` and the `java=` patch folder (`admin_tools4_ocean`) contain the admin window
   (DfAdmin*); the 32-bit base strips it (`build_player_package.override_skip("ui")`). A player build without them (that still
   loads) is needed, or the owner accepts that the server-side GM checks are the only gate.
   **FIXED 2026-10-30 (package level):** `publish_client64.py` leaves out `DfAdmin*` (not `DfAdminSkin*` / `DfAdminSafe`),
   `dfadmin/`, `admin_commands.json` and the patched `dkh.class` in every class-path folder (the game's own `dkh` then loads;
   `DfUiChatRoute.admin` stays null), plus `override_ui`'s mock-up / screenshot folders, and refuses to publish when a shipped
   class still names the admin window. The E2E run with that package reached the world (section 7).
4. **Signing with the real key**: `publish_client64.py` on the owner's PC with `local\secrets\official_signing_key.json`
   (or `dfi_sign.py sign-client64`). The e2e test used a throwaway TEST key; nothing was signed with the official key.
5. **Publishing on the VPS / a 64-bit server's gate**: copy the patch root, start the 64-bit web gate with the account API and
   HTTPS (the private stack runs clanweb with `accountApi=false`, no HTTPS), `patchRoot=`, `clients64=modern`, and install the
   rebuilt 64-bit server classes (`AccountWeb` / `MasterAnnouncer` changes are in `64bit\Server\server\src` only, compiled and
   checked in a scratch build, NOT installed). Master list: deploy the new `master_list.py` (optional field).
   **PREPARED 2026-10-30:** `64bit\Server\linux\` (stack64.sh, install_dfi64.sh, dfi64.service, make_bundle64.ps1, deploy64.ps1,
   verify64.py): `/opt/dfi64`, ports 24000 / 24080 / 24443, rehearsed on Linux (WSL, port base 49000). Owner steps:
   `64bit\Server\DEPLOY_64BIT_PUBLIC.md`. Not deployed.
6. **Launcher release**: bump `APP_VERSION` (1.2.0), rebuild with `build_exe.bat`, publish the self-update.
   **DONE 2026-10-30 except the self-update publish:** 1.2.0, built into `32bit\Client\Release\DarkfallInfiniteLauncher_1.2.0`.
7. **Display options**: wired (see 4); a monitor picker and the `resizable` mode in the Settings UI are not built.
8. Per-server clan / journal page address for the 64-bit client (`BrowserUrlBase` is blank in configuration_client_df64private.xml;
   the 32-bit client gets it rendered per server). Server data overlays (`/content/`) are not applied to 64-bit play folders
   yet, and there is no official download mirror for the 64-bit package (only the server's own `/patch/`).

## 6. Tests

`test_client64.py` (23 tests): server info defaults and variants, the old launcher's clean refusal, the master entry field,
what the publisher ships and leaves out, the signature kind, the launch-block refusals, the gate requirement, `publish_patch.py
--client x64`, install Modern -> no-op update -> switch to Classic, command line and environment, the lobby block of the 64-bit
session, refusals (other key, 32-bit kind, unsigned, tampered file), garbage collection, and the window offscreen (64-BIT
server, hidden / shown choice, PLAY -> install -> sign in -> client running). `python -I test_client64.py E2E` = the end-to-end
run (section 7). The 64-bit gate's status block was checked with a scratch Java build (modern / modern,classic / classic / a
32-bit root).

## 7. End-to-end run (2026-10-30)

`DFI_E2E_DIR=<short folder> [DFI_E2E_WORKSPACE_SFBASE=1] python -I test_client64.py E2E`; it refuses to launch while any
other 64-bit client (java.exe with SFMainClient, DFMirror.exe) runs, uses account df64dev2 (never df64dev), logs to its own
file under rebuild64\reports\test_unity\live (DF64_TEST_LOG_FILE), and stops only its own JVM and the mirror player that JVM
started from the play folder.

* Publish (real WAVES build, native_unity26 + Build_20261028_2305_waves4, TEST key in local\secrets, `--no-copy`):
  107,161 files, 15.8 GB, hashed in about 2 min the first time, 19 s when re-publishing. A native DLL rebuilt by other work
  while the test served it was caught by the launcher's hash check ("sent more bytes than listed") - the reason `--no-copy`
  is for a quiet build only.
* Install through the launcher (`sync_client64`, mock gate on 127.0.0.1, files from the workspace): 101,608 store objects,
  110,906 hard links, 15 GB in 190 s; a second sync downloads and relinks nothing.
* Launch, as shipped (SFBASE = the play folder): refused by the natives (blocker 1): lobby block read, server login OK, Unity
  player started from the play folder, then the Java init failed. Three runs, each stopped by itself in under 10 s.
* Launch with `DFI_E2E_WORKSPACE_SFBASE=1` (test only: SFBASE = the workspace's 64bit\Client): the installed client logged
  in as df64dev2 / character 50001 on 127.0.0.1:46000, reached the world (sensor answers, level streaming), the mirror player
  ran from the play folder; after ~10 s the test stopped its own JVM and that one mirror player; nothing of it was left.
  Note: in this mode the natives still read assets/data from the workspace, so it proves the launcher's launch path (files,
  class path, environment, lobby block, process cleanup), not a self-contained install.
