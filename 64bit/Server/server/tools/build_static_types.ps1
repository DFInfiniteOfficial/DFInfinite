# Regenerates the static-world type table 64bit\Server\server\gen\static_world_types.csv (.lvl type id -> dfdata xml
# definition) from the 64-bit client data, with the server's own StaticWorld -buildtypes (all levels, ~10 min, 8 GB heap).
# Readers: DfStaticObjects (DfInteractGuard's static / bank / harvest checks: without the table they allow everything) and
# dfhost.terrain.StaticWorld (Ground: without it a slower full xml scan). The live JVMs find it through
# StaticWorld.defaultTypeTable (dfhost.Home: Source/server_host/gen -> 64bit/Server/server/gen).
#   .\tools\build_static_types.ps1            build it when missing (build.ps1 -Install runs this)
#   .\tools\build_static_types.ps1 -Force     rebuild it (after a data change)
# Uses the installed classes\ (else build\classes) and the same data root / tree collision overlay as private_stack.ps1.
param([switch] $Force)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$S = Split-Path $PSScriptRoot -Parent
$out = Join-Path $S "gen\static_world_types.csv"
if ((Test-Path -LiteralPath $out) -and -not $Force) { Write-Host "static types: $out present (-Force rebuilds)"; return }
$java = Join-Path $DfiRebuild64 "toolchain\jdk8\bin\java.exe"
$jar = "$DfiClient64\Build\All\test1048.jar"
$classes = if (Test-Path -LiteralPath "$S\classes\dfhost\terrain\StaticWorld.class") { "$S\classes" } else { "$S\build\classes" }
$data = "$DfiClient64\data\dev\dfdata"
foreach ($p in $java, $jar, "$classes\dfhost\terrain\StaticWorld.class", $data) { if (-not (Test-Path -LiteralPath $p)) { throw "missing: $p" } }
$overlay = if (Test-Path -LiteralPath "$DfiClient64\data_trees_v1\collision\partial") { "$DfiClient64\data_trees_v1" } else { "off" }
New-Item -ItemType Directory -Force -Path (Split-Path $out) | Out-Null
Write-Host "static types: building $out (data $data, overlay $overlay) ..."
& $java -Xmx8g -XX:-UsePerfData "-Djava.io.tmpdir=$env:TEMP" "-Ddfhost.dataRoot=$data" "-Ddfhost.collisionOverlay=$overlay" `
    -cp "$classes;$jar" dfhost.terrain.StaticWorld -buildtypes $out
if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $out)) { throw "StaticWorld -buildtypes failed (rc $LASTEXITCODE)" }
