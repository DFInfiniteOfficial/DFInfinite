#!/bin/bash
# Multi-character test stack (Source/notes/account_system.md 12): 39xxx node ports, Frontend client port 21960, web gate HTTP 39080.
# Never the live 31xxx / 21000 / 21080 stack. Every JVM carries -Ddfhost.multichar=1 so `kill` touches only these.
#   multichar_stack.sh infra [classesDir]   dbgate 39104 (dir dbgate_multichar, fresh), stats 102, GL 300, gld 101,
#                                           Frontend (client 21960, autoCreateAccounts=false, NO shared password),
#                                           clanweb (http 39080, same accounts file, same dbgate dir, own status file)
#   multichar_stack.sh keep [classesDir]    the same JVMs on the EXISTING dbgate_multichar dir (restart / persistence check)
#   multichar_stack.sh e2e [classesDir] [test args]   dfhost.frontend.MultiCharTest against 21960 / 39080
#   MULTICHAR_MAX=n -> every JVM -Ddfhost.maxCharactersPerAccount=n; MULTICHAR_FE_MAX=n -> Frontend + clanweb only;
#   MULTICHAR_FE_OPTS="-D..." extra Frontend options (e.g. -Ddfhost.createTimeoutMs=15000); MCOPTS = test JVM options
#   multichar_stack.sh kill                 kill every JVM started with -Ddfhost.multichar=1
#   multichar_stack.sh status
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
what=$1; shift
CLASSES="${1:-${ACCTTEST2_CLASSES:-$DFHW/classes}}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.multichar=1
DB=$DFHW/dbgate_multichar
ACC=$DB/accounts.properties
ticks=2000000
MAXALL=${MULTICHAR_MAX:+-Ddfhost.maxCharactersPerAccount=$MULTICHAR_MAX}       # every JVM (as linux/stack.sh COMMON)
FEMAX=${MULTICHAR_FE_MAX:+-Ddfhost.maxCharactersPerAccount=$MULTICHAR_FE_MAX}   # Frontend + clanweb only (last -D wins)
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_multichar.log"; rm -f "$log"
  "$JAVA" -Xmx$heap $MARK $MAXALL -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log -Ddfhost.listenPort=$listen -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_multichar_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra|keep)
    if [ "$what" = infra ]; then
    rm -rf $DFI_DFHOST/dbgate_multichar
    mkdir -p $DFI_DFHOST/dbgate_multichar/patchroot/files/Build/All
    cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_multichar/
    printf 'nextAccountId=1\n' > $ACC
    printf '{"motd":"multichar motd","items":[{"date":"2026-10-21","title":"Test news","body":"from the test stack"}]}\n' > $DB/news.json
    printf '{"format":1,"version":"multichar-1","files_base":"files/","files":{}}\n' > $DB/patchroot/manifest.json
    printf 'hello patch\n' > $DB/patchroot/files/Build/All/hello.txt
    fi
    rm -f $ROOT/data/dbgate_multichar.log $ROOT/data/frontend_multichar.log $ROOT/data/clanweb_multichar.log $ROOT/data/frontend_status_21960.properties
    cd $ROOT/data/dev || exit 1
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=39104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_multichar.log > $ROOT/data/dbgate_multichar_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 39102,39103,39105 1=127.0.0.1:39002,104=127.0.0.1:39104,103=127.0.0.1:39104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 39300,39301 1=127.0.0.1:39001,104=127.0.0.1:39104,103=127.0.0.1:39104,102=127.0.0.1:39102 xml-files/config/configuration_server_dfhost.xml 5g
    sleep 4
    node gld 10 101 300 39101,39106 300=127.0.0.1:39300,102=127.0.0.1:39103,104=127.0.0.1:39104,103=127.0.0.1:39104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.peers=101=127.0.0.1:39101 -Ddfhost.listenPort=300@39001,102@39002,400@39003 \
      -Ddfhost.clientPort=21960 -Ddfhost.bind=127.0.0.1 -Ddfhost.accounts=$ACC -Ddfhost.autoCreateAccounts=false -Ddfhost.statusIntervalMs=1000 $MAXALL $FEMAX $MULTICHAR_FE_OPTS \
      -Ddfhost.log=$G32W/data/frontend_multichar.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_multichar_console.log 2>&1 &
    echo "started frontend pid $!"
    "$JAVA" $MARK $MAXALL $FEMAX -cp "$CP" dfhost.webgate.ClanWebHost http=39080 webgate=127.0.0.1:39107 node=106 log=$G32W/data/clanweb_multichar.log \
      xmlDump= accounts=$ACC dbgateDir=$DB statusFile=$G32W/data/frontend_status_21960.properties \
      patchRoot=$DB/patchroot news=$DB/news.json > $ROOT/data/clanweb_multichar_console.log 2>&1 &
    echo "started clanweb pid $!" ;;
  e2e)
    cd $ROOT
    "$JAVA" $MARK $MCOPTS -cp "$CP" dfhost.frontend.MultiCharTest --port 21960 --http http://127.0.0.1:39080 --dbgate $DB "${@:2}" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.multichar=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.multichar=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
