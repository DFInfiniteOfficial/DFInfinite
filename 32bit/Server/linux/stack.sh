#!/usr/bin/env bash
# Darkfall Infinite (dfhost) - Linux start / stop / status of the 8-host server stack.
# The Linux twin of Source\server_host\stack.ps1 (which stays the Windows entry point): same hosts, same order, same -D
# flags, same restart groups, same log names and log rotation. Paths come from the folder this script sits in (or $DFI_ROOT).
#
#   linux/stack.sh start            start every host that is not running (dbgate, stats, gl, gld, ai, webgate, clanweb, frontend)
#   linux/stack.sh stop             stop them (reverse order; SIGTERM, then SIGKILL after 20 s - the dbgate gets 60 s, DFI_STOP_GRACE_DBGATE)
#   linux/stack.sh restart          stop, then start
#   linux/stack.sh status           pid, start time, RSS and the last report line of each log
#   linux/stack.sh start gl gld     only these (+ their restart group, as stack.ps1 -Only)
#   linux/stack.sh check [300]      wait (max 300 s) until every host's log shows its ready marker; exit 0 = all ready
#   linux/stack.sh save             ask the gld for a save-all now and wait for it (no stop)
#
# [persistence audit 2026-10-22, Source/notes/persistence_audit.md] stop / restart of the game group (gl, gld, stats) first SAVES:
# Frontend down first (if selected), then the game's own save-all through the gld's SaveRelay (request file, ~2-4 s, max
# DFI_SAVE_WAIT s, default 120), then SIGTERM/SIGKILL as before. DFI_NO_SAVE=1 skips it (emergency). Periodic save-all every
# DFI_SAVE_SECONDS (default 300; the game's default was 1200 s).
#
# Environment (all optional):
#   DFI_ROOT         install root holding Build/, Source/, data/, dist/ (default: the parent of this script's folder)
#   DFI_PORT_OFFSET  added to EVERY port (node links 31xxx, game 21000, http 21080, https 21443); default 0.
#                    A second stack on the same machine (e.g. a test copy next to the live one) uses 7000.
#   JAVA             java 8 binary (default: Temurin 8 under /usr/lib/jvm, else `java` on PATH)
#   DFI_HEAP_GL / _AI / _STATS / _GLD / _WEBGATE / _DBGATE / _CLANWEB / _FRONTEND   -Xmx per host
#                    (defaults = stack.ps1: 6g, 10g, 2048m, 2048m, 1024m; the last three unset = JVM default)
#   DFI_HOSTS        the hosts this stack runs, commas or spaces (default all 8). [arena 2026-10-23] The arena server runs without the AI host:
#                    DFI_HOSTS=dbgate,stats,gl,gld,webgate,clanweb,frontend (Source/notes/arena_server_vps.md)
#   DFI_READY_AI     [arena 2026-10-24] the AI host's READY pattern for "check" (default: spawn-point requests=[1-9], i.e. the world's
#                    spawnpoints loaded). The x27-only arena has no spawnpoint: its stack.env sets "spawn-point requests=[0-9]".
#   DFI_CLASSES_PRE  class folder(s) put IN FRONT of Source/server_host/classes (arena: Source/server_host/classes_arena)
#   DFI_JAVA_OPTS    extra -D options for every game host (dbgate .. frontend), separated by commas or spaces
#   DFI_GL_OPTS      extra -D options for the GL host only
#   DFI_PUBLIC_BIND  bind address of the Frontend's game port (default 0.0.0.0, as on Windows)
#   DFI_MAX_CHARACTERS  characters one account may own (default 4, 0 = no limit; Source/notes/account_system.md 12)
#   DFI_GANK_SECONDS / DFI_GANK_RELEASE_SECONDS   knocked-down time before the automatic death (300) and the delay before the
#                    downed player may release (3); default down time 300; GL only (Source/notes/gank_mode.md; the game had 120 / 30)
#
# Restart rules (STATE_OF_THE_WORK.md "Live stack restart", same as stack.ps1): GL, gld and stats only restart together,
# in the order stats -> GL -> gld (+ ai, webgate). dbgate, clanweb and frontend can restart alone.
set -u
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="${DFI_ROOT:-$(cd "$SELF_DIR/.." && pwd)}"
# [arena 2026-10-23] A second stack on the same machine keeps its settings in <its root>/linux/stack.env (sourced here; variables
# already set in the environment win). The arena's file sets DFI_PORT_OFFSET=1000 etc., so even a bare "stack.sh status|stop" of
# the arena copy only ever sees the arena's processes (stack id dfi1000), never the main stack's (dfi0). No file = unchanged.
if [ -f "$SELF_DIR/stack.env" ]; then
  while IFS='=' read -r _k _v; do
    case "$_k" in DFI_[A-Z_]*) [ -z "${!_k+x}" ] && export "$_k=$_v" ;; esac
  done < <(grep -E '^DFI_[A-Z_]+=' "$SELF_DIR/stack.env")
  ROOT="${DFI_ROOT:-$(cd "$SELF_DIR/.." && pwd)}"
