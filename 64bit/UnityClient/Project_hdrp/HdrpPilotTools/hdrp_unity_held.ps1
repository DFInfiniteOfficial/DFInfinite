# Like hdrp_unity.ps1, for a step whose caller ALREADY holds unity_hdrp.lock: never creates, rewrites or deletes it.
#   hdrp_unity_held.ps1 -Log name -UArgs "-executeMethod X" [-NoQuit] [-TimeoutMin 90]
param([string]$Log, [string]$UArgs, [switch]$NoQuit, [int]$TimeoutMin = 90)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$unity = Get-DfiUnityEditor; if (-not $unity) { throw "Unity editor not found: set DFI_UNITY_EDITOR in $DfiRoot\dfi.local.env" }
$lock = "$DfiUnity\unity_hdrp.lock"
$proj = "$DfiUnity\Project_hdrp"
if (-not (Test-Path $lock)) { Write-Output "unity_hdrp.lock is not held - refusing to run (use hdrp_unity.ps1)"; exit 2 }
$busy = @(Get-CimInstance Win32_Process -Filter "Name='Unity.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine -match [regex]::Escape($proj) + '"?(\s|$)' })
if ($busy.Count -gt 0) { Write-Output "a Unity already has Project_hdrp open (pid $($busy[0].ProcessId))"; exit 3 }
New-Item -ItemType Directory -Force "$DfiUnity\Logs\hdrp" | Out-Null
$logFile = "$DfiUnity\Logs\hdrp\$Log.log"
$q = if ($NoQuit) { "" } else { "-quit" }
$argList = "-batchmode $q -projectPath `"$proj`" -logFile `"$logFile`" $UArgs"
$t = Get-Date
$p = Start-Process -FilePath $unity -ArgumentList $argList -WindowStyle Hidden -PassThru
if (-not $p.WaitForExit($TimeoutMin * 60000)) { Write-Output "TIMEOUT - killing Unity $($p.Id)"; Stop-Process -Id $p.Id -Force }
Write-Output "exit $($p.ExitCode) after $([int]((Get-Date) - $t).TotalSeconds) s"
Select-String -Path $logFile -Pattern "\[HDRP|\[DFShader|error CS|Exception|Shader error|Scripts have compiler errors" | Select-Object -First 80 | ForEach-Object { $_.Line.Substring(0, [Math]::Min(400, $_.Line.Length)) }
