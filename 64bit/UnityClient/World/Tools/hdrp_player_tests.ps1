# HDRP polish: world test (+ extra pose shots) and stream perf driver on a built HDRP player, hidden (-batchmode, no window),
# private mapping only. hdrp_player_tests.ps1 -Build <folder name> [-Perf] [-World] [-Extra "-dfMirrorQuality ultra"] [-Tag x]
param([string]$Build, [switch]$Perf, [switch]$World, [string]$Extra = "", [string]$Tag = "")
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$exe = "$DfiUnity\Builds\$Build\DFMirror.exe"
if (-not (Test-Path $exe)) { Write-Output "no $exe"; exit 2 }
$logs = "$DfiUnity\Logs\hdrp"
$map = "Local\DF64UnityMirror_v1_hdrptest"
function RunP($args2, $log, $minutes) {
    $p = Start-Process -FilePath $exe -ArgumentList $args2 -WindowStyle Hidden -PassThru
    try { $p.PriorityClass = "Normal" } catch {}
    if (-not $p.WaitForExit($minutes * 60000)) { Write-Output "TIMEOUT - killing $($p.Id)"; Stop-Process -Id $p.Id -Force }
    Write-Output "exit $($p.ExitCode)"
}
if ($World) {
    $out = "$logs\worldtest_$Build$Tag"
    New-Item -ItemType Directory -Force $out | Out-Null
    RunP "-batchmode -dfMirrorWorldTest `"$out`" -dfMirrorName $map -dfMirrorWorldExtra $Extra -logFile `"$out\player.log`"" "$out\player.log" 25
    Get-Content "$out\world_test_summary.txt" -ErrorAction SilentlyContinue | ForEach-Object { $l = $_; if ($l -match '-> (\w+)') { "$($l.Split(':')[0]) -> $($Matches[1])" } else { $l } }
}
if ($Perf) {
    $out = "$logs\perf_$Build$Tag"
    New-Item -ItemType Directory -Force $out | Out-Null
    RunP "-batchmode -dfMirrorStreamTest `"$out`" -dfMirrorName $map -dfMirrorPerfLabel $Build$Tag $Extra -logFile `"$out\player.log`"" "$out\player.log" 20
    Get-Content "$out\stream_$Build$Tag.txt" -ErrorAction SilentlyContinue | Select-String '^SEG|^TOTAL|final pose' | ForEach-Object { $_.Line.Substring(0, [Math]::Min(330, $_.Line.Length)) }
}
