#!/bin/bash
# [map sharing 2026-10-23, notes/map_sharing.md] Map dots test stack: copy of holdtest_stack.sh (clan web gate for clan create /
# apply / accept) on 33xxx ports + Frontend client port 21970 + clan web 21971. Every JVM carries -Ddfhost.mapdotstest=1.
#   mapdotstest_stack.sh fresh              an EMPTY test DB (schema only) in dbgate_mapdots
#   mapdotstest_stack.sh infra [maxTicks]   dbgate 33104, stats 102, GL 300, gld 101, WebGate 105, clan web 21971, Frontend 21970
#   mapdotstest_stack.sh restart-game       kill stats/GL/gld/webgate and start them again (persistence check)
#   mapdotstest_stack.sh client <args>      dfhost.frontend.MapDotsTest against port 21970 (see its header)
#   mapdotstest_stack.sh kill | status
# Class path: $MAPDOTS_CLASSES (the map dots scratch build) ; classes ; XStream shadow ; jar. Sharing file: dbgate_mapdots/map_sharing.properties
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
SCRATCH="${MAPDOTS_CLASSES:-$DFHW/mapdots_scratch/classes}"
CP="$SCRATCH;$DFHW/classes;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.mapdotstest=1
DB=$DFHW/dbgate_mapdots
ACC=$DB/accounts.properties
# [city build rights 2026-10-23] the test stack's own minimum-build-rank file (never the live data/clan_build_ranks.properties)
CRF="${MAPDOTS_CITYRIGHTS:-$DFHW/dbgate_mapdots/clan_build_ranks.properties}"
what=$1; shift
ticks=400000
if [ "$what" = "infra" ]; then ticks=${1:-400000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_mapdots.log"
  [ -f "$log" ] && mv -f "$log" "$G32W/data/dfhost_${name}_mapdots_prev.log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" ${MAIN:-dfhost.Main} > "$G32W/data/dfhost_${name}_mapdots_console.log" 2>&1 &
  echo "started $name pid $!"
}
game() {
    node ws102 15 102 102 33102,33103,33105,33108 1=127.0.0.1:33002,104=127.0.0.1:33104,103=127.0.0.1:33104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 33300,33301,33302 1=127.0.0.1:33001,104=127.0.0.1:33104,103=127.0.0.1:33104,102=127.0.0.1:33102 xml-files/config/configuration_server_dfhost.xml 6g -Ddfhost.cityRights.file=$CRF -Ddfhost.mapshare.file=$DFHW/dbgate_mapdots/map_sharing.properties "$@"
    sleep 4
    node gld 10 101 300 33101,33106,33109 300=127.0.0.1:33300,102=127.0.0.1:33103,104=127.0.0.1:33104,103=127.0.0.1:33104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 3
    MAIN=dfhost.webgate.WebGateMain node webgate 12 105 300 33107 300=127.0.0.1:33302,101=127.0.0.1:33109,102=127.0.0.1:33108,104=127.0.0.1:33104,103=127.0.0.1:33104 \
        xml-files/config/configuration_server_dfhost_webgate.xml 1024m -Ddfhost.linkHello=300,101,102
}
killmark() { # regex on the command line
  for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.mapdotstest=1%'" get processid,commandline 2>/dev/null | grep -E "$1" | grep -o "[0-9]\+ *$"); do
    MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
  done
}
case $what in
  fresh)
    rm -rf $DB; mkdir -p $DB/storage $DB/sql
    cp $DFI_DFHOST/dbgate/schema.txt $DB/
    printf 'nextAccountId=10\n' > $ACC
    echo "dbgate_mapdots = empty test DB" ;;
  infra)
    rm -f $ROOT/data/dbgate_mapdots.log $ROOT/data/frontend_mapdots.log $ROOT/data/clanweb_mapdots.log
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=33104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_mapdots.log > $ROOT/data/dbgate_mapdots_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    game "$@"
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.webgate.ClanWebHost http=21971 webgate=127.0.0.1:33107 log=$G32W/data/clanweb_mapdots.log cityRights=$CRF password=testpass > $ROOT/data/clanweb_mapdots_console.log 2>&1 &
    echo "started clanweb pid $!"
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:33101 -Ddfhost.listenPort=300@33001,102@33002,400@33003 \
      -Ddfhost.clientPort=21970 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_mapdots.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_mapdots_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  restart-game)
    killmark "nodeId=(102|300|101|105) "
    sleep 3
    game "$@" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.MapDotsTest --port 21970 --web http://127.0.0.1:21971 "$@" ;;
  kill)
    killmark "." ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.mapdotstest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
