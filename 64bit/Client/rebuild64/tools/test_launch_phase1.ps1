# Test-phase driver: starts tools\launch_client64.ps1 (audited: private JDK/config, no network), waits, captures the
# middleware log, Java stdout/stderr and a window screenshot into reports\test_phase1, optionally holds a key, then kills
# the JVM. Usage: test_launch_phase1.ps1 -Tag launch2 -Seconds 60 [-Key W -HoldMs 3000]
param([string]$Tag='launch',[int]$Seconds=60,[string]$Key,[int]$HoldMs=3000)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=$DfiRebuild64;$L="$port\reports\test_phase1";New-Item -ItemType Directory -Force $L|Out-Null
$log="$port\reports\sfmiddleware64_standalone.log"
Remove-Item $log,"$port\reports\sfmiddleware64_unimplemented.json" -ErrorAction SilentlyContinue
$p=Start-Process -FilePath pwsh -ArgumentList '-NoProfile','-File',"$port\tools\launch_client64.ps1",'-Mode','Standalone' -WorkingDirectory $port -RedirectStandardOutput "$L\${Tag}_stdout.log" -RedirectStandardError "$L\${Tag}_stderr.log" -PassThru
$java=$null
for($i=0;$i -lt 30 -and -not $java;$i++){Start-Sleep 1;$java=Get-CimInstance Win32_Process -Filter "Name='java.exe' AND ParentProcessId=$($p.Id)"}
if(-not $java){Write-Output 'java did not start';exit 2}
$jpid=$java.ProcessId;Write-Output "java pid $jpid"
$half=[int]($Seconds/2);Start-Sleep $half
if(Get-Process -Id $jpid -ErrorAction SilentlyContinue){& "$port\tools\window_probe.ps1" -ProcessId $jpid -Shot "$L\${Tag}_a.png" -Info}
if($Key -and (Get-Process -Id $jpid -ErrorAction SilentlyContinue)){& "$port\tools\window_probe.ps1" -ProcessId $jpid -Key $Key -HoldMs $HoldMs}
Start-Sleep ($Seconds-$half)
$alive=[bool](Get-Process -Id $jpid -ErrorAction SilentlyContinue)
if($alive){& "$port\tools\window_probe.ps1" -ProcessId $jpid -Shot "$L\${Tag}_b.png" -Info}
Write-Output "alive at end: $alive"
Stop-Process -Id $jpid -Force -ErrorAction SilentlyContinue;Start-Sleep 1
Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue;Start-Sleep 1
if(Test-Path $log){
  $lines=[IO.File]::ReadAllLines($log)
  if($lines.Count -gt 20000){$keep=$lines[0..9999]+@("... [$($lines.Count) lines; middle cut] ...")+$lines[($lines.Count-5000)..($lines.Count-1)]}else{$keep=$lines}
  [IO.File]::WriteAllLines("$L\${Tag}_sfmiddleware64.log",$keep);Write-Output "middleware log lines: $($lines.Count)"
}
if(Test-Path "$port\reports\sfmiddleware64_unimplemented.json"){Copy-Item "$port\reports\sfmiddleware64_unimplemented.json" "$L\${Tag}_unimplemented.json"}
Get-ChildItem "$port\reports\hs_err_pid*.log" -ErrorAction SilentlyContinue|ForEach-Object{Copy-Item $_.FullName $L;Write-Output "JVM crash log $($_.Name)"}
