#!/bin/bash
# Party test stack (notes/party_impl.md) on 36xxx ports + Frontend client port 22900 + clan web 22901
# [2026-10-23] copy of partytest_stack.sh on 43xxx / Frontend 22900 / marker -Ddfhost.vmtest=1 (36xxx is taken by the DFMapLab stack); map_sharing.md 7.
# (never the live 31xxx / 21000 / 21080 stack). Every JVM carries -Ddfhost.vmtest=1 so it can be found and killed alone.
#   vanillamarker_stack.sh fresh              copy the live dbgate dir (storage + sql + schema) into dbgate_vmtest (a COPY; live untouched)
#   vanillamarker_stack.sh infra [maxTicks]   dbgate 43104, stats 102, GL 300, gld 101, WebGate 105, clan web 22901, Frontend 22900
#   vanillamarker_stack.sh restart-game       kill stats/GL/gld/webgate (not dbgate/Frontend/clanweb) and start them again (persistence check)
#   vanillamarker_stack.sh client <args>      dfhost.frontend.PartyTest against port 22900 (see its header)
#   vanillamarker_stack.sh kill | status
# Class path: $PARTYTEST_CLASSES (the holdings scratch build, holds the overrides) ; classes ; XStream shadow ; jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
SCRATCH="${PARTYTEST_CLASSES:-$DFHW/party_scratch/classes}"
CP="$SCRATCH;$DFHW/classes;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.vmtest=1
DB=$DFHW/dbgate_vmtest
ACC=$DB/accounts.properties
# the test stack's own minimum-build-rank file (never the live data/clan_build_ranks.properties)
CRF="${PARTYTEST_CITYRIGHTS:-$DFHW/dbgate_vmtest/clan_build_ranks.properties}"
what=$1; shift
ticks=400000
if [ "$what" = "infra" ]; then ticks=${1:-400000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_vmtest.log"
  [ -f "$log" ] && mv -f "$log" "$G32W/data/dfhost_${name}_vmtest_prev.log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" ${MAIN:-dfhost.Main} > "$G32W/data/dfhost_${name}_vmtest_console.log" 2>&1 &
  echo "started $name pid $!"
}
game() {
    node ws102 15 102 102 43102,43103,43105,43108 1=127.0.0.1:43002,104=127.0.0.1:43104,103=127.0.0.1:43104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 43300,43301,43302 1=127.0.0.1:43001,104=127.0.0.1:43104,103=127.0.0.1:43104,102=127.0.0.1:43102 xml-files/config/configuration_server_dfhost.xml 4g -Ddfhost.cityRights.file=$CRF "$@"
    sleep 4
    node gld 10 101 300 43101,43106,43109 300=127.0.0.1:43300,102=127.0.0.1:43103,104=127.0.0.1:43104,103=127.0.0.1:43104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 3
    MAIN=dfhost.webgate.WebGateMain node webgate 12 105 300 43107 300=127.0.0.1:43302,101=127.0.0.1:43109,102=127.0.0.1:43108,104=127.0.0.1:43104,103=127.0.0.1:43104 \
        xml-files/config/configuration_server_dfhost_webgate.xml 1024m -Ddfhost.linkHello=300,101,102
}
killmark() { # regex on the command line
  for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.vmtest=1%'" get processid,commandline 2>/dev/null | grep -E "$1" | grep -o "[0-9]\+ *$"); do
    MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
  done
}
case $what in
  fresh)
    rm -rf $DB; mkdir -p $DB/storage $DB/sql
    cp $DFI_DFHOST/dbgate/schema.txt $DB/
    cp $DFI_DFHOST/dbgate/storage/objects.dat $DB/storage/
    cp $DFI_DFHOST/dbgate/sql/* $DB/sql/ 2>/dev/null
    # permission tests (tier ladder): lowbie 0 = Player, support 1 = Support, gmtier 15 = GM; every other account gets the Frontend default 16 = Admin
    printf 'account.lowbie.accessLevel=0
account.lowbie.id=10
account.support.accessLevel=1
account.support.id=11
account.gmtier.accessLevel=15
account.gmtier.id=12
nextAccountId=13
' > $ACC
    echo "dbgate_vmtest = copy of the live dbgate dir (storage $(stat -c %s $DB/storage/objects.dat) bytes)" ;;
  infra)
    rm -f $ROOT/data/dbgate_vmtest.log $ROOT/data/frontend_vmtest.log $ROOT/data/clanweb_vmtest.log
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=43104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_vmtest.log > $ROOT/data/dbgate_vmtest_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    game "$@"
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.webgate.ClanWebHost http=22901 webgate=127.0.0.1:43107 log=$G32W/data/clanweb_vmtest.log cityRights=$CRF password=testpass > $ROOT/data/clanweb_vmtest_console.log 2>&1 &
    echo "started clanweb pid $!"
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:43101 -Ddfhost.listenPort=300@43001,102@43002,400@43003 \
      -Ddfhost.clientPort=22900 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_vmtest.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_vmtest_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  restart-game)
    killmark "nodeId=(102|300|101|105) "
    sleep 3
    game "$@" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK $PARTYTEST_JOPTS -cp "$CP" dfhost.frontend.PartyTest --port 22900 "$@" ;;
  kill)
    killmark "." ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.vmtest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
