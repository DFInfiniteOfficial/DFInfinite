# Test-phase 3 driver (copy of test_launch_phase2.ps1 + -OverrideUi) (rebuild64 only): starts tools\launch_client64.ps1 (audited: private JDK/config, no network),
# waits -WarmSeconds, then runs -Actions (comma list: "W:3000" hold key ms, "wait:2000", "shot:name"), captures logs
# and screenshots into reports\test_phase3, then kills the JVM and the launcher.
# -Inject: DF64_TEST_INPUT_FILE command file (focus-independent input, see mw_hid.cpp); action "in:key 17 1" appends a command.
# Usage: test_launch_phase2.ps1 -Tag walk1 -WarmSeconds 80 -Actions "shot:start,W:3000,shot:walked,SPACE:150,wait:1500,shot:jump"
param([string]$Tag='launch',[int]$WarmSeconds=80,[string]$Actions='',[int]$TailSeconds=3,[switch]$Inject,[switch]$Jdwp,[string]$JdbScript,[switch]$OverrideUi)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=$DfiRebuild64;$L="$port\reports\test_phase3";New-Item -ItemType Directory -Force $L|Out-Null
$log="$port\reports\sfmiddleware64_standalone.log"
$inj="$port\tmp\df64_test_input.txt"
if($Inject){Set-Content -LiteralPath $inj -Value '' -NoNewline;$env:DF64_TEST_INPUT_FILE=$inj}else{$env:DF64_TEST_INPUT_FILE=$null}
Remove-Item $log,"$port\reports\sfmiddleware64_unimplemented.json" -ErrorAction SilentlyContinue
$la=@('-NoProfile','-File',"$port\tools\launch_client64.ps1",'-Mode','Standalone');if($Jdwp){$la+='-Jdwp'};if($OverrideUi){$la+='-OverrideUi'}
$p=Start-Process -FilePath pwsh -ArgumentList $la -WorkingDirectory $port -RedirectStandardOutput "$L\${Tag}_stdout.log" -RedirectStandardError "$L\${Tag}_stderr.log" -PassThru
$java=$null
for($i=0;$i -lt 30 -and -not $java;$i++){Start-Sleep 1;$java=Get-CimInstance Win32_Process -Filter "Name='java.exe' AND ParentProcessId=$($p.Id)"}
if(-not $java){Write-Output 'java did not start';exit 2}
$jpid=$java.ProcessId;Write-Output "java pid $jpid"
$jdb=$null;if($Jdwp -and $JdbScript){Start-Sleep 5;$jdb=Start-Process -FilePath python -ArgumentList '-I',"$port\tools\jdb_trace.py",$JdbScript,"$L\${Tag}_jdb.log" -PassThru -WindowStyle Hidden}
try{
  Start-Sleep $WarmSeconds
  foreach($a in ($Actions -split ',' | Where-Object {$_})){
    if(-not (Get-Process -Id $jpid -ErrorAction SilentlyContinue)){Write-Output 'client exited';break}
    $k,$v=$a.Split(':',2)
    switch($k.ToLower()){
      'in' {Add-Content -LiteralPath $inj -Value $v}
      'wait' {Start-Sleep -Milliseconds ([int]$v)}
      'refocus' {& "$port\tools\window_probe.ps1" -ProcessId $jpid -Refocus}
      'click' {& "$port\tools\window_probe.ps1" -ProcessId $jpid -Click $v}
      'shot' {& "$port\tools\window_probe.ps1" -ProcessId $jpid -Shot "$L\${Tag}_$v.png"}
      default {& "$port\tools\window_probe.ps1" -ProcessId $jpid -Key $k -HoldMs ([int]$v)}
    }
    Write-Output ("{0:HH:mm:ss.fff} action {1}" -f (Get-Date),$a)
  }
  Start-Sleep $TailSeconds
  $alive=[bool](Get-Process -Id $jpid -ErrorAction SilentlyContinue);Write-Output "alive at end: $alive"
}finally{
  if($jdb){Stop-Process -Id $jdb.Id -Force -ErrorAction SilentlyContinue}
  Get-CimInstance Win32_Process -Filter "Name='jdb.exe'"|Where-Object{$_.CommandLine -like '*8787*'}|ForEach-Object{Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue}
  Stop-Process -Id $jpid -Force -ErrorAction SilentlyContinue;Start-Sleep 1
  Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue;Start-Sleep 1
}
if(Test-Path $log){
  $lines=[IO.File]::ReadAllLines($log)
  if($lines.Count -gt 40000){$keep=$lines[0..19999]+@("... [$($lines.Count) lines; middle cut] ...")+$lines[($lines.Count-15000)..($lines.Count-1)]}else{$keep=$lines}
  [IO.File]::WriteAllLines("$L\${Tag}_sfmiddleware64.log",$keep);Write-Output "middleware log lines: $($lines.Count)"
}
if(Test-Path "$port\reports\sfmiddleware64_unimplemented.json"){Copy-Item "$port\reports\sfmiddleware64_unimplemented.json" "$L\${Tag}_unimplemented.json"}
Get-ChildItem "$port\reports\hs_err_pid*.log" -ErrorAction SilentlyContinue|ForEach-Object{Move-Item $_.FullName $L -Force;Write-Output "JVM crash log $($_.Name)"}
