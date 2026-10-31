# Builds the whole world in Unity with N parallel project copies (hidden, low priority). Main = the GAME project
# (64bit\UnityClient\Project); Unity never runs on it here except the final World step, and every step
# that reads or writes it holds 64bit\UnityClient\unity.lock (shared with the game chat).
#   1 copy     main project -> World\Project_w1..wN (real copies)
#   2 prepare  each copy creates its share of the shared assets (Darkfall models / materials, tinted Gaia variants)
#   3 gather   new shared assets from every copy -> main, then main -> every copy (one asset, one GUID everywhere)
#   3b fat     each copy makes its share of the fat-trunk tree variants (needs every tinted variant), then gather again
#   4 tiles    each copy builds every N-th tile (terrain + scene)
#   5 merge    tile folders + scenes from the copies -> main
#   6 world    World.unity streaming scene + build settings in main
#   powershell -File world_build.ps1 [-Workers 6] [-From copy|prepare|gather|fat|tiles|merge|world]
param([int]$Workers = 6, [string]$From = "copy", [switch]$HaveLock)   # -HaveLock: caller holds unity.lock (world_lock.ps1)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$unity = Get-DfiUnityEditor; if (-not $unity) { throw "Unity editor not found: set DFI_UNITY_EDITOR in $DfiRoot\dfi.local.env" }
$main = "$DfiUnity\Project"
$lock = "$DfiUnity\unity.lock"
$copies = @(1..$Workers | ForEach-Object { "$DfiUnityWorld\Project_w$_" })   # workers only; main never builds tiles
$steps = "copy", "prepare", "gather", "fat", "tiles", "merge", "world"
$start = [array]::IndexOf($steps, $From)
New-Item -ItemType Directory -Force "$DfiUnityWorld\Logs" | Out-Null
function Log($m) { "$(Get-Date -Format HH:mm:ss) $m" | Tee-Object -FilePath "$DfiUnityWorld\Logs\world_build.txt" -Append }

function UnityOnMain { @(Get-CimInstance Win32_Process -Filter "Name='Unity.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine -match ('-projectPath\s+"?' + [regex]::Escape($main) + '"?(\s|$)') }).Count -gt 0 }
function TakeLock($what) {
    if ($HaveLock) { Log "lock already held by the caller: $what"; return }
    while ($true) {
        if (-not (UnityOnMain)) {
            try { $fs = [System.IO.File]::Open($lock, 'CreateNew', 'Write'); $b = [Text.Encoding]::UTF8.GetBytes("WORLD $what $(Get-Date -Format 'yyyy-MM-dd HH:mm')"); $fs.Write($b, 0, $b.Length); $fs.Close(); Log "lock taken: $what"; return } catch {}
        }
        Log "waiting for unity.lock"; Start-Sleep 30
    }
}
function DropLock { if ($HaveLock) { return }; Remove-Item $lock -Force -ErrorAction SilentlyContinue; Log "lock released" }

function RunAll($method, $tag) {
    $procs = @()
    for ($k = 0; $k -lt $Workers; $k++) {
        Remove-Item "$($copies[$k])\Temp\UnityLockfile" -ErrorAction SilentlyContinue
        $p = Start-Process -FilePath $unity -WindowStyle Hidden -PassThru -ArgumentList @('-batchmode', '-quit', '-projectPath', $copies[$k],
            '-executeMethod', $method, '-dfWorldWorker', "$k", '-dfWorldWorkers', "$Workers", '-logFile', "$DfiUnityWorld\Logs\world_${tag}_$k.log")
        try { $p.PriorityClass = "BelowNormal" } catch {}
        $procs += $p
    }
    $procs | Wait-Process
}

function SyncNew($from, $to) {
    foreach ($d in "Assets\DFWorld\DF", "Assets\DFWorld\Shared") {
        robocopy "$from\$d" "$to\$d" /E /XC /XN /XO /MT:8 /NFL /NDL /NP /NJH /NJS | Out-Null
    }
}

if ($start -le 0) {
    TakeLock "copy game project -> workers"
    Log "copy"
    try { foreach ($c in $copies) { robocopy $main $c /MIR /MT:16 /NFL /NDL /NP /NJH /NJS /XD "$main\Temp" "$main\Logs" "$main\UserSettings" | Out-Null } } finally { DropLock }
}
if ($start -le 1) { Log "prepare ($Workers workers)"; RunAll "DFWorldGen.PrepareShared" "prepare" }
function Gather {
    Log "gather"
    $hub = $copies[0]   # gather among the workers; main is only written in the merge step
    foreach ($c in $copies | Select-Object -Skip 1) { SyncNew $c $hub }
    foreach ($c in $copies | Select-Object -Skip 1) { SyncNew $hub $c }
}
if ($start -le 2) { Gather }
if ($start -le 3) { Log "fat trunks ($Workers workers)"; RunAll "DFWorldGen.PrepareFat" "fat"; Gather }
if ($start -le 4) { Log "tiles ($Workers workers)"; RunAll "DFWorldGen.BatchWorld" "tiles" }
if ($start -le 5) {
    TakeLock "merge worker tiles + World.unity into the game project"
    Log "merge"
    foreach ($c in $copies) {
        foreach ($s in Get-ChildItem "$c\Assets\DFWorld\Scenes" -Filter *.unity) {
            $t = $s.BaseName
            if (-not (Test-Path "$DfiUnityWorld\Export\$t\meta.json")) { continue }
            $m = "$main\Assets\DFWorld\Scenes\$($s.Name)"
            if ((Test-Path $m) -and ((Get-Item $m).LastWriteTimeUtc -ge $s.LastWriteTimeUtc)) { continue }
            Copy-Item $s.FullName, "$($s.FullName).meta" "$main\Assets\DFWorld\Scenes\" -Force
            robocopy "$c\Assets\DFWorld\$t" "$main\Assets\DFWorld\$t" /E /NFL /NDL /NP /NJH /NJS | Out-Null
            Copy-Item "$c\Assets\DFWorld\$t.meta" "$main\Assets\DFWorld\" -Force -ErrorAction SilentlyContinue
        }
        SyncNew $c $main   # any shared asset a tile build had to create (should be none)
    }
    Log (python -I "$DfiUnityWorld\Tools\fix_texture_guids.py" $Workers)   # worker-imported textures -> main GUIDs
}
if ($start -le 6) {
    if ($start -eq 6) { TakeLock "World.unity" }
    Log "world scene"
    try { $p = Start-Process -FilePath $unity -WindowStyle Hidden -PassThru -ArgumentList @('-batchmode', '-quit', '-projectPath', $main,
        '-executeMethod', 'DFWorldScene.Build', '-logFile', "$DfiUnityWorld\Logs\world_scene.log"); $p.WaitForExit() } finally { DropLock }
}
$built = (Get-ChildItem "$main\Assets\DFWorld\Scenes" -Filter *.unity).Count
Log "done: $built scenes in main project"
