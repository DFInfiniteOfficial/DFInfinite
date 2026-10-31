> **[2026-10-29] Own source.** `src\` is this stack's own server source, forked once from the 32-bit server (`32bit\Server\dfhost\src`)
> plus `DfCommandLevels.java`; it is edited here and never re-synced. `.\build.ps1` compiles it, with the 9 compiled-only game classes in
> `private_layer\binary\`, into `build\classes`; `.\build.ps1 -Install` installs that as `classes\` (the old one goes to `backup\`).
> Nothing in 64bit reads or copies the 32-bit tree: the proxy catalog is `64bit\Server\catalog`, the clanweb pages `webgate_static\`.
> Private behaviour = `-Ddfhost.*` properties in `private_stack.ps1`. The 2026-10-28 "converged" build from the 32-bit source is retired;
> the "Rebuild the classes after changing src" and "Every rewritten setting / Source literals" sections below are historical.

# rebuild64\server - private, localhost-only dfhost stack (chunk E target)

Written 2026-10-24 (Claude, network-prep session). Owner approval (HANDOFF.md, 2026-10-24): a PRIVATE server copy
inside `C:\DFInfinite64`, bound to localhost, after auditing paths and endpoints. Nothing here talks to
@DFI_VPS_HOST@ or any non-loopback address, and nothing references `C:\DFStandalone0.31`.

## What it is

The main build's Java server host `Source\server_host` (package `dfhost`: Frontend, node router, dbgate, game nodes that
run the original `test1048.jar` server logic on a pure-Java SFJNStub). It is the only server in this workspace that
speaks the original client wire protocol (handshake, SHA-1 auth, RC4/Rabbit, QuickLZ, record framing, ProxyCodec).
`DFSERVER_ORIGINAL_PROTOCOL` (C#) does NOT and must not be used for the x64 client.

## Components needed to log in and enter the world

| Host (marker `-Ddfhost.df64host=`) | Role | Node | Listens (127.0.0.1 only) | Peers it dials |
|---|---|---|---|---|
| `dbgate` | SQL gate (node 104) + object storage (node 103); the "database" (TSV tables + `objects.dat`) | 103/104 | 46104 | - |
| `stats102` | world-services node (mode 15, production "StatsServer") | 102 | 46102, 46103, 46105 | FE 46002, dbgate |
| `gl300` | GameLogic (mode 9): players, world, combat; `dfhost.services.NativeServices` emulates engine requests | 300 | 46300, 46301 | FE 46001, dbgate, 102 |
| `gld101` | GameLogicDistributor (mode 10): login/character create, persistence driver | 101 | 46101, 46106 | GL 46300, 102, dbgate |
| `frontend` | client edge (node 1): TCP listener for the game client, handshake, ciphers, QuickLZ, routing to node links | 1 | **46000 (client)**, 46001-46003 (node links) | gld 46101 |
| `ai400` (optional, `-WithAI`) | AI GameLogic (mode 11): spawnpoints + monster AI, 10 GB heap | 400 | - | GL, gld, 102, dbgate, FE 46003 |

Not included on purpose: `webgate` (node 105) and `clanweb` (HTTP/HTTPS: binds ALL interfaces in
`ClanWebHost`, runs the master-list announcer and the patch/registration API). Without them the in-game Clans/Journal
browser windows have no backend (the x64 client defers the browser anyway). Voice (UDP) is disabled.

## Start / stop / status

```powershell
Set-Location -LiteralPath <workspace>\64bit\Server\server
.\private_stack.ps1 start          # dbgate, stats102, gl300, gld101, frontend (4 s apart); ~30 s until "Startup completed"
.\private_stack.ps1 start -WithAI  # same plus the AI node (monsters)
.\private_stack.ps1 status         # each private JVM with its listening sockets
.\private_stack.ps1 stop           # frontend first, then the rest (hard stop: no save-all handshake; dev data only)
```
Ready when `logs\gld101.log` has `Startup completed` and `logs\frontend.log` shows `node link in:46001 (node300): connected`.
The client then connects to **127.0.0.1:46000** (lobby block, see `rebuild64\NETWORK_SPEC.md` section 1).
Rebuild the classes after changing `src`:
```
cd <workspace>\64bit\Server\server
find src -name "*.java" ! -name SpawnSweep.java > logs/srclist.txt
..\..\Client\rebuild64\toolchain\jdk8\bin\javac.exe -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "../../Client/jre/lib/rt.jar;../../Client/jre/lib/jsse.jar" -cp ../../Client/Build/All/test1048.jar -d classes @logs/srclist.txt
```
Handshake smoke probe (transport-level login, no game client): `tools_src\dfhost\frontend\Df64HandshakeProbe.java`
(compiled to `probe_classes`):
```
..\..\Client\rebuild64\toolchain\jdk8\bin\java.exe -Ddfhost.proxy.catalogDir=../catalog -cp "classes;probe_classes;../../Client/Build/All/test1048.jar" dfhost.frontend.Df64HandshakeProbe 46000 <account> <DFI_SECRETS_DIR>/df64_dev_password.txt
```

## Receiver movement clock correction (2026-10-25, owner-approved, switchable)

Only this private server copy was changed. The client DLL, its original +100 sensor stamps and local playback timebase are unchanged. Damage, reach, projectile simulation and HP rules are unchanged.

`src/dfhost/frontend/MovementClock.java` now optionally removes the receiver's reporting lead in `observe`, **before** storing `clientStep` and applying the reordered-report guard. With normalization enabled: `normalized = max(0, reportedStep - receiverStepOffset)`. Existing per-object source spacing, duplicate/restart/stall handling and the two-step playback margin are preserved. Default Java properties retain the old behavior:

- `-Ddfhost.movementClock.normalizeReceiverStep=false`: legacy mapping, also the default when absent.
- `-Ddfhost.movementClock.normalizeReceiverStep=true`: normalize the receiver clock.
- `-Ddfhost.movementClock.receiverStepOffset=100`: configured lead; default100, accepted0..4096. Match the receiver client's original movement sensor configuration. This is not a guessed offset applied to remote producer stamps.

The private launcher passes these properties **only to the Frontend**. Its default remains legacy. Choose explicitly after normal client quit, measured >=60 seconds and fresh logout/save confirmation:

```powershell
# Run from <workspace>\64bit\Server. Stop first; start does not change an existing JVM's properties.
.\server\private_stack.ps1 stop
.\server\tools\test_movement_clock.ps1 -BuildRuntime
.\server\private_stack.ps1 start -WithAI -NormalizeReceiverClock # corrected
# For an A/B comparison, normal quit/save/stop again, then omit the switch:
.\server\private_stack.ps1 start -WithAI                         # legacy
```

`tools/test_movement_clock.ps1` compiles/runs53 checks in `server/out/movement_clock`, covering original legacy behavior, normalization, property selection, early uptime, duplicate/reordered stamps, producer spacing/restarts, stalls, irregular samples and object reuse. `-BuildRuntime` additionally compiles only MovementClock.java into private `classes` with the existing Java6 bytecode/bootclasspath settings. No other server classes or the original JAR need changes.

**Porting later:** copy the MovementClock source change and the equivalent two JVM properties into your server's Frontend launcher. The private PowerShell launcher contains isolated paths/ports and should not be copied wholesale into a main/live launcher. Start with the flag false, then explicitly enable it for a controlled comparison. No main build or VPS was accessed or modified here.

Before measurement from `owner_stream_render`:40 actual native sample/local-step pairs, lead93..98ticks, median97 (3.88seconds at25Hz). Evidence: `../reports/core_blockers/stream/owner_clock_lead.json`. After measurement and owner melee/spell screen-alignment acceptance are recorded separately under `reports/movement_clock` and `../TEST_PHASE_6.md`; do not infer them from the unit tests. Bow and full death/respawn remain separate checks.

## Gank/death-release clock correction (x64 private test, 2026-10-25)

Original `hnd.D` publishes fresh11041 `gmw` (proxy418) with `hui=GL.TotalTime+30` and `huh=GL.TotalTime+configuredGankDuration`. The original client compares them with its **connection** clock. The live control reproduced client time146.141 with release2855.0498453: about2709seconds of suppression instead of30.

Private `GankTimerClock.java` recovers this fresh publication time as `hui-30`, then translates BOTH deadlines by the same offset onto `s.conn.clockMillis()/1000`. It preserves the original30-second release delay and `huh-hui` spacing, including the configured300-second automatic bleed-out in this private stack. `FrontendHost.sendToClient` decodes a per-recipient copy of proxy418 and rewrites only `huh/hui`; multicast source bytes, flags, native clocks and release/respawn messages are unchanged. Invalid/inactive timer values are left untouched. This applies to fresh notifications emitted by the original `hnd.D -> e` path; do not extend it blindly to old snapshots or new publishers.

Flag: `-Ddfhost.gankTimers.clientClock=true`. It defaultsfalse when absent; the private launcher explicitly enables it. Setfalse/remove it for legacy behavior when comparing. It is independent of MovementClock normalization.

Port later: add `GankTimerClock.java`, the guarded proxy418 branch in FrontendHost, and the Frontend JVM property. **Port note:** `GankTimerClock` assumes the original `hnd.D` 30-second release delay, which is what this private stack runs (no `GankPatch` `classes\hnd.class`, so `dfhost.gank.releaseSeconds` has no effect here and is not passed). A server that ships the `DfGank`/`GankPatch` `hnd.class` publishes `hui = now + dfhost.gank.releaseSeconds` (default 3), so the fixed 30 s would mistranslate both deadlines there; such a port must give the Frontend the same release delay (or derive the publication time otherwise) before enabling the flag. Compile/restart only the intended server copy after normal client quit/save. No main/live/VPS copy was changed. The client-side original release action still sends11042ary; death produces the normal corpse, then11035/11027 respawn. This does not shorten gameplay timers or implement a new release shortcut.

159 targeted clock/real-gmw-codec tests pass. Live corrected deadlines were now161.857/release190.621/expiry460.621, and the original action completed release and return to NORMAL with low respawnHP. The actual GUI router also passed the original scan57 key-down/up action path after the additional client compatibility correction below. Independent hardware-keyboard acceptance remains an owner check: the computer-use key tool emitted scan0, so those synthetic presses do not establish physical keyboard parity. See `reports/gank_clock`, `../RELEASE_FIX.md` and `../TEST_PHASE_6.md`.


### Client GUI release routing (separate Java fix)

The copied GUI router `gze.ym` filters key bindings in cursor/GUI mode; its ordinary whitelist omitted Jump even when downed. The isolated override `../tools/java_compat/gze.java` permits the existing `fti.gTi` binding only while `DfUiDowned.active` and no text widget has focus. It uses the existing binding/modifier match, original action dispatch and original deadline checks; normal-mode jump policy is unchanged. `../build.ps1` compiles it only into `../out/java_compat_ui`, which the private launcher puts first on the classpath only together with `-OverrideUi` (the class needs the override_ui classes); `../out/java_compat` (jtq shutdown fix) stays first in every mode. `prepare_release_router.py` retains the original synthetic assertion field schema. The copied original UI source/classes are unchanged.

Porting the server clock correction alone does not repair this GUI whitelist if the target installation uses the same override. Port the small downed-Jump whitelist condition in that installation's actual GUI source, retain its existing class schema/build rules, and verify with real keyboard input after30s, with text focus excluded. No main build or live server was changed here. Corpse/loot appearance is a separate acceptance item.

## Layout

| Path | Content |
|---|---|
| `src\` | copy of `Source\server_host\src` (2026-10-24) + `DfCommandLevels.java` from `Source\override_ui\src` (needed by `DfAccessGate`, absent from the server src copy). Legacy root literals rewritten (below). `dfhost\frontend\SpawnSweep.java` (a test tool needing Java 7 NIO) is excluded from the build. |
| `classes\` | compiled with the private JDK `rebuild64\toolchain\jdk8` (Temurin 8u472 x64), `-source/-target 1.6`, bootclasspath `C:\DFInfinite64\jre\lib\rt.jar;jsse.jar` (same flags as the main build's DEVELOPER_GUIDE 6.1). 562 classes, rc 0. |
| `private_stack.ps1` | the audited launcher (replaces `stack.ps1`, `linux\stack.sh`, `build.ps1 -Run`, which were NOT run) |
| `state\` | all mutable server state: `dbgate\` (fresh: only `schema.txt` copied; tables/storage created on first use), `accounts\accounts.properties` (fresh, `nextAccountId=1`), side files (map sharing, recalls, ...), `frontend_status.properties` |
| `<DFI_SECRETS_DIR>\df64_dev_password.txt` (default `<workspace>\local\secrets`) | local dev password (random, 24 chars), generated by `private_stack.ps1` when missing and shared by every instance. The Frontend accepts it for every account without an own password and auto-creates accounts. **No secret was copied** from `Source\server_host\secrets` or any accounts file. |
| `logs\` | every host log (`<host>.log`) and console (`<host>_console.log(.err)`) |
| `run\` | cwd of dbgate/Frontend; `run\config` = `dfhost.configDir` (target of `writeConfigurationFile`) |
| `UNSET_DEFAULT\` | quarantine: every hard-coded legacy default now points here (must stay empty; it was empty after the test run) |
| `tools_src\`, `probe_classes\` | the handshake probe |

## Every rewritten setting

### Source literals (src copy only)
All 41 files containing `C:/DFStandalone0.31`, `C:\DFStandalone0.31` or `C:\\DFStandalone0.31` (78 literals:
defaults of accounts file, dbgate dir, logs, catalog dir, data root, config dir, base path, FileKeys xml, status files,
web paths, test tool paths) now read `C:/DFInfinite64/rebuild64/server/UNSET_DEFAULT/...`. A default that is not
overridden therefore fails visibly (reads) or lands in the quarantine folder (writes); it can never touch the main build.
No other code change. `grep DFStandalone src` = 0 hits. The only remaining `@DFI_VPS_HOST@` is a javadoc example in
`webgate/MasterAnnouncer.java` (class not started).

### Launcher settings (private_stack.ps1), versus the legacy stack.ps1
| Setting | Legacy | Private |
|---|---|---|
| Java | `C:\Program Files\Eclipse Adoptium\jdk-8.0.472.8-hotspot` | `C:\DFInfinite64\rebuild64\toolchain\jdk8\bin\java.exe` |
| class path | `C:\DFStandalone0.31\Source\server_host\classes;...\xstream shadow;...\test1048.jar` | `rebuild64\server\classes;C:\DFInfinite64\Build\All\test1048.jar` (XStream vendor fix is applied by `dfhost.Main` itself) |
| game-node cwd | `C:\DFStandalone0.31\data\dev` | `C:\DFInfinite64\data\dev` (the game opens `./dfdata/...` directly; read only - see audit) |
| `dfhost.dataRoot` / `basePath` / `configDir` | hard-coded legacy | `C:\DFInfinite64\data\dev\dfdata` / `C:\DFInfinite64\data\dev` / `rebuild64\server\run\config` |
| `dfhost.proxy.catalogDir`, `dfhost.recordTypes` | legacy `Source\catalog` | `C:\DFInfinite64\Source\catalog`, `...\proxy_table.csv` |
| `dfhost.filekeys` | legacy `Build\All\Bin\standalone.xml` | `C:\DFInfinite64\Build\All\Bin\standalone.xml` (read in place, not copied) |
| `dfhost.bindAddress` (node links, dbgate) | default 127.0.0.1 | explicit 127.0.0.1 |
| Frontend `dfhost.bind` / `clientPort` | 0.0.0.0 / 21000 | **127.0.0.1 / 46000** |
| node ports | 31001-31003, 31101-31109, 31300-31302, 31104 | 46001-46003, 46101/46106, 46102/46103/46105, 46300/46301, 46104 |
| accounts | `Source\server_host\accounts\accounts.properties` | `state\accounts\accounts.properties` (fresh) for Frontend and dbgate |
| password | `secrets\shared_password.txt`, autoCreateAccounts=false | `<DFI_SECRETS_DIR>\df64_dev_password.txt` (generated), autoCreateAccounts=true |
| client version check | warn, patchRoot `dist\patchroot` | `clientCheck=off`, `patchRoot=state\patchroot` (absent) |
| dbgate | `dir=Source\server_host\dbgate`, log `data\dbgate.log` | `dir=state\dbgate`, `log=logs\dbgate.log` |
| logs | `C:\DFStandalone0.31\data\*.log` | `rebuild64\server\logs\*.log` |
| status file | `data\frontend_status.properties` | `state\frontend_status.properties` |
| voice | on, UDP 0.0.0.0:21050(+offset) | `dfhost.voice=false`, bind 127.0.0.1, port 46050, file `state\voice.properties` |
| side files (default `../X` from cwd = `C:\DFInfinite64\data\X`) | data\ | `state\`: map_sharing, recall_cooldowns, clan_build_ranks, parry_disabled, skill_extensions, tester_token(+_ledger), spawnhealth_<host>.tsv |
| webgate 105 / clanweb / master-list announcer | started | **not started** |
| AI 400 | started | optional (`-WithAI`) |
| `dfhost.stackId` | dfi<offset> | df64private |
| process marker | command-line regex | `-Ddfhost.df64private=1 -Ddfhost.df64host=<name>` |

Read-only inputs outside rebuild64: `C:\DFInfinite64\data\dev\dfdata` (16 GB, not copied), `Build\All\test1048.jar`,
`Build\All\Bin\standalone.xml` (FileKeys), `Source\catalog`, `Source\server_host\gen\static_world_types.csv`.

## Verification done (2026-10-24 22:09-22:12)

- Built: javac rc 0 (562 classes).
- Started once: all five hosts up; gld `Startup completed` after ~4 s, GL/stats/gld `alive:` lines with `errors=0`.
- Sockets (netstat, per private PID): 12 TCP listeners, **all `127.0.0.1`** (46000-46003, 46101-46106, 46300/46301);
  no UDP endpoint; no established connection to a non-loopback address.
- Handshake probe on 127.0.0.1:46000: Initialize -> server pings + TimeSync -> 2007 -> 2009/2010 auth ok -> gld 269
  answered lf=300 -> 2008 (RC4, NodeID 1024, ServerNodeID 300, access 0) -> encrypted ping -> 4 FileKeys -> `PROBE OK`.
  This created the throwaway account `df64probe` (AccountID 1, no character) in `state\accounts`.
- Stopped: all private JVMs gone, no 46xxx listener left.
- Write audit: `UNSET_DEFAULT` empty; a full `find -newer` sweep of `C:\DFInfinite64` outside `rebuild64` found no
  file written by the run (the game nodes' cwd `data\dev` stayed read-only).
- Known data gaps seen in the GL log (copied data, not caused by this setup): `xml-files\server\skillmeditation\skillmeditation.xml`
  missing (HANDOFF already notes 4 missing server XML files).

Not verified: a real (32- or 64-bit) game client against this stack; character creation and world entry through it;
persistence across restarts; the AI node.

### Measured A/B result and owner acceptance (12:06 EDT)

Legacy:40 captured sample/local-step pairs,93..98ticks ahead, median97. Normalized:40 pairs,-4..-2ticks (behind local), median-3. Median timestamp shift is100ticks, exactly4seconds at25Hz. These are timestamp offsets, not a measurement of total visual/network latency. `reports/movement_clock/before_legacy.json`, `after_normalized.json`, and `change_identity.json` preserve the observations. The owner answered yes to the visible-body alignment question and confirmed spell and Leafblade melee hits after enabling the flag. Bow remains untested. Death release by holding Space is a separately reported blocker; this clock change does not fix it.
