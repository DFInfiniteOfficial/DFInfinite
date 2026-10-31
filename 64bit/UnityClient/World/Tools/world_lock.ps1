# Hold 64bit\UnityClient\unity.lock for a whole edit-and-rebuild step (coordination rule 2026-10-27):
#   powershell -File world_lock.ps1 -Take "terrain patches"   waits while the lock exists or a Unity has the project open
#   powershell -File world_lock.ps1 -Drop                     removes it, only if it is ours (starts with "WORLD")
# Unity runs inside the step use unity_game.ps1 -HaveLock / world_build.ps1 -HaveLock.
param([string]$Take, [switch]$Drop)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$lock = "$DfiUnity\unity.lock"; $proj = "$DfiUnity\Project"
function UnityOnProject { @(Get-CimInstance Win32_Process -Filter "Name='Unity.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine -match ('-projectPath\s+"?' + [regex]::Escape($proj) + '"?(\s|$)') }).Count -gt 0 }
if ($Take) {
    while ($true) {
        if (-not (UnityOnProject)) {
            try { $fs = [System.IO.File]::Open($lock, 'CreateNew', 'Write'); $b = [Text.Encoding]::UTF8.GetBytes("WORLD $Take $(Get-Date -Format 'yyyy-MM-dd HH:mm') (edit+rebuild step)"); $fs.Write($b, 0, $b.Length); $fs.Close(); Write-Output "lock taken: $Take"; exit 0 } catch {}
        }
        Write-Output "$(Get-Date -Format HH:mm:ss) waiting: $(Get-Content $lock -ErrorAction SilentlyContinue)"; Start-Sleep 30
    }
}
if ($Drop) {
    $held = Get-Content $lock -ErrorAction SilentlyContinue
    if ($held -match '^WORLD ') { Remove-Item $lock -Force; Write-Output "lock released ($held)" } else { Write-Output "not ours, left alone: $held" }
}
