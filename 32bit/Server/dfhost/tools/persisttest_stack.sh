#!/bin/bash
# Persistence test stack (notes/persistence_audit.md) on 44xxx ports + Frontend client port 21650 (never the live 31xxx / 21000
# stack). Every JVM carries -Ddfhost.persisttest=1 so it can be found and killed without touching the live hosts or other agents'
# stacks. Database: Source/server_host/dbgate_persisttest (fresh = a copy of the live dbgate dir; accounts file of its own).
#   persisttest_stack.sh fresh                   copy the live DB (read-only copy, like backup_db) into dbgate_persisttest
#   persisttest_stack.sh infra [-Dprop ...]      dbgate 44104, stats 102, GL 300, gld 101 (+ the -D props), Frontend 21650
#   persisttest_stack.sh save [seconds]          ask the gld for a save-all (SaveRelay request file) and wait for the result
#   persisttest_stack.sh kill                    taskkill /F every persisttest JVM (= stack.ps1 stop before this audit)
#   persisttest_stack.sh killhost <dbgate|gl|gld|stats|frontend>   taskkill /F one host
#   persisttest_stack.sh dbgate                  start only the dbgate again
#   persisttest_stack.sh client <EconomyTest args>
#   persisttest_stack.sh dump <M>                inventory of character M from the test DB (offline copy of objects.dat)
#   persisttest_stack.sh status
# Classes: $PERSIST_CLASSES (default: the scratch build with the audit changes) + XStream shadow + jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${PERSIST_CLASSES:-$DFHW/deploy_persistence/classes_full}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.persisttest=1
DB=$DFHW/dbgate_persisttest
ACC=$DB/accounts.properties
GLDLOG=$G32W/data/dfhost_gld_persisttest.log
what=$1; shift
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_persisttest.log"
  [ -f "$log" ] && mv -f "$log" "${log%.log}_prev.log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=0 -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_persisttest_console.log" 2>&1 &
  echo "started $name pid $!"
}
start_dbgate() {
  [ -f $ROOT/data/dbgate_persisttest.log ] && mv -f $ROOT/data/dbgate_persisttest.log $ROOT/data/dbgate_persisttest_prev.log
  "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=44104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_persisttest.log > $ROOT/data/dbgate_persisttest_console.log 2>&1 &
  echo "started dbgate pid $!"
}
pids() { wmic process where "name='java.exe' and commandline like '%dfhost.persisttest=1%' $1" get processid 2>/dev/null | grep -o "[0-9]\+"; }
case $what in
  fresh)
    rm -rf $DFI_DFHOST/dbgate_persisttest
    mkdir -p $DFI_DFHOST/dbgate_persisttest
    cp -r $DFI_DFHOST/dbgate/. $DFI_DFHOST/dbgate_persisttest/
    printf 'nextAccountId=900\n' > $ACC
    echo "test DB = copy of the live dbgate ($(ls $DB/sql | wc -l) tables, objects.dat $(stat -c %s $DB/storage/objects.dat) bytes); accounts from 900" ;;
  infra)
    start_dbgate
    sleep 2
    node ws102 15 102 102 44102,44103,44105 1=127.0.0.1:44002,104=127.0.0.1:44104,103=127.0.0.1:44104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 44300,44301 1=127.0.0.1:44001,104=127.0.0.1:44104,103=127.0.0.1:44104,102=127.0.0.1:44102 xml-files/config/configuration_server_dfhost.xml 5g
    sleep 4
    node gld 10 101 300 44101,44106 300=127.0.0.1:44300,102=127.0.0.1:44103,104=127.0.0.1:44104,103=127.0.0.1:44104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300 "$@"
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:44101 -Ddfhost.listenPort=300@44001,102@44002,400@44003 \
      -Ddfhost.clientPort=21650 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_persisttest.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_persisttest_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  dbgate) start_dbgate ;;
  save)
    limit=${1:-120}; tok="t$(date +%s)"
    req=${GLDLOG%.log}.saveall.request; done=${GLDLOG%.log}.saveall.done
    grep -q "saverelay: armed" $GLDLOG || { echo "gld has no SaveRelay (old classes?)"; exit 2; }
    rm -f "$done"; echo "$tok" > "$req"; t=0
    while [ $t -lt $limit ]; do
      if [ -f "$done" ] && grep -q "token=$tok " "$done"; then cat "$done"; grep -q "result=OK" "$done"; exit $?; fi
      sleep 1; t=$((t+1))
    done
    echo "no answer in $limit s"; exit 1 ;;
  kill)
    for pid in $(pids ""); do MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"; done ;;
  killhost)
    case $1 in
      dbgate) pat="and commandline like '%DbGateHost%'" ;; gl) pat="and commandline like '%nodeId=300 %'" ;;
      gld) pat="and commandline like '%nodeId=101 %'" ;; stats) pat="and commandline like '%nodeId=102 %'" ;;
      frontend) pat="and commandline like '%FrontendHost%'" ;; *) echo "host?"; exit 2 ;;
    esac
    for pid in $(pids "$pat"); do MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $1 $pid"; done ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.EconomyTest --port 21650 "$@" ;;
  dump)
    cd $ROOT
    "$JAVA" -cp "$CP" dfhost.frontend.EconomyTest --dump $DB "$1" ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.persisttest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-160 ;;
esac
