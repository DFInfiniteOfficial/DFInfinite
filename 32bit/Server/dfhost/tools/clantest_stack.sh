#!/bin/bash
# Clan test stack on 35xxx ports + HTTP 21201 (never the live 31xxx stack). See Source/notes/clans_impl.md.
# usage: clantest_stack.sh infra [maxTicks]   dbgate 35104, stats 102, GL 300, gld 101, WebGate 105 (mode 12), ClanWebHost (foreground, waits)
#        clantest_stack.sh stop               kill every JVM started here (marked -Ddfhost.clantest=1)
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CP="$DFHW/classes;$G32W/Build/All/test1048.jar"
DB=$DFHW/dbgate_clantest
what=$1; ticks=${2:-200000}
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7; shift 7
  local log="$G32W/data/dfhost_${name}_clantest.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx2048m -Ddfhost.clantest=1 -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" ${MAIN:-dfhost.Main} > /dev/null 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_clantest.log $ROOT/data/clanweb_clantest.log
    "$JAVA" -Ddfhost.clantest=1 -cp "$CP" dfhost.dbgate.DbGateHost listen=35104 dir=$DB accounts=$DB/accounts.properties log=$G32W/data/dbgate_clantest.log > /dev/null 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 35102,35103,35105 104=127.0.0.1:35104,103=127.0.0.1:35104 xml-files/config/configuration_server_dfhost_stats.xml
    sleep 3
    node gl300 9 300 300 35300,35301 1=127.0.0.1:35051,104=127.0.0.1:35104,103=127.0.0.1:35104,102=127.0.0.1:35102 xml-files/config/configuration_server_dfhost.xml
    sleep 3
    node gld 10 101 300 35101,35106 300=127.0.0.1:35300,102=127.0.0.1:35103,104=127.0.0.1:35104,103=127.0.0.1:35104 xml-files/config/configuration_server_dfhost_gld.xml -Ddfhost.gameLogicNodes=300
    sleep 3
    # WebGate node 105 (mode 12): fin SFWebGateModule at (105,20,1). Link hello so the GL / gld / stats know the link is node 105 before any request.
    MAIN=dfhost.webgate.WebGateMain node webgate 12 105 300 35107 300=127.0.0.1:35301,101=127.0.0.1:35106,102=127.0.0.1:35105,104=127.0.0.1:35104,103=127.0.0.1:35104 xml-files/config/configuration_server_dfhost_webgate.xml -Ddfhost.linkHello=300,101,102
    sleep 3
    "$JAVA" -Ddfhost.clantest=1 -cp "$CP" dfhost.webgate.ClanWebHost http=21201 webgate=127.0.0.1:35107 log=$G32W/data/clanweb_clantest.log > /dev/null 2>&1 &
    echo "started clanweb pid $!"
    wait ;;
  stop)
    powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -match 'dfhost.clantest=1' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force; Write-Host ('stopped ' + \$_.ProcessId) }" ;;
esac
