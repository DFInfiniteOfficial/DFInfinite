# Run one or more batch Unity jobs on the GAME project under the shared lock (see README "Game project").
#   powershell -File unity_game.ps1 -What "fix N23" -Jobs "DFWorldGen.FixMaterialAlpha; DFWorldGen.Batch -dfTiles N23 -dfWorldMode"  (jobs separated by ;) - pass Windows paths in single quotes from bash
# Each job = "<executeMethod> [args...]"; logs go to World\Logs\game_<n>_<method>.log. Waits while the lock is taken.
param([string]$What = "job", [string]$Jobs, [string]$Project = "", [switch]$NoQuit, [switch]$HaveLock)
# -HaveLock: the caller already holds unity.lock for a longer edit-and-rebuild step (world_lock.ps1); take / release nothing.
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if (-not $Project) { $Project = "$DfiUnity\Project" }   # default: the GAME project
$unity = Get-DfiUnityEditor; if (-not $unity) { throw "Unity editor not found: set DFI_UNITY_EDITOR in $DfiRoot\dfi.local.env" }
$lock = "$DfiUnity\unity.lock"
New-Item -ItemType Directory -Force "$DfiUnityWorld\Logs" | Out-Null
function UnityOnProject { @(Get-CimInstance Win32_Process -Filter "Name='Unity.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine -match ('-projectPath\s+"?' + [regex]::Escape($Project) + '"?(\s|$)') }).Count -gt 0 }
while (-not $HaveLock) {
    if (-not (UnityOnProject)) {
        try { $fs = [System.IO.File]::Open($lock, 'CreateNew', 'Write'); $b = [Text.Encoding]::UTF8.GetBytes("WORLD $What $(Get-Date -Format 'yyyy-MM-dd HH:mm') pid=$PID"); $fs.Write($b, 0, $b.Length); $fs.Close(); break } catch {}
    }
    # A WORLD lock (ours) whose writer process is gone (run stopped mid-way) is stale: clear it. Never touch other locks.
    $held = Get-Content $lock -ErrorAction SilentlyContinue
    if ($held -match '^WORLD .* pid=(\d+)$' -and -not (Get-Process -Id $Matches[1] -ErrorAction SilentlyContinue) -and -not (UnityOnProject)) {
        Remove-Item $lock -Force; Write-Output "$(Get-Date -Format HH:mm:ss) cleared stale world lock: $held"; continue
    }
    Write-Output "$(Get-Date -Format HH:mm:ss) waiting for the lock / another Unity on the project ($held)"; Start-Sleep 30
}
try {
    $n = 0
    foreach ($j in ($Jobs -split ";" | ForEach-Object { $_.Trim() } | Where-Object { $_ })) {
        $n++; $parts = $j -split ' '; $m = $parts[0]; $extra = @($parts | Select-Object -Skip 1)
        $log = "$DfiUnityWorld\Logs\game_${n}_$($m -replace '[^A-Za-z0-9]', '_').log"
        $argv = @('-batchmode') + $(if ($NoQuit) { @() } else { @('-quit') }) + @('-projectPath', $Project, '-executeMethod', $m) + $extra + @('-logFile', $log)
        $t0 = Get-Date
        $p = Start-Process -FilePath $unity -WindowStyle Hidden -PassThru -ArgumentList $argv; $p.WaitForExit()   # not -Wait: it also waits for Unity's leftover helper processes
        Write-Output "$(Get-Date -Format HH:mm:ss) $j -> exit $($p.ExitCode) in $([int]((Get-Date) - $t0).TotalSeconds)s ($log)"
        if ($p.ExitCode -ne 0) { Write-Output "STOPPED: job failed"; break }
    }
} finally { if (-not $HaveLock) { Remove-Item $lock -Force -ErrorAction SilentlyContinue } }
