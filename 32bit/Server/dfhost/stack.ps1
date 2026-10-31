# Darkfall 1.0 dfhost cluster - start / stop / status of the live 5-host stack.
#   .\stack.ps1 start     start every host that is not running (order: dbgate, stats 102, GL 300, gld 101, Frontend)
#   .\stack.ps1 stop      stop them (reverse order)
#   .\stack.ps1 restart   stop, then start
#   .\stack.ps1 status    show which hosts run (pid, uptime) and the last report line of each log
#   .\stack.ps1 start -Only gl,gld   (names: dbgate, stats, gl, gld, ai, webgate, clanweb, frontend)
#   .\stack.ps1 save      ask the gld for a save-all now and wait for it (no stop)
#
# [persistence audit 2026-10-22, Source\notes\persistence_audit.md] stop / restart of the game group (gl, gld, stats) first SAVES:
# the Frontend (if selected) goes down first so nobody changes anything any more (their characters stay in the world 40 s,
# logged in, so the save includes them), then the gld runs the game's own save-all (SaveRelay request file, ~2-4 s, wait max
# -SaveWait s) and only then are the hosts killed. Before this, stop killed every JVM at once and lost everything since the
# last periodic save (up to 20 min of every online player). -NoSave skips it (emergency). The gld's periodic save-all runs
# every 300 s (-Ddfhost.saveAllSeconds; the game's default was 1200 s) = the loss window of a crash / power cut.
#
# Restart rules learned 2026-10-20 (STATE_OF_THE_WORK.md, "Live stack restart"):
#  * a GameLogic node restarted alone never finishes its persistence setup: the distributor (gld) drives it
#    once at its own startup. Restart GL together with gld.
#  * gld restarted alone dies after 4 s ("Startup worker failed": LOAD_ALL_CITIES cannot re-create the city
#    objects that the stats node 102 already holds). Restart gld together with 102.
#  => the safe unit is: stats 102 -> GL 300 -> gld 101, in that order, a few seconds apart. dbgate and the
#    Frontend can stay up (node links reconnect every second); the Frontend re-reads accounts.properties only at start.
# Every host runs hidden (no window) and writes to data\<name>.log; the console goes to data\<name>_console.log.
param(
    [Parameter(Position = 0)] [ValidateSet("start", "stop", "restart", "status", "save")] [string] $Action = "status",
    [string[]] $Only = @(),
    [switch] $NoSave,        # [persistence audit] stop/restart without the save-all first (emergency only)
    [int] $SaveWait = 120,   # [persistence audit] max seconds to wait for the save-all
    [switch] $Build          # compile first (build.ps1 without -Run)
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$root  = $DfiGame32   # game install root: jre, Build, data (the hosts' dfhost.home default, found from the classes' folder)
$here  = $DfiDfhost
$jdk   = Get-DfiJdk8
if (-not $jdk -or -not (Test-Path "$jdk\bin\java.exe")) { throw "no JDK 8 found: set DFI_JDK8 in $DfiRoot\dfi.local.env (see dfi.local.env.example)" }
$java  = "$jdk\bin\java.exe"
# quest loading: the game's 2008 XStream only enables Sun14ReflectionProvider on a "Sun"-branded JVM; on Temurin the
# pure-Java provider cannot build the quest inner classes (docs/DATA_REPAIR_2026-10-21.md section 5.5). The shadow
# com.thoughtworks.xstream.core.JVM (widened isSun) must sit before the jar.
$shadow = "$DfiServerTools32\quest_check\xstream_jvm_shadow\classes"
$cp    = "$here\classes;$shadow;$root\Build\All\test1048.jar"
$data  = "$root\data"
$dev   = "$root\data\dev"
$ticks = 0   # 0 = run until stopped (2000000 made every host exit after ~14 h; found by the admin panel, 2026-10-22)
# [release 2026-10-21] server secrets, untracked, in DFI_SECRETS_DIR (default local\secrets; 32bit\Server\dfhost\tools\make_release_secrets.py makes them once):
#   shared_password.txt  replaces the old shared "testpass" (accounts WITHOUT their own password; host links / clanweb)
#   tls_keystore.p12 + tls_keystore_password.txt  the web gate's HTTPS certificate (port 21443; launchers pin its SHA-256)
$secrets = $DfiSecrets
$sharedPassword = if (Test-Path "$secrets\shared_password.txt") { (Get-Content "$secrets\shared_password.txt" -TotalCount 1).Trim() } else { "" }
if ($Action -ne "status" -and -not $sharedPassword) { throw "missing $secrets\shared_password.txt - run python -I $here\tools\make_release_secrets.py" }

# name -> @{ match = regex that identifies the process by its command line; cwd; args }
function HostArgs($mode, $node, $serverNode, $listen, $peers, $log, $config, $extra, $heap = "2048m") {
    $a = @("-Xmx$heap", "-Ddfhost.mode=$mode", "-Ddfhost.nodeId=$node", "-Ddfhost.serverNodeId=$serverNode",
           "-Ddfhost.javaConfig=xml-files/config/$config", "-Ddfhost.maxTicks=$ticks", "-Ddfhost.log=$data\$log",
           "-Ddfhost.requestHandler=dfhost.services.NativeServices", "-Ddfhost.gmSpawnKeyFile=$secrets\shared_password.txt")
    if ($listen) { $a += "-Ddfhost.listenPort=$listen" }
    if ($peers)  { $a += "-Ddfhost.peers=$peers" }
    $a += $extra
    $a += @("-cp", $cp, "dfhost.Main")
    return $a
}
$hosts = [ordered]@{
    dbgate   = @{ match = "dfhost\.dbgate\.DbGateHost listen=31104"; cwd = $root; log = "dbgate.log"
                  args = @("-cp", $cp, "dfhost.dbgate.DbGateHost", "listen=31104") }
    stats    = @{ match = "dfhost\.nodeId=102 .*dfhost_gl102_live\.log"; cwd = $dev; log = "dfhost_gl102_live.log"
                  args = (HostArgs 15 102 102 "31102,31103,31105,31108" "1=127.0.0.1:31002,104=127.0.0.1:31104,103=127.0.0.1:31104" `
                          "dfhost_gl102_live.log" "configuration_server_dfhost_stats.xml" @()) }
    gl       = @{ match = "dfhost\.nodeId=300 .*dfhost_gl_live\.log"; cwd = $dev; log = "dfhost_gl_live.log"
                  args = (HostArgs 9 300 300 "31300,31301,31302" "1=127.0.0.1:31001,104=127.0.0.1:31104,103=127.0.0.1:31104,102=127.0.0.1:31102" `
                          "dfhost_gl_live.log" "configuration_server_dfhost.xml" @("-Ddfhost.gank.seconds=300", "-Ddfhost.gank.releaseSeconds=3") "6g") }   # terrain tiles + 76 navmeshes for ray casts; [gank timer 2026-10-22/23, notes/gank_mode.md] knocked down 300 s = time for a revive (game 120), release after 3 s (game 30)
    gld      = @{ match = "dfhost\.nodeId=101 .*dfhost_gld_live\.log"; cwd = $dev; log = "dfhost_gld_live.log"
                  args = (HostArgs 10 101 300 "31101,31106,31109" "300=127.0.0.1:31300,102=127.0.0.1:31103,104=127.0.0.1:31104,103=127.0.0.1:31104" `
                          "dfhost_gld_live.log" "configuration_server_dfhost_gld.xml" @("-Ddfhost.gameLogicNodes=300", "-Ddfhost.saveAllSeconds=300")) }   # [persistence audit] periodic save-all 1200 -> 300 s
    # AI node 400 (mode 11): spawnpoints + monster AI. Announces itself to the gld (269/258), subscribes at GL 300,
    # loads the spawnpoints of its ActiveZone (full_agon: 2193, 76 with a navmesh). forceSpawn = the GM switch
    # ENABLE_GLOBAL_SPAWNING, so spawnpoints spawn without a player nearby (notes/ai_node_impl.md).
    ai       = @{ match = "dfhost\.nodeId=400 .*dfhost_ai_live\.log"; cwd = $dev; log = "dfhost_ai_live.log"
                  args = (HostArgs 11 400 300 "" "300=127.0.0.1:31301,101=127.0.0.1:31106,102=127.0.0.1:31105,104=127.0.0.1:31104,103=127.0.0.1:31104,1=127.0.0.1:31003" `
                          "dfhost_ai_live.log" "configuration_server_dfhost_ai_full_agon.xml" @("-Ddfhost.linkHello=300,101,102", "-Ddfhost.histogramTop=400", "-Ddfhost.aiAnnounceDelayTicks=500") "10g") }   # 1,936 generated navmeshes (1.3 GB on disk) load into the AI node
    # WebGate node 105 (mode 12): fin SFWebGateModule = the clan window's server side (notes/clans_impl.md). Started through
    # dfhost.webgate.WebGateMain so its router exists before the first request; link hello identifies it at the GL/gld/stats
    # (each extra inbound port above - 31302, 31109, 31108 - accepts this one peer). The gld sends the login session keys (11053) here.
    webgate  = @{ match = "dfhost\.nodeId=105 .*dfhost_webgate_live\.log"; cwd = $dev; log = "dfhost_webgate_live.log"
                  args = (@("-Xmx1024m", "-Ddfhost.mode=12", "-Ddfhost.nodeId=105", "-Ddfhost.serverNodeId=300",
                            "-Ddfhost.javaConfig=xml-files/config/configuration_server_dfhost_webgate.xml", "-Ddfhost.maxTicks=$ticks",
                            "-Ddfhost.log=$data\dfhost_webgate_live.log", "-Ddfhost.requestHandler=dfhost.services.NativeServices",
                            "-Ddfhost.listenPort=31107",
                            "-Ddfhost.peers=300=127.0.0.1:31302,101=127.0.0.1:31109,102=127.0.0.1:31108,104=127.0.0.1:31104,103=127.0.0.1:31104",
                            "-Ddfhost.linkHello=300,101,102", "-cp", $cp, "dfhost.webgate.WebGateMain")) }
    # The clan web server the client's embedded browser talks to (client config BrowserUrlBase = http://127.0.0.1:21080/).
    # [account system 2026-10-21] the same port also serves the launcher API, /register, /account and /patch/* (Source\notes\account_system.md).
    # password= mirrors the Frontend's -Ddfhost.password (accounts without their own password, e.g. tester, can then log in via the launcher);
    # [release 2026-10-21] passwords only over HTTPS 21443 (plain 21080 keeps the clan/journal pages, status, news, patches and refuses
    # account calls); patches from dist\patchroot (publish_patch.py); "motd=..." for a fixed message of the day.
    clanweb  = @{ match = "dfhost\.webgate\.ClanWebHost"; cwd = $root; log = "clanweb.log"
                  args = @("-cp", $cp, "dfhost.webgate.ClanWebHost", "http=21080", "webgate=127.0.0.1:31107", "log=$data\clanweb.log",
                           "passwordFile=$secrets\shared_password.txt",                       # [release] was password=testpass
                           "https=21443", "tlsKeystore=$secrets\tls_keystore.p12", "tlsPasswordFile=$secrets\tls_keystore_password.txt",
                           "patchRoot=$DfiPublish32\patchroot",                               # 32bit\Client\Patcher\publish_patch.py fills it
                           # [server browser] public listing on the master list: opt-in, OFF unless listing.properties says enabled=true
                           # (missing file = off; 32bit\Server\master_list\README.md "For server hosts")
                           "listing=$here\listing.properties", "listingSecret=$secrets\listing_secret.txt",
                           # [delivery] the server's own DATA content, published automatically (start + touch server_content\RELOAD)
                           "content=$here\server_content", "contentCache=$data\content_cache.tsv") }
    frontend = @{ match = "dfhost\.frontend\.FrontendHost(?!.*clientPort=)"; cwd = $root; log = "frontend_host.log"   # agents' test Frontends pass -Ddfhost.clientPort
                  args = @("-cp", $cp, "-Ddfhost.passwordFile=$secrets\shared_password.txt", "-Ddfhost.autoCreateAccounts=false", "-Ddfhost.peers=101=127.0.0.1:31101",
                           "-Ddfhost.listenPort=300@31001,102@31002,400@31003", "dfhost.frontend.FrontendHost") }   # 31003: the AI node connects in, so multicast copies for its subscriber objects (player positions) reach it
}
# a host restart needs these too (see the rules above)
$restartGroup = @{ gl = @("stats", "gl", "gld", "ai", "webgate"); gld = @("stats", "gl", "gld", "ai", "webgate"); stats = @("stats", "gl", "gld", "ai", "webgate") }

function Procs($h) {
    Get-CimInstance Win32_Process -Filter "name='java.exe'" | Where-Object { $_.CommandLine -match $h.match }
}
function Selected() {
    $names = if ($Only.Count -gt 0) { $Only } else { @($hosts.Keys) }
    $set = New-Object System.Collections.Generic.List[string]
    foreach ($n in $names) {
        if (-not $hosts.Contains($n)) { throw "unknown host '$n' (dbgate, stats, gl, gld, frontend)" }
        foreach ($m in @($n) + @($restartGroup[$n])) { if ($m -and -not $set.Contains($m)) { $set.Add($m) } }
    }
    return @($hosts.Keys | Where-Object { $set.Contains($_) })   # keep the start order
}
# [ops baseline 2026-10-21] Log rotation, called once per `start`/`restart` before any host is launched: the previous run's
# log, console log and _prev log of every host that is about to be started (and is NOT running - a running host keeps its
# files open) move to data\logs\<yyyyMMdd_HHmm>\; only the 10 newest run folders are kept. StartHost's _prev move below
# then finds nothing and is a no-op. `status` and `stop` never rotate. Details: docs\OPS_SECURITY.md section 4.
function RotateLogs($names) {
    $stamp = Get-Date -Format "yyyyMMdd_HHmm"; $dir = "$data\logs\$stamp"; $moved = 0
    foreach ($n in $names) {
        $h = $hosts[$n]; if (Procs $h) { continue }
        $base = [IO.Path]::GetFileNameWithoutExtension($h.log)
        foreach ($f in @("$base.log", "${base}_prev.log", "${base}_console.log", "${base}_console.log.err")) {
            if (Test-Path "$data\$f") {
                if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
                try { Move-Item -Force "$data\$f" "$dir\$f"; $moved++ } catch { Write-Host "rotate: could not move $f ($($_.Exception.Message))" }
            }
        }
    }
    if ($moved) { Write-Host "rotated $moved log file(s) -> $dir" }
    if (Test-Path "$data\logs") {
        Get-ChildItem "$data\logs" -Directory | Sort-Object Name -Descending | Select-Object -Skip 10 |
            ForEach-Object { Remove-Item -Recurse -Force $_.FullName; Write-Host "pruned old logs $($_.Name)" }
    }
}
function StartHost($name) {
    $h = $hosts[$name]
    if (Procs $h) { Write-Host "$name already running"; return }
    $log = "$data\$($h.log)"
    if (Test-Path $log) { Move-Item -Force $log "$data\$([IO.Path]::GetFileNameWithoutExtension($h.log))_prev.log" }
    $console = "$data\$([IO.Path]::GetFileNameWithoutExtension($h.log))_console.log"
    $hostArgs = $h.args
    # [multi-character 2026-10-23] characters per account for every host alike (unset = 4, 0 = no limit; notes\account_system.md 12)
    if ($env:DFI_MAX_CHARACTERS) { $hostArgs = @("-Ddfhost.maxCharactersPerAccount=$($env:DFI_MAX_CHARACTERS)") + $h.args }
    $p = Start-Process -FilePath $java -ArgumentList $hostArgs -WorkingDirectory $h.cwd -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput $console -RedirectStandardError "$console.err"
    Write-Host ("started {0,-8} pid {1}" -f $name, $p.Id)
}
# [audit 3 L1-42] Windows has no SIGTERM: Stop-Process (with or without -Force) is TerminateProcess, so no JVM shutdown hook runs here
# (checked 2026-10-27 with a hidden test JVM: Stop-Process and `taskkill /PID` both end it without running its hook). The dbgate's
# flush-on-exit therefore only exists on the Linux stack (linux/stack.sh gives it 60 s); on Windows AtomicFiles repairs a cut compaction.
# A real graceful stop needs a Java-side request (e.g. the dbgate watching a stop file) - tracked as an open item of W1-C.
function StopHost($name) {
    $h = $hosts[$name]
    foreach ($p in Procs $h) { Stop-Process -Id $p.ProcessId -Force; Write-Host ("stopped {0,-8} pid {1}" -f $name, $p.ProcessId) }
}
function Status() {
    foreach ($name in $hosts.Keys) {
        $h = $hosts[$name]; $ps = @(Procs $h)
        $state = if ($ps.Count -gt 0) { "up   pid " + (($ps | ForEach-Object { $_.ProcessId }) -join ",") + "  since " + $ps[0].CreationDate.ToString("HH:mm:ss") } else { "DOWN" }
        $last = ""
        $log = "$data\$($h.log)"
        if (Test-Path $log) { $last = (Get-Content $log -Tail 40 | Where-Object { $_ -match "alive:|frontend report|dbgate report|clanweb report|Startup completed" } | Select-Object -Last 1) }
        Write-Host ("{0,-8} {1}" -f $name, $state)
        if ($last) { Write-Host ("         " + $last.Substring(0, [Math]::Min(150, $last.Length))) }
    }
}

# [persistence audit 2026-10-22] save-all through the gld's SaveRelay (dfhost\SaveRelay.java): request file -> the game's own
# periodic save path -> done file with the result. Returns $true when the save finished OK.
function SaveAll() {
    $gldLog = "$data\$($hosts.gld.log)"
    $req = $gldLog -replace '\.log$', '.saveall.request'; $done = $gldLog -replace '\.log$', '.saveall.done'
    if (-not (Procs $hosts.gld)) { Write-Host "save: gld not running - nothing to save"; return $false }
    if (-not (Procs $hosts.gl))  { Write-Host "save: GL 300 not running - nothing to save"; return $false }
    if (-not (Select-String -Path $gldLog -Pattern "saverelay: armed" -SimpleMatch -Quiet)) {
        Write-Host "save: the running gld has no SaveRelay (classes older than the persistence audit) - skipped"; return $false }
    $token = "s" + (Get-Date -Format "yyyyMMddHHmmss")
    Remove-Item -Force $done -ErrorAction SilentlyContinue
    Set-Content -Path $req -Value $token -Encoding ASCII
    Write-Host "save: save-all requested (token $token), waiting up to $SaveWait s ..."
    $t0 = Get-Date
    while (((Get-Date) - $t0).TotalSeconds -lt $SaveWait) {
        if ((Test-Path $done) -and ((Get-Content $done -Raw) -match "token=$token ")) {
            $line = (Get-Content $done -TotalCount 1); Write-Host "save: $line"
            return ($line -match "result=OK")
        }
        Start-Sleep -Milliseconds 500
    }
    Write-Host "save: WARNING no result after $SaveWait s (see $gldLog, 'saverelay:')"; return $false
}
# stop the selected hosts in reverse order; when the game group is involved: Frontend first, save-all, then the rest
function StopSelected($sel) {
    $rev = @($sel); [array]::Reverse($rev)
    $game = @($sel | Where-Object { $_ -in @("gl", "gld", "stats") }).Count -gt 0
    if ($game -and -not $NoSave) {
        if ($rev -contains "frontend") { StopHost "frontend"; $rev = @($rev | Where-Object { $_ -ne "frontend" }); Start-Sleep -Seconds 1 }
        if (-not (SaveAll)) { Write-Host "stop: continuing WITHOUT a confirmed save (changes since the last periodic save may be lost)" }
    }
    foreach ($n in $rev) { StopHost $n }
}

if ($Build) { & "$here\build.ps1" }
switch ($Action) {
    "status"  { Status }
    "save"    { if (-not (SaveAll)) { exit 1 } }
    "stop"    { $sel = Selected; StopSelected $sel }
    "start"   { $sel = Selected; RotateLogs $sel; foreach ($n in $sel) { StartHost $n; Start-Sleep -Seconds 4 } ; Status }
    "restart" { $sel = Selected; StopSelected $sel
                Start-Sleep -Seconds 2; RotateLogs $sel; foreach ($n in $sel) { StartHost $n; Start-Sleep -Seconds 4 }; Status }
}
