# Private relation-test stack on 38xxx ports (copy of 32bit\Server\dfhost\tools\questtest_stack.ps1 with other ports,
# the installed classes and -Ddfhost.reltest=1 on every JVM). Never touches the live 31xxx stack.
#   powershell -NoProfile -ExecutionPolicy Bypass -File reltest_stack.ps1 start|stop|status
param([Parameter(Position = 0)] [ValidateSet("start", "stop", "status")] [string] $Action = "status")
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$root = $DfiGame32; $here = $DfiDfhost
$java = "$(Get-DfiJdk8)\bin\java.exe"; if (-not (Test-Path $java)) { throw "no JDK 8 found: set DFI_JDK8 in $DfiRoot\dfi.local.env (see dfi.local.env.example)" }
$cp = "$here\classes;$root\Build\All\test1048.jar"; $data = "$root\data"; $dev = "$root\data\dev"   # installed classes; logs to data\*_reltest.log
New-Item -ItemType Directory -Force -Path $data | Out-Null
$mark = "-Ddfhost.reltest=1"
function HostArgs($mode, $node, $serverNode, $listen, $peers, $log, $config, $extra, $heap = "2048m") {
    $a = @("-Xmx$heap", $mark, "-Ddfhost.mode=$mode", "-Ddfhost.nodeId=$node", "-Ddfhost.serverNodeId=$serverNode",
           "-Ddfhost.javaConfig=xml-files/config/$config", "-Ddfhost.maxTicks=300000", "-Ddfhost.log=$data\$log",
           "-Ddfhost.requestHandler=dfhost.services.NativeServices")
    if ($listen) { $a += "-Ddfhost.listenPort=$listen" }
    if ($peers)  { $a += "-Ddfhost.peers=$peers" }
    $a += $extra; $a += @("-cp", $cp, "dfhost.quests.QuestMain"); return $a
}
$hosts = [ordered]@{
    dbgate = @{ match = "dfhost\.reltest=1 .*DbGateHost"; cwd = $root; log = "dbgate_reltest.log"
                args = @($mark, "-cp", $cp, "dfhost.dbgate.DbGateHost", "listen=38104", "dir=$here\dbgate_questtest", "log=$data\dbgate_reltest.log") }
    stats  = @{ match = "dfhost\.reltest=1 .*dfhost\.nodeId=102 "; cwd = $dev; log = "dfhost_gl102_reltest.log"
                args = (HostArgs 15 102 102 "38102,38103,38105" "1=127.0.0.1:38002,104=127.0.0.1:38104,103=127.0.0.1:38104" "dfhost_gl102_reltest.log" "configuration_server_dfhost_stats.xml" @()) }
    gl     = @{ match = "dfhost\.reltest=1 .*dfhost\.nodeId=300 "; cwd = $dev; log = "dfhost_gl_reltest.log"
                args = (HostArgs 9 300 300 "38300,38301" "1=127.0.0.1:38001,104=127.0.0.1:38104,103=127.0.0.1:38104,102=127.0.0.1:38102" "dfhost_gl_reltest.log" "configuration_server_dfhost.xml" @("-Ddfhost.services.relationDiag=true", "-Ddfhost.services.relationDiagMs=30000") "3g") }
    gld    = @{ match = "dfhost\.reltest=1 .*dfhost\.nodeId=101 "; cwd = $dev; log = "dfhost_gld_reltest.log"
                args = (HostArgs 10 101 300 "38101" "300=127.0.0.1:38300,102=127.0.0.1:38103,104=127.0.0.1:38104,103=127.0.0.1:38104" "dfhost_gld_reltest.log" "configuration_server_dfhost_gld.xml" @("-Ddfhost.gameLogicNodes=300")) }
}
function Procs($h) { Get-CimInstance Win32_Process -Filter "name='java.exe'" | Where-Object { $_.CommandLine -match $h.match } }
switch ($Action) {
    "start" { foreach ($n in $hosts.Keys) { $h = $hosts[$n]; if (Procs $h) { Write-Host "$n already running"; continue }
                $console = "$data\" + [IO.Path]::GetFileNameWithoutExtension($h.log) + "_console.log"
                $p = Start-Process -FilePath $java -ArgumentList $h.args -WorkingDirectory $h.cwd -WindowStyle Hidden -PassThru -RedirectStandardOutput $console -RedirectStandardError "$console.err"
                Write-Host ("started {0,-6} pid {1}" -f $n, $p.Id); Start-Sleep -Seconds 4 } }
    "stop"  { $names = @($hosts.Keys); [array]::Reverse($names); foreach ($n in $names) { foreach ($p in Procs $hosts[$n]) { Stop-Process -Id $p.ProcessId -Force; Write-Host ("stopped {0,-6} pid {1}" -f $n, $p.ProcessId) } } }
    "status" { foreach ($n in $hosts.Keys) { $ps = @(Procs $hosts[$n]); Write-Host ("{0,-6} {1}" -f $n, $(if ($ps.Count) { "up pid " + ($ps | % { $_.ProcessId }) -join "," } else { "DOWN" })) } }
}
