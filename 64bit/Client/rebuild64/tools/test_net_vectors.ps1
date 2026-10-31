# Chunk E codec check: dfnet_tests (KATs + deterministic vectors) and the same vectors from the dfhost reference
# classes (tests\df64\NetVectors.java against rebuild64\server\classes). Both files must be byte-identical.
# Offline: no socket, no server process.
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=$DfiRebuild64
$jdk="$port\toolchain\jdk8\bin"
$tmp="$port\tmp";$env:TEMP=$tmp;$env:TMP=$tmp;$env:JAVA_TOOL_OPTIONS=$null;$env:_JAVA_OPTIONS=$null
Push-Location -LiteralPath $port
try{
  & "$port\out\native\Release\dfnet_tests.exe" "$port\reports\net_vectors_cpp.txt"
  if($LASTEXITCODE -ne 0){throw 'dfnet_tests failed'}
  New-Item -ItemType Directory -Force "$port\out\java_net"|Out-Null
  & "$jdk\javac.exe" '-J-XX:-UsePerfData' -nowarn -encoding UTF-8 -source 8 -target 8 -cp "$DfiServer64\server\classes" -d "$port\out\java_net" "$port\tests\df64\NetVectors.java"
  if($LASTEXITCODE -ne 0){throw 'NetVectors compile failed'}
  & "$jdk\java.exe" '-XX:-UsePerfData' "-Djava.io.tmpdir=$tmp" -cp "$port\out\java_net;$DfiServer64\server\classes" df64.NetVectors "$port\reports\net_vectors_java.txt"
  if($LASTEXITCODE -ne 0){throw 'NetVectors failed'}
  $a=Get-FileHash "$port\reports\net_vectors_cpp.txt";$b=Get-FileHash "$port\reports\net_vectors_java.txt"
  if($a.Hash -ne $b.Hash){Compare-Object (Get-Content "$port\reports\net_vectors_cpp.txt") (Get-Content "$port\reports\net_vectors_java.txt")|Select-Object -First 10|Format-Table|Out-String|Write-Output;throw 'net vectors differ from the dfhost reference'}
  Write-Output "net vectors identical to the dfhost reference ($((Get-Content "$port\reports\net_vectors_cpp.txt").Count) lines, SHA-256 $($a.Hash))"
}finally{Pop-Location}
