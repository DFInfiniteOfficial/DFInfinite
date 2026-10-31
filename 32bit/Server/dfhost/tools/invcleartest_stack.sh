#!/bin/bash
# [inventory clear 2026-10-22] Copy of deathtest_stack.sh on 41xxx ports + client port 21820 (notes/inventory_clear_fix.md).
# Every JVM carries -Ddfhost.invcleartest=1 so it can be found and killed without touching the live hosts or other agents' stacks.
# Frontend default access level 16 (ADMIN) so the simulated client may use GM commands.
#   deathtest_stack.sh infra [maxTicks]   dbgate 41104 (dir dbgate_invclear), stats 102, GL 300, gld 101, Frontend (client port 21820)
#   deathtest_stack.sh client <args>      dfhost.frontend.DeathMountTest against port 21820
#   deathtest_stack.sh kill               kill every JVM started with -Ddfhost.invcleartest=1
#   deathtest_stack.sh status
# The accounts file dbgate_invclear/accounts.properties is given to BOTH the Frontend (-Ddfhost.accounts) and the dbgate
# (accounts=), so the dbgate mirrors every new account into login_accounts / User.
# Class path: classes (or $INVCLEAR_CLASSES) + the XStream JVM shadow (a GL dies in SFQuestDefinitionManager without it) + the jar; the client: $INVCLEAR_CLIENT_CP (a scratch build holding DeathMountTest).
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${INVCLEAR_CLASSES:-$DFHW/classes}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.invcleartest=1
DB=$DFHW/dbgate_invclear
ACC=$DB/accounts.properties
what=$1; shift
ticks=200000
if [ "$what" = "infra" ]; then ticks=${1:-200000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_invclear.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_invclear_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_invclear.log $ROOT/data/frontend_invclear.log
    mkdir -p $DFI_DFHOST/dbgate_invclear
    [ -f $DFI_DFHOST/dbgate_invclear/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_invclear/
    [ -f $DFI_DFHOST/dbgate_invclear/accounts.properties ] || printf 'nextAccountId=1\n' > $DFI_DFHOST/dbgate_invclear/accounts.properties
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=41104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_invclear.log > $ROOT/data/dbgate_invclear_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 41102,41103,41105 1=127.0.0.1:41002,104=127.0.0.1:41104,103=127.0.0.1:41104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 41300,41301 1=127.0.0.1:41001,104=127.0.0.1:41104,103=127.0.0.1:41104,102=127.0.0.1:41102 xml-files/config/configuration_server_dfhost.xml 5g -Ddfhost.services.logMcPos=20 "$@"
    sleep 4
    node gld 10 101 300 41101,41106 300=127.0.0.1:41300,102=127.0.0.1:41103,104=127.0.0.1:41104,103=127.0.0.1:41104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:41101 -Ddfhost.listenPort=300@41001,102@41002,400@41003 \
      -Ddfhost.clientPort=21820 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_invclear.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_invclear_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "${INVCLEAR_CLIENT_CP:-$CP}" dfhost.frontend.DeathMountTest --port 21820 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.invcleartest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.invcleartest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
