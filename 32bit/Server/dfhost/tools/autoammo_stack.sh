#!/bin/bash
# [auto ammo 2026-10-23] Copy of invcleartest_stack.sh on 37xxx ports + client port 22410 (notes/auto_ammo.md).
# Every JVM carries -Ddfhost.autoammotest=1 so it can be found and killed without touching the live hosts or other agents' stacks.
# Frontend default access level 16 (ADMIN) so the simulated client may use GM commands.
#   autoammo_stack.sh infra [maxTicks]   dbgate 37104 (dir dbgate_autoammo), stats 102, GL 300, gld 101, Frontend (client port 22410)
#   autoammo_stack.sh client <args>      dfhost.frontend.AutoAmmoTest against port 22410
#   autoammo_stack.sh kill               kill every JVM started with -Ddfhost.autoammotest=1
#   autoammo_stack.sh status
# The accounts file dbgate_autoammo/accounts.properties is given to BOTH the Frontend (-Ddfhost.accounts) and the dbgate
# (accounts=), so the dbgate mirrors every new account into login_accounts / User.
# Class path: classes (or $AUTOAMMO_CLASSES) + the XStream JVM shadow (a GL dies in SFQuestDefinitionManager without it) + the jar; the client: $AUTOAMMO_CLIENT_CP (a scratch build holding DeathMountTest).
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${AUTOAMMO_CLASSES:-$DFHW/autoammo_scratch/classes;$DFHW/classes}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.autoammotest=1
DB=$DFHW/dbgate_autoammo
ACC=$DB/accounts.properties
what=$1; shift
ticks=200000
if [ "$what" = "infra" ]; then ticks=${1:-200000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_autoammo.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_autoammo_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_autoammo.log $ROOT/data/frontend_autoammo.log
    mkdir -p $DFI_DFHOST/dbgate_autoammo
    [ -f $DFI_DFHOST/dbgate_autoammo/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_autoammo/
    [ -f $DFI_DFHOST/dbgate_autoammo/accounts.properties ] || printf 'nextAccountId=1\n' > $DFI_DFHOST/dbgate_autoammo/accounts.properties
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=37104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_autoammo.log > $ROOT/data/dbgate_autoammo_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 37102,37103,37105 1=127.0.0.1:37002,104=127.0.0.1:37104,103=127.0.0.1:37104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 37300,37301 1=127.0.0.1:37001,104=127.0.0.1:37104,103=127.0.0.1:37104,102=127.0.0.1:37102 xml-files/config/configuration_server_dfhost.xml 5g -Ddfhost.services.logMcPos=20 "$@"
    sleep 4
    node gld 10 101 300 37101,37106 300=127.0.0.1:37300,102=127.0.0.1:37103,104=127.0.0.1:37104,103=127.0.0.1:37104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:37101 -Ddfhost.listenPort=300@37001,102@37002,400@37003 \
      -Ddfhost.clientPort=22410 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_autoammo.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_autoammo_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "${AUTOAMMO_CLIENT_CP:-$CP}" dfhost.frontend.AutoAmmoTest --port 22410 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.autoammotest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.autoammotest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
