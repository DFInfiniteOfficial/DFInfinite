# Default: check mode (patched copies only, under misc_dev/out/icheck). -Apply is reserved for the coordinator and
# requires a fresh check whose source hashes still match.
param([switch]$Apply)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$env:TEMP="$DfiRebuild64\tmp"
$env:TMP=$env:TEMP
$script=Join-Path $PSScriptRoot 'integrate.py'
if($Apply){ & python -I -B $script --apply }else{ & python -I -B $script }
if($LASTEXITCODE -ne 0){throw "misc integration preparation failed ($LASTEXITCODE)"}