fi
O="${DFI_PORT_OFFSET:-0}"
HERE="$ROOT/Source/server_host"
DATA="$ROOT/data"
DEV="$ROOT/data/dev"
SECRETS="$HERE/secrets"
STACK_ID="dfi$O"          # every JVM carries -Ddfhost.stackId=<id>:<host>; status/stop find processes by it
TICKS=0                   # 0 = run until stopped (as stack.ps1)
if [ -z "${JAVA:-}" ]; then
  JAVA=$(ls -d /usr/lib/jvm/temurin-8-jdk*/bin/java 2>/dev/null | head -1)
  [ -n "$JAVA" ] || JAVA=$(command -v java)
fi
# class path: our classes, then the XStream JVM shadow (quest loading on a non-"Sun" JVM), then the game jar. ':' on Linux.
CP="${DFI_CLASSES_PRE:+$DFI_CLASSES_PRE:}$HERE/classes:$ROOT/Source/tools/quest_check/xstream_jvm_shadow/classes:$ROOT/Build/All/test1048.jar"
p() { echo $(( $1 + O )); }
LOC=127.0.0.1

# Every path the Windows build defaults to (the Windows game install folder) is passed explicitly here.
COMMON=(-Ddfhost.dataRoot="$DEV/dfdata" -Ddfhost.basePath="$DEV" -Ddfhost.configDir="$ROOT/Build/All/Bin"
        -Ddfhost.proxy.catalogDir="$ROOT/Source/catalog" -Djava.awt.headless=true
        -Dfile.encoding=Cp1252)   # = the Windows default: the 2008 game code converts bytes<->strings with the platform charset
# [multi-character 2026-10-23] characters per account for the Frontend, the GL and clanweb alike (unset = 4, 0 = no limit)
if [ -n "${DFI_MAX_CHARACTERS:-}" ]; then COMMON+=(-Ddfhost.maxCharactersPerAccount=$DFI_MAX_CHARACTERS); fi
if [ -n "${DFI_JAVA_OPTS:-}" ]; then read -r -a _xo <<< "${DFI_JAVA_OPTS//,/ }"; COMMON+=("${_xo[@]}"); fi
GLX=(); if [ -n "${DFI_GL_OPTS:-}" ]; then read -r -a GLX <<< "${DFI_GL_OPTS//,/ }"; fi

ALL=(dbgate stats gl gld ai webgate clanweb frontend)
if [ -n "${DFI_HOSTS:-}" ]; then _keep=(); for n in "${ALL[@]}"; do [[ " ${DFI_HOSTS//,/ } " == *" $n "* ]] && _keep+=($n); done; ALL=("${_keep[@]}"); fi
declare -A LOGF=([dbgate]=dbgate.log [stats]=dfhost_gl102_live.log [gl]=dfhost_gl_live.log [gld]=dfhost_gld_live.log
                 [ai]=dfhost_ai_live.log [webgate]=dfhost_webgate_live.log [clanweb]=clanweb.log [frontend]=frontend_host.log)
declare -A CWD=([dbgate]="$ROOT" [stats]="$DEV" [gl]="$DEV" [gld]="$DEV" [ai]="$DEV" [webgate]="$DEV" [clanweb]="$ROOT" [frontend]="$ROOT")
declare -A GROUP=([gl]="stats gl gld ai webgate" [gld]="stats gl gld ai webgate" [stats]="stats gl gld ai webgate")

shared_password() {   # first line, without CR / BOM / blanks (the file may come from Windows)
  head -n1 "$SECRETS/shared_password.txt" 2>/dev/null | tr -d '\r\n' | sed -e 's/^\xEF\xBB\xBF//' -e 's/^[ \t]*//' -e 's/[ \t]*$//'
}

