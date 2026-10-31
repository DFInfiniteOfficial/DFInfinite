#!/bin/bash
# Player housing test stack (notes/housing_impl.md) on 52xxx ports + Frontend client port 22600 (+ clan web 22601)
# (never the live 31xxx / 21000 / 21080 stack). Every JVM carries -Ddfhost.housetest=1 so it can be found and killed alone.
# cwd = Source/server_host/housing_dev, whose dfdata is a REAL copy of data/dev/dfdata (no junctions) with
# Source/tools/housing/make_housing_data.py applied; -Ddfhost.dataRoot points the native services at the same copy.
#   housetest_stack.sh fresh              copy the home dbgate dir (storage + sql + schema) into dbgate_housetest (a COPY)
#   housetest_stack.sh infra [maxTicks]   dbgate 52104, stats 102, GL 300, gld 101, WebGate 105, clan web 22601, Frontend 22600
#   housetest_stack.sh restart-game       kill stats/GL/gld/webgate (not dbgate/Frontend/clanweb) and start them again (persistence check)
#   housetest_stack.sh client <args>      dfhost.frontend.HousingTest against port 22600 (see its header)
#   housetest_stack.sh kill | status
# Class path: $HOUSETEST_CLASSES (the housing scratch build) ; classes ; XStream shadow ; jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
SCRATCH="${HOUSETEST_CLASSES:-$DFHW/housing_scratch/classes}"
CP="$SCRATCH;$DFHW/classes;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.housetest=1
DB=$DFHW/dbgate_housetest
ACC=$DB/accounts.properties
# [city build rights 2026-10-23] the test stack's own minimum-build-rank file (never the live data/clan_build_ranks.properties)
CRF="${HOUSETEST_CITYRIGHTS:-$DFHW/dbgate_housetest/clan_build_ranks.properties}"
what=$1; shift
ticks=400000
if [ "$what" = "infra" ]; then ticks=${1:-400000}; [ $# -gt 0 ] && shift; fi
cd $DFI_DFHOST/housing_dev || exit 1   # the game reads ./dfdata
DATA=$DFHW/housing_dev/dfdata
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_housetest.log"
  [ -f "$log" ] && mv -f "$log" "$G32W/data/dfhost_${name}_housetest_prev.log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.dataRoot=$DATA -Ddfhost.recall.file=$DB/recall_cooldowns.properties -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" ${MAIN:-dfhost.Main} > "$G32W/data/dfhost_${name}_housetest_console.log" 2>&1 &
  echo "started $name pid $!"
}
game() {
    node ws102 15 102 102 52102,52103,52105,52108 1=127.0.0.1:52002,104=127.0.0.1:52104,103=127.0.0.1:52104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 52300,52301,52302 1=127.0.0.1:52001,104=127.0.0.1:52104,103=127.0.0.1:52104,102=127.0.0.1:52102 xml-files/config/configuration_server_dfhost.xml 6g -Ddfhost.cityRights.file=$CRF "$@"
    sleep 4
    node gld 10 101 300 52101,52106,52109 300=127.0.0.1:52300,102=127.0.0.1:52103,104=127.0.0.1:52104,103=127.0.0.1:52104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 3
    MAIN=dfhost.webgate.WebGateMain node webgate 12 105 300 52107 300=127.0.0.1:52302,101=127.0.0.1:52109,102=127.0.0.1:52108,104=127.0.0.1:52104,103=127.0.0.1:52104 \
        xml-files/config/configuration_server_dfhost_webgate.xml 1024m -Ddfhost.linkHello=300,101,102
}
killmark() { # regex on the command line
  for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.housetest=1%'" get processid,commandline 2>/dev/null | grep -E "$1" | grep -o "[0-9]\+ *$"); do
    MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
  done
}
case $what in
  fresh)
    rm -rf $DB; mkdir -p $DB/storage $DB/sql
    cp $DFI_DFHOST/dbgate/schema.txt $DB/
    cp $DFI_DFHOST/dbgate/storage/objects.dat $DB/storage/
    cp $DFI_DFHOST/dbgate/sql/* $DB/sql/ 2>/dev/null
    printf 'nextAccountId=10\n' > $ACC
    echo "dbgate_housetest = copy of the live dbgate dir (storage $(stat -c %s $DB/storage/objects.dat) bytes)" ;;
  infra)
    rm -f $ROOT/data/dbgate_housetest.log $ROOT/data/frontend_housetest.log $ROOT/data/clanweb_housetest.log
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=52104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_housetest.log > $ROOT/data/dbgate_housetest_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    game "$@"
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.webgate.ClanWebHost http=22601 webgate=127.0.0.1:52107 log=$G32W/data/clanweb_housetest.log cityRights=$CRF password=testpass > $ROOT/data/clanweb_housetest_console.log 2>&1 &
    echo "started clanweb pid $!"
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:52101 -Ddfhost.listenPort=300@52001,102@52002,400@52003 \
      -Ddfhost.clientPort=22600 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_housetest.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_housetest_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  restart-game)
    killmark "nodeId=(102|300|101|105) "
    sleep 3
    game "$@" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.HousingTest --port 22600 --db $DB "$@" ;;
  kill)
    killmark "." ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.housetest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
