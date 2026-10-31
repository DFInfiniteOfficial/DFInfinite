$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$env:TEMP="$DfiRebuild64\tmp";$env:TMP=$env:TEMP
$vs=Get-DfiVsRoot; if (-not $vs) { throw 'Visual Studio 2022 Build Tools not found: set DFI_VS_ROOT in dfi.local.env (see dfi.local.env.example)' }
$cmake=Join-Path $vs 'Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin\cmake.exe'
$own=Split-Path $PSScriptRoot -Parent
& $cmake -S $own -B (Join-Path $own 'out') -G 'Visual Studio 17 2022' -A x64
if($LASTEXITCODE){throw 'configure failed'}
& $cmake --build (Join-Path $own 'out') --config Release --parallel 2 2>&1 | Tee-Object -FilePath (Join-Path $own 'out/compile.log')
if($LASTEXITCODE){throw 'compile failed'}

if(Test-Path (Join-Path $own 'out/icheck/manifest.json')){
 & python -B (Join-Path $PSScriptRoot 'build_report.py')
 if($LASTEXITCODE){throw 'compile provenance failed'}
}
