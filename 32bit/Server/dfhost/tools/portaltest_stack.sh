#!/bin/bash
# [dungeon portals 2026-10-22, notes/dungeon_portals.md] Copy of invcleartest_stack.sh on 39xxx ports + client port 21840.
# Every JVM carries -Ddfhost.portaltest=1 so it can be found and killed without touching the live hosts or other agents stacks.
#   portaltest_stack.sh infra [maxTicks] [GL -D...]   dbgate 39104 (dir dbgate_portal), stats 102, GL 300, gld 101, Frontend 21840
#   portaltest_stack.sh client <args>                dfhost.frontend.PortalTest against port 21840 (class path $PORTAL_CLIENT_CP)
#   portaltest_stack.sh kill | status
# Class path: [$PORTAL_OVERLAY (changed classes only) ;] $PORTAL_CLASSES (default classes) + the XStream JVM shadow + the jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${PORTAL_CLASSES:-$DFHW/classes}"
CP="${PORTAL_OVERLAY:+$PORTAL_OVERLAY;}$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.portaltest=1
DB=$DFHW/dbgate_portal
ACC=$DB/accounts.properties
what=$1; shift
ticks=200000
if [ "$what" = "infra" ]; then ticks=${1:-200000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_portal.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_portal_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_portal.log $ROOT/data/frontend_portal.log
    mkdir -p $DFI_DFHOST/dbgate_portal
    [ -f $DFI_DFHOST/dbgate_portal/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_portal/
    [ -f $DFI_DFHOST/dbgate_portal/accounts.properties ] || printf 'nextAccountId=1\n' > $DFI_DFHOST/dbgate_portal/accounts.properties
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=39104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_portal.log > $ROOT/data/dbgate_portal_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 39102,39103,39105 1=127.0.0.1:39002,104=127.0.0.1:39104,103=127.0.0.1:39104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 39300,39301 1=127.0.0.1:39001,104=127.0.0.1:39104,103=127.0.0.1:39104,102=127.0.0.1:39102 xml-files/config/configuration_server_dfhost.xml 5g -Ddfhost.services.logMcPos=20 "$@"
    sleep 4
    node gld 10 101 300 39101,39106 300=127.0.0.1:39300,102=127.0.0.1:39103,104=127.0.0.1:39104,103=127.0.0.1:39104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:39101 -Ddfhost.listenPort=300@39001,102@39002,400@39003 \
      -Ddfhost.clientPort=21840 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_portal.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_portal_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "${PORTAL_CLIENT_CP:-$CP}" dfhost.frontend.PortalTest --port 21840 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.portaltest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.portaltest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
