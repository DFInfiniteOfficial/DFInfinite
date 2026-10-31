param([switch]$BuildRuntime,[string]$Server='',[string]$Classes='')   # -Server default: 64bit\Server\server
# GankTimerClock unit tests (pure clock mapping incl. the configurable release delay of audit3 W2-B + the actual proxy 418 gmw
# codec); -BuildRuntime also recompiles GankTimerClock.class and FrontendHost*.class (Java 6 format) into -Classes
# (default <Server>\classes - only do that with the private Frontend stopped).
#   tools\test_gank_clock.ps1 -Server 64bit\Client\rebuild64\out\server_r1   (tests the staged round-1 sources/classes)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$server=if($Server){[IO.Path]::GetFullPath($Server)}else{Join-Path $DfiServer64 'server'}
if(-not $Classes){$Classes="$server\classes"}
$port=$DfiRebuild64
$env:TEMP="$port\tmp";$env:TMP=$env:TEMP
$java="$port\toolchain\jdk8\bin\java.exe"
$javac="$port\toolchain\jdk8\bin\javac.exe"
$jar="$DfiClient64\Build\All\test1048.jar"
$out="$server\out\gank_clock"
New-Item -ItemType Directory -Force $out | Out-Null
& $javac -nowarn -encoding UTF-8 -cp "$Classes;$jar" -d $out "$server\src\dfhost\frontend\GankTimerClock.java" "$server\src\dfhost\frontend\GankTimerClockTest.java"
if($LASTEXITCODE -ne 0){throw 'GankTimerClock test compilation failed'}
& $java -XX:-UsePerfData "-Djava.io.tmpdir=$env:TEMP" "-Ddfhost.proxy.catalogDir=$DfiServer64\catalog" -cp "$out;$Classes;$jar" dfhost.frontend.GankTimerClockTest
if($LASTEXITCODE -ne 0){throw 'GankTimerClock tests failed'}
if($BuildRuntime){
    & $javac -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$DfiClient64\jre\lib\rt.jar;$DfiClient64\jre\lib\jsse.jar" -cp "$Classes;$jar" -d "$Classes" "$server\src\dfhost\frontend\GankTimerClock.java" "$server\src\dfhost\frontend\FrontendHost.java"
    if($LASTEXITCODE -ne 0){throw 'GankTimerClock/FrontendHost runtime compilation failed'}
    Write-Output "Runtime GankTimerClock.class and FrontendHost*.class rebuilt in $Classes (Java 6 format). Restart that Frontend to load them."
}
