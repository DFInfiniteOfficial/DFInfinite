# HDRP polish (2026-10-28): rebuild every tile of Project_hdrp with N real project copies World\Project_h1..hN
# (hidden, -batchmode, BelowNormal). Like world_build.ps1 but for Project_hdrp; the caller holds unity_hdrp.lock (never
# created / deleted here). Main Project / unity.lock untouched.
#   1 copy     Project_hdrp -> Project_h1..hN (robocopy /MIR, no Temp / Logs / UserSettings)
#   2 prepare  each copy creates its share of the shared assets (new tint variants), then gather (one GUID everywhere)
#   3 tiles    each copy builds every N-th tile
#   4 merge    tile folders + scenes + new shared assets -> Project_hdrp
#   powershell -File hdrp_world_build.ps1 [-Workers 6] [-From copy|prepare|tiles|merge]
param([int]$Workers = 6, [string]$From = "copy")
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$unity = Get-DfiUnityEditor; if (-not $unity) { throw "Unity editor not found: set DFI_UNITY_EDITOR in $DfiRoot\dfi.local.env" }
$main = "$DfiUnity\Project_hdrp"
if (-not (Test-Path "$DfiUnity\unity_hdrp.lock")) { Write-Output "unity_hdrp.lock not held - refusing"; exit 2 }
$copies = @(1..$Workers | ForEach-Object { "$DfiUnityWorld\Project_h$_" })
$steps = "copy", "prepare", "tiles", "merge"
$start = [array]::IndexOf($steps, $From)
New-Item -ItemType Directory -Force "$DfiUnityWorld\Logs\hdrp" | Out-Null
function Log($m) { "$(Get-Date -Format HH:mm:ss) $m" | Tee-Object -FilePath "$DfiUnityWorld\Logs\hdrp\hdrp_world_build.txt" -Append }
function RunAll($method, $tag) {
    $procs = @()
    for ($k = 0; $k -lt $Workers; $k++) {
        Remove-Item "$($copies[$k])\Temp\UnityLockfile" -ErrorAction SilentlyContinue
        $p = Start-Process -FilePath $unity -WindowStyle Hidden -PassThru -ArgumentList @('-batchmode', '-quit', '-projectPath', $copies[$k],
            '-executeMethod', $method, '-dfWorldWorker', "$k", '-dfWorldWorkers', "$Workers", '-logFile', "$DfiUnityWorld\Logs\hdrp\h_${tag}_$k.log")
        try { $p.PriorityClass = "BelowNormal" } catch {}
        $procs += $p
    }
    Log ("started pids " + (($procs | ForEach-Object { $_.Id }) -join ","))
    $procs | Wait-Process
}
function SyncNew($from, $to) {
    foreach ($d in "Assets\DFWorld\DF", "Assets\DFWorld\Shared") {
        robocopy "$from\$d" "$to\$d" /E /XC /XN /XO /MT:8 /NFL /NDL /NP /NJH /NJS | Out-Null
    }
}
if ($start -le 0) {
    Log "copy Project_hdrp -> $Workers workers"
    $jobs = foreach ($c in $copies) { Start-Job -ScriptBlock { param($s, $d) robocopy $s $d /MIR /MT:8 /NFL /NDL /NP /NJH /NJS /XD "$s\Temp" "$s\Logs" "$s\UserSettings" | Out-Null } -ArgumentList $main, $c }
    $jobs | Wait-Job | Remove-Job
    Log "copy done"
}
if ($start -le 1) {
    Log "prepare ($Workers workers)"; RunAll "DFWorldGen.PrepareShared" "prepare"
    Log "gather"; $hub = $copies[0]
    foreach ($c in $copies | Select-Object -Skip 1) { SyncNew $c $hub }
    foreach ($c in $copies | Select-Object -Skip 1) { SyncNew $hub $c }
}
if ($start -le 2) { Log "tiles ($Workers workers)"; RunAll "DFWorldGen.BatchWorld" "tiles" }
if ($start -le 3) {
    Log "merge -> Project_hdrp"
    $n = 0
    foreach ($c in $copies) {
        foreach ($s in Get-ChildItem "$c\Assets\DFWorld\Scenes" -Filter *.unity) {
            $t = $s.BaseName
            if (-not (Test-Path "$DfiUnityWorld\Export\$t\meta.json")) { continue }
            $m = "$main\Assets\DFWorld\Scenes\$($s.Name)"
            if ((Test-Path $m) -and ((Get-Item $m).LastWriteTimeUtc -ge $s.LastWriteTimeUtc)) { continue }
            Copy-Item $s.FullName, "$($s.FullName).meta" "$main\Assets\DFWorld\Scenes\" -Force
            robocopy "$c\Assets\DFWorld\$t" "$main\Assets\DFWorld\$t" /E /NFL /NDL /NP /NJH /NJS | Out-Null
            Copy-Item "$c\Assets\DFWorld\$t.meta" "$main\Assets\DFWorld\" -Force -ErrorAction SilentlyContinue
            $n++
        }
        SyncNew $c $main
    }
    Log "merged $n tile scenes"
}
Log "done"
