# Default check prepares patched copies only. -Apply is reserved for the coordinator.
param([switch]$Apply)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$env:TEMP="$DfiRebuild64\tmp"
$env:TMP=$env:TEMP
$script=Join-Path $PSScriptRoot 'integrate.py'
if($Apply){ & python -B $script --apply }else{ & python -B $script }
if($LASTEXITCODE -ne 0){throw "visual integration preparation failed ($LASTEXITCODE)"}
