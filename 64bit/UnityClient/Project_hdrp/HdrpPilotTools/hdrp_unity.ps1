# Runs one batch-mode Unity on Project_hdrp under unity_hdrp.lock.  hdrp_unity.ps1 -What "urp shots" -Log name -Args "-executeMethod X"
param([string]$What, [string]$Log, [string]$UArgs, [switch]$NoQuit, [int]$TimeoutMin = 90)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$unity = Get-DfiUnityEditor; if (-not $unity) { throw "Unity editor not found: set DFI_UNITY_EDITOR in $DfiRoot\dfi.local.env" }
$lock = "$DfiUnity\unity_hdrp.lock"
$proj = "$DfiUnity\Project_hdrp"
while ($true) {
    try { $fs = [System.IO.File]::Open($lock, 'CreateNew', 'Write'); $b = [Text.Encoding]::UTF8.GetBytes("WORLD HDRP $What $(Get-Date -Format 'yyyy-MM-dd HH:mm')"); $fs.Write($b, 0, $b.Length); $fs.Close(); break } catch {}
    Write-Output "$(Get-Date -Format HH:mm:ss) waiting: $(Get-Content $lock -ErrorAction SilentlyContinue)"; Start-Sleep 60
}
try {
    New-Item -ItemType Directory -Force "$DfiUnity\Logs\hdrp" | Out-Null
    $logFile = "$DfiUnity\Logs\hdrp\$Log.log"
    $q = if ($NoQuit) { "" } else { "-quit" }
    $argList = "-batchmode $q -projectPath `"$proj`" -logFile `"$logFile`" $UArgs"
    $t = Get-Date
    $p = Start-Process -FilePath $unity -ArgumentList $argList -WindowStyle Hidden -PassThru
    if (-not $p.WaitForExit($TimeoutMin * 60000)) { Write-Output "TIMEOUT - killing Unity $($p.Id)"; Stop-Process -Id $p.Id -Force }
    Write-Output "exit $($p.ExitCode) after $([int]((Get-Date) - $t).TotalSeconds) s"
    Select-String -Path $logFile -Pattern "\[HDRP|error CS|Exception|Shader error|Scripts have compiler errors" | Select-Object -First 80 | ForEach-Object { $_.Line }
} finally { Remove-Item $lock -Force -ErrorAction SilentlyContinue }
