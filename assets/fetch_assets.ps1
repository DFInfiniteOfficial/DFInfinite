# fetch_assets.ps1 - download, verify (SHA-256) and unpack the 64-bit game assets listed in assets\manifest.json.
# Twin of fetch_assets.py (same options, same result, same state file). Needs rclone and Windows tar.exe (bsdtar).
#
#   .\assets\fetch_assets.ps1                     every non-optional bundle that is not installed yet
#   .\assets\fetch_assets.ps1 -List               what the manifest offers and what is installed
#   .\assets\fetch_assets.ps1 -Only trees64,toolchain64
#   .\assets\fetch_assets.ps1 -All                also the optional bundles (data64-sfad)
#   options: -Force (download + unpack again), -Keep (keep the archives in the cache), -VerifyOnly (check cached archives,
#            unpack nothing), -Cache <dir> (default DFI_ASSETS_CACHE, else <repo>\.assets_cache),
#            -Remote <rclone remote:path> (default DFI_ASSETS_REMOTE, else the manifest's remote_default)
#
# Credentials are never in the repository: rclone reads its own config (remote "r2:" by default), DFI_RCLONE_CONFIG names a
# config file (e.g. in DFInfinite_Private), or RCLONE_CONFIG_R2_* environment variables define the remote. DFI_* settings
# may also come from dfi.local.env (dfi_paths.ps1). Installed state: <repo>\.assets_state.json.
param([string[]] $Only = @(), [switch] $All, [switch] $List, [switch] $Force, [switch] $Keep, [switch] $VerifyOnly,
      [string] $Cache = "", [string] $Remote = "")
$ErrorActionPreference = "Stop"
$repo = Split-Path $PSScriptRoot -Parent
$haveDfi = $false
try { . (Join-Path $repo "dfi_paths.ps1"); $haveDfi = $true } catch { }
function Setting($name) {
    $v = [Environment]::GetEnvironmentVariable($name)
    if (-not $v -and $haveDfi -and (Get-Command Get-DfiSetting -ErrorAction SilentlyContinue)) { $v = Get-DfiSetting $name }
    if ($v) { $v.Trim() } else { "" }
}
function Find-Rclone {
    foreach ($c in @((Setting "DFI_RCLONE"), (Get-Command rclone -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty Source))) {
        if ($c -and (Test-Path -LiteralPath $c -PathType Leaf)) { return $c } }
    $w = Join-Path $env:LOCALAPPDATA "Microsoft\WinGet\Packages"
    if (Test-Path $w) { $p = Get-ChildItem $w -Directory -Filter "Rclone.Rclone*" | ForEach-Object { Get-ChildItem $_.FullName -Recurse -Filter rclone.exe } | Select-Object -First 1
        if ($p) { return $p.FullName } }
    throw "rclone not found: install it (winget install Rclone.Rclone) or set DFI_RCLONE"
}
function Sha256($f) { (Get-FileHash -Algorithm SHA256 -LiteralPath $f).Hash.ToLowerInvariant() }

