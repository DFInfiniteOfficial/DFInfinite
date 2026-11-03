# Pack the 64-bit PUBLIC server for the Linux VPS (2026-10-30). Runs on the Windows dev PC; writes only into -Out.
#   .\make_bundle64.ps1                 full: server classes (built fresh from 64bit\Server\server\src into -Out, never into the
#                                       stack's own build\ or classes\), game jar, server game data (dfdata without audio /
#                                       textures), tree collision + navmesh overlays, catalog, web pages, ingress lists, linux\
#   .\make_bundle64.ps1 -Kind code      an update: classes, jar, catalog, web pages, linux\ (no game data; install_dfi64.sh keeps it)
#   -Classes <dir>                      pack these classes instead of building (e.g. a build the coordinator checked)
#   -Out <dir>                          default <DFI_OUT_DIR>\dfi64 (local\out\dfi64, untracked)
# Archive layout: dfi64/<the install layout of linux\stack64.sh>. Unpack on the VPS and run dfi64/linux/install_dfi64.sh.
# The VPS address: every @DFI_VPS_HOST@ in linux\ (stack.env template, listing template, install script) is filled in from
# DFI_VPS_HOST (dfi.local.env or the environment). Unset = this script STOPS (nothing half-rendered is ever packed).
# The 64-bit client package (patch root, ~16 GB) is not in the bundle: deploy64.ps1 -Upload syncs it to <root>/patchroot.
param(
    [ValidateSet("full", "code")] [string] $Kind = "full",
    [string] $Classes = "",
    [string] $Out = ""
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$vps = Get-DfiSetting 'DFI_VPS_HOST'
if (-not $vps) { throw "DFI_VPS_HOST is not set: put DFI_VPS_HOST=<VPS IP or DNS name> into $DfiRoot\dfi.local.env (the bundle carries the address; nothing was packed)" }
if ($vps -notmatch '^[A-Za-z0-9.:-]+$') { throw "DFI_VPS_HOST '$vps' is not an IP address or DNS name" }
if (-not $Out) { $Out = Join-Path $DfiOut "dfi64" }
$Out = [IO.Path]::GetFullPath($Out)
$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$work = Join-Path $Out "work_$stamp"
New-Item -ItemType Directory -Force -Path $work | Out-Null

# 1. server classes: a fresh build of the 64-bit source into our own folder (or the given folder)
if (-not $Classes) {
    & (Join-Path $DfiServer64 "server\build.ps1") -Out (Join-Path $work "build")
    $Classes = Join-Path $work "build\classes"
}
$Classes = [IO.Path]::GetFullPath($Classes)
if (-not (Test-Path -LiteralPath "$Classes\dfhost\Main.class")) { throw "no server classes in $Classes" }
if (-not (Test-Path -LiteralPath "$Classes\dfhost\webgate\MasterAnnouncer.class")) { throw "no web gate in $Classes" }
# [2026-11-01] the static-world type table (DfInteractGuard's static / bank / harvest checks allow everything without it)
if (-not (Test-Path -LiteralPath (Join-Path $DfiServer64 "server\gen\static_world_types.csv"))) { throw "no server\gen\static_world_types.csv: run 64bit\Server\server\tools\build_static_types.ps1" }
if ((Split-Path -Leaf $Classes) -ne "classes") { throw "-Classes must be a folder named classes (got $Classes)" }

# 2. linux\ rendered with the VPS address (a copy; the tracked files keep the token)
$lin = Join-Path $work "linux"
Copy-Item -Recurse -LiteralPath (Join-Path $DfiServer64 "linux") -Destination $lin
Get-ChildItem -LiteralPath $lin -Recurse -File | Where-Object { $_.Extension -in ".sh", ".service", ".dfi64", ".properties", ".json", ".txt" -or $_.Name -like "stack.env*" } | ForEach-Object {
    $t = [IO.File]::ReadAllText($_.FullName)
    if ($t.Contains("@DFI_VPS_HOST@")) { [IO.File]::WriteAllText($_.FullName, $t.Replace("@DFI_VPS_HOST@", $vps).Replace("`r`n", "`n")) }
    elseif ($_.Extension -in ".sh", ".service") { [IO.File]::WriteAllText($_.FullName, $t.Replace("`r`n", "`n")) }
}
Remove-Item -Force -ErrorAction SilentlyContinue (Join-Path $lin "make_bundle64.ps1"), (Join-Path $lin "deploy64.ps1")
$left = @(Get-ChildItem -LiteralPath $lin -Recurse -File | Where-Object { [IO.File]::ReadAllText($_.FullName).Contains("@DFI_VPS_HOST@") -and $_.Name -ne "install_dfi64.sh" })
if ($left.Count) { throw "not rendered: $($left.FullName -join ', ')" }

# 3. pack (Git for Windows' GNU tar: --transform maps the workspace folders onto the install layout)
$tar = Join-Path (Get-DfiGitHome) "usr\bin\tar.exe"
if (-not (Test-Path -LiteralPath $tar)) { throw "GNU tar not found ($tar): install Git for Windows or set DFI_GIT_HOME" }
$file = Join-Path $Out "dfi64_${Kind}_$stamp.tar.gz"
$rel = { param($p) $p.Substring($DfiRoot.Length + 1).Replace('\', '/') }
$srv = & $rel (Join-Path $DfiServer64 "server")
$cli = & $rel $DfiClient64
$items = @("$cli/Build/All/test1048.jar", "$cli/Build/All/Bin/standalone.xml", (& $rel (Join-Path $DfiServer64 "catalog")),
           "$srv/webgate_static", "$srv/config", "$srv/gen/static_world_types.csv")
$map = @("--transform=s,^$cli/Build/,dfi64/Build/,", "--transform=s,^64bit/Server/catalog,dfi64/catalog,",
         "--transform=s,^$srv/webgate_static,dfi64/webgate_static,", "--transform=s,^$srv/config,dfi64/config,", "--transform=s,^$srv/gen,dfi64/gen,")
$ex = @()
if ($Kind -eq "full") {
    $nav = Join-Path $DfiRebuild64 "out\navmesh_trees_v1\pathgraphs_generated"
    foreach ($need in "$DfiClient64\data\dev\dfdata", "$DfiClient64\data_trees_v1\collision\partial", $nav) {
        if (-not (Test-Path -LiteralPath $need)) { throw "missing $need" }
    }
    $items += @("$cli/data/dev/dfdata", "$cli/data_trees_v1", (& $rel $nav))
    $map += @("--transform=s,^$cli/data/dev/dfdata,dfi64/data/dev/dfdata,", "--transform=s,^$cli/data_trees_v1,dfi64/data_trees_v1,",
              "--transform=s,^64bit/Client/rebuild64/out/navmesh_trees_v1,dfi64/navmesh_trees_v1,")
    # server game data = dfdata without what only the game CLIENT reads (as the 32-bit full bundle)
    $ex = @("--exclude=$cli/data/dev/dfdata/audio", "--exclude=$cli/data/dev/dfdata/texture", "--exclude=$cli/data/dev/dfdata/dfdata.7z",
            "--exclude=*.orig*", "--exclude=*.bak")
}
Write-Host "packing $Kind -> $file (VPS address $vps)"
$targs = @("--force-local", "-czf", $file) + $map + @("--transform=s,^classes,dfi64/classes,", "--transform=s,^linux,dfi64/linux,") + $ex +
         @("-C", $DfiRoot) + $items + @("-C", (Split-Path $Classes), (Split-Path -Leaf $Classes), "-C", $work, "linux")
$env:PATH = "$(Split-Path $tar);$env:PATH"      # tar -z runs gzip from Git's usr\bin
$terr = & $tar @targs 2>&1
if ($LASTEXITCODE -ne 0) { $terr | ForEach-Object { Write-Host "tar: $_" }; Remove-Item -Force -ErrorAction SilentlyContinue $file; Remove-Item -Recurse -Force $work; throw "tar failed ($LASTEXITCODE)" }
$md5 = (Get-FileHash -Algorithm SHA256 -LiteralPath $file).Hash.ToLowerInvariant()
Set-Content -LiteralPath "$file.sha256" -Value "$md5  $(Split-Path -Leaf $file)" -Encoding ASCII
Remove-Item -Recurse -Force $work
Write-Host ("{0}  {1:N0} bytes  sha256 {2}" -f $file, (Get-Item $file).Length, $md5)
Write-Host "next: .\deploy64.ps1 -Bundle `"$file`" -Upload -Install   (see 64bit\Server\DEPLOY_64BIT_PUBLIC.md)"
