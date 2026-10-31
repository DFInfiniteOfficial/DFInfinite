#!/bin/bash
# Quest-target test stack (notes/quest_chains_impl.md section 8) on 44xxx ports - never the live 31xxx stack or the VPS.
# Every JVM carries -Ddfhost.qtargettest=1. cwd = Source/server_host/qtarget_dev, whose dfdata is a REAL copy of
# data/dev/dfdata (xml-files, xml, level, pathgraphs, collision, mesh ...; no junctions) with fix_quest_chains.py and
# make_quest_targets.py applied. dbgate dir = dbgate_qtargettest (a copy of the live dbgate dir).
# Class path: $QTARGET_CLASSES (default qtarget_scratch/classes) ; classes ; XStream shadow ; test1048.jar.
# The GL runs dfhost.quests.QuestTapMain (quest tap) with -Ddfhost.questTargets.list=true (one line per placed object).
#   qtargettest_stack.sh fresh            copy the live dbgate dir (read only) into dbgate_qtargettest
#   qtargettest_stack.sh infra            dbgate 44104, stats 102, GL 300, gld 101
#   qtargettest_stack.sh walk <args>      dfhost.quests.QuestChainWalk against the stack (chains=ID@x,y,z;...)
#   qtargettest_stack.sh kill | status
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
SCRATCH="${QTARGET_CLASSES:-$DFHW/qtarget_scratch/classes}"
CP="$SCRATCH;$DFHW/classes;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.qtargettest=1
DATA=$DFHW/qtarget_dev/dfdata
DB=$DFHW/dbgate_qtargettest
what=$1; shift
cd $DFI_DFHOST/qtarget_dev || exit 1   # the game reads ./dfdata
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_qtargettest.log"
  [ -f "$log" ] && mv -f "$log" "$G32W/data/dfhost_${name}_qtargettest_prev.log"
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid -Ddfhost.dataRoot=$DATA \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=400000 -Ddfhost.log=$log -Ddfhost.listenPort=$listen -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" ${MAIN:-dfhost.Main} > "$G32W/data/dfhost_${name}_qtargettest_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  fresh)
    rm -rf $DB; mkdir -p $DB/storage $DB/sql
    cp $DFI_DFHOST/dbgate/schema.txt $DB/
    cp $DFI_DFHOST/dbgate/storage/objects.dat $DB/storage/
    cp $DFI_DFHOST/dbgate/sql/* $DB/sql/ 2>/dev/null
    printf 'nextAccountId=10\n' > $DB/accounts.properties
    echo "dbgate_qtargettest = copy of the live dbgate dir" ;;
  infra)
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=44104 dir=$DB accounts=$DB/accounts.properties log=$G32W/data/dbgate_qtargettest.log > $ROOT/data/dbgate_qtargettest_console.log 2>&1 &
    echo "started dbgate pid $!"; sleep 2
    node ws102 15 102 102 44102,44103,44105 1=127.0.0.1:44002,104=127.0.0.1:44104,103=127.0.0.1:44104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    MAIN=dfhost.quests.QuestTapMain node gl300 9 300 300 44300,44301 1=127.0.0.1:44001,104=127.0.0.1:44104,103=127.0.0.1:44104,102=127.0.0.1:44102 xml-files/config/configuration_server_dfhost.xml 6g -Ddfhost.questTargets.list=true "$@"
    sleep 4
    node gld 10 101 300 44101 300=127.0.0.1:44300,102=127.0.0.1:44103,104=127.0.0.1:44104,103=127.0.0.1:44104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300 ;;
  walk)
    "$JAVA" $MARK -cp "$CP" dfhost.quests.QuestChainWalk gld=127.0.0.1:44101 listen=300@44001,102@44002 \
      gldLog=$G32W/data/dfhost_gld_qtargettest.log glLog=$G32W/data/dfhost_gl300_qtargettest.log "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.qtargettest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"; done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.qtargettest=1%'" get processid 2>/dev/null | grep -c "[0-9]" ;;
  *) sed -n 2,12p "$0" ;;
esac
