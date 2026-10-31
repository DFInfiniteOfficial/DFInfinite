# One client, one set of Java files (2026-10-31): moves the OLD / second client Java sets out of every classpath and out of the
# build into ONE archive folder (nothing is deleted; the owner keeps them in case something was missed):
#   64bit\Client\rebuild64\_archive_old_java_sets_20261031\<the same path relative to 64bit\Client>
# The one set now is rebuild64\out\java_client (tools\build_client_java.ps1 from Source\override_ui\src).
# A folder that a RUNNING java.exe has on its classpath is NOT moved (the JVM loads classes lazily; moving them would crash
# that client) - it is listed as deferred; run this script again after that client has been closed.
#   pwsh -File 64bit\Client\rebuild64\tools\archive_old_java_sets.ps1 [-WhatIf]
# Restore: move the folder back from the archive to the same relative path (and, for a java= set, point the pointer file's
# java= line at it again - the launcher / test_session scripts now accept only out\java_client, see the README).
param([switch]$WhatIf)
$ErrorActionPreference = 'Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$client = $DfiClient64
$arch = Join-Path $DfiRebuild64 '_archive_old_java_sets_20261031'
$items = @(
    'rebuild64\out\admin_tools1', 'rebuild64\out\admin_tools2', 'rebuild64\out\admin_tools2_ocean', 'rebuild64\out\admin_tools3',
    'rebuild64\out\admin_tools3_ocean', 'rebuild64\out\admin_tools4', 'rebuild64\out\admin_tools4_ocean',
    'rebuild64\out\skillext_jump1', 'rebuild64\out\skillext_jump2', 'rebuild64\out\skillext_jump3', 'rebuild64\out\ocean1',
    'rebuild64\out\auction_ui_check', 'rebuild64\out\java_compat_ui',
    'rebuild64\out\native_unity6\java_mirror_life', 'rebuild64\out\native_unity8\java_mirror_life',
    'rebuild64\out\native_unity10\java_mirror_life', 'rebuild64\out\native_unity_native\java_mirror_life',
    'rebuild64\java_ui_patches', 'rebuild64\tools\java_compat', 'rebuild64\tools\prepare_release_router.py',
    'rebuild64\tools\build_mirror_life.ps1', 'rebuild64\tools\launch_client64_unity.ps1.bak_20261028_before_jump2')
# command lines of the running JVMs (a folder on one of them is in use)
$running = @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" | ForEach-Object { "$($_.CommandLine)".ToLowerInvariant() })
function InUse([string]$full) {
    $f = $full.TrimEnd('\').ToLowerInvariant()
    foreach ($c in $running) { if ($c.Contains($f + ';') -or $c.Contains($f + ' ') -or $c.Contains($f + '\;') -or $c.EndsWith($f)) { return $true } }
    return $false
}
$moved = @(); $deferred = @()
function MoveOne([string]$rel, [string]$src) {
    $to = Join-Path $arch $rel
    if ($WhatIf) { $script:moved += "$rel (would move)"; return }
    New-Item -ItemType Directory -Force -Path (Split-Path $to) | Out-Null
    if (Test-Path -LiteralPath $to) { throw "already archived: $to" }
    Move-Item -LiteralPath $src -Destination $to
    $script:moved += $rel
}
foreach ($rel in $items) {
    $src = Join-Path $client $rel
    if (-not (Test-Path -LiteralPath $src)) { continue }
    $probe = if (Test-Path -LiteralPath (Join-Path $src 'java')) { Join-Path $src 'java' } else { $src }
    if ((InUse $src) -or (InUse $probe)) { $deferred += "$rel (on a running java.exe classpath)"; continue }
    MoveOne $rel $src
}
# the class files built into Source\override_ui itself (the old in-tree output; sources and resources stay)
$ovr = Join-Path $client 'Source\override_ui'
$ovrClasses = @(Get-ChildItem -LiteralPath $ovr -Recurse -File -Filter '*.class' | Where-Object { $_.FullName -notlike "$ovr\src\*" })
if ($ovrClasses.Count) {
    if (InUse $ovr) { $deferred += "Source\override_ui\*.class ($($ovrClasses.Count) class files; on a running java.exe classpath)" }
    else {
        foreach ($f in $ovrClasses) {
            $rel = $f.FullName.Substring($client.Length + 1)
            $to = Join-Path $arch $rel
            if ($WhatIf) { continue }
            New-Item -ItemType Directory -Force -Path (Split-Path $to) | Out-Null
            Move-Item -LiteralPath $f.FullName -Destination $to -Force
        }
        if (-not $WhatIf -and (Test-Path -LiteralPath "$ovr\dfadmin") -and -not (Get-ChildItem -LiteralPath "$ovr\dfadmin" -Force)) { Remove-Item -LiteralPath "$ovr\dfadmin" }
        $moved += "Source\override_ui\*.class ($($ovrClasses.Count) class files)"
    }
}
if (-not $WhatIf -and $moved.Count) {
    New-Item -ItemType Directory -Force -Path $arch | Out-Null
    Add-Content -LiteralPath (Join-Path $arch 'MOVED.log') -Value (@("$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') moved:") + ($moved | ForEach-Object { "  $_" }))
}
$moved | ForEach-Object { "moved    $_" }
$deferred | ForEach-Object { "DEFERRED $_ - run this script again after that client is closed" }
if (-not $moved.Count -and -not $deferred.Count) { 'nothing left to archive' }
