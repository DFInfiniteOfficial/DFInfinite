param([switch]$Apply)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$env:TEMP="$DfiRebuild64\tmp";$env:TMP=$env:TEMP
if($Apply){& python -B (Join-Path $PSScriptRoot 'integrate.py') --apply}else{& python -B (Join-Path $PSScriptRoot 'integrate.py')}
if($LASTEXITCODE){throw "particle integration preparation failed ($LASTEXITCODE)"}
