# Admin panel: staged server changes (not applied)

The panel (Source\admin_panel) only reads logs / files / process counters and calls the existing scripts. The
controls below need a server-side path that does not exist yet. Nothing here has been changed in a live host.

## 0. URGENT: every game node exits by itself after ~14 hours (maxTicks)

stack.ps1 starts stats / GL / gld / AI / webgate with `-Ddfhost.maxTicks=2000000`. HostBridge.run loops
`while (!shutdownRequested && (MAX_TICKS == 0 || ran < MAX_TICKS))`, then shuts the stub down and `Main` calls
`System.exit`. The loop runs ~40 times a second (fixed `Thread.sleep(1000 / 50)` plus work), so 2,000,000 loops =
**~13.9 hours of uptime**, after which the nodes leave one after another (they were started a few seconds apart).
The DEVELOPER_GUIDE table reads it as "50 ticks = 1 s" (= 11.1 h); either way a persistent server stops overnight.
Fix (stack.ps1 only, no code): set `$ticks = 0` (HostBridge: 0 = run until shutdown) or a much larger number, then
restart the game group. The panel shows the countdown per host ("auto-exit in") and raises an alert 3 h before.

## 1. Admin control port on the Frontend (broadcast, kick, save-all)

Why: today a GM command reaches the GL only from inside a game client (chat line -> `amh.d` -> `jmd`
SFChatCommandManager -> the proxy, Source\notes\admin_menu.md section 2). There is no server-side entry point, and
`docs\OPS_SECURITY.md` section 5 confirms the 440-command table has no save-all. Injecting node messages into a 31xxx
port would work but is exactly the attack the ops notes warn about, so the panel does not do it.

Proposal (one small class, Frontend only, opt-in):
* `-Ddfhost.adminPort=21091` (default off). `FrontendHost` opens a `ServerSocket` bound to **127.0.0.1 only**, one
  line-based request per connection, authenticated with a shared secret read from
  `Source\server_host\secrets\admin_control.txt` (the panel reads the same file).
* `broadcast <text>`: the Frontend already owns every client session; send each one the chat notification the game uses
  for system text (the 2305 `heu` notification that `jmd` answers with, or the server-message proxy the GL uses for
  "server shutting down"), so it shows in every chat window.
* `kick <account|clientNode> [reason]`: close the session the same way `client nodeN is kicked by ...: 265 fjo` does
  (FrontendHost line ~957), so the GL sees a normal logout and saves the character (`jsf`).
* `sessions`: JSON list of the live sessions (account, character, node, IP, since, last position) - the panel then
  shows real positions instead of the log-derived "last teleport" position.
* `saveall`: ask the gld to run `GAMELOGIC_SERVER_SAVE_ALL` now (the same worker `checkPeriodicSaveTimer` starts every
  1200 s; OPS_SECURITY.md section 5 shows where `kit.ktC` / the timer live).
Panel side: the Broadcast / Kick / Save-all buttons are already in the Controls page (disabled, labelled "staged").
Enable them by implementing `App.action` cases `broadcast`, `kick`, `save_all` as a TCP line to 127.0.0.1:21091.

## 2. JVM diagnostics flags (stack.ps1 host args)

Shown per host on the JVM page. Suggested additions (each a plain JVM flag, no code change):
* dbgate, clanweb, frontend run **without -Xmx** -> default max heap = 1/4 of RAM (32 GB on this machine). Add
  `-Xmx512m` (dbgate/clanweb) / `-Xmx1024m` (frontend).
* every host: `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=C:\DFStandalone0.31\data\dumps`.
* GL 300 / AI 400: `-Xloggc:C:\DFStandalone0.31\data\gc_<host>.log -XX:+PrintGCDetails -XX:+PrintGCDateStamps
  -XX:+UseGCLogFileRotation -XX:NumberOfGCLogFiles=5 -XX:GCLogFileSize=20M` (pause history when hunting lag spikes).
* optional `-XX:NativeMemoryTracking=summary` (then `jcmd <pid> VM.native_memory summary` works from the panel).
* GL / AI: consider `-XX:+UseG1GC -XX:MaxGCPauseMillis=50` (JDK 8 default is Parallel GC = stop-the-world full GCs of
  a 6-10 GB heap in a 25 Hz loop). Measure first: the panel's JVM page shows full-GC counts and GC ms/s.

## 3. A periodic "tick" line in the GL / AI logs

The sensor scheduler's measured rate (`tick: 25.2 Hz measured ... work 0.4 ms/tick, mean lateness 3.5 ms, late 0`,
SensorService.report) is printed only inside the "native services report", i.e. every N service requests, so after
startup it goes quiet. Printing that one line with every `alive:` line would give the panel a continuous tick-lag chart.

Related finding: the `alive:` line comes from HostBridge's main loop (target `dfhost.tickHz` = 50, one line every
1500 loops). The panel measures **~40 loops/s on every node of both stacks** (live and map lab, idle), i.e. the loop
runs at ~80 % of its 50 Hz target even with nothing to do - probably a fixed sleep added to the work time instead of a
deadline-based sleep. Worth a look when hunting latency; harmless while it stays flat.

## 4. Status file: sessions

`data\frontend_status.properties` carries only `online=N`. Adding `session.<n>=account,character,node,ip,since` lines
would let the panel list who is online without parsing the Frontend log.
