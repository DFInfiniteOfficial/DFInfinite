# Test-phase 6 interactive session helper (rebuild64 only): client mode run(1) against the PRIVATE stack
# (rebuild64\server\private_stack.ps1, 127.0.0.1:46000). Same audited launcher (tools\launch_client64.ps1 -Mode Client,
# which writes the lobby block), split into steps so screenshots can be inspected between inputs:
#   test_session_phase6.ps1 -Start [-OverrideUi] [-Account a] [-CharacterId m] -Tag t   launch (input injection on)
#   test_session_phase6.ps1 -In "pos 100 200;button 0 1;button 0 0"                    injector commands (';' separated)
#   test_session_phase6.ps1 -Text "hello"                                               WM_CHAR per character
#   test_session_phase6.ps1 -Shot name                                                  screenshot -> reports\test_phase6/live\<tag>_<name>.png
#   -Session b: a second simultaneous client (own state/input/log files; launch it after the first consumed its lobby block)
#   test_session_phase6.ps1 -Stop                                                       stop JVM + launcher (verified PIDs), copy logs as <tag>_<launch>_*
# [audit3 W2-E 2026-10-27] L4-06: -Start archives an existing client log (live\archived_<lastWriteUtc>_*) instead of deleting it;
#   stdout/stderr and the -Stop copies carry the launch time. L4-07: DF64_* variables go to the launched child only (the
#   caller's environment is restored, every DF64_* the child gets is set explicitly). Own injector file
#   tmp\df64_test_input_phase6_<session>.txt. L4-08: -Stop kills a PID only when Win32_Process shows the expected name, command
#   line and a CreationDate matching launchUtc; a state file whose processes are gone is removed (also on -Start).
#   -TestLauncher <ps1> (TEST ONLY): a stand-in for tools\launch_client64.ps1 that never opens a game window.
param([switch]$Start,[switch]$OverrideUi,[switch]$Jdwp,[switch]$ManualInput,[string]$Tag='c',[string]$Session='a',[string]$Account='df64dev',[int]$CharacterId=-1,[string]$In,[string]$Text,[string]$Shot,[switch]$Stop,[int]$WaitMs=0,[string]$TestLauncher='')
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=$DfiRebuild64;$L="$port\reports\test_phase6\live";New-Item -ItemType Directory -Force $L|Out-Null
if($Session -notmatch '^[A-Za-z0-9_]{1,16}$'){throw 'bad -Session'};if($Tag -notmatch '^[A-Za-z0-9_.-]{1,64}$'){throw 'bad -Tag'}
$state="$port\tmp\phase6_session_$Session.json"
$log=if($Session -eq 'a'){"$port\reports\sfmiddleware64_client.log"}else{"$port\reports\sfmiddleware64_client_$Session.log"}
$unimpl="$port\reports\sfmiddleware64_unimplemented.json"
$DF64=@('DF64_TEST_INPUT_FILE','DF64_TEST_LOG_FILE','DF64_TEST_UI2D_DUMP','DF64_UNITY_MIRROR','DF64_RENDER_BACKEND','DF64_UNITY_PLAYER','DF64_UNITY_MIRROR_ONLY','DF64_UNITY_MIRROR_UI')
# launchUtc comes back from ConvertFrom-Json as a UTC DateTime (pwsh 7) or as the ISO string (pwsh 5 / fresh value)
function Utc($v){if($v -is [DateTime]){$v.ToUniversalTime()}else{[DateTime]::Parse([string]$v,[Globalization.CultureInfo]::InvariantCulture,[Globalization.DateTimeStyles]::RoundtripKind).ToUniversalTime()}}
function Stamp($iso){(Utc $iso).ToString('yyyyMMddTHHmmssZ')}
# a PID is ours only if the process has the expected name + command line and was created in [launchUtc-before, launchUtc+after]
function Verified($procId,[string]$name,$launchUtc,[double]$before,[double]$after,[string]$cmdLike){
  if(-not $procId){return $null}
  $p=Get-CimInstance Win32_Process -Filter "ProcessId=$([int]$procId)" -ErrorAction SilentlyContinue
  if(-not $p -or $p.Name -ne $name -or -not $launchUtc){return $null}
  $t0=Utc $launchUtc
  $d=($p.CreationDate.ToUniversalTime()-$t0).TotalSeconds
  if($d -lt -$before -or $d -gt $after){return $null}
  if($cmdLike -and ($p.CommandLine -notlike $cmdLike)){return $null}
  return $p
}
function SessionProcs($s){
  $lp=Verified $s.launcher 'pwsh.exe' $s.launchUtc 5 15 '*launch_client64*'
  $jp=Verified $s.java 'java.exe' $s.launchUtc 5 90 $(if($s.javaLike){$s.javaLike}else{'*spenefett.SFMainClient*'})
  return @{launcher=$lp;java=$jp}
}
function Archive([string]$f,[string]$suffix){
  if(Test-Path -LiteralPath $f){$st=(Get-Item -LiteralPath $f).LastWriteTimeUtc.ToString('yyyyMMddTHHmmssZ')
    $dst="$L\archived_${st}_$suffix";$n=1;while(Test-Path -LiteralPath $dst){$dst="$L\archived_${st}_${n}_$suffix";$n++}
    try{Move-Item -LiteralPath $f -Destination $dst;Write-Output "archived $f -> $dst"}catch{Write-Output "could not archive $f (in use?): $($_.Exception.Message)";throw}}
}
if($Start){
  if(Test-Path -LiteralPath $state){$old=Get-Content -LiteralPath $state|ConvertFrom-Json;$pp=SessionProcs $old
    if($pp.java -or $pp.launcher){throw "session $Session is still running (tag $($old.tag)); -Stop it first"}
    Remove-Item -LiteralPath $state;Write-Output "removed stale state file $state (its processes are gone)"}
  $launchUtc=[DateTime]::UtcNow.ToString("o");$stamp=Stamp $launchUtc
  $inj="$port\tmp\df64_test_input_phase6_$Session.txt"
  Archive $log 'sfmiddleware64.log'
  if($Session -eq 'a'){Archive $unimpl 'unimplemented.json'}
  Set-Content -LiteralPath $inj -Value '' -NoNewline
  # exactly the DF64_* set this client gets (everything else DF64_* is removed for the child)
  $childEnv=@{DF64_TEST_INPUT_FILE=$(if($ManualInput){$null}else{$inj});DF64_TEST_LOG_FILE=$(if($Session -ne 'a'){$log}else{$null});DF64_TEST_UI2D_DUMP="$L\${Tag}_${stamp}_ui2d_dump.txt"}
  $launcher=if($TestLauncher){[IO.Path]::GetFullPath($TestLauncher)}else{"$port\tools\launch_client64.ps1"}
  $la=@('-NoProfile','-File',$launcher,'-Mode','Client','-Account',$Account,'-CharacterId',$CharacterId);if($OverrideUi){$la+='-OverrideUi'};if($Jdwp){$la+='-Jdwp'}
  $saved=@{};foreach($e in @(Get-ChildItem env: | Where-Object{$_.Name -like 'DF64_*'})){$saved[$e.Name]=$e.Value;Remove-Item "env:$($e.Name)"}
  try{
    foreach($k in $childEnv.Keys){if($null -ne $childEnv[$k]){Set-Item "env:$k" $childEnv[$k]}}
    $p=Start-Process -FilePath pwsh -ArgumentList $la -WorkingDirectory $port -RedirectStandardOutput "$L\${Tag}_${stamp}_stdout.log" -RedirectStandardError "$L\${Tag}_${stamp}_stderr.log" -PassThru -WindowStyle Hidden
  }finally{
    foreach($k in $DF64+@($childEnv.Keys)){Remove-Item "env:$k" -ErrorAction SilentlyContinue}
    foreach($k in $saved.Keys){Set-Item "env:$k" $saved[$k]}
  }
  $java=$null;for($i=0;$i -lt 30 -and -not $java;$i++){Start-Sleep 1;$java=Get-CimInstance Win32_Process -Filter "Name='java.exe' AND ParentProcessId=$($p.Id)"}
  if(-not $java){Write-Output 'java did not start';Get-Content "$L\${Tag}_${stamp}_stderr.log" -ErrorAction SilentlyContinue;exit 2}
  @{tag=$Tag;launcher=$p.Id;java=$java.ProcessId;launchUtc=$launchUtc;stamp=$stamp;inj=$inj;log=$log;manualInput=[bool]$ManualInput}|ConvertTo-Json|Set-Content $state;Write-Output "started java $($java.ProcessId) tag $Tag";exit 0
}
if(-not(Test-Path -LiteralPath $state)){throw "no session $Session ($state missing)"}
$s=Get-Content -LiteralPath $state|ConvertFrom-Json
$inj=if($s.inj){$s.inj}else{"$port\tmp\df64_test_input_$Session.txt"}   # state files written before audit3
if($s.log){$log=$s.log}
$stamp=if($s.stamp){$s.stamp}elseif($s.launchUtc){Stamp $s.launchUtc}else{'nolaunch'}
if(($In -or $Text) -and $s.manualInput){throw "Manual-input client: use physical keyboard/mouse. Injection is disabled."}
if($In -or $Text){& "$port\tools\window_probe.ps1" -ProcessId $s.java -Refocus | Out-Null;Start-Sleep -Milliseconds 150}
if($In){foreach($c in ($In -split ';')){Add-Content -LiteralPath $inj -Value $c.Trim();Start-Sleep -Milliseconds 120}}
if($Text){foreach($ch in $Text.ToCharArray()){Add-Content -LiteralPath $inj -Value ("char "+[int]$ch);Start-Sleep -Milliseconds 60}}
if($WaitMs){Start-Sleep -Milliseconds $WaitMs}
if($Shot){& "$port\tools\window_probe.ps1" -ProcessId $s.java -Shot "$L\$($s.tag)_$Shot.png"}
if($Stop){
  $pp=SessionProcs $s
  if($pp.java){Stop-Process -Id $pp.java.ProcessId -Force -ErrorAction SilentlyContinue;Start-Sleep 1;Write-Output "stopped java $($pp.java.ProcessId)"}
  elseif($s.java){Write-Output "java $($s.java): not running or not this session's process (name/start time/command line differ) - left alone"}
  $pp=SessionProcs $s
  if($pp.launcher){Stop-Process -Id $pp.launcher.ProcessId -Force -ErrorAction SilentlyContinue;Start-Sleep 1;Write-Output "stopped launcher $($pp.launcher.ProcessId)"}
  elseif($s.launcher){Write-Output "launcher $($s.launcher): not running or not this session's process - left alone"}
  if(Test-Path -LiteralPath $log){Copy-Item -LiteralPath $log "$L\$($s.tag)_${stamp}_sfmiddleware64.log"}
  if(Test-Path -LiteralPath $unimpl){Copy-Item -LiteralPath $unimpl "$L\$($s.tag)_${stamp}_unimplemented.json"}
  Get-ChildItem "$port\reports\hs_err_pid*.log" -ErrorAction SilentlyContinue|ForEach-Object{Move-Item $_.FullName $L -Force;Write-Output "JVM crash log $($_.Name)"}
  Remove-Item -LiteralPath $state;Write-Output 'stopped'
}
