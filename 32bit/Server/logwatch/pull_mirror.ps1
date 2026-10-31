# Pulls the watcher's reports from the second PC into 32bit\Client\Game\data\logwatch\ (read by Claude sessions).
# Run on demand, or register as a Task Scheduler job on THIS PC every 5 minutes:
#   schtasks /create /tn DFI-LogwatchPull /sc minute /mo 5 /tr "powershell -NoProfile -WindowStyle Hidden -File <workspace>\32bit\Server\logwatch\pull_mirror.ps1"
# Copies inbox\*.md, events.jsonl, watcher.log, heartbeat.txt. Never copies state.json or the webhook file.
param([string]$Remote = '', [string]$Dest = '')   # Remote default: DFI_LOGWATCH_REMOTE (user@host of the second PC)
$ErrorActionPreference = 'Continue'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if (-not $Remote) { $Remote = Get-DfiRequiredSetting 'DFI_LOGWATCH_REMOTE' }
if (-not $Dest) { $Dest = Join-Path $DfiGame32 'data\logwatch' }
New-Item -ItemType Directory -Force "$Dest\inbox" | Out-Null
$rb = 'logwatch/data'
& scp -q -o BatchMode=yes -o ConnectTimeout=10 "${Remote}:$rb/inbox/*.md" "$Dest\inbox\" 2>$null
foreach ($f in 'events.jsonl', 'watcher.log', 'heartbeat.txt') {
    & scp -q -o BatchMode=yes -o ConnectTimeout=10 "${Remote}:$rb/$f" "$Dest\$f" 2>$null
}
$hb = Join-Path $Dest 'heartbeat.txt'
if (Test-Path $hb) {
    $age = [int]([DateTimeOffset]::UtcNow.ToUnixTimeSeconds() - [int64](Get-Content $hb -TotalCount 1))
    "mirrored to $Dest ; watcher heartbeat $age s ago"
} else { "no heartbeat file copied - is the second PC reachable?" }
