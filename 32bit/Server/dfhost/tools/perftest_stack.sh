#!/bin/bash
# [performance 2026-10-24, Source/notes/performance.md] PRIVATE performance-test stack on 45xxx ports + Frontend client port 23100
# (never the live 31xxx / 21000 stack). Same hosts, heaps, configs and -D flags as the live linux/stack.sh (dbgate, stats 102,
# GL 300, gld 101, AI 400 full_agon, Frontend; no webgate/clanweb), so the numbers compare with the VPS. Every JVM carries
# -Ddfhost.perftest=1.
#   perftest_stack.sh start            start all six hosts, wait until ready (gld loaded, AI spawnpoints, Frontend linked)
#   perftest_stack.sh client <args>    dfhost.frontend.LoadTest --port 23100 <args>
#   perftest_stack.sh kill | status
# Environment:
#   PERF_TAG=<name>       log folder data/perf/<name>/ (default run)
#   PERF_CLASSES=<dir>    compiled classes (default Source/server_host/classes)
#   PERF_JVM="..."        extra JVM options for every host (e.g. GC flags); a GC log per host is always written
#   PERF_OPTS="..."       extra -D options for every host (e.g. -Ddfhost.log.async=false -Ddfhost.logRecords=true = old logging)
#   PERF_GL_OPTS="..."    extra options for the GL only
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAVA="$JDK8/bin/java.exe"
ROOT=$DFI_GAME32
W=$G32W
CLASSES="${PERF_CLASSES:-$DFI_DFHOST/classes}"
CP="$CLASSES;$DFI_SERVER_TOOLS32/quest_check/xstream_jvm_shadow/classes;$W/Build/All/test1048.jar"
MARK=-Ddfhost.perftest=1
TAG=${PERF_TAG:-run}
OUT=$W/data/perf/$TAG
DB=$DFI_DFHOST/dbgate_perftest
ACC=$DB/accounts.properties
read -r -a JVMX <<< "${PERF_JVM:-}"
read -r -a OPTX <<< "${PERF_OPTS:-}"
read -r -a GLX <<< "${PERF_GL_OPTS:-}"
COMMON=(-Ddfhost.proxy.catalogDir=$W/Source/catalog -Djava.awt.headless=true -Dfile.encoding=Cp1252)
what=$1; shift
gc() { echo "-Xloggc:$OUT/gc_$1.log -XX:+PrintGCDetails -XX:+PrintGCDateStamps -XX:+PrintGCApplicationStoppedTime"; }
node() { # name mode nodeId serverNodeId listen peers config heap extra...
  local name=$1 mode=$2 id=$3 sid=$4 listen=$5 peers=$6 cfg=$7 heap=$8; shift 8
  local lp=(); [ -n "$listen" ] && lp=("-Ddfhost.listenPort=$listen")
  (cd $ROOT/data/dev && exec "$JAVA" -Xmx$heap $(gc $name) "${JVMX[@]}" $MARK -Ddfhost.mode=$mode -Ddfhost.nodeId=$id -Ddfhost.serverNodeId=$sid \
    -Ddfhost.javaConfig=xml-files/config/$cfg -Ddfhost.maxTicks=0 -Ddfhost.log=$OUT/$name.log "${lp[@]}" -Ddfhost.peers=$peers \
    -Ddfhost.requestHandler=dfhost.services.NativeServices "${COMMON[@]}" "${OPTX[@]}" "$@" -cp "$CP" dfhost.Main \
    > "$OUT/${name}_console.log" 2>&1) &
  echo "started $name pid $!"
}
waitfor() { # file pattern seconds
  for i in $(seq 1 $(( $3 / 3 ))); do grep -qE "$2" "$1" 2>/dev/null && return 0; sleep 3; done; echo "TIMEOUT waiting for '$2' in $1"; return 1
}
case $what in
  start)
    mkdir -p $OUT $DB
    [ -f $DB/schema.txt ] || cp $DFI_DFHOST/dbgate_postest/schema.txt $DB/
    [ -f $ACC ] || printf 'nextAccountId=1\n' > $ACC
    (cd $ROOT && exec "$JAVA" -Xmx512m $(gc dbgate) "${JVMX[@]}" $MARK "${COMMON[@]}" "${OPTX[@]}" -cp "$CP" dfhost.dbgate.DbGateHost listen=45104 dir=$DB accounts=$ACC log=$OUT/dbgate.log > $OUT/dbgate_console.log 2>&1) &
    sleep 2
    node stats 15 102 102 45102,45103,45105,45108 1=127.0.0.1:45002,104=127.0.0.1:45104,103=127.0.0.1:45104 configuration_server_dfhost_stats.xml 2048m
    sleep 4
    node gl 9 300 300 45300,45301,45302 1=127.0.0.1:45001,104=127.0.0.1:45104,103=127.0.0.1:45104,102=127.0.0.1:45102 configuration_server_dfhost.xml 4g \
      -Ddfhost.gank.seconds=300 -Ddfhost.gank.releaseSeconds=3 "${GLX[@]}"
    sleep 4
    node gld 10 101 300 45101,45106,45109 300=127.0.0.1:45300,102=127.0.0.1:45103,104=127.0.0.1:45104,103=127.0.0.1:45104 configuration_server_dfhost_gld.xml 1g \
      -Ddfhost.gameLogicNodes=300 -Ddfhost.saveAllSeconds=300
    sleep 2
    (cd $ROOT && exec "$JAVA" -Xmx512m $(gc frontend) "${JVMX[@]}" $MARK "${COMMON[@]}" "${OPTX[@]}" -cp "$CP" -Ddfhost.password=testpass \
      -Ddfhost.peers=101=127.0.0.1:45101 -Ddfhost.listenPort=300@45001,102@45002,400@45003 -Ddfhost.clientPort=23100 -Ddfhost.accounts=$ACC \
      -Ddfhost.log=$OUT/frontend.log -Ddfhost.recordTypes=$W/Source/catalog/proxy_table.csv -Ddfhost.statusFile= dfhost.frontend.FrontendHost \
      > $OUT/frontend_console.log 2>&1) &
    waitfor $OUT/gld.log "Load Completed: true" 300 || exit 1
    node ai 11 400 300 "" 300=127.0.0.1:45301,101=127.0.0.1:45106,102=127.0.0.1:45105,104=127.0.0.1:45104,103=127.0.0.1:45104,1=127.0.0.1:45003 \
      configuration_server_dfhost_ai_full_agon.xml 6g -Ddfhost.linkHello=300,101,102 -Ddfhost.histogramTop=400 -Ddfhost.aiAnnounceDelayTicks=500
    waitfor $OUT/ai.log "spawn-point requests=[1-9]" 600 || exit 1
    waitfor $OUT/frontend.log "node link in:[0-9]+ \(node300\): connected" 60 || exit 1
    echo "READY ($OUT)" ;;
  client)
    cd $ROOT && "$JAVA" $MARK -cp "$CP" "${COMMON[@]}" dfhost.frontend.LoadTest --port 23100 --tag $TAG "$@" ;;
  kill)
    for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.perftest=1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
      MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $pid"
    done ;;
  status)
    wmic process where "name='java.exe' and commandline like '%dfhost.perftest=1%'" get processid,commandline 2>/dev/null | sed 's/ -cp .*//' | cut -c1-200 ;;
esac
