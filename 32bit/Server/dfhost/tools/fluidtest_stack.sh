#!/bin/bash
# [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md] Fluidity test stack on 37xxx ports + Frontend client port 21880
# (never the live 31xxx / 21000 stack). Every JVM carries -Ddfhost.fluidtest=1. Copy of spelltest_stack.sh with its own ports / db dir.
#   fluidtest_stack.sh infra [-D...]   dbgate 37104 (dir dbgate_fluidtest), stats 102, GL 300, gld 101, Frontend (client 21880, new accounts ADMIN=16)
#   fluidtest_stack.sh ai [-D...]      AI node 400 (beta zone config), Frontend link 1=...:37003
#   fluidtest_stack.sh client <args>   dfhost.frontend.FluidityTest against port 21880
#   fluidtest_stack.sh kill            kill every JVM started with -Ddfhost.fluidtest=1
#   fluidtest_stack.sh status
# FLUIDTEST_CLASSES=<dir> picks the compiled classes (default Source/server_host/classes); FLUIDTEST_TAG=<name> names
# the logs (data/dfhost_<host>_fluidtest_<tag>.log). The XStream JVM shadow sits between the classes and the jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${FLUIDTEST_CLASSES:-$DFHW/classes}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.fluidtest=1
TAG=${FLUIDTEST_TAG:-run}
DB=$DFHW/dbgate_fluidtest
ACC=$DB/accounts.properties
what=$1; shift
ticks=200000
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_fluidtest_${TAG}.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices -Ddfhost.services.combatTap=true "$@" -cp "$CP" dfhost.Main \
    > "$G32W/data/dfhost_${name}_fluidtest_${TAG}_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_fluidtest_$TAG.log $ROOT/data/frontend_fluidtest_$TAG.log
    mkdir -p $DB
    [ -f $DB/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DB/
    [ -f $ACC ] || printf 'nextAccountId=1\n' > $ACC
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=37104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_fluidtest_$TAG.log > /dev/null 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 37102,37103,37105 1=127.0.0.1:37002,104=127.0.0.1:37104,103=127.0.0.1:37104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 37300,37301 1=127.0.0.1:37001,104=127.0.0.1:37104,103=127.0.0.1:37104,102=127.0.0.1:37102 xml-files/config/configuration_server_dfhost.xml 5g "$@"
    sleep 4
    node gld 10 101 300 37101,37106 300=127.0.0.1:37300,102=127.0.0.1:37103,104=127.0.0.1:37104,103=127.0.0.1:37104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:37101 -Ddfhost.listenPort=300@37001,102@37002,400@37003 \
      -Ddfhost.clientPort=21880 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_fluidtest_$TAG.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_fluidtest_${TAG}_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  ai)
    node ai400 11 400 300 "" 300=127.0.0.1:37301,101=127.0.0.1:37106,102=127.0.0.1:37105,104=127.0.0.1:37104,103=127.0.0.1:37104,1=127.0.0.1:37003 \
      xml-files/config/configuration_server_dfhost_ai.xml 6g -Ddfhost.linkHello=300,101,102,1 -Ddfhost.aiAnnounceDelayTicks=300 -Ddfhost.combatProbe=true "$@" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.FluidityTest --port 21880 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.fluidtest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.fluidtest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
