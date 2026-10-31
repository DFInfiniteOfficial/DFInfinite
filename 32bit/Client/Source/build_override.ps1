# Compile selected decompiled Java classes into Client\Source\override and (optionally) disable the matching
# encrypted loose classes so the game falls back to the plain compiled version.
#
# Usage examples (PowerShell, from anywhere):
#   .\build_override.ps1 -Classes euz,ewj                 # compile Research\Decompiles\java_merged\euz.java, ewj.java
#   .\build_override.ps1 -Classes spenefett.SFMainStandalone -Source java_1048debug
#   .\build_override.ps1 -Classes euz -Disable             # also rename data\dev\dfdata\classes\euz.class -> .off
#   .\build_override.ps1 -Restore euz                      # undo the rename
#
# The game only sees Client\Source\override once the inner JVM class path includes it (see ENABLE_OVERRIDE.md).
param(
    [string[]] $Classes = @(),
    [string]   $Source  = "java_merged",
    [switch]   $Disable,
    [string[]] $Restore = @()
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$root   = $DfiGame32   # game install root: jre, Build, data
$src    = Join-Path $DfiDecompiles $Source
$out    = Join-Path $DfiClient32Src "override"
$loose  = Join-Path $root "data\dev\dfdata\classes"
$jdk    = Get-DfiJdk8
if (-not $jdk -or -not (Test-Path "$jdk\bin\javac.exe")) { throw "no JDK 8 found: set DFI_JDK8 in $DfiRoot\dfi.local.env (see dfi.local.env.example)" }
$javac  = "$jdk\bin\javac.exe"
$rt     = Join-Path $root "jre\lib\rt.jar"
$cp     = @(
    (Join-Path $root "Build\All\test1048.jar"),
    (Join-Path $root "Build\All\Bin\commons-collections-3.1.jar"),
    (Join-Path $root "Build\All\Bin\xercesImpl.jar"),
    (Join-Path $root "Build\All\Bin\xmlParserAPIs.jar"),
    (Join-Path $root "Build\All\Bin\resin.jar"),
    (Join-Path $root "Build\All\Bin\javax.servlet.jar"),
    (Join-Path $root "Build\All\Bin\jgraph-2.0-java1.4.jar"),
    (Join-Path $root "Build\All\Bin\swing-layout-1.0.4.jar")
) -join ";"

New-Item -ItemType Directory -Force -Path $out | Out-Null

foreach ($c in $Restore) {
    $rel = ($c -replace '\.', '\').ToLower()
    $off = Join-Path $loose ($rel + ".class.off")
    if (Test-Path $off) { Rename-Item $off ($rel.Split('\')[-1] + ".class"); Write-Host "restored $rel.class" }
    else { Write-Host "nothing to restore for $rel" }
}

if ($Classes.Count -gt 0) {
    $files = @()
    foreach ($c in $Classes) {
        $f = Join-Path $src (($c -replace '\.', '\') + ".java")
        if (-not (Test-Path $f)) { throw "source not found: $f" }
        $files += $f
    }
    Write-Host "compiling $($files.Count) file(s) from $Source into $out"
    & $javac -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath $rt -cp $cp -d $out @files
    if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }
    Get-ChildItem $out -Recurse -Filter *.class | Where-Object { $_.LastWriteTime -gt (Get-Date).AddMinutes(-2) } |
        ForEach-Object { Write-Host ("  built " + $_.FullName.Substring($out.Length + 1)) }

    if ($Disable) {
        foreach ($c in $Classes) {
            $rel = ($c -replace '\.', '\').ToLower()
            $enc = Join-Path $loose ($rel + ".class")
            if (Test-Path $enc) { Rename-Item $enc ($rel.Split('\')[-1] + ".class.off"); Write-Host "disabled encrypted $rel.class (renamed .off)" }
            else { Write-Host "no encrypted class at $enc (already disabled?)" }
            # inner classes share the fallback: disable them too
            Get-ChildItem (Split-Path $enc) -Filter (($rel.Split('\')[-1]) + '$*.class') -ErrorAction SilentlyContinue |
                ForEach-Object { Rename-Item $_.FullName ($_.Name + ".off"); Write-Host "disabled encrypted $($_.Name)" }
        }
    }
}
