# make_asset_bundles.ps1 - PowerShell entry for make_asset_bundles.py (same arguments; the packing is done in Python).
#   .\assets\make_asset_bundles.ps1 --list
#   .\assets\make_asset_bundles.ps1 --root <full workspace> --out E:\asset_out [--only a,b] [--upload]
$ErrorActionPreference = "Stop"
$py = Get-Command python -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty Source
if (-not $py) { throw "Python 3.12+ not found" }
& $py -I (Join-Path $PSScriptRoot "make_asset_bundles.py") @args
exit $LASTEXITCODE
