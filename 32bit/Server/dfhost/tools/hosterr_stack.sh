#!/bin/bash
# [host error policy 2026-10-23] twotest_stack.sh on 45xxx ports + client port 21450; -Ddfhost.hosterr=1 marks every JVM. Pass -Ddfhost.test.inject=... -Ddfhost.errors.* after the tick count to the GL.
# See Source/notes/two_player_test.md.
#   hosterr_stack.sh infra [maxTicks]   dbgate 45104 (dir dbgate_hosterr), stats 102, GL 300, gld 101, Frontend (client port 21450)
#   hosterr_stack.sh client <args>      dfhost.frontend.TwoPlayerTest against port 21450 (see its header)
#   hosterr_stack.sh kill               kill every JVM started with -Ddfhost.hosterr=1
#   hosterr_stack.sh status
# The accounts file dbgate_hosterr/accounts.properties is given to BOTH the Frontend (-Ddfhost.accounts) and the dbgate
# (accounts=), so the dbgate mirrors every new account into login_accounts / User.
# Class path: classes (or $TWOTEST_CP) + the XStream JVM shadow (a GL dies in SFQuestDefinitionManager without it) + the jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${HOSTERR_CLASSES:-$DFHW/classes}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.hosterr=1
DB=$DFHW/dbgate_hosterr
ACC=$DB/accounts.properties
what=$1; shift
ticks=200000
if [ "$what" = "infra" ]; then ticks=${1:-200000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_hosterr.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_hosterr_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_hosterr.log $ROOT/data/frontend_hosterr.log
    mkdir -p $DFI_DFHOST/dbgate_hosterr
    [ -f $DFI_DFHOST/dbgate_hosterr/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_hosterr/
    [ -f $DFI_DFHOST/dbgate_hosterr/accounts.properties ] || printf 'nextAccountId=1\n' > $DFI_DFHOST/dbgate_hosterr/accounts.properties
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=45104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_hosterr.log > $ROOT/data/dbgate_hosterr_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 45102,45103,45105 1=127.0.0.1:45002,104=127.0.0.1:45104,103=127.0.0.1:45104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 45300,45301 1=127.0.0.1:45001,104=127.0.0.1:45104,103=127.0.0.1:45104,102=127.0.0.1:45102 xml-files/config/configuration_server_dfhost.xml 5g -Ddfhost.services.logMcPos=20 "$@"
    sleep 4
    node gld 10 101 300 45101,45106 300=127.0.0.1:45300,102=127.0.0.1:45103,104=127.0.0.1:45104,103=127.0.0.1:45104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:45101 -Ddfhost.listenPort=300@45001,102@45002,400@45003 \
      -Ddfhost.clientPort=21450 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_hosterr.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_hosterr_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.TwoPlayerTest --port 21450 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.hosterr=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.hosterr=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
