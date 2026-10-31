# Registers the two per-user scheduled tasks with schtasks.exe + XML (no admin, works over SSH where the
# ScheduledTasks cmdlets are denied). Run on the second PC as the GameServer user:
#   powershell -ExecutionPolicy Bypass -File register_tasks.ps1 [-Remove]
# DFI-LlamaServer : local model server (idle = no GPU work, model unloads after 10 min idle)
# DFI-Logwatch    : the watcher loop (every 60 s)
# Both: at logon (after a short delay) AND a time trigger every 5 minutes (starts it again if it died). A second copy is refused (IgnoreNew + lock file),
# so a crashed process is started again within 5 minutes; "restart on failure" covers quick failures.
param([switch]$Remove)
$base = Join-Path $env:USERPROFILE 'logwatch'
$me = (& whoami.exe).Trim()
$names = 'DFI-LlamaServer', 'DFI-Logwatch'
foreach ($n in $names) { & schtasks.exe /delete /f /tn $n 2>$null | Out-Null }
if ($Remove) { Get-Process -Name llama-server -ErrorAction SilentlyContinue | Stop-Process -Force; 'removed'; return }
New-Item -ItemType Directory -Force (Join-Path $base 'data') | Out-Null

function Register($name, $cmdfile, $delay) {
    $vbs = Join-Path $base 'app\install\hidden.vbs'
    $arg = '//B //Nologo &quot;' + $vbs + '&quot; &quot;' + $cmdfile + '&quot;'
    $xml = @"
<?xml version="1.0" encoding="UTF-16"?>
<Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
  <RegistrationInfo><Description>$name (DFI logwatch, per-user, read-only watcher)</Description></RegistrationInfo>
  <Triggers>
    <LogonTrigger>
      <Enabled>true</Enabled>
      <UserId>$me</UserId>
      <Delay>$delay</Delay>
    </LogonTrigger>
    <TimeTrigger>
      <StartBoundary>2026-01-01T00:00:00</StartBoundary>
      <Repetition><Interval>PT5M</Interval></Repetition>
      <Enabled>true</Enabled>
    </TimeTrigger>
  </Triggers>
  <Principals><Principal id="A"><UserId>$me</UserId><LogonType>InteractiveToken</LogonType><RunLevel>LeastPrivilege</RunLevel></Principal></Principals>
  <Settings>
    <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>
    <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>
    <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
    <StartWhenAvailable>true</StartWhenAvailable>
    <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>
    <RestartOnFailure><Interval>PT1M</Interval><Count>99</Count></RestartOnFailure>
    <Enabled>true</Enabled>
  </Settings>
  <Actions Context="A"><Exec><Command>wscript.exe</Command><Arguments>$arg</Arguments></Exec></Actions>
</Task>
"@
    $f = Join-Path $env:TEMP "$name.xml"
    $xml | Out-File -Encoding Unicode $f
    & schtasks.exe /create /f /tn $name /xml $f
    Remove-Item $f
}
Register 'DFI-LlamaServer' (Join-Path $base 'app\install\run_llama.cmd') 'PT20S'
Register 'DFI-Logwatch' (Join-Path $base 'app\install\run_watcher.cmd') 'PT45S'
foreach ($n in $names) { & schtasks.exe /run /tn $n }
& schtasks.exe /query /fo table | Select-String 'DFI-'
