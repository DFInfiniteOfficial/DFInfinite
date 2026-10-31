$ErrorActionPreference='Stop'
$port=[IO.Path]::GetFullPath($PSScriptRoot)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if($port -ne $DfiRebuild64) {throw 'Unexpected port root'}
$env:TEMP="$port\tmp"
$env:TMP=$env:TEMP
$vs=Get-DfiVsRoot; if (-not $vs) { throw 'Visual Studio 2022 Build Tools not found: set DFI_VS_ROOT in dfi.local.env (see dfi.local.env.example)' }
$cmake=Join-Path $vs 'Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin\cmake.exe'
& $cmake -S "$port\tests\shader_x86" -B "$port\out\shader_x86" -G 'Visual Studio 17 2022' -A Win32
if($LASTEXITCODE -ne 0) {throw 'Oracle configure failed'}
& $cmake --build "$port\out\shader_x86" --config Release --parallel 4
if($LASTEXITCODE -ne 0) {throw 'Oracle build failed'}
foreach($mode in @('--shaders','--shaders-legacy')) {
    # Failed source effects are recorded, then compared across architectures.
    # Remove only these exact generated reports so an early GPU failure cannot
    # accidentally pass by comparing stale reports from an older successful run.
    $suffix=if($mode -eq '--shaders-legacy') {'_legacy'} else {''}
    $report32=Join-Path "$port\reports" "shader_compile${suffix}_x86.jsonl"
    $report64=Join-Path "$port\reports" "shader_compile${suffix}.jsonl"
    foreach($report in @($report32,$report64)) {
        if(Test-Path -LiteralPath $report) {Remove-Item -LiteralPath $report}
    }
    & "$port\out\shader_x86\Release\dfshader_x86_oracle.exe" $mode
    if($LASTEXITCODE -notin @(0,1)) {throw 'x86 oracle crashed'}
    if(-not (Test-Path -LiteralPath $report32)) {throw 'x86 probe failed before producing shader results'}
    & "$port\out\native\Release\dfgraphics_test.exe" $mode
    if($LASTEXITCODE -notin @(0,1)) {throw 'x64 probe crashed'}
    if(-not (Test-Path -LiteralPath $report64)) {throw 'x64 probe failed before producing shader results'}
}
python -I "$port\tools\compare_shader_architecture.py"
if($LASTEXITCODE -ne 0) {throw 'Shader architecture comparison failed'}
