$ErrorActionPreference = 'Stop'
$port = [IO.Path]::GetFullPath($PSScriptRoot)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if ($port -ne $DfiRebuild64) { throw 'Isolated workspace required' }
$root = Split-Path $port -Parent
$env:TEMP = "$port\tmp"; $env:TMP = "$port\tmp"; $env:SFBASE = $root
$env:JAVA_TOOL_OPTIONS = $null; $env:_JAVA_OPTIONS = $null; $env:JDK_JAVA_OPTIONS = $null
$jdk = "$port\toolchain\jdk8"
& "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' -source 6 -target 6 -bootclasspath "$root\jre\lib\rt.jar" -encoding UTF-8 -cp "$root\Build\All\test1048.jar" -d "$port\out\java" "$port\tests\df64\FontMetricsProbe.java"
if ($LASTEXITCODE -ne 0) { throw 'Probe compile failed' }
Push-Location $port
try {
    foreach ($arch in @('x86','x64')) {
        if ($arch -eq 'x86') { $java="$root\jre\bin\java.exe"; $lib="$root\Build\All\Bin" }
        else { $java="$jdk\bin\java.exe"; $lib="$port\out\native\Release" }
        & $java '-XX:-UsePerfData' "-Djava.io.tmpdir=$port\tmp" "-XX:ErrorFile=$port\reports\$($arch)_hs_err_pid%p.log" "-Djava.library.path=$lib" -cp "$port\out\java;$root\Build\All\test1048.jar" df64.FontMetricsProbe > "$port\reports\font_$arch.txt"
        if ($LASTEXITCODE -ne 0) { throw "$arch measurement failed" }
    }
    $a = @(Get-Content "$port\reports\font_x86.txt" | Where-Object { $_ -like 'METRIC *' })
    $b = @(Get-Content "$port\reports\font_x64.txt" | Where-Object { $_ -like 'METRIC *' })
    if ($a.Count -ne 135 -or $b.Count -ne 135) { throw 'Expected exactly 135 results from each runtime' }
    $diff = @(Compare-Object $a $b)
    if ($diff.Count) { $diff | Out-File "$port\reports\font_diff.txt"; throw 'Original DLL font parity failed' }
    'PASS: all 135 text metrics match the copied original x86 DLL exactly.' | Tee-Object "$port\reports\font_parity.txt"
} finally { Pop-Location }
