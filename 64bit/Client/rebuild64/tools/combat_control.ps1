param([Parameter(Mandatory=$true)][string]$Command)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=$DfiRebuild64
$env:TEMP="$port\tmp";$env:TMP=$env:TEMP
$cp="$port\out\java_launcher;$port\toolchain\jdk8\lib\tools.jar;$port\out\java_client;$DfiClient64\Build\All\test1048.jar"
& "$port\toolchain\jdk8\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$port\tmp" "-Ddf64.port=$port" "-XX:ErrorFile=$port\reports\hs_err_control_%p.log" -cp $cp CombatClientControl $Command
if($LASTEXITCODE -ne 0){throw "Client control failed $LASTEXITCODE"}
