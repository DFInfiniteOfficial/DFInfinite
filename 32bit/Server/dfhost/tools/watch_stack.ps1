# Watchdog for the Windows dfhost stack: restart a host that died. The Windows twin of linux/watchdog.sh
# (Source\notes\stats_oom_watchdog.md). NOT started by anything by default; register it with
# tools\autostart\register_autostart.ps1 -WithWatchdog (scheduled task, -Once every 5 minutes, hidden) once you trust it.
#   .\watch_stack.ps1                    check every 60 s, log to data\watch_stack.log
#   .\watch_stack.ps1 -Once              one check, then exit (what the scheduled task runs)
#   .\watch_stack.ps1 -Once -DryRun      report only
#   .\watch_stack.ps1 -State             restarts in the last hour + held hosts
#   .\watch_stack.ps1 -Resume [-Only gl] clear the hold / history of one host or of all
# Rules (stack.ps1's header): dbgate, clanweb, Frontend, ai and webgate restart alone; a dead stats / GL / gld means the whole
# game group (stats -> gl -> gld -> ai -> webgate) must RESTART together (save-all first while GL + gld still run), which
# `stack.ps1 restart -Only <host>` does through $restartGroup. ([stats OOM 2026-10-23] the old sketch ran `start -Only gl`,
# which only starts the dead host and leaves the rest of the group running = the gld-alone / GL-alone failure.)
# A host must be DOWN in two looks 10 s apart. At most 3 restarts per host per hour (kept in data\watch_stack_state.json, so
# it also works with -Once); the next DOWN after that puts the host on HOLD until -Resume ("ALERT" in the log every 30 min).
# Skips (logged at most every 10 min) while data\watch_stack.PAUSE exists or another stack.ps1 start/stop/restart runs.
param(
    [int]    $IntervalSeconds = 60,
    [switch] $Once,
    [switch] $DryRun,
    [switch] $State,
    [switch] $Resume,
    [string] $Only = "",
    [int]    $MaxRestarts = 3,
    [int]    $WindowSeconds = 3600,
    [string] $Root = ""   # game install root (data\); default this workspace's 32bit\Client\Game
)
$ErrorActionPreference = "Continue"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if (-not $Root) { $Root = $DfiGame32 }
$stack = "$DfiDfhost\stack.ps1"
$log   = "$Root\data\watch_stack.log"
$stateFile = "$Root\data\watch_stack_state.json"
$pause = "$Root\data\watch_stack.PAUSE"
$hosts = @("dbgate", "stats", "gl", "gld", "ai", "webgate", "clanweb", "frontend")   # stack.ps1 order
$group = @("stats", "gl", "gld", "ai", "webgate")

function Log($m) { $line = "{0:yyyy-MM-dd HH:mm:ss} watchdog: {1}{2}" -f (Get-Date), $m, $(if ($DryRun) { " [dry-run]" } else { "" }); Add-Content -Path $log -Value $line; Write-Host $line }
function Now() { [DateTimeOffset]::UtcNow.ToUnixTimeSeconds() }
function LoadState() {
    $s = @{ restarts = @{}; held = @{}; alerted = @{}; skips = @{} }
    if (Test-Path $stateFile) {
        try { $j = Get-Content $stateFile -Raw | ConvertFrom-Json
              foreach ($k in $s.Keys.Clone()) { if ($j.$k) { foreach ($p in $j.$k.PSObject.Properties) { $s[$k][$p.Name] = $p.Value } } } } catch { }
    }
    return $s
}
function SaveState($s) { $s | ConvertTo-Json -Depth 4 | Set-Content -Path $stateFile }
function Recent($s, $h) { @($s.restarts[$h] | Where-Object { $_ -ge ((Now) - $WindowSeconds) }) }
function Down() {
    # parse `stack.ps1 status` (in this process: no extra window) rather than duplicating its process matching
    $out = & $stack status 6>&1 2>&1 | ForEach-Object { "$_" }
    @($out | Where-Object { $_ -match '^(\w+)\s+DOWN' } | ForEach-Object { ($_ -split '\s+')[0] })
}
function Busy() {
    $me = $PID
    @(Get-CimInstance Win32_Process -Filter "name='powershell.exe' or name='pwsh.exe'" |
        Where-Object { $_.ProcessId -ne $me -and $_.CommandLine -match 'stack\.ps1' -and $_.CommandLine -match '\b(start|stop|restart)\b' -and $_.CommandLine -notmatch 'watch_stack' })
}