$man = Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot "manifest.json") | ConvertFrom-Json
if (-not $man.bundles) { throw "assets\manifest.json lists no bundles yet (run make_asset_bundles.py on the asset machine)" }
$stateFile = Join-Path $repo ".assets_state.json"
$state = @{}
if (Test-Path -LiteralPath $stateFile) { (Get-Content -Raw -LiteralPath $stateFile | ConvertFrom-Json).PSObject.Properties | ForEach-Object { $state[$_.Name] = $_.Value } }
$Only = @($Only | ForEach-Object { $_ -split "," } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
$unknown = @($Only | Where-Object { $_ -notin @($man.bundles.name) })
if ($unknown.Count) { throw "unknown bundle(s): $($unknown -join ', ')" }

if ($List) {
    foreach ($b in $man.bundles) {
        $size = ($b.parts | Measure-Object size -Sum).Sum
        $have = if ($state[$b.name]) { "v$($state[$b.name].version)" } else { "no" }
        "{0,-30} v{1}  {2,10:N1} MB  {3} part(s){4}  installed: {5}" -f $b.name, $b.version, ($size / 1MB), @($b.parts).Count, $(if ($b.optional) { "  optional" } else { "" }), $have
    }
    return
}
$pick = if ($Only.Count) { @($man.bundles | Where-Object { $_.name -in $Only }) } else { @($man.bundles | Where-Object { $All -or -not $_.optional }) }
$remoteBase = $(if ($Remote) { $Remote } elseif (Setting "DFI_ASSETS_REMOTE") { Setting "DFI_ASSETS_REMOTE" } else { $man.remote_default }).TrimEnd("/")
$cacheDir = [IO.Path]::GetFullPath($(if ($Cache) { $Cache } elseif (Setting "DFI_ASSETS_CACHE") { Setting "DFI_ASSETS_CACHE" } else { Join-Path $repo ".assets_cache" }))
New-Item -ItemType Directory -Force -Path $cacheDir | Out-Null
$cfg = @(); if (Setting "DFI_RCLONE_CONFIG") { $cfg = @("--config", (Setting "DFI_RCLONE_CONFIG")) }
$tar = Join-Path $env:SystemRoot "System32\tar.exe"
if (-not (Test-Path $tar)) { throw "tar.exe (bsdtar) not found; use fetch_assets.py instead" }
$rclone = $null; $configsTouched = $false

foreach ($b in $pick) {
    $want = @($b.parts | ForEach-Object { $_.sha256 })
    if (-not $Force -and -not $VerifyOnly -and $state[$b.name] -and ((@($state[$b.name].sha256) -join ",") -eq ($want -join ","))) {
        Write-Host "$($b.name): v$($b.version) already installed"; continue }
    foreach ($p in $b.parts) {
        $f = Join-Path $cacheDir $p.object
        $ok = (Test-Path -LiteralPath $f) -and ((Get-Item -LiteralPath $f).Length -eq $p.size) -and ((Sha256 $f) -eq $p.sha256)
        if (-not $ok) {
            if ($VerifyOnly) { throw "$($p.object): missing or wrong in $cacheDir" }
            if (-not $rclone) { $rclone = Find-Rclone }
            Write-Host ("download {0}/{1} ({2:N1} MB)" -f $remoteBase, $p.object, ($p.size / 1MB))
            & $rclone @cfg copyto "$remoteBase/$($p.object)" $f --progress
            if ($LASTEXITCODE -ne 0) { throw "download failed: $($p.object)" }
            $got = Sha256 $f
            if (((Get-Item -LiteralPath $f).Length -ne $p.size) -or ($got -ne $p.sha256)) {
                Remove-Item -LiteralPath $f -Force; throw "$($p.object): SHA-256 mismatch (got $got, manifest $($p.sha256)); removed" }
        }
        Write-Host "  $($p.object): SHA-256 ok"
    }
    if ($VerifyOnly) { continue }
    foreach ($p in $b.parts) {
        $f = Join-Path $cacheDir $p.object
        # member check: relative, no '..', inside the bundle's folders (bsdtar also refuses '..' and absolute paths itself)
        $names = & $tar -tf $f
        if ($LASTEXITCODE -ne 0) { throw "$($p.object): cannot list the archive" }
        foreach ($n in $names) {
            if ($n -match '^(/|[A-Za-z]:)|(^|/)\.\.(/|$)|\\') { throw "$($p.object): unsafe path $n" }
            $m = $n.TrimEnd("/")
            if (-not (@($b.prefixes) | Where-Object { $m -eq $_ -or $m.StartsWith("$_/") -or $_.StartsWith("$m/") })) { throw "$($p.object): $n is outside $($b.prefixes -join ', ')" }
        }
        & $tar -xf $f -C $repo
        if ($LASTEXITCODE -ne 0) { throw "$($p.object): unpack failed" }
        Write-Host "  unpacked $($p.object) ($($p.files) files)"
        if (-not $Keep) { Remove-Item -LiteralPath $f -Force }
    }
    $state[$b.name] = [ordered]@{ version = $b.version; sha256 = $want }
    $state | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$stateFile.tmp" -Encoding UTF8
    Move-Item -LiteralPath "$stateFile.tmp" -Destination $stateFile -Force
    if ($b.engine_configs) { $configsTouched = $true }
}
if ($configsTouched) {
    $py = (Get-Command python -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty Source)
    if ($py) { & $py -I (Join-Path $repo "dfi_setup.py") } else { Write-Warning "python not found: run 'python dfi_setup.py' to point the engine configs at this folder" }
}
Write-Host "assets: done"
