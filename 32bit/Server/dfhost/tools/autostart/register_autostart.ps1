# Register (or remove) the "start the dfhost stack at logon" scheduled task from DfhostStack.xml.
#   .\register_autostart.ps1              register for the current user (asks nothing; stack.ps1 start runs hidden 90 s after logon)
#   .\register_autostart.ps1 -Remove      delete the task
#   .\register_autostart.ps1 -Show        print the task's state and last run result
#   .\register_autostart.ps1 -WithWatchdog   also register "Darkfall\dfhost watchdog": tools\watch_stack.ps1 every 5 minutes (-Once)
# Nothing in this file starts a host; registering only arms the trigger. Run from an elevated prompt only if your account
# cannot create tasks for itself (normally it can).
param(
    [switch] $Remove,
    [switch] $Show,
    [switch] $WithWatchdog
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$taskName = "Darkfall\dfhost stack"
$watchName = "Darkfall\dfhost watchdog"
$xmlPath = "$DfiDfhost\tools\autostart\DfhostStack.xml"

if ($Show) {
    foreach ($t in @($taskName, $watchName)) {
        $info = schtasks /Query /TN $t /V /FO LIST 2>$null
        if ($LASTEXITCODE -eq 0) { $info | Where-Object { $_ -match "TaskName|Status|Last Run|Last Result|Next Run|Task To Run" } } else { Write-Host "$t : not registered" }
    }
    return
}
if ($Remove) {
    foreach ($t in @($taskName, $watchName)) { schtasks /Delete /TN $t /F 2>$null | Out-Null; Write-Host "removed $t (if it existed)" }
    return
}

$user = "$env:USERDOMAIN\$env:USERNAME"
$xml = ((Get-Content $xmlPath -Raw) -replace "USERID", $user).Replace("DFHOST_DIR", $DfiDfhost)
$tmp = Join-Path ([IO.Path]::GetTempPath()) "DfhostStack_$PID.xml"
[IO.File]::WriteAllText($tmp, $xml, [Text.Encoding]::Unicode)
try {
    schtasks /Create /TN $taskName /XML $tmp /F | Out-Null
    Write-Host "registered '$taskName' for $user (logon trigger, 90 s delay, hidden). Test without logging off: schtasks /Run /TN `"$taskName`""
} finally { Remove-Item $tmp -Force -ErrorAction SilentlyContinue }

if ($WithWatchdog) {
    $cmd = "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$DfiDfhost\tools\watch_stack.ps1`" -Once"
    schtasks /Create /TN $watchName /SC MINUTE /MO 5 /TR $cmd /F | Out-Null
    Write-Host "registered '$watchName' (every 5 minutes, one check per run)"
}
