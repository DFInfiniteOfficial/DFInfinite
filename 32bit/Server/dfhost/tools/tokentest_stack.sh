#!/bin/bash
# [tester token 2026-10-24] Copy of autoammo_stack.sh on 56xxx ports + client port 22520 (notes/tester_token.md).
# The GL reads its token switches / ledger from dbgate_tokentest/ (never data/tester_token*.txt of the home stack):
#   -Ddfhost.testerToken.file=$DB/tester_token.properties -Ddfhost.testerToken.ledger=$DB/tester_token_ledger.txt
# Every JVM carries -Ddfhost.tokentest=1 so it can be found and killed without touching the live hosts or other agents' stacks.
# Frontend default access level 16 (ADMIN) so the simulated client may use GM commands.
#   tokentest_stack.sh infra [maxTicks]   dbgate 56104 (dir dbgate_tokentest), stats 102, GL 300, gld 101, Frontend (client port 22520)
#   tokentest_stack.sh client <args>      dfhost.frontend.TesterTokenTest against port 22520
#   tokentest_stack.sh kill               kill every JVM started with -Ddfhost.tokentest=1
#   tokentest_stack.sh status
# The accounts file dbgate_tokentest/accounts.properties is given to BOTH the Frontend (-Ddfhost.accounts) and the dbgate
# (accounts=), so the dbgate mirrors every new account into login_accounts / User.
# Class path: classes (or $TOKENTEST_CLASSES) + the XStream JVM shadow (a GL dies in SFQuestDefinitionManager without it) + the jar; the client: $TOKENTEST_CLIENT_CP (default: the same; the scratch build holds TesterTokenTest).
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${TOKENTEST_CLASSES:-$DFHW/tokentest_scratch/classes;$DFHW/classes}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.tokentest=1
DB=$DFHW/dbgate_tokentest
ACC=$DB/accounts.properties
what=$1; shift
ticks=200000
if [ "$what" = "infra" ]; then ticks=${1:-200000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_tokentest.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_tokentest_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_tokentest.log $ROOT/data/frontend_tokentest.log
    mkdir -p $DFI_DFHOST/dbgate_tokentest
    [ -f $DFI_DFHOST/dbgate_tokentest/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_tokentest/
    [ -f $DFI_DFHOST/dbgate_tokentest/accounts.properties ] || printf 'nextAccountId=1\n' > $DFI_DFHOST/dbgate_tokentest/accounts.properties
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=56104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_tokentest.log > $ROOT/data/dbgate_tokentest_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 56102,56103,56105 1=127.0.0.1:56002,104=127.0.0.1:56104,103=127.0.0.1:56104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 56300,56301 1=127.0.0.1:56001,104=127.0.0.1:56104,103=127.0.0.1:56104,102=127.0.0.1:56102 xml-files/config/configuration_server_dfhost.xml 5g -Ddfhost.testerToken.file=$DB/tester_token.properties -Ddfhost.testerToken.ledger=$DB/tester_token_ledger.txt "$@"
    sleep 4
    node gld 10 101 300 56101,56106 300=127.0.0.1:56300,102=127.0.0.1:56103,104=127.0.0.1:56104,103=127.0.0.1:56104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:56101 -Ddfhost.listenPort=300@56001,102@56002,400@56003 \
      -Ddfhost.clientPort=22520 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_tokentest.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_tokentest_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "${TOKENTEST_CLIENT_CP:-$CP}" dfhost.frontend.TesterTokenTest --port 22520 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.tokentest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.tokentest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
