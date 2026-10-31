# Compile only. Runs the integration CHECK (patched copies under swim_dev\out\icheck), then configures and builds
# swim_dev into swim_dev\out. Never runs build.ps1, tests or anything it builds.
param()
$ErrorActionPreference = 'Stop'
$own = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$env:TEMP = "$DfiRebuild64\tmp"
$env:TMP = $env:TEMP
$vs = Get-DfiVsRoot; if (-not $vs) { throw 'Visual Studio 2022 Build Tools not found: set DFI_VS_ROOT in dfi.local.env (see dfi.local.env.example)' }
$cmake = Join-Path $vs 'Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin\cmake.exe'
& (Join-Path $PSScriptRoot 'integrate.ps1')
& $cmake -S $own -B (Join-Path $own 'out') -G 'Visual Studio 17 2022' -A x64 *> (Join-Path $own 'out\configure.log')
if ($LASTEXITCODE -ne 0) { throw 'swim_dev CMake configure failed; see out\configure.log' }
& $cmake --build (Join-Path $own 'out') --config Release --parallel 4 *> (Join-Path $own 'out\build.log')
if ($LASTEXITCODE -ne 0) { Get-Content (Join-Path $own 'out\build.log') -Tail 40; throw 'swim_dev compile failed; see out\build.log' }
Set-Content (Join-Path $own 'out\icheck.ok') (Get-Date -Format o)   # guard read by integrate.ps1 -Apply
Get-Content (Join-Path $own 'out\build.log') -Tail 8
