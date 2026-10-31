#!/bin/bash
# Account-system test stack (Source/notes/account_system.md 6): 48xxx node ports, Frontend client port 21900, web gate HTTP 48080.
# Never the live 31xxx / 21000 / 21080 stack. Every JVM carries -Ddfhost.accttest2=1 so `kill` touches only these.
#   accttest2_stack.sh infra [classesDir]   dbgate 48104 (dir dbgate_accttest2, fresh), stats 102, GL 300, gld 101,
#                                           Frontend (client 21900, autoCreateAccounts=false, NO shared password),
#                                           clanweb (http 48080, same accounts file, same dbgate dir, own status file)
#   accttest2_stack.sh e2e [classesDir]     dfhost.frontend.AccountE2ETest against 21900 / 48080
#   accttest2_stack.sh kill                 kill every JVM started with -Ddfhost.accttest2=1
#   accttest2_stack.sh status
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
MARK=-Ddfhost.accttest2=1
DB=$DFHW/dbgate_accttest2
ACC=$DB/accounts.properties
ticks=200000
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_accttest2.log"; rm -f "$log"
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log -Ddfhost.listenPort=$listen -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "$@" -cp "$CP" dfhost.Main > "$G32W/data/dfhost_${name}_accttest2_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -rf $DFI_DFHOST/dbgate_accttest2
    mkdir -p $DFI_DFHOST/dbgate_accttest2/patchroot/files/Build/All
    cp $DFI_DFHOST/dbgate_postest/schema.txt $DFI_DFHOST/dbgate_accttest2/
    printf 'nextAccountId=1\n' > $ACC
    printf '{"motd":"accttest2 motd","items":[{"date":"2026-10-21","title":"Test news","body":"from the test stack"}]}\n' > $DB/news.json
    printf '{"format":1,"version":"accttest2-1","files_base":"files/","files":{}}\n' > $DB/patchroot/manifest.json
    printf 'hello patch\n' > $DB/patchroot/files/Build/All/hello.txt
    rm -f $ROOT/data/dbgate_accttest2.log $ROOT/data/frontend_accttest2.log $ROOT/data/clanweb_accttest2.log $ROOT/data/frontend_status_21900.properties
    cd $ROOT/data/dev || exit 1
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=48104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_accttest2.log > $ROOT/data/dbgate_accttest2_console.log 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 48102,48103,48105 1=127.0.0.1:48002,104=127.0.0.1:48104,103=127.0.0.1:48104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 48300,48301 1=127.0.0.1:48001,104=127.0.0.1:48104,103=127.0.0.1:48104,102=127.0.0.1:48102 xml-files/config/configuration_server_dfhost.xml 5g
    sleep 4
    node gld 10 101 300 48101,48106 300=127.0.0.1:48300,102=127.0.0.1:48103,104=127.0.0.1:48104,103=127.0.0.1:48104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.peers=101=127.0.0.1:48101 -Ddfhost.listenPort=300@48001,102@48002,400@48003 \
      -Ddfhost.clientPort=21900 -Ddfhost.bind=127.0.0.1 -Ddfhost.accounts=$ACC -Ddfhost.autoCreateAccounts=false -Ddfhost.statusIntervalMs=1000 \
      -Ddfhost.log=$G32W/data/frontend_accttest2.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_accttest2_console.log 2>&1 &
    echo "started frontend pid $!"
    "$JAVA" $MARK -cp "$CP" dfhost.webgate.ClanWebHost http=48080 webgate=127.0.0.1:48107 node=106 log=$G32W/data/clanweb_accttest2.log \
      xmlDump= accounts=$ACC dbgateDir=$DB statusFile=$G32W/data/frontend_status_21900.properties \
      patchRoot=$DB/patchroot news=$DB/news.json > $ROOT/data/clanweb_accttest2_console.log 2>&1 &
    echo "started clanweb pid $!" ;;
  e2e)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.AccountE2ETest --port 21900 --http http://127.0.0.1:48080 --dbgate $DB ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.accttest2=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.accttest2=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
