#!/bin/bash
# [audit3 W0-A/W0-C/W1-E 2026-10-27] Agent test stack for the ingress / ownership / port hardening build, on 25xxx node ports +
# Frontend client port 24300 + clan web 24301 (never the live 31xxx / 21000 stack, never the owner's 46xxx stack).
# Every JVM carries -Ddfhost.audit3w0=1 so it can be found and killed alone.
#   audit3w0_stack.sh fresh                copy the live dbgate dir into dbgate_audit3w0 (a COPY) + tier accounts
#   audit3w0_stack.sh infra                dbgate, stats 102, GL 300, gld 101, WebGate 105, clan web, Frontend
#   audit3w0_stack.sh ai                   AI node 400 (beta zone navmeshes) for GM spawns
#   audit3w0_stack.sh client <Class> args  a dfhost.frontend test client against port 24300
#   audit3w0_stack.sh kill | status
# ARENA=1 puts the arena build (classes_arena: $W0_ARENA) first on the class path and points DfArena at a copy of
# arena/data/arena_mode.properties. Class path: $W0_CLASSES (the audit3 build) ; chatcmd_scratch/patched (access gate) ; classes ; XStream ; jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
SH=$DFHW
W0="${W0_CLASSES:-$SH/audit3w0_scratch/classes}"
AR="${W0_ARENA:-$SH/audit3w0_scratch/arena}"
CP="$W0;$SH/chatcmd_scratch/patched;$SH/classes;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
EXTRA=()
if [ "${ARENA:-0}" = "1" ]; then
  CP="$AR;$CP"
  mkdir -p $DFI_DFHOST/dbgate_audit3w0
  [ -f $DFI_DFHOST/dbgate_audit3w0/arena_mode.properties ] || cp $DFI_DFHOST/arena/data/arena_mode.properties $DFI_DFHOST/dbgate_audit3w0/
  EXTRA=(-Ddfhost.arena.file=$SH/dbgate_audit3w0/arena_mode.properties)
fi
MARK="-Ddfhost.audit3w0=1 ${W0_ALL_OPTS:-}"   # W0_ALL_OPTS: extra -D for every JVM; W0_GL_OPTS: for the GL only
DB=$SH/dbgate_audit3w0
ACC=$DB/accounts.properties
TAG=audit3w0
what=$1; shift
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_${TAG}.log"
  [ -f "$log" ] && mv -f "$log" "$G32W/data/dfhost_${name}_${TAG}_prev.log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=0 -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "${EXTRA[@]}" "$@" -cp "$CP" ${MAIN:-dfhost.Main} > "$G32W/data/dfhost_${name}_${TAG}_console.log" 2>&1 &
  echo "started $name pid $!"
}
killmark() {
  for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.audit3w0=1%'" get processid,commandline 2>/dev/null | grep -E "$1" | grep -o "[0-9]\+ *$"); do
    MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
  done
}
case $what in
  fresh)
    rm -rf $DFI_DFHOST/dbgate_audit3w0; mkdir -p $DFI_DFHOST/dbgate_audit3w0/storage $DFI_DFHOST/dbgate_audit3w0/sql
    cp $DFI_DFHOST/dbgate/schema.txt $DFI_DFHOST/dbgate_audit3w0/
    cp $DFI_DFHOST/dbgate/storage/objects.dat $DFI_DFHOST/dbgate_audit3w0/storage/
    cp $DFI_DFHOST/dbgate/sql/* $DFI_DFHOST/dbgate_audit3w0/sql/ 2>/dev/null
    printf 'account.lowbie.accessLevel=0\naccount.lowbie.id=10\naccount.support.accessLevel=1\naccount.support.id=11\naccount.gmtier.accessLevel=15\naccount.gmtier.id=12\nnextAccountId=13\n' > $DFI_DFHOST/dbgate_audit3w0/accounts.properties
    grep -v "^mode=" $ROOT/data/ingress_deny.txt > $DFI_DFHOST/dbgate_audit3w0/ingress_deny.txt   # enforce (the property default) on the test stack
    echo "dbgate_audit3w0 = copy of the live dbgate dir" ;;
  infra)
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=25104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_${TAG}.log > $ROOT/data/dbgate_${TAG}_console.log 2>&1 &
    echo "started dbgate pid $!"; sleep 2
    node ws102 15 102 102 25102,25103,25105,25108 1=127.0.0.1:25002,104=127.0.0.1:25104,103=127.0.0.1:25104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 25300,25301,25302 1=127.0.0.1:25001,104=127.0.0.1:25104,103=127.0.0.1:25104,102=127.0.0.1:25102 xml-files/config/configuration_server_dfhost.xml 5g -Ddfhost.cityRights.file=$DB/clan_build_ranks.properties ${W0_GL_OPTS:-}
    sleep 4
    node gld 10 101 300 25101,25106,25109 300=127.0.0.1:25300,102=127.0.0.1:25103,104=127.0.0.1:25104,103=127.0.0.1:25104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 3
    MAIN=dfhost.webgate.WebGateMain node webgate 12 105 300 25107 300=127.0.0.1:25302,101=127.0.0.1:25109,102=127.0.0.1:25108,104=127.0.0.1:25104,103=127.0.0.1:25104 \
        xml-files/config/configuration_server_dfhost_webgate.xml 1024m -Ddfhost.linkHello=300,101,102
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.webgate.ClanWebHost http=24301 webgate=127.0.0.1:25107 node=106 log=$G32W/data/clanweb_${TAG}.log cityRights=$DB/clan_build_ranks.properties \
      xmlDump= accounts=$ACC dbgateDir=$DB statusFile=$G32W/data/frontend_status_24300.properties patchRoot=$DB/patchroot news=$DB/news.json \
      > $ROOT/data/clanweb_${TAG}_console.log 2>&1 &
    echo "started clanweb pid $!"
    # MULTI=1: as multichar_stack.sh (no shared password, no auto-created accounts: accounts come from the web registration)
    if [ "${MULTI:-0}" = "1" ]; then FEPW=(-Ddfhost.autoCreateAccounts=false -Ddfhost.statusIntervalMs=1000); else FEPW=(-Ddfhost.password=testpass); fi
    "$JAVA" $MARK -cp "$CP" "${FEPW[@]}" -Ddfhost.peers=101=127.0.0.1:25101 -Ddfhost.listenPort=300@25001,102@25002,400@25003 \
      -Ddfhost.clientPort=24300 -Ddfhost.bind=127.0.0.1 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.statusFile=$G32W/data/frontend_status_24300.properties \
      -Ddfhost.ingress.denyFile=$DB/ingress_deny.txt -Ddfhost.ingress.allowFile=$DB/ingress_allow.txt \
      -Ddfhost.log=$G32W/data/frontend_${TAG}.log dfhost.frontend.FrontendHost > $ROOT/data/frontend_${TAG}_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  ai)
    node ai400 11 400 300 "" 300=127.0.0.1:25301,101=127.0.0.1:25106,102=127.0.0.1:25105,104=127.0.0.1:25104,103=127.0.0.1:25104,1=127.0.0.1:25003 \
      xml-files/config/configuration_server_dfhost_ai.xml 6g -Ddfhost.linkHello=300,101,102,1 -Ddfhost.histogramTop=100 -Ddfhost.aiAnnounceDelayTicks=300 "$@" ;;
  client)
    cls=$1; shift; cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.$cls --port 24300 "$@" ;;
  kill) killmark "." ;;
  status) wmic process where "name='java.exe' and commandline like '%dfhost.audit3w0=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-160 ;;
esac
