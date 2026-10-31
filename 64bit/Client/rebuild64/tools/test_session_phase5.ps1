# Test-phase 5 interactive session helper (rebuild64 only): client mode run(1) against the PRIVATE stack
# (rebuild64\server\private_stack.ps1, 127.0.0.1:46000). Same audited launcher (tools\launch_client64.ps1 -Mode Client,
# which writes the lobby block), split into steps so screenshots can be inspected between inputs:
#   test_session_phase4.ps1 -Start [-OverrideUi] [-Account a] [-CharacterId m] -Tag t   launch (input injection on)
#   test_session_phase4.ps1 -In "pos 100 200;button 0 1;button 0 0"                    injector commands (';' separated)
#   test_session_phase4.ps1 -Text "hello"                                               WM_CHAR per character
#   test_session_phase4.ps1 -Shot name                                                  screenshot -> reports\test_phase5/live\<tag>_<name>.png
#   -Session b: a second simultaneous client (own state/input/log files; launch it after the first consumed its lobby block)
#   test_session_phase4.ps1 -Stop                                                       kill JVM + launcher, copy logs as <tag>_*
param([switch]$Start,[switch]$OverrideUi,[string]$Tag='c',[string]$Session='a',[string]$Account='df64dev',[int]$CharacterId=-1,[string]$In,[string]$Text,[string]$Shot,[switch]$Stop,[int]$WaitMs=0)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=$DfiRebuild64;$L="$port\reports\test_phase5/live";New-Item -ItemType Directory -Force $L|Out-Null
$state="$port\tmp\phase5_session_$Session.json";$inj="$port\tmp\df64_test_input_$Session.txt"
$log=if($Session -eq 'a'){"$port\reports\sfmiddleware64_client.log"}else{"$port\reports\sfmiddleware64_client_$Session.log"}
if($Start){
  Set-Content -LiteralPath $inj -Value '' -NoNewline;$env:DF64_TEST_INPUT_FILE=$inj;if($Session -ne 'a'){$env:DF64_TEST_LOG_FILE=$log};$env:DF64_TEST_UI2D_DUMP="$L\${Tag}_ui2d_dump.txt"
  Remove-Item $log,"$port\reports\sfmiddleware64_unimplemented.json" -ErrorAction SilentlyContinue
  $la=@('-NoProfile','-File',"$port\tools\launch_client64.ps1",'-Mode','Client','-Account',$Account,'-CharacterId',$CharacterId);if($OverrideUi){$la+='-OverrideUi'}
  $launchUtc=[DateTime]::UtcNow.ToString("o")
  $p=Start-Process -FilePath pwsh -ArgumentList $la -WorkingDirectory $port -RedirectStandardOutput "$L\${Tag}_stdout.log" -RedirectStandardError "$L\${Tag}_stderr.log" -PassThru -WindowStyle Hidden
  $java=$null;for($i=0;$i -lt 30 -and -not $java;$i++){Start-Sleep 1;$java=Get-CimInstance Win32_Process -Filter "Name='java.exe' AND ParentProcessId=$($p.Id)"}
  if(-not $java){Write-Output 'java did not start';Get-Content "$L\${Tag}_stderr.log" -ErrorAction SilentlyContinue;exit 2}
  @{tag=$Tag;launcher=$p.Id;java=$java.ProcessId;launchUtc=$launchUtc}|ConvertTo-Json|Set-Content $state;Write-Output "started java $($java.ProcessId) tag $Tag";exit 0
}
$s=Get-Content $state|ConvertFrom-Json
if($In){foreach($c in ($In -split ';')){Add-Content -LiteralPath $inj -Value $c.Trim();Start-Sleep -Milliseconds 120}}
if($Text){foreach($ch in $Text.ToCharArray()){Add-Content -LiteralPath $inj -Value ("char "+[int]$ch);Start-Sleep -Milliseconds 60}}
if($WaitMs){Start-Sleep -Milliseconds $WaitMs}
if($Shot){& "$port\tools\window_probe.ps1" -ProcessId $s.java -Shot "$L\$($s.tag)_$Shot.png"}
if($Stop){
  Stop-Process -Id $s.java -Force -ErrorAction SilentlyContinue;Start-Sleep 1;Stop-Process -Id $s.launcher -Force -ErrorAction SilentlyContinue;Start-Sleep 1
  if(Test-Path $log){Copy-Item $log "$L\$($s.tag)_sfmiddleware64.log"}
  if(Test-Path "$port\reports\sfmiddleware64_unimplemented.json"){Copy-Item "$port\reports\sfmiddleware64_unimplemented.json" "$L\$($s.tag)_unimplemented.json"}
  Get-ChildItem "$port\reports\hs_err_pid*.log" -ErrorAction SilentlyContinue|ForEach-Object{Move-Item $_.FullName $L -Force;Write-Output "JVM crash log $($_.Name)"}
  Remove-Item $state;Write-Output 'stopped'
}
