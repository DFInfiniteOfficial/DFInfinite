# run.ps1 <prefix> [tiles]: optionally rebuild tiles in the cliff sandbox, then render shots.txt as <prefix>_<tag>.png
# into Screenshots\cliff\round2. Unity runs batch-mode in a hidden window (never a visible / focus-stealing one).
param([string]$prefix, [string]$tiles = "")
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$U = Get-DfiUnityEditor; if (-not $U) { throw "Unity editor not found: set DFI_UNITY_EDITOR in $DfiRoot\dfi.local.env" }; $P = "$DfiUnity\Project_cliff"
$L = "$DfiUnity\Logs\cliff"; $D = "$DfiUnity\Tools\cliff"; $O = "$DfiUnity\Screenshots\cliff\round2"
New-Item -ItemType Directory -Force $O | Out-Null
function RunUnity($argList) {
    $p = Start-Process -FilePath $U -ArgumentList $argList -WindowStyle Hidden -PassThru
    $p.WaitForExit(); return $p.ExitCode
}
if ($tiles) { "build exit " + (RunUnity @("-batchmode", "-quit", "-projectPath", $P, "-executeMethod", "DFWorldGen.Batch", "-dfTiles", $tiles, "-dfWorldMode", "-logFile", "$L\${prefix}_build.log")) }
$list = "$D\shots_$prefix.txt"
Get-Content "$D\shots.txt" | ForEach-Object { if ($_ -match '^\s*#' -or $_.Trim() -eq "") { $_ } else { $f = $_ -split '\s+'; $f[1] = "${prefix}_" + $f[1]; $f -join ' ' } } | Set-Content $list
"shots exit " + (RunUnity @("-batchmode", "-quit", "-projectPath", $P, "-executeMethod", "DFWorldSpot.Run", "-dfShotList", $list, "-logFile", "$L\${prefix}_shots.log"))
Get-Content $list | Where-Object { $_ -notmatch '^\s*#' -and $_.Trim() -ne "" } | ForEach-Object {
    $t = ($_ -split '\s+')[1]; $src = "$DfiUnityWorld\Screenshots\$t.png"
    if (Test-Path $src) { Copy-Item $src $O -Force } else { "missing $t" }
}
Select-String -Path "$L\${prefix}_*.log" -Pattern "error CS|Shader error" | Select-Object -First 10 | ForEach-Object { $_.Line }
