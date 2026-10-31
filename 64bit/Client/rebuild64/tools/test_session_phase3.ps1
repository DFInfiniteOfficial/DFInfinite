# Test-phase 3 interactive session helper (rebuild64 only). Same audited launcher as test_launch_phase3.ps1, but split
# into steps so screenshots can be inspected between inputs:
#   test_session_phase3.ps1 -Start [-OverrideUi]      launch (input injection on), write tmp\phase3_session.json
#   test_session_phase3.ps1 -In "pos 100 200"         append injector commands (';' separated)
#   test_session_phase3.ps1 -Shot name                screenshot -> reports\test_phase3\<tag>_<name>.png
#   test_session_phase3.ps1 -Stop                     kill JVM + launcher, copy logs as <tag>_*
param([switch]$Start,[switch]$OverrideUi,[string]$Tag='s',[string]$In,[string]$Shot,[switch]$Stop,[int]$WaitMs=0)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=$DfiRebuild64;$L="$port\reports\test_phase3";New-Item -ItemType Directory -Force $L|Out-Null
$state="$port\tmp\phase3_session.json";$inj="$port\tmp\df64_test_input.txt";$log="$port\reports\sfmiddleware64_standalone.log"
if($Start){
  Set-Content -LiteralPath $inj -Value '' -NoNewline;$env:DF64_TEST_INPUT_FILE=$inj;$env:DF64_TEST_UI2D_DUMP="$L\${Tag}_ui2d_dump.txt"
  Remove-Item $log,"$port\reports\sfmiddleware64_unimplemented.json" -ErrorAction SilentlyContinue
  $la=@('-NoProfile','-File',"$port\tools\launch_client64.ps1",'-Mode','Standalone');if($OverrideUi){$la+='-OverrideUi'}
  $p=Start-Process -FilePath pwsh -ArgumentList $la -WorkingDirectory $port -RedirectStandardOutput "$L\${Tag}_stdout.log" -RedirectStandardError "$L\${Tag}_stderr.log" -PassThru -WindowStyle Hidden
  $java=$null;for($i=0;$i -lt 30 -and -not $java;$i++){Start-Sleep 1;$java=Get-CimInstance Win32_Process -Filter "Name='java.exe' AND ParentProcessId=$($p.Id)"}
  if(-not $java){Write-Output 'java did not start';exit 2}
  @{tag=$Tag;launcher=$p.Id;java=$java.ProcessId}|ConvertTo-Json|Set-Content $state;Write-Output "started java $($java.ProcessId) tag $Tag";exit 0
}
$s=Get-Content $state|ConvertFrom-Json
if($In){foreach($c in ($In -split ';')){Add-Content -LiteralPath $inj -Value $c.Trim();Start-Sleep -Milliseconds 120}}
if($WaitMs){Start-Sleep -Milliseconds $WaitMs}
if($Shot){& "$port\tools\window_probe.ps1" -ProcessId $s.java -Shot "$L\$($s.tag)_$Shot.png"}
if($Stop){
  Stop-Process -Id $s.java -Force -ErrorAction SilentlyContinue;Start-Sleep 1;Stop-Process -Id $s.launcher -Force -ErrorAction SilentlyContinue;Start-Sleep 1
  if(Test-Path $log){Copy-Item $log "$L\$($s.tag)_sfmiddleware64.log"}
  if(Test-Path "$port\reports\sfmiddleware64_unimplemented.json"){Copy-Item "$port\reports\sfmiddleware64_unimplemented.json" "$L\$($s.tag)_unimplemented.json"}
  Get-ChildItem "$port\reports\hs_err_pid*.log" -ErrorAction SilentlyContinue|ForEach-Object{Move-Item $_.FullName $L -Force;Write-Output "JVM crash log $($_.Name)"}
  Remove-Item $state;Write-Output 'stopped'
}
