#!/bin/bash
# Position-replication test stack on 34xxx ports + Frontend client port 21100 (never the live 31xxx / 21000 stack).
# Every JVM carries -Ddfhost.postest=1 so it can be found and killed without touching the live hosts.
# See Source/notes/position_replication.md.
#   postest_stack.sh infra [maxTicks]    dbgate 34104, stats 102, GL 300, gld 101, Frontend (client port 21100)
#   postest_stack.sh ai [maxTicks]       AI node 400 (beta zone config, forced spawning)
#   postest_stack.sh kill                kill every JVM started with -Ddfhost.postest=1
#   postest_stack.sh status
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CP="${POSTEST_CP:-$DFHW/classes;$G32W/Build/All/test1048.jar}"
MARK=-Ddfhost.postest=1
what=$1; ticks=${2:-90000}; shift; shift
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_postest.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_postest_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_postest.log $ROOT/data/frontend_postest.log
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=34104 dir=$DFHW/dbgate_postest log=$G32W/data/dbgate_postest.log > /dev/null 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 34102,34103,34105 1=127.0.0.1:34002,104=127.0.0.1:34104,103=127.0.0.1:34104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 34300,34301 1=127.0.0.1:34001,104=127.0.0.1:34104,103=127.0.0.1:34104,102=127.0.0.1:34102 xml-files/config/configuration_server_dfhost.xml 5g -Ddfhost.services.logMcPos=20
    sleep 4
    node gld 10 101 300 34101,34106 300=127.0.0.1:34300,102=127.0.0.1:34103,104=127.0.0.1:34104,103=127.0.0.1:34104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:34101 -Ddfhost.listenPort=300@34001,102@34002,400@34003 \
      -Ddfhost.clientPort=21100 -Ddfhost.accounts=$DFHW/accounts/accounts_postest.properties \
      -Ddfhost.log=$G32W/data/frontend_postest.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_postest_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  ai)
    # full_agon like the live stack (the client simulator stands at the live monster cluster); the Frontend link carries the
    # AI node's copies of the players (multicast groups with AI-node members), as stack.ps1 does live
    node ai400 11 400 300 "" 300=127.0.0.1:34301,101=127.0.0.1:34106,102=127.0.0.1:34105,104=127.0.0.1:34104,103=127.0.0.1:34104,1=127.0.0.1:34003 \
      xml-files/config/configuration_server_dfhost_ai_full_agon.xml 10g -Ddfhost.linkHello=300,101,102,1 -Ddfhost.histogramTop=100 -Ddfhost.forceSpawn=true -Ddfhost.aiAnnounceDelayTicks=300 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.postest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.postest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
