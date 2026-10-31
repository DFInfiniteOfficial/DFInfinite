# upload_verify.ps1 - pack a branch's asset bundles, upload them to R2, then verify every uploaded object's SHA-256
# by streaming it back (rclone hashsum --download) against assets\manifest.json. Never deletes anything remotely.
#   pwsh -File tools\upload_verify.ps1 -Root <full workspace> -Out <bundle folder outside the repo> [-Only a,b] [-NoPack]
param([Parameter(Mandatory = $true)] [string] $Root, [Parameter(Mandatory = $true)] [string] $Out, [string] $Only = "", [switch] $NoPack)
$ErrorActionPreference = "Stop"
$repo = Split-Path $PSScriptRoot -Parent
$py = (Get-Command python | Select-Object -First 1).Source
if (-not $NoPack) {
    $a = @("-I", "$repo\assets\make_asset_bundles.py", "--root", $Root, "--out", $Out, "--upload")
    if ($Only) { $a += @("--only", $Only) }
    & $py @a
    if ($LASTEXITCODE -ne 0) { throw "pack/upload failed" }
}
$rc = $env:DFI_RCLONE
if (-not $rc) { $rc = (Get-Command rclone -ErrorAction SilentlyContinue | Select-Object -First 1).Source }
if (-not $rc) { $rc = (Get-ChildItem "$env:LOCALAPPDATA\Microsoft\WinGet\Packages" -Recurse -Filter rclone.exe | Select-Object -First 1).FullName }
$cfg = @(); if ($env:DFI_RCLONE_CONFIG) { $cfg = @("--config", $env:DFI_RCLONE_CONFIG) }
$man = Get-Content -Raw "$repo\assets\manifest.json" | ConvertFrom-Json
$remote = if ($env:DFI_ASSETS_REMOTE) { $env:DFI_ASSETS_REMOTE } else { $man.remote_default }
$bad = 0
foreach ($b in $man.bundles) { foreach ($p in $b.parts) {
    $line = & $rc @cfg hashsum sha256 --download "$($remote.TrimEnd('/'))/$($p.object)"
    $got = ("$line" -split '\s+')[0].ToLowerInvariant()
    $ok = $got -eq $p.sha256
    if (-not $ok) { $bad++ }
    "VERIFY {0} {1} {2}" -f $(if ($ok) { "OK" } else { "MISMATCH" }), $p.object, $got
} }
"VERIFY-DONE mismatches=$bad"
