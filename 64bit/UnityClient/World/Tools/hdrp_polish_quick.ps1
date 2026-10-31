# Quick editor shot check for the HDRP polish (Project_hdrp, caller holds unity_hdrp.lock): world test in editor play mode on
# the PRIVATE mapping, selected shots only. hdrp_polish_quick.ps1 -Tag q1 [-Shots a,b,c] [-Extra "-dfMirrorQuality ultra"]
param([string]$Tag, [string]$Shots = "w04_coast_a14_west,w08_s18_river,w09_lake_s19,x01_u19_cliff_wall,x02_u19_cliff_close,x05_ocean_e02,x08_forest_s18,x07_jungle_z06,x10_night_u19,x09_night_s18,x11_cave_n23", [string]$Extra = "")
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$out = "$DfiUnity\Screenshots\hdrp_polish\$Tag"
& "$DfiUnity\Project_hdrp\HdrpPilotTools\hdrp_unity_held.ps1" -Log "polish_$Tag" -NoQuit -TimeoutMin 40 -UArgs "-executeMethod DFMirrorWorld.Test -dfMirrorSkipSetup x -dfMirrorWorldTest $out -dfMirrorName Local\DF64UnityMirror_v1_hdrptest -dfMirrorWorldExtra -dfMirrorWorldShots $Shots $Extra"
Select-String -Path "$DfiUnity\Logs\hdrp\polish_$Tag.log" -Pattern 'WORLDTEST .* -> |DFPolish|polish preset|error CS|Shader error' | ForEach-Object { $l = $_.Line; $l.Substring(0, [Math]::Min(260, $l.Length)) } | Select-Object -First 40
