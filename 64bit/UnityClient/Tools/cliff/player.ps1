# player.ps1 <tag> [tiles to rebuild] : cliff sandbox -> few-tile DFMirror player in a NEW folder, then its w01 worldtest.
# All Unity / player runs hidden. Never touches LATEST_BUILD.txt.
param([string]$tag, [string]$rebuild = "", [string]$worldTiles = "U19,T19,V19,U18,U20")
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$U = Get-DfiUnityEditor; if (-not $U) { throw "Unity editor not found: set DFI_UNITY_EDITOR in $DfiRoot\dfi.local.env" }; $P = "$DfiUnity\Project_cliff"
$L = "$DfiUnity\Logs\cliff"; $O = "$DfiUnity\Screenshots\cliff\round3"
New-Item -ItemType Directory -Force $O | Out-Null
function Run($exe, $argList) { $p = Start-Process -FilePath $exe -ArgumentList $argList -WindowStyle Hidden -PassThru; $p.WaitForExit(); return $p.ExitCode }
if ($rebuild) { "tiles exit " + (Run $U @("-batchmode", "-quit", "-projectPath", $P, "-executeMethod", "DFWorldGen.Batch", "-dfTiles", $rebuild, "-dfWorldMode", "-logFile", "$L\${tag}_tiles.log")) }
$dir = "$DfiUnity\Builds\Build_" + (Get-Date -Format "yyyyMMdd_HHmm") + "_clifftest_$tag"
"setup exit " + (Run $U @("-batchmode", "-quit", "-projectPath", $P, "-executeMethod", "DFMirrorWorld.Setup", "-dfMirrorWorldTiles", $worldTiles, "-dfMirrorNoDungeons", "-logFile", "$L\${tag}_setup.log"))
"build exit " + (Run $U @("-batchmode", "-quit", "-projectPath", $P, "-executeMethod", "DFMirrorWorld.Build", "-dfMirrorSkipSetup", "-dfMirrorWorldTiles", $worldTiles, "-dfMirrorNoDungeons", "-dfStrictVariants", "-dfMirrorBuildExe", "$dir\DFMirror.exe", "-logFile", "$L\${tag}_player_build.log"))
$out = "$L\${tag}_worldtest"; New-Item -ItemType Directory -Force $out | Out-Null
"player exit " + (Run "$dir\DFMirror.exe" @("-batchmode", "-dfMirrorWorldTest", $out, "-dfMirrorName", "Local\DF64UnityMirror_v1_clifftest", "-dfMirrorWorldShots", "w01_u19_village", "-logFile", "$L\${tag}_player.log"))
Get-ChildItem $out -Filter *.png | ForEach-Object { Copy-Item $_.FullName "$O\${tag}_$($_.Name)" -Force; $_.Name }
"build dir $dir"