node_args() { # mode node serverNode listen peers log config heap extra...
  local mode=$1 node=$2 sn=$3 listen=$4 peers=$5 log=$6 cfg=$7 heap=$8; shift 8
  ARGS=(-Xmx$heap -Ddfhost.mode=$mode -Ddfhost.nodeId=$node -Ddfhost.serverNodeId=$sn
        -Ddfhost.javaConfig=xml-files/config/$cfg -Ddfhost.maxTicks=$TICKS -Ddfhost.log="$DATA/$log"
        -Ddfhost.requestHandler=dfhost.services.NativeServices "${COMMON[@]}")
  [ -n "$listen" ] && ARGS+=(-Ddfhost.listenPort=$listen)
  [ -n "$peers" ] && ARGS+=(-Ddfhost.peers=$peers)
  ARGS+=("$@" -cp "$CP" dfhost.Main)
}

host_args() { # sets ARGS for host $1
  local pw
  case $1 in
    dbgate)
      ARGS=(${DFI_HEAP_DBGATE:+-Xmx$DFI_HEAP_DBGATE} "${COMMON[@]}" -cp "$CP" dfhost.dbgate.DbGateHost listen=$(p 31104)
            dir="$HERE/dbgate" accounts="$HERE/accounts/accounts.properties" log="$DATA/dbgate.log") ;;
    stats)
      node_args 15 102 102 "$(p 31102),$(p 31103),$(p 31105),$(p 31108)" \
        "1=$LOC:$(p 31002),104=$LOC:$(p 31104),103=$LOC:$(p 31104)" \
        dfhost_gl102_live.log configuration_server_dfhost_stats.xml "${DFI_HEAP_STATS:-2048m}" ;;
    gl)   # terrain tiles + 76 navmeshes for ray casts
      node_args 9 300 300 "$(p 31300),$(p 31301),$(p 31302)" \
        "1=$LOC:$(p 31001),104=$LOC:$(p 31104),103=$LOC:$(p 31104),102=$LOC:$(p 31102)" \
        dfhost_gl_live.log configuration_server_dfhost.xml "${DFI_HEAP_GL:-6g}"         -Ddfhost.gank.seconds=${DFI_GANK_SECONDS:-300} -Ddfhost.gank.releaseSeconds=${DFI_GANK_RELEASE_SECONDS:-3} ${GLX[@]+"${GLX[@]}"} ;;   # [gank timer] knocked down 300 s = time for a revive (game 120), release after 3 s (game 30)
    gld)
      node_args 10 101 300 "$(p 31101),$(p 31106),$(p 31109)" \
        "300=$LOC:$(p 31300),102=$LOC:$(p 31103),104=$LOC:$(p 31104),103=$LOC:$(p 31104)" \
        dfhost_gld_live.log configuration_server_dfhost_gld.xml "${DFI_HEAP_GLD:-2048m}" -Ddfhost.gameLogicNodes=300 \
        -Ddfhost.saveAllSeconds=${DFI_SAVE_SECONDS:-300} ;;   # [persistence audit] periodic save-all 1200 -> 300 s
    ai)   # spawnpoints + monster AI; 1,936 generated navmeshes
      node_args 11 400 300 "" \
        "300=$LOC:$(p 31301),101=$LOC:$(p 31106),102=$LOC:$(p 31105),104=$LOC:$(p 31104),103=$LOC:$(p 31104),1=$LOC:$(p 31003)" \
        dfhost_ai_live.log configuration_server_dfhost_ai_full_agon.xml "${DFI_HEAP_AI:-10g}" \
        -Ddfhost.linkHello=300,101,102 -Ddfhost.histogramTop=400 -Ddfhost.aiAnnounceDelayTicks=500 ;;
    webgate)  # clan window's server side, started through WebGateMain
      ARGS=(-Xmx${DFI_HEAP_WEBGATE:-1024m} -Ddfhost.mode=12 -Ddfhost.nodeId=105 -Ddfhost.serverNodeId=300
            -Ddfhost.javaConfig=xml-files/config/configuration_server_dfhost_webgate.xml -Ddfhost.maxTicks=$TICKS
            -Ddfhost.log="$DATA/dfhost_webgate_live.log" -Ddfhost.requestHandler=dfhost.services.NativeServices "${COMMON[@]}"
            -Ddfhost.listenPort=$(p 31107)
            -Ddfhost.peers=300=$LOC:$(p 31302),101=$LOC:$(p 31109),102=$LOC:$(p 31108),104=$LOC:$(p 31104),103=$LOC:$(p 31104)
            -Ddfhost.linkHello=300,101,102 -cp "$CP" dfhost.webgate.WebGateMain) ;;
    clanweb)  # clan/journal pages + launcher API (passwords over HTTPS only) + /patch/*
      ARGS=(${DFI_HEAP_CLANWEB:+-Xmx$DFI_HEAP_CLANWEB} "${COMMON[@]}" -cp "$CP" dfhost.webgate.ClanWebHost http=$(p 21080)
            webgate=$LOC:$(p 31107) log="$DATA/clanweb.log" static="$HERE/webgate_static" xmlDump="$DATA/webgate_xml"
            accounts="$HERE/accounts/accounts.properties" dbgateDir="$HERE/dbgate" news="$HERE/news.json"
            statusFile="$DATA/frontend_status.properties"
            passwordFile="$SECRETS/shared_password.txt"
            https=$(p 21443) tlsKeystore="$SECRETS/tls_keystore.p12" tlsPasswordFile="$SECRETS/tls_keystore_password.txt"
            patchRoot="$ROOT/dist/patchroot"
            listing="$HERE/listing.properties" listingSecret="$SECRETS/listing_secret.txt"   # public listing: opt-in (missing file = off)
            content="$HERE/server_content" contentCache="$DATA/content_cache.tsv") ;;      # server DATA content (touch server_content/RELOAD)
    frontend)
      ARGS=(${DFI_HEAP_FRONTEND:+-Xmx$DFI_HEAP_FRONTEND} "${COMMON[@]}" -cp "$CP" -Ddfhost.passwordFile="$SECRETS/shared_password.txt" -Ddfhost.autoCreateAccounts=false
            -Ddfhost.peers=101=$LOC:$(p 31101) -Ddfhost.listenPort=300@$(p 31001),102@$(p 31002),400@$(p 31003)
            -Ddfhost.clientPort=$(p 21000) -Ddfhost.bind="${DFI_PUBLIC_BIND:-0.0.0.0}"
            -Ddfhost.accounts="$HERE/accounts/accounts.properties" -Ddfhost.filekeys="$ROOT/Build/All/Bin/standalone.xml"
            -Ddfhost.log="$DATA/frontend_host.log" -Ddfhost.recordTypes="$ROOT/Source/catalog/proxy_table.csv"
            -Ddfhost.statusFile="$DATA/frontend_status.properties" dfhost.frontend.FrontendHost) ;;
  esac
}

