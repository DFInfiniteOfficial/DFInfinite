# Headless world test of a built player under unity.lock (GAME ...): DFMirror.exe -batchmode -dfMirrorWorldTest <dir> -dfMirrorName <private>
param([string]$Build, [string]$Out, [string]$Name = "Local\DF64UnityMirror_v1_r2test", [int]$TimeoutMin = 30)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$lock = "$DfiUnity\unity.lock"
try { $fs = [System.IO.File]::Open($lock, 'CreateNew', 'Write'); $b = [Text.Encoding]::UTF8.GetBytes("GAME audit3 r2 player world test $(Get-Date -Format 'yyyy-MM-dd HH:mm') pid=$PID"); $fs.Write($b, 0, $b.Length); $fs.Close() }
catch { Write-Output "LOCKED: $(Get-Content $lock -ErrorAction SilentlyContinue)"; exit 4 }
try {
    New-Item -ItemType Directory -Force $Out | Out-Null
    $t0 = Get-Date
    $p = Start-Process -FilePath "$Build\DFMirror.exe" -WindowStyle Hidden -PassThru -ArgumentList @('-batchmode', '-dfMirrorWorldTest', $Out, '-dfMirrorName', $Name, '-logFile', "$Out\player.log")
    if (-not $p.WaitForExit($TimeoutMin * 60000)) { Write-Output "TIMEOUT - stopping test player pid $($p.Id)"; Stop-Process -Id $p.Id -Force }
    Write-Output "player exit $($p.ExitCode) in $([int]((Get-Date) - $t0).TotalSeconds)s"
} finally { Remove-Item $lock -Force -ErrorAction SilentlyContinue }
