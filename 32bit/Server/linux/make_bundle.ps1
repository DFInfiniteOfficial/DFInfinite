# Pack server files on the Windows dev PC for a Linux (or a second Windows) server. Uses Git for Windows' GNU tar (its
# --transform keeps the server layout; Windows' own tar.exe has no -s); writes only
# into the output folder. Nothing here stops, starts or changes the local stack.
#   .\make_bundle.ps1 -Kind full     everything a fresh server needs EXCEPT state (~9 GB: code + server game data)
#   .\make_bundle.ps1 -Kind state    the database + accounts + secrets (copy this ONCE when moving the live world; see
#                                    docs\LINUX_VPS.md "Moving the database"); stop the stack first for an exact copy
#   .\make_bundle.ps1 -Kind code     an update: classes, game jar, catalogs, hand-edited XML (small; for linux/deploy.sh)
#   -Out D:\bundles                  output folder (default: 32bit\Client\Publish\server_bundles)
# The files come from this workspace (32bit\Client\Game, 32bit\Server\dfhost, ...; secrets from DFI_SECRETS_DIR) and are
# stored under the server's own layout (Source/server_host/..., Build/..., data/..., linux/), the one /opt/dfi uses.
param(
    [ValidateSet("full", "state", "code")] [string] $Kind = "code",
    [string] $Out = ""
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if (-not $Out) { $Out = "$DfiPublish32\server_bundles" }
New-Item -ItemType Directory -Force -Path $Out | Out-Null
$stamp = Get-Date -Format "yyyyMMdd_HHmm"
$file = "$Out\dfi_${Kind}_$stamp.tar.gz"
# the code every host loads (stack.ps1 class path) + the files the hosts read outside data\dev\dfdata
# (paths relative to the workspace root; $map below turns them into the server layout inside the archive)
$code = @("32bit/Server/dfhost/classes", "32bit/Server/tools/quest_check/xstream_jvm_shadow/classes", "32bit/Client/Game/Build/All/test1048.jar",
          "32bit/Client/Game/Build/All/Bin/standalone.xml", "32bit/Client/Game/Build/All/Bin/client.xml", "32bit/Client/Game/Build/All/Bin/worldbuilder.xml",
          "32bit/Server/dfhost/catalog", "32bit/Server/dfhost/webgate_static", "32bit/Server/linux",
          "32bit/Server/dfhost/gen/static_world_types.csv",   # [static occlusion 2 2026-10-22] StaticWorld type table: without it a GL/AI host falls back to a slow full xml scan + per-level resolution
          "32bit/Client/Game/data/dev/dfdata/xml-files", "32bit/Client/Game/data/dev/dfdata/classes")
switch ($Kind) {
    "code"  { $items = $code; $ex = @() }
    # server game data: everything under dfdata except what only the game CLIENT reads (sound, textures, the 7z)
    "full"  { $items = @($code | Where-Object { $_ -notlike "32bit/Client/Game/data/dev/dfdata/*" }) + @("32bit/Client/Game/data/dev/dfdata", "32bit/Server/dfhost/news.json")
              $ex = @("--exclude=32bit/Client/Game/data/dev/dfdata/audio", "--exclude=32bit/Client/Game/data/dev/dfdata/texture",
                      "--exclude=32bit/Client/Game/data/dev/dfdata/dfdata.7z") }
    "state" { $items = @("32bit/Server/dfhost/dbgate", "32bit/Server/dfhost/accounts", "32bit/Server/dfhost/news.json")
              $ex = @("--exclude=*.lock") }
}
$items = $items | Select-Object -Unique
$tar = Join-Path (Get-DfiGitHome) "usr\bin\tar.exe"
if (-not (Test-Path -LiteralPath $tar)) { throw "GNU tar not found ($tar): install Git for Windows or set DFI_GIT_HOME" }
# workspace path -> server layout (tar --transform): the server keeps the old single-root layout
$map = @("--transform=s,^32bit/Server/dfhost/catalog,Source/catalog,", "--transform=s,^32bit/Server/dfhost,Source/server_host,", "--transform=s,^32bit/Server/tools,Source/tools,",
         "--transform=s,^32bit/Server/linux,linux,", "--transform=s,^32bit/Client/Game/,,")
$more = @()
if ($Kind -eq "state") {   # the secrets live outside the tree's server folder: DFI_SECRETS_DIR (default local\secrets)
    if (-not (Test-Path -LiteralPath $DfiSecrets -PathType Container)) { throw "no secrets folder $DfiSecrets (set DFI_SECRETS_DIR in $DfiRoot\dfi.local.env)" }
    $leaf = Split-Path -Leaf $DfiSecrets
    $map = @("--transform=s,^$leaf,Source/server_host/secrets,") + $map
    $more = @("-C", (Split-Path $DfiSecrets), $leaf)
}
# [2026-10-30] linux\ carries @DFI_VPS_HOST@ (dfi-panel.service, install_panel.sh): pack a copy rendered with DFI_VPS_HOST from
# dfi.local.env; unset = render_vps_host.py stops and nothing is packed
$render = $null
if ($items -contains "32bit/Server/linux") {
    $render = Join-Path $Out "linux_render_$stamp"
    Copy-Item -Recurse -LiteralPath $DfiLinux32 -Destination (Join-Path $render "linux")
    & (Get-DfiPython) -I (Join-Path $DfiLinux32 "render_vps_host.py") (Join-Path $render "linux")
    if ($LASTEXITCODE -ne 0) { Remove-Item -Recurse -Force $render; throw "the VPS address could not be filled in (DFI_VPS_HOST) - nothing packed" }
    $items = @($items | Where-Object { $_ -ne "32bit/Server/linux" })
    $more += @("-C", $render, "linux")
}
$env:PATH = "$(Split-Path $tar);$env:PATH"      # tar -z runs gzip from Git's usr\bin
Write-Host "packing $Kind -> $file"
& $tar --force-local -czf $file @map @ex -C $DfiRoot @items @more
$rc = $LASTEXITCODE
if ($render) { Remove-Item -Recurse -Force $render }
if ($rc -ne 0) { throw "tar failed ($rc)" }
Write-Host ("{0}  {1:N0} bytes" -f $file, (Get-Item $file).Length)
if ($Kind -eq "state") { Write-Host "CONTAINS SECRETS AND ACCOUNTS: copy it only to your own server (scp), never share it, delete it afterwards." }