pids() { pgrep -f -- "-Ddfhost\.stackId=$STACK_ID:$1( |\$)" 2>/dev/null || true; }   # procps warns about odd terminal sizes under wsl.exe

selected() { # names... -> start-ordered list including the restart groups
  local want=" " n m
  [ $# -eq 0 ] && set -- "${ALL[@]}"
  for n in "$@"; do
    [ -n "${LOGF[$n]:-}" ] || { echo "unknown host '$n' (${ALL[*]})" >&2; exit 2; }
    for m in $n ${GROUP[$n]:-}; do want="$want$m "; done
  done
  for n in "${ALL[@]}"; do [[ "$want" == *" $n "* ]] && echo $n; done   # (a host left out by DFI_HOSTS is never started)
}

rotate_logs() { # previous run's logs of every host about to start -> data/logs/<yyyyMMdd_HHmm>/, keep 10 run folders
  local stamp dir moved=0 n base f
  stamp=$(date +%Y%m%d_%H%M); dir="$DATA/logs/$stamp"
  for n in "$@"; do
    [ -n "$(pids $n)" ] && continue
    base=${LOGF[$n]%.log}
    for f in "$base.log" "${base}_prev.log" "${base}_console.log" "${base}_console.log.err"; do
      if [ -f "$DATA/$f" ]; then mkdir -p "$dir"; mv -f "$DATA/$f" "$dir/$f" && moved=$((moved+1)); fi
    done
  done
  [ $moved -gt 0 ] && echo "rotated $moved log file(s) -> $dir"
  if [ -d "$DATA/logs" ]; then
    ls -1d "$DATA"/logs/*/ 2>/dev/null | sort -r | tail -n +11 | while read -r d; do rm -rf "$d"; echo "pruned old logs $(basename "$d")"; done
    # [audit 3 L1-38] ... and by size: the run folders hold up to ~14 MB/h of AI log; over DFI_LOGS_MAX_MB (3072) the oldest go (newest 3 stay)
    local mb; mb=$(du -sm "$DATA/logs" 2>/dev/null | cut -f1)
    if [ "${mb:-0}" -gt "${DFI_LOGS_MAX_MB:-3072}" ]; then
      ls -1d "$DATA"/logs/*/ 2>/dev/null | sort | head -n -3 | while read -r d; do
        [ "$(du -sm "$DATA/logs" | cut -f1)" -le "${DFI_LOGS_MAX_MB:-3072}" ] && break
        rm -rf "$d"; echo "pruned old logs $(basename "$d") (size cap)"
      done
    fi
  fi
  # [audit 3 L1-38] GC logs (-Xloggc ... gc_%p.log, one set per JVM start) older than DFI_GC_DAYS (7)
  find "$DATA" -maxdepth 1 -type f -name 'gc_*.log*' -mtime +"${DFI_GC_DAYS:-7}" -print -delete 2>/dev/null | sed 's#^.*/#pruned old GC log #'
  return 0
}

start_host() {
  local n=$1 base pid
  if [ -n "$(pids $n)" ]; then echo "$n already running"; return; fi
  base=${LOGF[$n]%.log}
  [ -f "$DATA/${LOGF[$n]}" ] && mv -f "$DATA/${LOGF[$n]}" "$DATA/${base}_prev.log"
  host_args $n
  ( cd "${CWD[$n]}" && exec setsid "$JAVA" -Ddfhost.stackId=$STACK_ID:$n "${ARGS[@]}" \
      > "$DATA/${base}_console.log" 2> "$DATA/${base}_console.log.err" < /dev/null ) &
  sleep 0.5
  pid=$(pids $n | head -1)
  printf "started %-8s pid %s\n" $n "${pid:-?}"
}

stop_host() {
  local n=$1 ps i grace=${DFI_STOP_GRACE:-20}
  # [audit 3 L1-42] the dbgate gets a longer grace: its shutdown hook flushes the tables and a compaction in flight must not be cut
  [ "$n" = dbgate ] && grace=${DFI_STOP_GRACE_DBGATE:-60}
  ps=$(pids $n); [ -z "$ps" ] && return
  kill $ps 2>/dev/null
  for i in $(seq 1 $((grace * 2))); do [ -z "$(pids $n)" ] && break; sleep 0.5; done
  [ -n "$(pids $n)" ] && { echo "stop: $n still running after ${grace} s - SIGKILL"; kill -9 $(pids $n) 2>/dev/null; }
  printf "stopped %-8s pid %s\n" $n "$(echo $ps)"
}

status() {
  local n ps first last st
  for n in "${ALL[@]}"; do
    ps=$(pids $n | tr '\n' ' '); ps=${ps% }
    if [ -n "$ps" ]; then
      first=${ps%% *}
      st="up   pid $ps  since $(ps -o lstart= -p $first 2>/dev/null | awk '{print $4}')  rss $(( $(ps -o rss= -p $first 2>/dev/null) / 1024 )) MB"
    else st="DOWN"; fi
    printf "%-8s %s\n" $n "$st"
    if [ -f "$DATA/${LOGF[$n]}" ]; then
      last=$(tail -n 40 "$DATA/${LOGF[$n]}" | grep -E "alive:|frontend report|dbgate report|clanweb report|Startup completed" | tail -n1)
      [ -n "$last" ] && echo "         ${last:0:150}"
    fi
  done
  return 0
}

# Ready markers (what the live Windows logs show once a host is in its normal state).
declare -A READY=([dbgate]="dbgate: listening on" [stats]="alive:" [gl]="Startup completed:true" [gld]="Load Completed: true"
                  [ai]="${DFI_READY_AI:-spawn-point requests=[1-9]}" [webgate]="alive:" [clanweb]="clanweb: http on port"
                  [frontend]="node link in:[0-9]+ \(node300\): connected")
check() { # wait up to $1 s (default 300) until every running host's log shows its ready marker; exit 1 if not
  local limit=${1:-300} t=0 n bad
  while :; do
    bad=""
    for n in "${ALL[@]}"; do
      if [ -z "$(pids $n)" ]; then bad="$bad $n(DOWN)"
      elif ! grep -qE "${READY[$n]}" "$DATA/${LOGF[$n]}" 2>/dev/null; then bad="$bad $n"; fi
    done
    [ -z "$bad" ] && { echo "READY: all ${#ALL[@]} hosts (${t} s)"; return 0; }
    [ $t -ge $limit ] && { echo "NOT READY after ${t} s:$bad"; return 1; }
    sleep 5; t=$((t+5))
  done
}

# [persistence audit 2026-10-22] save-all through the gld's SaveRelay; exit status 0 = the save finished OK
save_all() {
  local glog="$DATA/${LOGF[gld]}" req done tok t=0 limit=${DFI_SAVE_WAIT:-120}
  req="${glog%.log}.saveall.request"; done="${glog%.log}.saveall.done"
  [ -n "$(pids gld)" ] || { echo "save: gld not running - nothing to save"; return 1; }
  [ -n "$(pids gl)" ] || { echo "save: GL 300 not running - nothing to save"; return 1; }
  grep -q "saverelay: armed" "$glog" 2>/dev/null || { echo "save: the running gld has no SaveRelay (classes older than the persistence audit) - skipped"; return 1; }
  tok="s$(date +%Y%m%d%H%M%S)"
  rm -f "$done"; echo "$tok" > "$req"
  echo "save: save-all requested (token $tok), waiting up to $limit s ..."
  while [ $t -lt $((limit * 2)) ]; do
    if [ -f "$done" ] && grep -q "token=$tok " "$done"; then echo "save: $(head -n1 "$done")"; grep -q "result=OK" "$done"; return $?; fi
    sleep 0.5; t=$((t+1))
  done
  echo "save: WARNING no result after $limit s (see $glog, 'saverelay:')"; return 1
}

stop_selected() { # start-ordered names -> stopped in reverse; game group involved: frontend first, save-all, then the rest
  local sel=("$@") i game=0 n
  for n in "${sel[@]}"; do case $n in gl|gld|stats) game=1 ;; esac; done
  if [ $game -eq 1 ] && [ "${DFI_NO_SAVE:-0}" != "1" ]; then
    for n in "${sel[@]}"; do [ "$n" = frontend ] && { stop_host frontend; sleep 1; }; done
    save_all || echo "stop: continuing WITHOUT a confirmed save (changes since the last periodic save may be lost)"
  fi
  for ((i=${#sel[@]}-1; i>=0; i--)); do stop_host ${sel[$i]}; done   # stop_host skips hosts that are already down
}

preflight() {
  [ -n "$(shared_password)" ] || { echo "missing $SECRETS/shared_password.txt (copy Source/server_host/secrets from the Windows server, or run make_release_secrets.py)" >&2; exit 1; }
  [ -n "$JAVA" ] && [ -x "$JAVA" ] || { echo "no java 8 found (apt install temurin-8-jdk, or set JAVA=)" >&2; exit 1; }
  mkdir -p "$DATA"
  # Fresh world: a database is the folder Source/server_host/dbgate with schema.txt (sql/ and storage/ are created by
  # the dbgate on first use) plus Source/server_host/accounts/accounts.properties (nextAccountId=1 = no accounts).
  if [ ! -f "$HERE/dbgate/schema.txt" ]; then
    mkdir -p "$HERE/dbgate"; cp "$SELF_DIR/fresh_db/schema.txt" "$HERE/dbgate/schema.txt"
    echo "fresh database: created $HERE/dbgate/schema.txt (empty world)"
  fi
  if [ ! -f "$HERE/accounts/accounts.properties" ]; then
    mkdir -p "$HERE/accounts"; printf 'nextAccountId=1\n' > "$HERE/accounts/accounts.properties"
    echo "fresh accounts file: $HERE/accounts/accounts.properties (no accounts; players register over HTTPS)"
  fi
}

action=${1:-status}; [ $# -gt 0 ] && shift
case $action in
  status)  status ;;
  check)   check "${1:-300}" ;;
  save)    save_all ;;
  stop)   sel=($(selected "$@")); stop_selected "${sel[@]}" ;;
  start)   preflight; sel=($(selected "$@")); rotate_logs "${sel[@]}"
           for n in "${sel[@]}"; do start_host $n; sleep 4; done; status ;;
  restart) preflight; sel=($(selected "$@"))
           stop_selected "${sel[@]}"; sleep 2; rotate_logs "${sel[@]}"
           for n in "${sel[@]}"; do start_host $n; sleep 4; done; status ;;
  *) echo "usage: $0 start|stop|restart|status [host...] | check [seconds] | save" >&2; exit 2 ;;
esac
