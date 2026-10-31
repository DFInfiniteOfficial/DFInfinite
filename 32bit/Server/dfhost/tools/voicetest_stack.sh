#!/bin/bash
# [proximity voice 2026-10-24, notes/voice_chat.md] Voice test stack: copy of mapdotstest_stack.sh (clan web gate for clan create /
# apply / accept) on 53xxx ports + Frontend client port 22700 + clan web 22701. Every JVM carries -Ddfhost.voicetest=1.
#   voicetest_stack.sh fresh              an EMPTY test DB (schema only) in dbgate_voicetest
#   voicetest_stack.sh infra [maxTicks]   dbgate 53104, stats 102, GL 300, gld 101, WebGate 105, clan web 22701, Frontend 22700
#   voicetest_stack.sh restart-game       kill stats/GL/gld/webgate and start them again (persistence check)
#   voicetest_stack.sh client <args>      dfhost.frontend.VoiceTest against port 22700 (see its header)
#   voicetest_stack.sh kill | status
# Class path: $VOICE_CLASSES (the voice scratch build) ; classes ; XStream shadow ; jar. Sharing file: dbgate_voicetest/map_sharing.properties
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
SCRATCH="${VOICE_CLASSES:-$DFHW/voice_scratch/classes}"
CP="$SCRATCH;$DFHW/classes;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.voicetest=1
DB=$DFHW/dbgate_voicetest
ACC=$DB/accounts.properties
# [city build rights 2026-10-23] the test stack's own minimum-build-rank file (never the live data/clan_build_ranks.properties)
CRF="${VOICE_CITYRIGHTS:-$DFHW/dbgate_voicetest/clan_build_ranks.properties}"
what=$1; shift
ticks=400000
if [ "$what" = "infra" ]; then ticks=${1:-400000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_voicetest.log"
  [ -f "$log" ] && mv -f "$log" "$G32W/data/dfhost_${name}_voicetest_prev.log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" ${MAIN:-dfhost.Main} > "$G32W/data/dfhost_${name}_voicetest_console.log" 2>&1 &
  echo "started $name pid $!"
}
game() {
    node ws102 15 102 102 53102,53103,53105,53108 1=127.0.0.1:53002,104=127.0.0.1:53104,103=127.0.0.1:53104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 53300,53301,53302 1=127.0.0.1:53001,104=127.0.0.1:53104,103=127.0.0.1:53104,102=127.0.0.1:53102 xml-files/config/configuration_server_dfhost.xml 6g -Ddfhost.cityRights.file=$CRF -Ddfhost.mapshare.file=$DFHW/dbgate_voicetest/map_sharing.properties -Ddfhost.voice.port=22750 -Ddfhost.voice.publicHost=127.0.0.1 -Ddfhost.voice.file=$DFHW/dbgate_voicetest/voice.properties "$@"
    sleep 4
    node gld 10 101 300 53101,53106,53109 300=127.0.0.1:53300,102=127.0.0.1:53103,104=127.0.0.1:53104,103=127.0.0.1:53104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 3
    MAIN=dfhost.webgate.WebGateMain node webgate 12 105 300 53107 300=127.0.0.1:53302,101=127.0.0.1:53109,102=127.0.0.1:53108,104=127.0.0.1:53104,103=127.0.0.1:53104 \
        xml-files/config/configuration_server_dfhost_webgate.xml 1024m -Ddfhost.linkHello=300,101,102
}
killmark() { # regex on the command line
  for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.voicetest=1%'" get processid,commandline 2>/dev/null | grep -E "$1" | grep -o "[0-9]\+ *$"); do
    MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
  done
}
case $what in
  fresh)
    rm -rf $DB; mkdir -p $DB/storage $DB/sql
    cp $DFI_DFHOST/dbgate/schema.txt $DB/
    printf 'nextAccountId=10\n' > $ACC
    echo "dbgate_voicetest = empty test DB" ;;
  infra)
    rm -f $ROOT/data/dbgate_voicetest.log $ROOT/data/frontend_voicetest.log $ROOT/data/clanweb_voicetest.log
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=53104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_voicetest.log > $ROOT/data/dbgate_voicetest_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    game "$@"
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.webgate.ClanWebHost http=22701 webgate=127.0.0.1:53107 log=$G32W/data/clanweb_voicetest.log cityRights=$CRF password=testpass > $ROOT/data/clanweb_voicetest_console.log 2>&1 &
    echo "started clanweb pid $!"
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:53101 -Ddfhost.listenPort=300@53001,102@53002,400@53003 \
      -Ddfhost.clientPort=22700 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_voicetest.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_voicetest_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  restart-game)
    killmark "nodeId=(102|300|101|105) "
    sleep 3
    game "$@" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.VoiceTest --port 22700 --web http://127.0.0.1:22701 "$@" ;;
  kill)
    killmark "." ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.voicetest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
