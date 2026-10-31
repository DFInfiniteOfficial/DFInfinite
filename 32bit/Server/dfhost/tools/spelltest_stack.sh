#!/bin/bash
# Spell-damage test stack (area spells 2026-10-22, notes/area_spells.md) on 43xxx ports + Frontend client port 21500 (never the live 31xxx / 21000 stack).
# Every JVM carries -Ddfhost.spelltest=1 so it can be found and killed without touching the live hosts or other
# agents' stacks. See Source/notes/area_spells.md. Recipe = spawntest_stack.sh with its own ports / db dir.
#   spelltest_stack.sh infra [-D...]   dbgate 49104 (dir dbgate_spelltest), stats 102, GL 300, gld 101, Frontend (client 21860, new accounts ADMIN=16)
#   spelltest_stack.sh ai [-D...]      AI node 400 (beta zone config), Frontend link 1=...:49003
#   spelltest_stack.sh client <args>   dfhost.frontend.SpellTest against port 21860
#   spelltest_stack.sh fxclient <args> dfhost.frontend.SpellFxTest (effect messages per player) against port 21860
#   spelltest_stack.sh kill            kill every JVM started with -Ddfhost.spelltest=1
#   spelltest_stack.sh status
# SPELLTEST_CLASSES=<dir> picks the compiled classes (default Source/server_host/classes); SPELLTEST_TAG=<name> names
# the logs (data/dfhost_<host>_spelltest_<tag>.log). The XStream JVM shadow sits between the classes and the jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
CLASSES="${SPELLTEST_CLASSES:-$DFHW/classes}"
CP="$CLASSES;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar"
MARK=-Ddfhost.spelltest=1
TAG=${SPELLTEST_TAG:-run}
DB=$DFHW/dbgate_spelltest
ACC=$DB/accounts.properties
what=$1; shift
ticks=200000
cd $ROOT/data/dev || exit 1
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local log="$G32W/data/dfhost_${name}_spelltest_${TAG}.log"; rm -f "$log"
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  "$JAVA" -Xmx$heap $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=$cfg -Ddfhost.maxTicks=$ticks -Ddfhost.log=$log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices -Ddfhost.services.combatTap=true "$@" -cp "$CP" dfhost.Main \
    > "$G32W/data/dfhost_${name}_spelltest_${TAG}_console.log" 2>&1 &
  echo "started $name pid $!"
}
case $what in
  infra)
    rm -f $ROOT/data/dbgate_spelltest_$TAG.log $ROOT/data/frontend_spelltest_$TAG.log
    mkdir -p $DB
    [ -f $DB/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DB/
    [ -f $ACC ] || printf 'nextAccountId=1\n' > $ACC
    "$JAVA" $MARK -cp "$CP" dfhost.dbgate.DbGateHost listen=49104 dir=$DB accounts=$ACC log=$G32W/data/dbgate_spelltest_$TAG.log > /dev/null 2>&1 &
    echo "started dbgate pid $!"
    sleep 2
    node ws102 15 102 102 49102,49103,49105 1=127.0.0.1:49002,104=127.0.0.1:49104,103=127.0.0.1:49104 xml-files/config/configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl300 9 300 300 49300,49301 1=127.0.0.1:49001,104=127.0.0.1:49104,103=127.0.0.1:49104,102=127.0.0.1:49102 xml-files/config/configuration_server_dfhost.xml 5g "$@"
    sleep 4
    node gld 10 101 300 49101,49106 300=127.0.0.1:49300,102=127.0.0.1:49103,104=127.0.0.1:49104,103=127.0.0.1:49104 xml-files/config/configuration_server_dfhost_gld.xml 2048m -Ddfhost.gameLogicNodes=300
    sleep 2
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" -Ddfhost.password=testpass -Ddfhost.peers=101=127.0.0.1:49101 -Ddfhost.listenPort=300@49001,102@49002,400@49003 \
      -Ddfhost.clientPort=21860 -Ddfhost.accessLevel=16 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$G32W/data/frontend_spelltest_$TAG.log -Ddfhost.logFrames=false dfhost.frontend.FrontendHost > $ROOT/data/frontend_spelltest_${TAG}_console.log 2>&1 &
    echo "started frontend pid $!" ;;
  ai)
    node ai400 11 400 300 "" 300=127.0.0.1:49301,101=127.0.0.1:49106,102=127.0.0.1:49105,104=127.0.0.1:49104,103=127.0.0.1:49104,1=127.0.0.1:49003 \
      xml-files/config/configuration_server_dfhost_ai.xml 6g -Ddfhost.linkHello=300,101,102,1 -Ddfhost.aiAnnounceDelayTicks=300 -Ddfhost.combatProbe=true "$@" ;;
  client)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.SpellTest --port 21860 "$@" ;;
  fxclient)   # [spell effects 2026-10-23] what caster / target / bystander receive (notes/spell_effects.md)
    cd $ROOT
    "$JAVA" $MARK -cp "$CP" dfhost.frontend.SpellFxTest --port 21860 "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.spelltest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.spelltest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
