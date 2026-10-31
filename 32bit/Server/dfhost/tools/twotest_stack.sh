#!/bin/bash
# Two-player test stack on 42xxx ports + Frontend client port 21400 (never the live 31xxx / 21000 stack).
# Every JVM carries -Ddfhost.twotest=1 so it can be found and killed without touching the live hosts or other agents' stacks.
# See Source/notes/two_player_test.md.
#   twotest_stack.sh infra [maxTicks]   dbgate 42104 (dir dbgate_twotest), stats 102, GL 300, gld 101, Frontend (client port 21400)
#   twotest_stack.sh client <args>      dfhost.frontend.TwoPlayerTest against port 21400 (see its header)
#   twotest_stack.sh kill               kill every JVM started with -Ddfhost.twotest=1
#   twotest_stack.sh status
# The accounts file dbgate_twotest/accounts.properties is given to BOTH the Frontend (-Ddfhost.accounts) and the dbgate
# (accounts=), so the dbgate mirrors every new account into login_accounts / User.
# Class path: classes (or $TWOTEST_CP) + the XStream JVM shadow (a GL dies in SFQuestDefinitionManager without it) + the jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${TWOTEST_CLASSES:-$DFHW/classes}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.twotest=1
DB=$DFHW/dbgate_twotest
ACC=$DB/accounts.properties
what=$1; shift
ticks=200000
if [ "$what" = "infra" ]; then ticks=${1:-200000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_twotest.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_twotest_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_twotest.log $ROOT/data/frontend_twotest.log
    mkdir -p $DFI_DFHOST/dbgate_twotest
    [ -f $DFI_DFHOST/dbgate_twotest/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_twotest/
    [ -f $DFI_DFHOST/dbgate_twotest/accounts.properties ] || printf 'nextAccountId=1\n' > $DFI_DFHOST/dbgate_twotest/accounts.properties
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=42104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_twotest.log > $ROOT/data/dbgate_twotest_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 42102,42103,42105 1=127.0.0.1:42002,104=127.0.0.1:42104,103=127.0.0.1:42104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 42300,42301 1=127.0.0.1:42001,104=127.0.0.1:42104,103=127.0.0.1:42104,102=127.0.0.1:42102 xml-files/config/configuration_server_dfhost.xml 5g -Ddfhost.services.logMcPos=20 "$@"
    sleep 4
    node gld 10 101 300 42101,42106 300=127.0.0.1:42300,102=127.0.0.1:42103,104=127.0.0.1:42104,103=127.0.0.1:42104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:42101 -Ddfhost.listenPort=300@42001,102@42002,400@42003 \
      -Ddfhost.clientPort=21400 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_twotest.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_twotest_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.TwoPlayerTest --port 21400 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.twotest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.twotest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
