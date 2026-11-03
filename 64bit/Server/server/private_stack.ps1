# PRIVATE, localhost-only dfhost stack for the x64 client rebuild (chunk E). Written 2026-10-24, audit3 round 1 2026-10-27.
# Audited replacement for the main build's stack.ps1 (32bit\Server\dfhost; it runs the main build with its secrets\ and 0.0.0.0
# listeners and must never be run for this stack). See 64bit\Server\server\README.md for every rewritten setting.
# The classes are built from this stack's OWN source (src\, forked from the 32-bit server on 2026-10-29) by build.ps1; the private
# behaviour is ONLY the -Ddfhost.* properties below (dfhost.home, clocks, disc, overlays, browserUrlBase, stopFile,
# handshake.noPingInAuth, log.console, ...). Nothing here reads or copies the 32-bit tree.
#
#   .\private_stack.ps1 start [-NoAI]     rotate logs, then dbgate -> stats102 -> gl300 -> gld101 -> ai400 -> frontend (AI on by default since 2026-10-30)
#   .\private_stack.ps1 stop [-NoSave]    Frontend first, [2026-10-28] wait for the logout saves (-LogoutWait 90), save-all through the gld's SaveRelay (waits for gld101.saveall.done), then the rest
#   .\private_stack.ps1 save              save-all only (nothing stopped)
#   .\private_stack.ps1 status            processes + listening sockets + the Frontend's clock modes
#   .\private_stack.ps1 init -Instance r1 -Root <dir> -PortBase 47000   seed a SECOND instance: copy state\ of the
#                                         default instance into <dir> (refuses when <dir>\state exists); start/stop/status then take
#                                         the same -Instance/-Root/-Classes/-PortBase
#
# Switches (start):
#   -LegacyReceiverClock   Frontend dfhost.movementClock.normalizeReceiverStep=false (default since audit3: true = what the owner ran
#                          since 2026-10-25 19:39; -NormalizeReceiverClock is still accepted and changes nothing)
#   -GankReleaseSeconds N  delay before a knocked-down player may release (default 3 = the VPS); passed to the GL
#                          (dfhost.gank.releaseSeconds, consumed by the GankPatch hnd.class) AND to the Frontend
#                          (dfhost.gankTimers.releaseSeconds, GankTimerClock) - one number, so the client deadlines match
#   -DiscRayFan            melee disc 2821 answered by the private 3D ray fan (DiscService); default = the 32-bit sector test
#   -AutoCreateAccounts    Frontend creates unknown accounts on first login (default off since audit3 L4-11)
#   -CollisionOverlay <dir>  [2026-10-28] tree collision overlay for every JVM (-Ddfhost.collisionOverlay; LevelObjects -> StaticWorld:
#                          LOS, arrows, spells, server walking); default 64bit\Client\data_trees_v1 when that folder exists
#   -NoCollisionOverlay    -Ddfhost.collisionOverlay=off (dfdata collision only, the behaviour before 2026-10-28)
#                          and also no navmesh overlay
#   -NavmeshOverlay <dir>  [2026-10-28] -Ddfhost.navmeshOverlay: generated navmeshes there win over dfdata\pathgraphs_generated
#                          (DataFiles.navMesh); default rebuild64\out\navmesh_trees_v1\pathgraphs_generated when the collision
#                          overlay is on and that folder exists (the overland meshes rebuilt with the tree trunks)
#   -NoNavmeshOverlay      -Ddfhost.navmeshOverlay=off
#   -NoWeb                 [2026-10-28] do not start webgate (node 105) + clanweb (the in-game Journal / Clans pages); default: both
#                          start, loopback only: webgate node link PortBase+107 (one-peer ports GL +302, gld +109, stats +108),
#                          clanweb HTTP 127.0.0.1:PortBase+80 (no HTTPS, no account API, no master list); the Frontend rewrites
#                          the BrowserUrlBase of 11035 ibs to http://127.0.0.1:<PortBase+80>/ (-Ddfhost.browserUrlBase)
#
# Every JVM carries -Ddfhost.df64private=1, -Ddfhost.df64instance=<instance> and -Ddfhost.df64host=<name>; stop/status touch only
# the processes of the selected instance (JVMs of the default instance started before audit3 carry no df64instance marker and
# count as the default instance). Everything written goes under -Root (logs\, state\, run\). Reads: 64bit\Client\data\dev\dfdata
# (cwd of the game nodes, read-only by intent), 64bit\Client\Build\All\test1048.jar, Build\All\Bin\standalone.xml (FileKeys),
# 64bit\Server\catalog (proxy tables, the 64-bit copy), 64bit\Server\server\webgate_static (clanweb pages). The dev password
# is <DFI_SECRETS_DIR>\df64_dev_password.txt (default <workspace>\local\secrets), shared by every instance, generated when missing.
param(
    [Parameter(Position = 0)] [ValidateSet("start", "stop", "status", "save", "init")] [string] $Action = "status",
    [switch] $WithAI,                          # accepted for old command lines; the AI node (monsters, pirate crews) starts by default
    [switch] $NoAI,                            # [2026-10-30] start without ai400
    [switch] $NormalizeReceiverClock,          # accepted for old command lines; normalization is the default now
    [switch] $LegacyReceiverClock,
    [double] $GankReleaseSeconds = 3,
    [switch] $DiscRayFan,
    [switch] $AutoCreateAccounts,
    [string] $CollisionOverlay = "",
    [switch] $NoCollisionOverlay,
    [string] $NavmeshOverlay = "",
    [switch] $NoNavmeshOverlay,
    [switch] $NoWeb,
    [switch] $NoSave,
    [int]    $SaveWait = 90,
    [int]    $LogoutWait = 90,                 # [2026-10-28] stop: wait for the logout saves of lingering characters (WaitLogouts)
    [ValidatePattern('^[A-Za-z0-9_]{1,24}$')] [string] $Instance = "live",
    [string] $Root = "",
    [string] $Classes = "",
    [int]    $PortBase = 46000,
    [string[]] $ExtraGameArgs = @(),         # TEST ONLY: extra -D flags for the game nodes (e.g. -Ddfhost.combat.log=true)
    [ValidateSet("normal", "modern")] [string] $Ocean = "normal"   # [modern ocean 2026-10-28] -Ddfhost.ocean for every JVM (dfhost.OceanWaves); file $state\ocean.properties wins
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"

$W       = $DfiClient64                # isolated 64-bit client: Build, data, data_trees_v1
$Live    = Join-Path $DfiServer64 "server"   # this folder (the default instance)
$S       = if ($Root) { [IO.Path]::GetFullPath($Root) } else { $Live }
$java    = "$DfiRebuild64\toolchain\jdk8\bin\java.exe"
$cls     = if ($Classes) { [IO.Path]::GetFullPath($Classes) } else { "$S\classes" }
$cp      = "$cls;$W\Build\All\test1048.jar"
$dev     = "$W\data\dev"                 # game nodes' cwd: the game opens ./dfdata/... directly (hip.igT)
$run     = "$S\run"                      # cwd of dbgate / Frontend (they need no dfdata)
$logs    = "$S\logs"
$state   = "$S\state"
$pwFile  = Join-Path $DfiSecrets "df64_dev_password.txt"   # local dev password of every private instance
$acc     = "$state\accounts\accounts.properties"
$bind    = "127.0.0.1"
$isLive  = ($Instance -eq "live")
if ($isLive -and $S -ne $Live) { throw "the default instance 'live' always uses $Live; give a second instance its own -Instance name" }
if (-not $isLive -and $S -eq $Live) { throw "instance '$Instance' needs its own -Root (not $Live)" }
if (-not $isLive -and $PortBase -eq 46000) { throw "instance '$Instance' needs its own -PortBase (46000 is the default instance)" }
if ($PortBase -lt 1024 -or $PortBase -gt 64000 -or $PortBase % 1000 -ne 0) { throw "-PortBase must be a multiple of 1000 in 1024..64000" }
if ($PortBase -eq 21000 -or $PortBase -eq 31000) { throw "-PortBase $PortBase belongs to the main build's stack" }
if ($GankReleaseSeconds -lt 0 -or $GankReleaseSeconds -gt 3600) { throw "-GankReleaseSeconds must be 0..3600" }

# ---- private port plan: PortBase + the same offsets as ever (default 46000; never 21000 / 21080 / 21443 / 31xxx) ---------
$B = $PortBase
$P = @{
    client = $B                         # Frontend client listener -> lobby block +0x14/+0x18
    fe300 = $B + 1; fe102 = $B + 2; fe400 = $B + 3
    dbgate = $B + 104
    st102a = $B + 102; st102b = $B + 103; st102c = $B + 105; st102d = $B + 108   # +108/+302/+109: the webgate's one-peer ports
    gl300a = $B + 300; gl300b = $B + 301; gl300c = $B + 302
    gld101a = $B + 101; gld101b = $B + 106; gld101c = $B + 109
    webgate = $B + 107                  # [2026-10-28] node 105 link port (clanweb connects here)
    clanweb = $B + 80                   # [2026-10-28] HTTP, 127.0.0.1 only: the Journal / Clans pages (main: 21080)
    voice = $B + 50                     # only used if voice were enabled (it is not)
}

if ($Action -eq "init") {
    if ($isLive) { throw "init is for a second instance (-Instance <name> -Root <dir> -PortBase <n>)" }
    if (Test-Path "$S\state") { throw "$S\state exists - init only seeds a fresh instance" }
    New-Item -ItemType Directory -Force -Path $S | Out-Null
    # copy (never move) the default instance's state; the running default stack keeps its files (the dev password is shared)
    Copy-Item -Recurse -LiteralPath "$Live\state" -Destination "$S\state"
    Remove-Item -Force "$S\state\accounts\accounts.properties.lock" -ErrorAction SilentlyContinue
    Set-Content -LiteralPath "$S\INSTANCE.txt" -Value "instance=$Instance`nportBase=$PortBase`nseededFrom=$Live`nseededUtc=$([DateTime]::UtcNow.ToString('o'))" -Encoding ASCII
    Write-Host "instance $Instance seeded in $S (state copied from $Live)"; return
}

foreach ($d in @($logs, "$state\dbgate", "$state\accounts", "$run\config", "$run\dev")) { New-Item -ItemType Directory -Force -Path $d | Out-Null }
if (-not (Test-Path $java)) { throw "private JDK missing: $java" }
if (-not (Test-Path $pwFile)) {   # fresh random local dev password (24 chars), never printed
    New-Item -ItemType Directory -Force -Path (Split-Path $pwFile) | Out-Null
    $abc = [char[]]"ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"; $rnd = New-Object byte[] 24
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($rnd)
    Set-Content -LiteralPath $pwFile -Value (-join ($rnd | ForEach-Object { $abc[$_ % $abc.Length] })) -NoNewline -Encoding ASCII
    Write-Host "generated a new local dev password in $pwFile"
}

$stackId = if ($isLive) { "df64private" } else { "df64private_$Instance" }
# the classes are built from src\ by build.ps1 (own source, no 32-bit snapshot); every private
# difference is a -D property below. Config files (W0-A ingress lists): <Root>\config when that folder exists, else $Live\config.
$cfgDir  = if (Test-Path -LiteralPath "$S\config") { "$S\config" } else { "$Live\config" }
# [2026-10-28] tree collision overlay (rebuild64\out\server_trees; needs its LevelObjects classes - older classes ignore the flag)
$collisionOverlay = if ($NoCollisionOverlay) { "off" } elseif ($CollisionOverlay) { [IO.Path]::GetFullPath($CollisionOverlay) } elseif (Test-Path -LiteralPath "$W\data_trees_v1\collision\partial") { "$W\data_trees_v1" } else { "off" }
if ($collisionOverlay -ne "off" -and -not (Test-Path -LiteralPath "$collisionOverlay\collision\partial")) { throw "-CollisionOverlay $collisionOverlay has no collision\partial folder" }
$navmeshOverlay = if ($NoNavmeshOverlay -or $NoCollisionOverlay) { "off" } elseif ($NavmeshOverlay) { [IO.Path]::GetFullPath($NavmeshOverlay) } elseif ($collisionOverlay -ne "off" -and (Test-Path -LiteralPath "$DfiRebuild64\out\navmesh_trees_v1\pathgraphs_generated")) { "$DfiRebuild64\out\navmesh_trees_v1\pathgraphs_generated" } else { "off" }
if ($navmeshOverlay -ne "off" -and -not (Test-Path -LiteralPath $navmeshOverlay -PathType Container)) { throw "-NavmeshOverlay $navmeshOverlay is not a folder" }
$common = @(
    "-Ddfhost.df64private=1",
    "-Ddfhost.df64instance=$Instance",
    "-Ddfhost.home=$Live\UNSET_DEFAULT",                            # [W2-D] every un-overridden legacy default lands in the quarantine
    "-Ddfhost.bindAddress=$bind",                                   # NodeLink + dbgate listeners
    "-Ddfhost.dataRoot=$W\data\dev\dfdata",
    "-Ddfhost.basePath=$W\data\dev",
    "-Ddfhost.configDir=$run\config",                               # writeConfigurationFile target (reads fall back to dfdata)
    "-Ddfhost.proxy.catalogDir=$DfiServer64\catalog",
    "-Ddfhost.voice=false", "-Ddfhost.voice.bind=$bind", "-Ddfhost.voice.port=$($P.voice)", "-Ddfhost.voice.file=$state\voice.properties",
    "-Ddfhost.mapshare.file=$state\map_sharing.properties",
    "-Ddfhost.recall.file=$state\recall_cooldowns.properties",
    "-Ddfhost.cityRights.file=$state\clan_build_ranks.properties",
    "-Ddfhost.parryDisabled.file=$state\parry_disabled.properties",
    "-Ddfhost.ext.file=$state\skill_extensions.properties",
    "-Ddfhost.auction.dir=$state\auction",                          # [auction house 2026-10-30] journal, audit.log, auction.properties (GameLogic; Research\Notes\AUCTION_HOUSE_DESIGN.md)
    "-Ddfhost.bank.dir=$state\bank",                                # [bank tabs 2026-10-31] bank.properties, chars\<M>.txt (tab numbers), audit.log (GameLogic; Research\Notes\BANK_TABS_DESIGN.md)
    "-Ddfhost.craft.dir=$state\craft",                              # [crafting window 2026-10-31] craft.properties (Prepare bag prices), chars\<M>.txt (favourites / recent), audit.log (GameLogic; Research\Notes\CRAFTING_UI_DESIGN.md)
    "-Ddfhost.pirates.file=$state\pirate_ships.properties",   # [pirate ships 2026-10-28] DfPirateShips (GameLogic): off unless the file says enabled=true
    "-Ddfhost.ocean=$Ocean", "-Ddfhost.ocean.file=$state\ocean.properties",   # [modern ocean 2026-10-28] normal = flat water (today); modern = real waves, 64-bit clients only
    "-Ddfhost.testerToken.file=$state\tester_token.properties",
    "-Ddfhost.maxCharactersPerAccount=10",                          # [local test stack 2026-10-31] room for creator testing (default 4)
    "-Ddfhost.testerToken.ledger=$state\tester_token_ledger.txt",
    "-Ddfhost.disc.rayFan=$($DiscRayFan.IsPresent.ToString().ToLowerInvariant())",   # [audit3 W2-C] melee disc path (game nodes)
    "-Ddfhost.disc.log=400",                                        # [W2-D] main default 0; the first 400 disc answers logged here
    "-Ddfhost.disc.actorCollision=$DfiRebuild64\out\assets\actor_collision.bin",   # [W2-D] DiscService body schemes (ray fan only)
    "-Ddfhost.gmSpawnKeyFile=$pwFile",                              # [W2-D, main W0-C] GM-spawn stamp key: the local dev secret, never a main secret
    "-Ddfhost.collisionOverlay=$collisionOverlay",
    "-Ddfhost.navmeshOverlay=$navmeshOverlay",
    "-Ddfhost.stackId=$stackId"
)
$release = $GankReleaseSeconds.ToString([Globalization.CultureInfo]::InvariantCulture)
$normalize = (-not $LegacyReceiverClock.IsPresent).ToString().ToLowerInvariant()

function GameNode($name, $mode, $node, $serverNode, $listen, $peers, $config, $heap, $extra, $mainClass = "dfhost.Main") {
    $a = @("-Xmx$heap") + $common + @("-Ddfhost.df64host=$name",
        "-Ddfhost.mode=$mode", "-Ddfhost.nodeId=$node", "-Ddfhost.serverNodeId=$serverNode",
        "-Ddfhost.javaConfig=xml-files/config/$config", "-Ddfhost.maxTicks=0", "-Ddfhost.log=$logs\$name.log",
        "-Ddfhost.requestHandler=dfhost.services.NativeServices",
        "-Ddfhost.spawnHealth.file=$state\spawnhealth_$name.tsv")
    if ($listen) { $a += "-Ddfhost.listenPort=$listen" }
    if ($peers)  { $a += "-Ddfhost.peers=$peers" }
    $a += $extra
    $a += $ExtraGameArgs
    $a += @("-cp", $cp, $mainClass)
    return @{ cwd = $dev; args = $a }
}

$hosts = [ordered]@{
    dbgate = @{ cwd = $run; args = (@("-Xmx1024m") + $common + @("-Ddfhost.df64host=dbgate", "-Ddfhost.log.console=false", "-cp", $cp, "dfhost.dbgate.DbGateHost",
                    "listen=$($P.dbgate)", "dir=$state\dbgate", "accounts=$acc", "log=$logs\dbgate.log", "dfhost.bindAddress=$bind")) }
    stats102 = (GameNode "stats102" 15 102 102 "$($P.st102a),$($P.st102b),$($P.st102c),$($P.st102d)" `
                "1=127.0.0.1:$($P.fe102),104=127.0.0.1:$($P.dbgate),103=127.0.0.1:$($P.dbgate)" "configuration_server_dfhost_stats.xml" "2048m" @())
    gl300  = (GameNode "gl300" 9 300 300 "$($P.gl300a),$($P.gl300b),$($P.gl300c)" `
                "1=127.0.0.1:$($P.fe300),104=127.0.0.1:$($P.dbgate),103=127.0.0.1:$($P.dbgate),102=127.0.0.1:$($P.st102a)" "configuration_server_dfhost.xml" "6g" `
                @("-Ddfhost.gank.seconds=300", "-Ddfhost.gank.releaseSeconds=$release"))   # [audit3 W2-B] GankPatch hnd.class consumes releaseSeconds
    gld101 = (GameNode "gld101" 10 101 300 "$($P.gld101a),$($P.gld101b),$($P.gld101c)" `
                "300=127.0.0.1:$($P.gl300a),102=127.0.0.1:$($P.st102b),104=127.0.0.1:$($P.dbgate),103=127.0.0.1:$($P.dbgate)" "configuration_server_dfhost_gld.xml" "2048m" `
                @("-Ddfhost.gameLogicNodes=300", "-Ddfhost.saveAllSeconds=300"))
    ai400  = (GameNode "ai400" 11 400 300 "" `
                "300=127.0.0.1:$($P.gl300b),101=127.0.0.1:$($P.gld101b),102=127.0.0.1:$($P.st102c),104=127.0.0.1:$($P.dbgate),103=127.0.0.1:$($P.dbgate),1=127.0.0.1:$($P.fe400)" `
                "configuration_server_dfhost_ai_full_agon.xml" "10g" @("-Ddfhost.linkHello=300,101,102", "-Ddfhost.aiAnnounceDelayTicks=500"))
    # [2026-10-28] WebGate node 105 (mode 12, fin SFWebGateModule = the Journal / Clans pages' server side), as main's stack.ps1:
    # connects OUT to the one-peer ports of the GL / gld / stats with a link hello; the gld sends it the login session keys (11053)
    webgate = (GameNode "webgate" 12 105 300 "$($P.webgate)" `
                "300=127.0.0.1:$($P.gl300c),101=127.0.0.1:$($P.gld101c),102=127.0.0.1:$($P.st102d),104=127.0.0.1:$($P.dbgate),103=127.0.0.1:$($P.dbgate)" `
                "configuration_server_dfhost_webgate.xml" "1024m" @("-Ddfhost.linkHello=300,101,102") "dfhost.webgate.WebGateMain")
    # [2026-10-28] the HTTP server the client's Journal / Clans browser opens (main: clanweb 21080/21443). Private: 127.0.0.1 only,
    # no HTTPS, no account API (accounts stay with the Frontend), no master-list listing, nothing published; the city-building
    # ranks file is the GL's (-Ddfhost.cityRights.file).
    clanweb = @{ cwd = $run; args = (@("-Xmx512m") + $common + @("-Ddfhost.df64host=clanweb", "-cp", $cp, "dfhost.webgate.ClanWebHost",
                    "bind=$bind", "http=$($P.clanweb)", "webgate=127.0.0.1:$($P.webgate)", "log=$logs\clanweb.log",
                    "accountApi=false", "static=$Live\webgate_static", "xmlDump=",
                    "cityRights=$state\clan_build_ranks.properties", "content=$state\server_content", "contentCache=$state\content_cache.tsv",
                    "signingKey=none")) }
    frontend = @{ cwd = $run; args = (@("-Xmx1024m") + $common + @("-Ddfhost.df64host=frontend",
                    "-Ddfhost.gankTimers.clientClock=true",
                    "-Ddfhost.gankTimers.releaseSeconds=$release",                                  # [audit3 W2-B] = the GL's releaseSeconds
                    "-Ddfhost.movementClock.normalizeReceiverStep=$normalize",
                    "-Ddfhost.movementClock.receiverStepOffset=100",
                    "-Ddfhost.browserUrlBase=$(if ($NoWeb) { '' } else { "http://127.0.0.1:$($P.clanweb)/" })",   # [2026-10-28] 11035 ibs.iIU
                    "-Ddfhost.bind=$bind", "-Ddfhost.clientPort=$($P.client)",
                    "-Ddfhost.peers=101=127.0.0.1:$($P.gld101a)", "-Ddfhost.listenPort=300@$($P.fe300),102@$($P.fe102),400@$($P.fe400)",
                    "-Ddfhost.accounts=$acc", "-Ddfhost.passwordFile=$pwFile", "-Ddfhost.autoCreateAccounts=$($AutoCreateAccounts.IsPresent.ToString().ToLowerInvariant())",
                    "-Ddfhost.clientCheck=off", "-Ddfhost.patchRoot=$state\patchroot",
                    "-Ddfhost.filekeys=$W/Build/All/Bin/standalone.xml", "-Ddfhost.recordTypes=$DfiServer64\catalog\proxy_table.csv",
                    "-Ddfhost.statusFile=$state\frontend_status.properties", "-Ddfhost.log=$logs\frontend.log",
                    "-Ddfhost.stopFile=$run\frontend.stop",                                          # [2026-10-28] graceful stop (StopFrontend)
                    "-Ddfhost.handshake.noPingInAuth=true",                                         # [W2-D] no ping while the auth response is due
                    "-Ddfhost.ingress.denyFile=$cfgDir\ingress_deny.txt", "-Ddfhost.ingress.allowFile=$cfgDir\ingress_allow.txt",   # [main W0-A] LOG mode
                    "-cp", $cp, "dfhost.frontend.FrontendHost")) }
}

function Procs($name) {
    Get-CimInstance Win32_Process -Filter "name='java.exe'" |
        Where-Object {
            $c = $_.CommandLine
            if (-not $c -or $c -notmatch "-Ddfhost\.df64private=1(\s|$)") { return $false }
            $mine = if ($c -match "-Ddfhost\.df64instance=(\S+)") { $Matches[1] -eq $Instance } else { $isLive }   # unmarked = default instance
            $mine -and ($name -eq $null -or $c -match "-Ddfhost\.df64host=$name(\s|$)")
        }
}
# [audit3 W2-E L4-09] like main's stack.ps1 RotateLogs: before a start, the previous run's logs of every host about to be started
# (and not running) move to logs\runs\<yyyyMMdd_HHmmss>\; the 10 newest run folders are kept.
function RotateLogs($names) {
    $stamp = Get-Date -Format "yyyyMMdd_HHmmss"; $dir = "$logs\runs\$stamp"; $moved = 0
    foreach ($n in $names) {
        if (Procs $n) { continue }
        foreach ($f in @("$n.log", "${n}_console.log", "${n}_console.log.err")) {
            if (Test-Path -LiteralPath "$logs\$f") {
                if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
                try { Move-Item -Force -LiteralPath "$logs\$f" -Destination "$dir\$f"; $moved++ } catch { Write-Host "rotate: could not move $f ($($_.Exception.Message))" }
            }
        }
    }
    if ($moved) { Write-Host "rotated $moved log file(s) -> $dir" }
    if (Test-Path "$logs\runs") {
        Get-ChildItem "$logs\runs" -Directory | Sort-Object Name -Descending | Select-Object -Skip 10 |
            ForEach-Object { Remove-Item -Recurse -Force $_.FullName; Write-Host "pruned old logs $($_.Name)" }
    }
}
function StartHost($name) {
    if (Procs $name) { Write-Host "$name already running"; return }
    $h = $hosts[$name]
    $console = "$logs\${name}_console.log"
    $p = Start-Process -FilePath $java -ArgumentList $h.args -WorkingDirectory $h.cwd -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput $console -RedirectStandardError "$console.err"
    Write-Host ("started {0,-8} pid {1}" -f $name, $p.Id)
}
# [audit3 W2-E L4-09] save-all through the gld's SaveRelay (dfhost\SaveRelay.java), ported from main's stack.ps1 SaveAll():
# request file logs\gld101.saveall.request (token) -> the game's own periodic save path -> logs\gld101.saveall.done "token=.. result=OK".
function SaveAll() {
    $gldLog = "$logs\gld101.log"
    $req = "$logs\gld101.saveall.request"; $done = "$logs\gld101.saveall.done"
    if (-not (Procs "gld101")) { Write-Host "save: gld101 not running - nothing to save"; return $false }
    if (-not (Procs "gl300"))  { Write-Host "save: gl300 not running - nothing to save"; return $false }
    if (-not (Select-String -LiteralPath $gldLog -Pattern "saverelay: armed" -SimpleMatch -Quiet)) {
        Write-Host "save: the running gld101 has no SaveRelay (no 'saverelay: armed' in $gldLog) - skipped"; return $false }
    $token = "s" + (Get-Date -Format "yyyyMMddHHmmss")
    Remove-Item -Force -LiteralPath $done -ErrorAction SilentlyContinue
    Set-Content -LiteralPath $req -Value $token -Encoding ASCII
    Write-Host "save: save-all requested (token $token), waiting up to $SaveWait s ..."
    $t0 = Get-Date
    while (((Get-Date) - $t0).TotalSeconds -lt $SaveWait) {
        if ((Test-Path -LiteralPath $done) -and ((Get-Content -LiteralPath $done -Raw) -match "token=$token ")) {
            $line = (Get-Content -LiteralPath $done -TotalCount 1); Write-Host "save: $line"
            return ($line -match "result=OK")
        }
        Start-Sleep -Milliseconds 500
    }
    Write-Host "save: WARNING no result after $SaveWait s (see $gldLog, 'saverelay:')"; return $false
}
# [2026-10-28 persistence] Characters still in the world when the Frontend goes down linger 40 s and are then saved by the game's
# LOGOUT save (position, PSO "logged out" flag, login_character_state 1 -> 3). A save-all taken while they still count as logged in
# stores them as online: the position of that moment is NOT written (kro.fvR keeps the last logout position, fvT=false) and the
# next login after the restart puts the character at its bindstone (kro.fvQ) - proven on instance web1 (2026-10-28 04:09). So the
# stop waits (up to -LogoutWait s) until login_character_state has no State=1 row, then runs the save-all as before.
function WaitLogouts() {
    $tsv = "$state\dbgate\sql\login_character_state.tsv"
    if (-not (Procs "gl300") -or -not (Test-Path -LiteralPath $tsv)) { return }
    $t0 = Get-Date; $first = $true
    while (((Get-Date) - $t0).TotalSeconds -lt $LogoutWait) {
        $online = @(Get-Content -LiteralPath $tsv | Where-Object { $_ -notmatch '^#' -and ($_ -split "`t").Count -ge 4 -and ($_ -split "`t")[3] -eq '1' })
        if ($online.Count -eq 0) { if (-not $first) { Write-Host ("stop: all characters logged out after {0:N0} s" -f ((Get-Date) - $t0).TotalSeconds) }; return }
        if ($first) { Write-Host "stop: $($online.Count) character(s) still in the world - waiting up to $LogoutWait s for their logout saves ..."; $first = $false }
        Start-Sleep -Seconds 2
    }
    Write-Host "stop: WARNING characters still logged in after $LogoutWait s - the save-all stores them as online (they respawn at their bindstone)"
}
# [2026-10-28] Frontend first and gracefully: the stop file makes it close every client connection (the gld gets the disconnects
# and starts the game's logout for each character), then it exits; a Frontend without -Ddfhost.stopFile support (older classes)
# or one that does not exit within 15 s is killed as before.
function StopFrontend() {
    $p = @(Procs "frontend"); if ($p.Count -eq 0) { return }
    if ($p[0].CommandLine -match "-Ddfhost\.stopFile=") {
        Set-Content -LiteralPath "$run\frontend.stop" -Value "stop" -Encoding ASCII
        $t0 = Get-Date
        while (((Get-Date) - $t0).TotalSeconds -lt 15 -and @(Procs "frontend").Count) { Start-Sleep -Milliseconds 500 }
        if (-not @(Procs "frontend").Count) { Write-Host ("stopped frontend gracefully in {0:N1} s (clients disconnected -> logout)" -f ((Get-Date) - $t0).TotalSeconds); return }
        Write-Host "stop: the Frontend did not exit within 15 s - killing it"
    }
    StopHost "frontend"
}
function StopHost($name) {
    foreach ($p in @(Procs $name)) { Stop-Process -Id $p.ProcessId -Force; Write-Host ("stopped {0,-8} pid {1}" -f $name, $p.ProcessId) }
}
function Status() {
    $ps = @(Procs $null)
    Write-Host "instance $Instance (root $S, port base $PortBase)"
    if ($ps.Count -eq 0) { Write-Host "no private dfhost JVM of this instance running"; return }
    foreach ($p in $ps) {
        $n = if ($p.CommandLine -match "-Ddfhost\.df64host=(\S+)") { $Matches[1] } else { "?" }
        $l = @(Get-NetTCPConnection -State Listen -OwningProcess $p.ProcessId -ErrorAction SilentlyContinue |
               ForEach-Object { "$($_.LocalAddress):$($_.LocalPort)" }) -join " "
        $u = @(Get-NetUDPEndpoint -OwningProcess $p.ProcessId -ErrorAction SilentlyContinue | ForEach-Object { "udp $($_.LocalAddress):$($_.LocalPort)" }) -join " "
        Write-Host ("{0,-8} pid {1,-6} since {2}  listen: {3} {4}" -f $n, $p.ProcessId, $p.CreationDate.ToString("MM-dd HH:mm:ss"), $l, $u)
        # [audit3 W2-E L4-10] the clock / combat modes each JVM really runs with (from its command line)
        $m = @()
        foreach ($k in @("movementClock.normalizeReceiverStep", "gankTimers.clientClock", "gankTimers.releaseSeconds", "gank.releaseSeconds", "disc.rayFan", "autoCreateAccounts", "collisionOverlay", "navmeshOverlay", "handshake.noPingInAuth")) {
            if ($p.CommandLine -match ("-Ddfhost\." + [regex]::Escape($k) + "=(\S+)")) { $m += "$k=$($Matches[1])" }
        }
        if ($m.Count) { Write-Host ("         " + ($m -join "  ")) }
    }
    if (Test-Path -LiteralPath "$state\frontend_status.properties") {
        $st = @(Get-Content -LiteralPath "$state\frontend_status.properties" | Where-Object { $_ -match "^(online|up|movementClock|gankTimers)" })
        if ($st.Count) { Write-Host ("status file: " + ($st -join "  ")) }
    }
}

switch ($Action) {
    "status" { Status }
    "save"   { if (-not (SaveAll)) { exit 1 } }
    "start"  {
        if (-not (Test-Path "$cls\dfhost\Main.class")) { throw "no dfhost classes in $cls" }
        $order = @("dbgate", "stats102", "gl300", "gld101") + $(if (-not $NoAI) { @("ai400") } else { @() }) + $(if ($NoWeb) { @() } else { @("webgate", "clanweb") }) + @("frontend")
        RotateLogs $order
        foreach ($n in $order) { StartHost $n; Start-Sleep -Seconds 4 }
        Status
    }
    "stop"   {
        $wasOnline = 0
        if (Test-Path -LiteralPath "$state\frontend_status.properties") { $ol = Select-String -LiteralPath "$state\frontend_status.properties" -Pattern "^online=(\d+)" | Select-Object -First 1; if ($ol) { $wasOnline = [int]$ol.Matches[0].Groups[1].Value } }
        StopFrontend; Start-Sleep -Seconds 1
        if (-not $NoSave -and $wasOnline -gt 0) { WaitLogouts }   # nobody online: nothing lingers (stale State=1 rows of a crash are not waited for)
        if (-not $NoSave) { if (-not (SaveAll)) { Write-Host "stop: continuing WITHOUT a confirmed save (changes since the last periodic save may be lost)" } }
        foreach ($hn in @("clanweb", "webgate", "ai400", "gld101", "gl300", "stats102", "dbgate")) { StopHost $hn }
    }
}
