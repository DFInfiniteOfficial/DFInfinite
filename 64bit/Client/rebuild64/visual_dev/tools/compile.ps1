# Compile only. Never invokes tests, shared build.ps1 or any executable it builds.
param()
$ErrorActionPreference='Stop'
$own=(Resolve-Path (Join-Path $PSScriptRoot '..')).Path
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$env:TEMP="$DfiRebuild64\tmp"
$env:TMP=$env:TEMP
$vs=Get-DfiVsRoot; if (-not $vs) { throw 'Visual Studio 2022 Build Tools not found: set DFI_VS_ROOT in dfi.local.env (see dfi.local.env.example)' }
$cmake=Join-Path $vs 'Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin\cmake.exe'
& (Join-Path $PSScriptRoot 'integrate.ps1')
& $cmake -S $own -B (Join-Path $own 'out') -G 'Visual Studio 17 2022' -A x64 *> (Join-Path $own 'configure.log')
if($LASTEXITCODE -ne 0){throw 'Visual CMake configure failed; see configure.log'}
& $cmake --build (Join-Path $own 'out') --config Release --parallel 4 *> (Join-Path $own 'build.log')
if($LASTEXITCODE -ne 0){Get-Content (Join-Path $own 'build.log') -Tail 35;throw 'Visual compile/link failed; see build.log'}
Get-Content (Join-Path $own 'build.log') -Tail 20

& python -B (Join-Path $PSScriptRoot "write_status.py")
if($LASTEXITCODE -ne 0){throw "Visual build input audit failed; rerun check and compile"}
