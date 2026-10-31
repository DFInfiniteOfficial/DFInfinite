# Game-chat batch Unity job on the shared project under unity.lock ("GAME <what> <time>"), hidden, waits for exit, releases.
#   powershell -File unity_job.ps1 -What "dungeons" -Log C:\...\x.log -Method DFMirrorDungeons.Build [-NoQuit] [-Extra "-a b"]
param([string]$What, [string]$Method, [string]$Log, [string]$Extra = "", [switch]$NoQuit, [int]$TimeoutMin = 90)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$unity = Get-DfiUnityEditor; if (-not $unity) { throw "Unity editor not found: set DFI_UNITY_EDITOR in $DfiRoot\dfi.local.env" }
$project = "$DfiUnity\Project"
$lock = "$DfiUnity\unity.lock"
$busy = @(Get-CimInstance Win32_Process -Filter "Name='Unity.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine.ToLower().Contains($project.ToLower()) })
if ($busy.Count -gt 0) { Write-Output "BUSY: a Unity runs on the project"; exit 3 }
try { $fs = [System.IO.File]::Open($lock, 'CreateNew', 'Write'); $b = [Text.Encoding]::UTF8.GetBytes("GAME $What $(Get-Date -Format 'yyyy-MM-dd HH:mm') pid=$PID"); $fs.Write($b, 0, $b.Length); $fs.Close() }
catch { Write-Output "LOCKED: $(Get-Content $lock -ErrorAction SilentlyContinue)"; exit 4 }
try {
    $argv = @('-batchmode') + $(if ($NoQuit) { @() } else { @('-quit') }) + @('-projectPath', $project, '-executeMethod', $Method, '-logFile', $Log)
    if ($Extra) { $argv += ($Extra -split ' ' | Where-Object { $_ }) }
    $t0 = Get-Date
    $p = Start-Process -FilePath $unity -WindowStyle Hidden -PassThru -ArgumentList $argv
    try { $p.PriorityClass = "BelowNormal" } catch {}
    if (-not $p.WaitForExit($TimeoutMin * 60000)) { Write-Output "TIMEOUT after $TimeoutMin min - killing Unity pid $($p.Id)"; Stop-Process -Id $p.Id -Force }
    Write-Output "$Method -> exit $($p.ExitCode) in $([int]((Get-Date) - $t0).TotalSeconds)s ($Log)"
} finally { Remove-Item $lock -Force -ErrorAction SilentlyContinue }
