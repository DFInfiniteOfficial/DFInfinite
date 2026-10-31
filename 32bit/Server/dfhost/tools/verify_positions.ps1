# Compile and test in isolation. Does not start/stop the stack, launch the game, or replace production classes.
param([string]$Jdk = '')   # JDK 8 home; default DFI_JDK8 from dfi.local.env, else auto-detected (dfi_paths.ps1)
$ErrorActionPreference = 'Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if (-not $Jdk) { $Jdk = Get-DfiJdk8 }
if (-not $Jdk -or -not (Test-Path "$Jdk\bin\javac.exe")) { throw "no JDK 8 found: set DFI_JDK8 in $DfiRoot\dfi.local.env (see dfi.local.env.example) or pass -Jdk" }
$hostRoot = $DfiDfhost
$projectRoot = $DfiGame32
$stage = Join-Path $hostRoot 'verify_positions'
$stageClasses = Join-Path $stage 'classes'
New-Item -ItemType Directory -Force -Path $stageClasses | Out-Null
$sources = @(Get-ChildItem (Join-Path $hostRoot 'src') -Recurse -Filter '*.java' | Sort-Object FullName)
$before = @($sources | ForEach-Object { Get-FileHash -Algorithm SHA256 -LiteralPath $_.FullName })
$jar = Join-Path $projectRoot 'Build\All\test1048.jar'
& "$Jdk\bin\javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath (Join-Path $projectRoot 'jre\lib\rt.jar') -cp $jar -d $stageClasses @($sources.FullName)
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
$cp = "$stageClasses;$jar"
Push-Location $projectRoot
try {
    $cases = @(
        @{name='sensor'; main='dfhost.services.SelfTest'; args=@('positions'); props=@()},
        @{name='movement'; main='dfhost.services.MovementTest'; args=@(); props=@()},
        @{name='authority'; main='dfhost.services.MovementTest'; args=@('ai'); props=@('-Ddfhost.nodeId=400')},
        @{name='wire'; main='dfhost.cluster.PosData'; args=@(); props=@()},
        @{name='clock'; main='dfhost.frontend.MovementClockTest'; args=@(); props=@()},
        @{name='frontend'; main='dfhost.frontend.SelfTest'; args=@(); props=@()}
    )
    foreach ($case in $cases) {
        $resultFile = Join-Path $stage "$($case.name)-tests.txt"
        $testArgs = @("-Djava.io.tmpdir=$stage", "-Ddfhost.log=$stage\$($case.name).log") + $case.props + @('-cp', $cp, $case.main) + $case.args
        & "$Jdk\bin\java.exe" @testArgs *> $resultFile
        if ($LASTEXITCODE -ne 0) { throw "Test $($case.name) failed; see $resultFile" }
        Get-Content -LiteralPath $resultFile -Tail 1
    }
} finally { Pop-Location }
$after = @($sources | ForEach-Object { Get-FileHash -Algorithm SHA256 -LiteralPath $_.FullName })
if (Compare-Object $before $after -Property Path,Hash) { throw 'Sources changed during verification; rebuild before deployment' }
$after | Select-Object Path,Hash | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $stage 'source-manifest.json') -Encoding UTF8
Write-Host "Verified build staged at $stageClasses. Production classes and processes are untouched."
