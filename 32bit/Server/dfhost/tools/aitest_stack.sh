#!/bin/bash
# AI-node test stack on 32xxx ports (never the live 31xxx stack). See Source/notes/ai_node_impl.md.
# usage: aitest_stack.sh infra [maxTicks]      start dbgate 32104, stats 102, GL 300, gld 101 (foreground, waits)
#        aitest_stack.sh ai [maxTicks] [extra -D options...]   start AI node 400 (foreground, waits)
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CP="$DFHW/classes;$G32W/Build/All/test1048.jar"
what=$1; ticks=${2:-90000}; shift; shift
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7; shift 7
  local log="$G32W/data/dfhost_${name}_aitest.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx2048m -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > /dev/null 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_aitest.log
    "$JAVA" -cp "$CP" dfhost.dbgate.DbGateHost listen=32104 dir=$DFHW/dbgate_aitest log=$G32W/data/dbgate_aitest.log > /dev/null 2>&1 &
    echo "started dbgate pid $!"
    node ws102 15 102 102 32102,32103,32105 104=127.0.0.1:32104,103=127.0.0.1:32104 xml-files/config/configuration_server_dfhost_stats.xml
    node gl300 9 300 300 32300,32301 104=127.0.0.1:32104,103=127.0.0.1:32104,102=127.0.0.1:32102 xml-files/config/configuration_server_dfhost.xml
    node gld 10 101 300 32101 300=127.0.0.1:32300,102=127.0.0.1:32103,104=127.0.0.1:32104,103=127.0.0.1:32104 xml-files/config/configuration_server_dfhost_gld.xml -Ddfhost.gameLogicNodes=300
    wait ;;
  ai)
    node ai400 11 400 300 "" 300=127.0.0.1:32301,101=127.0.0.1:32101,102=127.0.0.1:32105,104=127.0.0.1:32104,103=127.0.0.1:32104 \
      xml-files/config/configuration_server_dfhost_ai.xml -Ddfhost.linkHello=300,101,102 -Ddfhost.histogramTop=400 "$@"
    wait ;;
esac