$st = LoadState
if ($State) {
    foreach ($h in $hosts) { "{0,-8} restarts last {1}s: {2}{3}" -f $h, $WindowSeconds, (Recent $st $h).Count, $(if ($st.held[$h]) { "  HELD" } else { "" }) }
    if (Test-Path $pause) { "PAUSED ($pause exists)" }
    return
}
if ($Resume) {
    foreach ($h in $(if ($Only) { @($Only) } else { $hosts })) { $st.restarts.Remove($h); $st.held.Remove($h); $st.alerted.Remove($h) }
    SaveState $st; Log "resume: hold and restart history cleared for $(if ($Only) { $Only } else { 'all hosts' })"; return
}

function Skip($why) {
    $k = ($why -replace '[^a-z]', '_'); if ($k.Length -gt 40) { $k = $k.Substring(0, 40) }
    if (-not $st.skips[$k] -or ((Now) - [long]$st.skips[$k]) -ge 600) { $st.skips[$k] = Now; SaveState $st; Log "skip: $why" }
}

do {
    $st = LoadState
    if (Test-Path $pause) { Skip "paused ($pause exists)" }
    elseif ((Busy).Count -gt 0) { Skip "busy: stack.ps1 start/stop/restart running" }
    else {
        $d1 = Down
        if ($d1.Count -eq 0) { if ($DryRun) { Log "all hosts up" } }
        else {
            Start-Sleep -Seconds 10
            $d2 = Down
            $down = @($d1 | Where-Object { $d2 -contains $_ })
            if ($down.Count -eq 0) { Log "DOWN at first look ($($d1 -join ' ')) but up again 10 s later - nothing to do" }
            $go = @()
            foreach ($h in $down) {
                if ($st.held[$h]) {
                    if (-not $st.alerted[$h] -or ((Now) - [long]$st.alerted[$h]) -ge 1800) { $st.alerted[$h] = Now; Log "ALERT $h is DOWN and HELD (restarted $MaxRestarts times within $WindowSeconds s) - not restarting; fix it, then: watch_stack.ps1 -Resume -Only $h" }
                    continue
                }
                $n = (Recent $st $h).Count
                if ($n -ge $MaxRestarts) {
                    if (-not $DryRun) { $st.held[$h] = Now; $st.alerted[$h] = Now }
                    Log "ALERT $h is DOWN again after $n restarts within $WindowSeconds s - HOLD, no more automatic restarts (watch_stack.ps1 -Resume -Only $h)"
                    continue
                }
                $go += $h
            }
            # one stack.ps1 restart per group: any of stats/gl/gld down -> restart the game group once (via "gl")
            $todo = @(); $gameDone = $false
            foreach ($h in $go) {
                if ($h -in @("stats", "gl", "gld")) { if (-not $gameDone) { $todo += "gl"; $gameDone = $true } }
                elseif ($h -in @("ai", "webgate") -and ($go | Where-Object { $_ -in @("stats", "gl", "gld") })) { }   # comes back with the group
                else { $todo += $h }
            }
            foreach ($t in $todo) {
                $what = if ($t -eq "gl") { "game group ($($group -join ' '))" } else { $t }
                if ($DryRun) { Log "would run: stack.ps1 restart -Only $t  = $what (down: $($go -join ' '))"; continue }
                foreach ($h in $go) { if ($t -ne "gl" -and $h -ne $t) { continue }; if ($t -eq "gl" -and $h -notin $group) { continue }; $st.restarts[$h] = @(Recent $st $h) + @(Now) }
                SaveState $st
                Log "RESTART $what (down: $($go -join ' '))"
                & $stack restart -Only $t 6>&1 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -match '^(started|stopped|save:|stop:)' } | ForEach-Object { Log "    $_" }
            }
            SaveState $st
        }
    }
    if (-not $Once) { Start-Sleep -Seconds $IntervalSeconds }
} while (-not $Once)
