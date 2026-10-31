# Verify the Frontend-only clock fix against the currently deployed host build.
# Other agents may have unfinished source changes outside frontend; do not compile those here.
$ErrorActionPreference = 'Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$hostRoot = $DfiDfhost
$root = $DfiGame32
$stage = Join-Path $hostRoot 'verify_clock'
$jdk = Get-DfiJdk8
if (-not $jdk -or -not (Test-Path "$jdk\bin\javac.exe")) { throw "no JDK 8 found: set DFI_JDK8 in $DfiRoot\dfi.local.env (see dfi.local.env.example)" }
$sources = @(Get-ChildItem "$hostRoot\src\dfhost\frontend" -Filter '*.java' | Sort-Object FullName)
$before = @($sources | ForEach-Object { Get-FileHash -LiteralPath $_.FullName })
$base = @(Get-ChildItem "$hostRoot\classes" -Recurse -File | ForEach-Object { Get-FileHash -LiteralPath $_.FullName })
New-Item -ItemType Directory -Force -Path "$stage\classes" | Out-Null
Copy-Item -Path "$hostRoot\classes\*" -Destination "$stage\classes" -Recurse -Force
$cp = "$stage\classes;$root\Build\All\test1048.jar"
& "$jdk\bin\javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$root\jre\lib\rt.jar" -cp $cp -d "$stage\classes" @($sources.FullName)
if ($LASTEXITCODE) { throw 'Frontend compilation failed' }
Push-Location $root
try {
    foreach ($test in @('MovementClockTest','SelfTest')) {
        & "$jdk\bin\java.exe" "-Djava.io.tmpdir=$stage" -cp $cp "dfhost.frontend.$test" *> "$stage\$test.txt"
        if ($LASTEXITCODE) { throw "$test failed; see $stage\$test.txt" }
        Get-Content "$stage\$test.txt" -Tail 1
    }
} finally { Pop-Location }
$after = @($sources | ForEach-Object { Get-FileHash -LiteralPath $_.FullName })
$baseAfter = @(Get-ChildItem "$hostRoot\classes" -Recurse -File | ForEach-Object { Get-FileHash -LiteralPath $_.FullName })
if ((Compare-Object $before $after -Property Path,Hash) -or (Compare-Object $base $baseAfter -Property Path,Hash)) { throw 'Sources or baseline classes changed during verification' }
$after | Select-Object Path,Hash | ConvertTo-Json | Set-Content "$stage\frontend-source-manifest.json"
$base | Select-Object Path,Hash | ConvertTo-Json | Set-Content "$stage\baseline-class-manifest.json"
Write-Host 'Frontend clock fix staged only. Production processes and classes unchanged.'
