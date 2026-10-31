#!/bin/bash
# [spawn health 2026-10-23, notes/spawn_health.md] Copy of spawncensus_stack.sh on 54xxx ports (36xxx = map lab) + client port 21970, AI node on full_agon; GL and AI share the snapshot data/spawnhealth_private.tsv.
# Never the live 31xxx / 21000 stack; the portal agent uses 39xxx + 21840.
# Every JVM carries -Ddfhost.spawnhealth=1 so it can be found and killed without touching the live hosts.
# See Source/notes/spawning_and_gm_spawn.md.
#   spawntest_stack.sh infra [maxTicks]        dbgate 54104, stats 102, GL 300, gld 101, Frontend (client port 21970, new accounts ADMIN=16)
#   spawntest_stack.sh ai [maxTicks] [-D...]   AI node 400 (beta zone, 76 navmeshes; NO forced spawning unless you add -Ddfhost.forceSpawn=true)
#   spawntest_stack.sh client <args>           dfhost.frontend.GmSpawnTest against port 21970 (see its header for the arguments)
#   spawntest_stack.sh kill                    kill every JVM started with -Ddfhost.spawnhealth=1
#   spawntest_stack.sh status
# Class path: classes + the XStream JVM shadow (a GL dies in SFQuestDefinitionManager without it) + the jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CP="${SPAWNHEALTH_CP:-$DFHW/classes;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar}"
MARK=-Ddfhost.spawnhealth=1
what=$1; shift
ticks=120000
if [ "$what" != "client" ] && [ "$what" != "kill" ] && [ "$what" != "status" ]; then ticks=${1:-120000}; [ $# -gt 0 ] && shift; fi
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_spawnhealth.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices -Ddfhost.spawnHealth.file=$G32W/data/spawnhealth_private.tsv "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_spawnhealth_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_spawnhealth.log $ROOT/data/frontend_spawnhealth.log
    mkdir -p $DFI_DFHOST/dbgate_spawnhealth
    [ -f $DFI_DFHOST/dbgate_spawnhealth/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_spawnhealth/
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=54104 dir=$DFHW/dbgate_spawnhealth log=$G32W/data/dbgate_spawnhealth.log > /dev/null 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 54102,54103,54105 1=127.0.0.1:54002,104=127.0.0.1:54104,103=127.0.0.1:54104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 54300,54301 1=127.0.0.1:54001,104=127.0.0.1:54104,103=127.0.0.1:54104,102=127.0.0.1:54102 xml-files/config/configuration_server_dfhost.xml 5g
    sleep 4
    node gld 10 101 300 54101,54106 300=127.0.0.1:54300,102=127.0.0.1:54103,104=127.0.0.1:54104,103=127.0.0.1:54104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:54101 -Ddfhost.listenPort=300@54001,102@54002,400@54003 \
      -Ddfhost.clientPort=21970 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$DFHW/accounts/accounts_spawnhealth.properties \
      -Ddfhost.log=$G32W/data/frontend_spawnhealth.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_spawnhealth_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  ai)
    # beta zone = the 64 levels around S18-V21 (76 shipped navmeshes), enough for the V20 test area; the Frontend link (1=...)
    # carries the players' positions to the AI node's sensor index, as stack.ps1 does live. forceSpawn is OFF here on purpose.
    node ai400 11 400 300 "" 300=127.0.0.1:54301,101=127.0.0.1:54106,102=127.0.0.1:54105,104=127.0.0.1:54104,103=127.0.0.1:54104,1=127.0.0.1:54003 \
      xml-files/config/${AI_CONFIG:-configuration_server_dfhost_ai_full_agon.xml} 10g -Ddfhost.linkHello=300,101,102 -Ddfhost.histogramTop=400 -Ddfhost.aiAnnounceDelayTicks=500 "$@" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "${CENSUS_CLIENT_CP:+$CENSUS_CLIENT_CP;}$CP" ${CENSUS_CLIENT:-dfhost.frontend.PortalTest} --port 21970 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.spawnhealth=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.spawnhealth=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
