param([switch]$BuildRuntime)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$server=Join-Path $DfiServer64 "server"
$port=$DfiRebuild64
$env:TEMP="$port\tmp";$env:TMP=$env:TEMP
$java="$port\toolchain\jdk8\bin\java.exe"
$javac="$port\toolchain\jdk8\bin\javac.exe"
$out="$server\out\movement_clock"
New-Item -ItemType Directory -Force $out,"$server\reports\movement_clock" | Out-Null
& $javac -Xlint:all -Werror -d $out "$server\src\dfhost\frontend\MovementClock.java" "$server\src\dfhost\frontend\MovementClockTest.java"
if($LASTEXITCODE -ne 0){throw 'MovementClock test compilation failed'}
& $java -XX:-UsePerfData "-Djava.io.tmpdir=$env:TEMP" -cp $out dfhost.frontend.MovementClockTest
if($LASTEXITCODE -ne 0){throw 'MovementClock tests failed'}
if($BuildRuntime){
    & $javac -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$DfiClient64\jre\lib\rt.jar;$DfiClient64\jre\lib\jsse.jar" -d "$server\classes" "$server\src\dfhost\frontend\MovementClock.java"
    if($LASTEXITCODE -ne 0){throw 'MovementClock runtime compilation failed'}
    Write-Output 'Private runtime MovementClock.class rebuilt (Java 6 format). Restart the private Frontend to load it.'
}
