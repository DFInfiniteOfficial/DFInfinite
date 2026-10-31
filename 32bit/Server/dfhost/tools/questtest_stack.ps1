# Private quest-test stack on 36xxx ports (notes/journal_quests_impl.md). Never touches the live 31xxx stack.
#   powershell -NoProfile -ExecutionPolicy Bypass -File questtest_stack.ps1 start|stop|status
# Data root = 32bit\Server\dfhost\questtest_dfdata (junctions to data\dev\dfdata, own xml-files\server\quests with the
# FULL questindex.xml), dbgate dir = 32bit\Server\dfhost\dbgate_questtest. Every JVM carries -Ddfhost.questtest=1.
param([Parameter(Position = 0)] [ValidateSet("start", "stop", "status")] [string] $Action = "status")
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$root = $DfiGame32; $here = $DfiDfhost
$java = "$(Get-DfiJdk8)\bin\java.exe"; if (-not (Test-Path $java)) { throw "no JDK 8 found: set DFI_JDK8 in $DfiRoot\dfi.local.env (see dfi.local.env.example)" }
$cp = "$here\classes;$root\Build\All\test1048.jar"; $data = "$root\data"; $dev = "$root\data\dev"
$dataRoot = "$here\questtest_dfdata"; $mark = "-Ddfhost.questtest=1"
function HostArgs($mode, $node, $serverNode, $listen, $peers, $log, $config, $extra, $heap = "2048m") {
    $a = @("-Xmx$heap", $mark, "-Ddfhost.mode=$mode", "-Ddfhost.nodeId=$node", "-Ddfhost.serverNodeId=$serverNode",
           "-Ddfhost.javaConfig=xml-files/config/$config", "-Ddfhost.maxTicks=300000", "-Ddfhost.log=$data\$log",
           "-Ddfhost.dataRoot=$dataRoot", "-Ddfhost.requestHandler=dfhost.services.NativeServices")
    if ($listen) { $a += "-Ddfhost.listenPort=$listen" }
    if ($peers)  { $a += "-Ddfhost.peers=$peers" }
    $a += $extra; $a += @("-cp", $cp, "dfhost.quests.QuestMain"); return $a
}
$hosts = [ordered]@{
    dbgate = @{ match = "dfhost\.questtest=1 .*DbGateHost"; cwd = $root; log = "dbgate_questtest.log"
                args = @($mark, "-cp", $cp, "dfhost.dbgate.DbGateHost", "listen=36104", "dir=$here\dbgate_questtest", "log=$data\dbgate_questtest.log") }
    stats  = @{ match = "dfhost\.questtest=1 .*dfhost\.nodeId=102 "; cwd = $dev; log = "dfhost_gl102_questtest.log"
                args = (HostArgs 15 102 102 "36102,36103,36105" "1=127.0.0.1:36002,104=127.0.0.1:36104,103=127.0.0.1:36104" "dfhost_gl102_questtest.log" "configuration_server_dfhost_stats.xml" @()) }
    gl     = @{ match = "dfhost\.questtest=1 .*dfhost\.nodeId=300 "; cwd = $dev; log = "dfhost_gl_questtest.log"
                args = (HostArgs 9 300 300 "36300,36301" "1=127.0.0.1:36001,104=127.0.0.1:36104,103=127.0.0.1:36104,102=127.0.0.1:36102" "dfhost_gl_questtest.log" "configuration_server_dfhost.xml" @() "3g") }
    gld    = @{ match = "dfhost\.questtest=1 .*dfhost\.nodeId=101 "; cwd = $dev; log = "dfhost_gld_questtest.log"
                args = (HostArgs 10 101 300 "36101" "300=127.0.0.1:36300,102=127.0.0.1:36103,104=127.0.0.1:36104,103=127.0.0.1:36104" "dfhost_gld_questtest.log" "configuration_server_dfhost_gld.xml" @("-Ddfhost.gameLogicNodes=300")) }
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
