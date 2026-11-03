#!/usr/bin/env bash
# Darkfall Infinite 64-BIT PUBLIC server - Linux start / stop / status of the 8-host stack (2026-10-30).
# The public twin of 64bit/Server/server/private_stack.ps1 (the 64-bit server's own -D settings) with the Linux mechanics of
# the 32-bit linux/stack.sh (process ids by stack id, restart groups, save-all before a stop, log rotation, READY check).
# It runs the 64-bit server classes (built from 64bit/Server/server/src) for 64-bit clients only: the web gate serves the
# signed 64-bit client package (patchroot/, manifest "client_type":"x64") and answers /api/status with "type":"x64".
#
#   linux/stack64.sh start            start every host that is not running (dbgate, stats102, gl300, gld101, ai400, webgate, clanweb, frontend)
#   linux/stack64.sh stop             Frontend first (graceful, clients logged out), wait for the logout saves, save-all, then the rest
#   linux/stack64.sh restart          stop, then start
#   linux/stack64.sh status           pid, start time, RSS and the last report line of each log
#   linux/stack64.sh start gl300      only these (+ their restart group)
#   linux/stack64.sh check [600]      wait until every host's log shows its ready marker; exit 0 = all ready
#   linux/stack64.sh save             save-all now (gld SaveRelay), nothing stopped
#
# Layout (install root = the parent of this folder, or DFI_ROOT; install_dfi64.sh makes it, default /opt/dfi64):
#   classes/                     the 64-bit server classes          Build/All/test1048.jar, Build/All/Bin/standalone.xml
#   data/dev/dfdata/             server game data (no audio / textures)
#   data_trees_v1/               tree collision overlay              navmesh_trees_v1/pathgraphs_generated/   navmesh overlay
#   catalog/                     proxy tables (proxy_table.csv)      webgate_static/   clan / journal / account pages
#   config/                      ingress_allow.txt, ingress_deny.txt (ENFORCE since 2026-11-01; allow list log-only)
#   patchroot/                   the signed 64-bit client package (publish_client64.py output, copied as is)
#   state/                       accounts/, dbgate/, listing.properties, news.json, pirate_ships.properties, ... (the server's own)
#   secrets/                     shared_password.txt, tls_keystore.p12 + password, listing_secret.txt, server_signing_key.json
#   logs/  run/                  written by the hosts
#
# Settings: <root>/linux/stack.env (template linux/stack.env.dfi64; variables already set in the environment win):
#   DFI_PORT_BASE      game port; every other port is an offset of it (default 24000: game 24000, http 24080, https 24443,
#                      node links 24101..24302 on 127.0.0.1). 21xxx = old 32-bit main, 22xxx = arena, 23xxx = staging.
#   DFI_PUBLIC_HOST    the address players use (VPS IP or DNS name): the in-game Journal / Clans pages (browserUrlBase)
#   DFI_PUBLIC_BIND    bind address of the game port + web gate (default 0.0.0.0; node links and the dbgate stay on 127.0.0.1)
#   DFI_HOSTS          hosts this stack runs (default all 8)
#   DFI_HEAP_<HOST>    -Xmx per host (DBGATE STATS102 GL300 GLD101 AI400 WEBGATE CLANWEB FRONTEND)
#   DFI_JAVA_OPTS      extra -D / -X options for every host (commas or spaces)      DFI_GL_OPTS   GL only
#   DFI_CLIENTS64      64-bit client variants this server allows (default modern)
#   DFI_PATCH_ROOT     the 64-bit client package (default <root>/patchroot)
#   DFI_PATCH_FILES_ROOT  serve the package files from this folder instead of <patch root>/files (a publish with --no-copy)
#   DFI_SERVER_NAME    name in /api/status (default "Darkfall Infinite 64")
#   DFI_OCEAN          normal (flat water) | modern (wave physics, 64-bit Modern clients)       (default normal)
#   DFI_GANK_RELEASE_SECONDS  delay before a knocked-down player may release (default 3)
#   DFI_MAX_CHARACTERS characters per account (default 4, 0 = no limit)
#   JAVA               java 8 (default: Temurin 8 under /usr/lib/jvm, else java on PATH)
set -u
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -f "$SELF_DIR/stack.env" ]; then
  while IFS='=' read -r _k _v; do
    case "$_k" in DFI_[A-Z0-9_]*|JAVA) [ -z "${!_k+x}" ] && export "$_k=$_v" ;; esac
  done < <(grep -E '^(DFI_[A-Z0-9_]+|JAVA)=' "$SELF_DIR/stack.env" | tr -d '\r')
fi
R="${DFI_ROOT:-$(cd "$SELF_DIR/.." && pwd)}"
B="${DFI_PORT_BASE:-24000}"
case "$B" in *[!0-9]*|'') echo "DFI_PORT_BASE must be a number" >&2; exit 2 ;; esac
[ $((B % 1000)) -eq 0 ] && [ "$B" -ge 2000 ] && [ "$B" -le 64000 ] || { echo "DFI_PORT_BASE must be a multiple of 1000 in 2000..64000" >&2; exit 2; }
case "$B" in 21000|22000|23000|31000|32000|33000) echo "DFI_PORT_BASE $B belongs to a 32-bit stack (main / arena / staging)" >&2; exit 2 ;; esac
PUBLIC_HOST="${DFI_PUBLIC_HOST:-}"
case "$PUBLIC_HOST" in @*@) PUBLIC_HOST="" ;; esac
BIND="${DFI_PUBLIC_BIND:-0.0.0.0}"
LOC=127.0.0.1
CLS="$R/classes"; JAR="$R/Build/All/test1048.jar"; CP="$CLS:$JAR"
DEV="$R/data/dev"; RUN="$R/run"; LOGS="$R/logs"; STATE="$R/state"; SECRETS="$R/secrets"; CFG="$R/config"
PW="$SECRETS/shared_password.txt"; ACC="$STATE/accounts/accounts.properties"
STACK_ID="dfi64_$B"        # every JVM carries -Ddfhost.stackId=<id>:<host>; status / stop find processes by it
if [ -z "${JAVA:-}" ]; then
  JAVA=$(ls -d /usr/lib/jvm/temurin-8-jdk*/bin/java 2>/dev/null | head -1)
  [ -n "$JAVA" ] || JAVA=$(command -v java)
fi
p() { echo $(( B + $1 )); }
REL="${DFI_GANK_RELEASE_SECONDS:-3}"

# tree collision overlay + the navmeshes rebuilt with the tree trunks (as private_stack.ps1 when the folders exist)
COLL=off; NAV=off
[ -d "$R/data_trees_v1/collision/partial" ] && COLL="$R/data_trees_v1"
[ "$COLL" != off ] && [ -d "$R/navmesh_trees_v1/pathgraphs_generated" ] && NAV="$R/navmesh_trees_v1/pathgraphs_generated"

COMMON=(-Ddfhost.home="$R/UNSET_DEFAULT"          # every un-overridden legacy default lands in this quarantine folder
        -Ddfhost.bindAddress=$LOC                  # node links + dbgate: loopback only
        -Ddfhost.dataRoot="$DEV/dfdata" -Ddfhost.basePath="$DEV" -Ddfhost.configDir="$RUN/config"
        -Ddfhost.proxy.catalogDir="$R/catalog"
        -Ddfhost.voice=false -Ddfhost.voice.bind=$LOC -Ddfhost.voice.port=$(p 50) -Ddfhost.voice.file="$STATE/voice.properties"
        -Ddfhost.mapshare.file="$STATE/map_sharing.properties" -Ddfhost.recall.file="$STATE/recall_cooldowns.properties"
        -Ddfhost.cityRights.file="$STATE/clan_build_ranks.properties" -Ddfhost.parryDisabled.file="$STATE/parry_disabled.properties"
        -Ddfhost.ext.file="$STATE/skill_extensions.properties" -Ddfhost.pirates.file="$STATE/pirate_ships.properties"
        -Ddfhost.auction.dir="$STATE/auction" -Ddfhost.bank.dir="$STATE/bank" -Ddfhost.craft.dir="$STATE/craft"   # [2026-10-31] auction house, bank tabs, crafting window (state = backed up)
        -Ddfhost.ocean="${DFI_OCEAN:-normal}" -Ddfhost.ocean.file="$STATE/ocean.properties"
        -Ddfhost.testerToken.file="$STATE/tester_token.properties" -Ddfhost.testerToken.ledger="$STATE/tester_token_ledger.txt"
        -Ddfhost.disc.rayFan=false
        -Ddfhost.gmSpawnKeyFile="$PW"              # GM-spawn stamp key = this server's own shared secret (the 32-bit default too)
        -Ddfhost.gmMovementBypass=false            # the private stack's GM bypass is never on for a public server
        -Ddfhost.collisionOverlay="$COLL" -Ddfhost.navmeshOverlay="$NAV"
        -Ddfhost.staticWorld.types="$R/gen/static_world_types.csv"   # [2026-11-01] .lvl type table (DfInteractGuard / Ground)
        -Djava.awt.headless=true -Dfile.encoding=Cp1252)   # = the Windows default charset the 2008 game code expects
if [ -n "${DFI_MAX_CHARACTERS:-}" ]; then COMMON+=(-Ddfhost.maxCharactersPerAccount=$DFI_MAX_CHARACTERS); fi
if [ -n "${DFI_JAVA_OPTS:-}" ]; then read -r -a _xo <<< "${DFI_JAVA_OPTS//,/ }"; COMMON+=("${_xo[@]}"); fi
GLX=(); if [ -n "${DFI_GL_OPTS:-}" ]; then read -r -a GLX <<< "${DFI_GL_OPTS//,/ }"; fi

ALL=(dbgate stats102 gl300 gld101 ai400 webgate clanweb frontend)
if [ -n "${DFI_HOSTS:-}" ]; then _keep=(); for n in "${ALL[@]}"; do [[ " ${DFI_HOSTS//,/ } " == *" $n "* ]] && _keep+=($n); done; ALL=("${_keep[@]}"); fi
declare -A CWD=([dbgate]="$RUN" [stats102]="$DEV" [gl300]="$DEV" [gld101]="$DEV" [ai400]="$DEV" [webgate]="$DEV" [clanweb]="$RUN" [frontend]="$RUN")
declare -A GROUP=([gl300]="stats102 gl300 gld101 ai400 webgate" [gld101]="stats102 gl300 gld101 ai400 webgate" [stats102]="stats102 gl300 gld101 ai400 webgate")
heap() { local v="DFI_HEAP_${1^^}"; echo "${!v:-$2}"; }

game_node() { # name mode node serverNode listen peers config heap extra...
  local name=$1 mode=$2 node=$3 sn=$4 listen=$5 peers=$6 cfg=$7 hp=$8; shift 8
  ARGS=(-Xmx$(heap $name $hp) "${COMMON[@]}" -Ddfhost.mode=$mode -Ddfhost.nodeId=$node -Ddfhost.serverNodeId=$sn
        -Ddfhost.javaConfig=xml-files/config/$cfg -Ddfhost.maxTicks=0 -Ddfhost.log="$LOGS/$name.log"
        -Ddfhost.requestHandler=dfhost.services.NativeServices -Ddfhost.spawnHealth.file="$STATE/spawnhealth_$name.tsv")
  [ -n "$listen" ] && ARGS+=(-Ddfhost.listenPort=$listen)
  [ -n "$peers" ] && ARGS+=(-Ddfhost.peers=$peers)
  ARGS+=("$@")
}

host_args() { # sets ARGS (JVM options + main class + program arguments) for host $1
  case $1 in
    dbgate)
      ARGS=(-Xmx$(heap dbgate 1024m) "${COMMON[@]}" -Ddfhost.log.console=false -cp "$CP" dfhost.dbgate.DbGateHost
            listen=$(p 104) dir="$STATE/dbgate" accounts="$ACC" log="$LOGS/dbgate.log" dfhost.bindAddress=$LOC) ;;
    stats102)
      game_node stats102 15 102 102 "$(p 102),$(p 103),$(p 105),$(p 108)" \
        "1=$LOC:$(p 2),104=$LOC:$(p 104),103=$LOC:$(p 104)" configuration_server_dfhost_stats.xml 2048m
      ARGS+=(-cp "$CP" dfhost.Main) ;;
    gl300)
      game_node gl300 9 300 300 "$(p 300),$(p 301),$(p 302)" \
        "1=$LOC:$(p 1),104=$LOC:$(p 104),103=$LOC:$(p 104),102=$LOC:$(p 102)" configuration_server_dfhost.xml 6g \
        -Ddfhost.gank.seconds=300 -Ddfhost.gank.releaseSeconds=$REL ${GLX[@]+"${GLX[@]}"}
      ARGS+=(-cp "$CP" dfhost.Main) ;;
    gld101)
      game_node gld101 10 101 300 "$(p 101),$(p 106),$(p 109)" \
        "300=$LOC:$(p 300),102=$LOC:$(p 103),104=$LOC:$(p 104),103=$LOC:$(p 104)" configuration_server_dfhost_gld.xml 2048m \
        -Ddfhost.gameLogicNodes=300 -Ddfhost.saveAllSeconds=${DFI_SAVE_SECONDS:-300}
      ARGS+=(-cp "$CP" dfhost.Main) ;;
    ai400)   # spawnpoints, monster AI, pirate crews
      game_node ai400 11 400 300 "" \
        "300=$LOC:$(p 301),101=$LOC:$(p 106),102=$LOC:$(p 105),104=$LOC:$(p 104),103=$LOC:$(p 104),1=$LOC:$(p 3)" \
        configuration_server_dfhost_ai_full_agon.xml 10g -Ddfhost.linkHello=300,101,102 -Ddfhost.aiAnnounceDelayTicks=500
      ARGS+=(-cp "$CP" dfhost.Main) ;;
    webgate) # node 105: the Journal / Clans pages' server side
      game_node webgate 12 105 300 "$(p 107)" \
        "300=$LOC:$(p 302),101=$LOC:$(p 109),102=$LOC:$(p 108),104=$LOC:$(p 104),103=$LOC:$(p 104)" \
        configuration_server_dfhost_webgate.xml 1024m -Ddfhost.linkHello=300,101,102
      ARGS+=(-cp "$CP" dfhost.webgate.WebGateMain) ;;
    clanweb) # PUBLIC web gate: clan / journal pages, launcher account API (passwords over HTTPS only), /patch/ (64-bit package),
             # /api/status ("type":"x64"), the master list announcer (state/listing.properties, re-read live)
      ARGS=(-Xmx$(heap clanweb 2g) "${COMMON[@]}" -cp "$CP" dfhost.webgate.ClanWebHost
            bind=$BIND http=$(p 80) https=$(p 443) webgate=$LOC:$(p 107) log="$LOGS/clanweb.log"
            static="$R/webgate_static" xmlDump=
            accounts="$ACC" dbgateDir="$STATE/dbgate" statusFile="$STATE/frontend_status.properties" news="$STATE/news.json"
            passwordFile="$PW" tlsKeystore="$SECRETS/tls_keystore.p12" tlsPasswordFile="$SECRETS/tls_keystore_password.txt"
            signingKey="$SECRETS/server_signing_key.json"
            patchRoot="${DFI_PATCH_ROOT:-$R/patchroot}" ${DFI_PATCH_FILES_ROOT:+patchFilesRoot="$DFI_PATCH_FILES_ROOT"} clients64="${DFI_CLIENTS64:-modern}" serverName="${DFI_SERVER_NAME:-Darkfall Infinite 64}"
            listing="$STATE/listing.properties" listingSecret="$SECRETS/listing_secret.txt"
            cityRights="$STATE/clan_build_ranks.properties" content="$STATE/server_content" contentCache="$STATE/content_cache.tsv") ;;
    frontend)
      ARGS=(-Xmx$(heap frontend 1024m) "${COMMON[@]}"
            -Ddfhost.gankTimers.clientClock=true -Ddfhost.gankTimers.releaseSeconds=$REL
            -Ddfhost.movementClock.normalizeReceiverStep=true -Ddfhost.movementClock.receiverStepOffset=100
            -Ddfhost.browserUrlBase="${PUBLIC_HOST:+http://$PUBLIC_HOST:$(p 80)/}"
            -Ddfhost.bind=$BIND -Ddfhost.clientPort=$B
            -Ddfhost.peers=101=$LOC:$(p 101) -Ddfhost.listenPort=300@$(p 1),102@$(p 2),400@$(p 3)
            -Ddfhost.accounts="$ACC" -Ddfhost.passwordFile="$PW" -Ddfhost.autoCreateAccounts=false
            -Ddfhost.clientCheck=off
            -Ddfhost.filekeys="$R/Build/All/Bin/standalone.xml" -Ddfhost.recordTypes="$R/catalog/proxy_table.csv"
            -Ddfhost.statusFile="$STATE/frontend_status.properties" -Ddfhost.log="$LOGS/frontend.log"
            -Ddfhost.stopFile="$RUN/frontend.stop" -Ddfhost.handshake.noPingInAuth=true
            -Ddfhost.ingress.denyFile="$CFG/ingress_deny.txt" -Ddfhost.ingress.allowFile="$CFG/ingress_allow.txt"
            -cp "$CP" dfhost.frontend.FrontendHost) ;;
  esac
}

pids() { pgrep -f -- "-Ddfhost\.stackId=$STACK_ID:$1( |\$)" 2>/dev/null || true; }

selected() { # names... -> start-ordered list including the restart groups
  local want=" " n m
  [ $# -eq 0 ] && set -- "${ALL[@]}"
  for n in "$@"; do
    [ -n "${CWD[$n]:-}" ] || { echo "unknown host '$n' (${ALL[*]})" >&2; exit 2; }
    for m in $n ${GROUP[$n]:-}; do want="$want$m "; done
  done
  for n in "${ALL[@]}"; do [[ "$want" == *" $n "* ]] && echo $n; done
}

rotate_logs() { # previous run's logs of every host about to start -> logs/runs/<yyyyMMdd_HHmmss>/, keep 10 run folders
  local dir="$LOGS/runs/$(date +%Y%m%d_%H%M%S)" moved=0 n f
  for n in "$@"; do
    [ -n "$(pids $n)" ] && continue
    for f in "$n.log" "${n}_console.log" "${n}_console.log.err"; do
      if [ -f "$LOGS/$f" ]; then mkdir -p "$dir"; mv -f "$LOGS/$f" "$dir/$f" && moved=$((moved+1)); fi
    done
  done
  [ $moved -gt 0 ] && echo "rotated $moved log file(s) -> $dir"
  if [ -d "$LOGS/runs" ]; then
    ls -1d "$LOGS"/runs/*/ 2>/dev/null | sort -r | tail -n +11 | while read -r d; do rm -rf "$d"; echo "pruned old logs $(basename "$d")"; done
  fi
  find "$LOGS" -maxdepth 1 -type f -name 'gc_*.log*' -mtime +"${DFI_GC_DAYS:-7}" -delete 2>/dev/null
  return 0
}

start_host() {
  local n=$1 pid
  if [ -n "$(pids $n)" ]; then echo "$n already running"; return; fi
  host_args $n
  ( cd "${CWD[$n]}" && exec setsid "$JAVA" -Ddfhost.stackId=$STACK_ID:$n "${ARGS[@]}" \
      > "$LOGS/${n}_console.log" 2> "$LOGS/${n}_console.log.err" < /dev/null ) &
  sleep 0.5
  pid=$(pids $n | head -1)
  printf "started %-8s pid %s\n" $n "${pid:-?}"
}

stop_host() {
  local n=$1 ps i grace=${DFI_STOP_GRACE:-20}
  [ "$n" = dbgate ] && grace=${DFI_STOP_GRACE_DBGATE:-60}
  ps=$(pids $n); [ -z "$ps" ] && return
  kill $ps 2>/dev/null
  for i in $(seq 1 $((grace * 2))); do [ -z "$(pids $n)" ] && break; sleep 0.5; done
  [ -n "$(pids $n)" ] && { echo "stop: $n still running after ${grace} s - SIGKILL"; kill -9 $(pids $n) 2>/dev/null; }
  printf "stopped %-8s pid %s\n" $n "$(echo $ps)"
}

stop_frontend() { # graceful: the stop file makes the Frontend close every client (-> the game's logout), then it exits
  [ -n "$(pids frontend)" ] || return 0
  echo stop > "$RUN/frontend.stop"
  local i; for i in $(seq 1 30); do [ -z "$(pids frontend)" ] && { echo "stopped frontend gracefully (clients disconnected -> logout)"; return 0; }; sleep 0.5; done
  echo "stop: the Frontend did not exit within 15 s - stopping it"; stop_host frontend
}

wait_logouts() { # characters still in the world are saved by their LOGOUT save ~40 s after the disconnect; a save-all before that
  local tsv="$STATE/dbgate/sql/login_character_state.tsv" t=0 n limit=${DFI_LOGOUT_WAIT:-90}   # would store them as online
  [ -n "$(pids gl300)" ] && [ -f "$tsv" ] || return 0
  while [ $t -lt $limit ]; do
    n=$(awk -F'\t' '!/^#/ && NF>=4 && $4=="1"' "$tsv" | wc -l)
    [ "$n" -eq 0 ] && return 0
    [ $t -eq 0 ] && echo "stop: $n character(s) still in the world - waiting up to $limit s for their logout saves ..."
    sleep 2; t=$((t+2))
  done
  echo "stop: WARNING characters still logged in after $limit s (they respawn at their bindstone)"
}

save_all() { # save-all through the gld's SaveRelay; 0 = the save finished OK
  local glog="$LOGS/gld101.log" req done tok t=0 limit=${DFI_SAVE_WAIT:-120}
  req="${glog%.log}.saveall.request"; done="${glog%.log}.saveall.done"
  [ -n "$(pids gld101)" ] || { echo "save: gld101 not running - nothing to save"; return 1; }
  [ -n "$(pids gl300)" ] || { echo "save: gl300 not running - nothing to save"; return 1; }
  grep -q "saverelay: armed" "$glog" 2>/dev/null || { echo "save: the running gld101 has no SaveRelay - skipped"; return 1; }
  tok="s$(date +%Y%m%d%H%M%S)"
  rm -f "$done"; echo "$tok" > "$req"
  echo "save: save-all requested (token $tok), waiting up to $limit s ..."
  while [ $t -lt $((limit * 2)) ]; do
    if [ -f "$done" ] && grep -q "token=$tok " "$done"; then echo "save: $(head -n1 "$done")"; grep -q "result=OK" "$done"; return $?; fi
    sleep 0.5; t=$((t+1))
  done
  echo "save: WARNING no result after $limit s (see $glog, 'saverelay:')"; return 1
}

stop_selected() {
  local sel=("$@") i game=0 n
  for n in "${sel[@]}"; do case $n in gl300|gld101|stats102) game=1 ;; esac; done
  for n in "${sel[@]}"; do [ "$n" = frontend ] && { stop_frontend; sleep 1; }; done
  if [ $game -eq 1 ] && [ "${DFI_NO_SAVE:-0}" != "1" ]; then
    wait_logouts
    save_all || echo "stop: continuing WITHOUT a confirmed save (changes since the last periodic save may be lost)"
  fi
  for ((i=${#sel[@]}-1; i>=0; i--)); do stop_host ${sel[$i]}; done
}

status() {
  local n ps first last
  echo "64-bit public stack $STACK_ID (root $R, game port $B, web $(p 80) / $(p 443))"
  for n in "${ALL[@]}"; do
    ps=$(pids $n | tr '\n' ' '); ps=${ps% }
    if [ -n "$ps" ]; then first=${ps%% *}
      printf "%-8s up   pid %s  since %s  rss %s MB\n" $n "$ps" "$(ps -o lstart= -p $first 2>/dev/null | awk '{print $4}')" $(( $(ps -o rss= -p $first 2>/dev/null || echo 0) / 1024 ))
    else printf "%-8s DOWN\n" $n; fi
    if [ -f "$LOGS/$n.log" ]; then
      last=$(tail -n 40 "$LOGS/$n.log" | grep -E "alive:|frontend report|dbgate report|clanweb report|Startup completed" | tail -n1)
      [ -n "$last" ] && echo "         ${last:0:150}"
    fi
  done
  return 0
}

declare -A READY=([dbgate]="dbgate: listening on" [stats102]="alive:" [gl300]="Startup completed:true" [gld101]="Load Completed: true"
                  [ai400]="${DFI_READY_AI:-spawn-point requests=[1-9]}" [webgate]="alive:" [clanweb]="clanweb: https on port"
                  [frontend]="node link in:[0-9]+ \(node300\): connected")
check() {
  local limit=${1:-600} t=0 n bad
  while :; do
    bad=""
    for n in "${ALL[@]}"; do
      if [ -z "$(pids $n)" ]; then bad="$bad $n(DOWN)"
      elif ! grep -qE "${READY[$n]}" "$LOGS/$n.log" "$LOGS/${n}_console.log" 2>/dev/null; then bad="$bad $n"; fi
    done
    [ -z "$bad" ] && { echo "READY: all ${#ALL[@]} hosts (${t} s)"; return 0; }
    [ $t -ge $limit ] && { echo "NOT READY after ${t} s:$bad"; return 1; }
    sleep 5; t=$((t+5))
  done
}

preflight() {
  [ -s "$PW" ] || { echo "missing $PW (install_dfi64.sh makes the secrets)" >&2; exit 1; }
  [ -n "$JAVA" ] && [ -x "$JAVA" ] || { echo "no java 8 found (apt install temurin-8-jdk, or set JAVA=)" >&2; exit 1; }
  [ -f "$CLS/dfhost/Main.class" ] || { echo "no server classes in $CLS" >&2; exit 1; }
  [ -f "${DFI_PATCH_ROOT:-$R/patchroot}/manifest.json" ] || echo "WARNING: no ${DFI_PATCH_ROOT:-$R/patchroot}/manifest.json - launchers cannot install the 64-bit client from this server"
  [ -n "$PUBLIC_HOST" ] || echo "WARNING: DFI_PUBLIC_HOST is not set - the in-game Journal / Clans pages have no address"
  mkdir -p "$LOGS" "$RUN/config" "$STATE/accounts" "$STATE/dbgate" "$R/UNSET_DEFAULT"
  if [ ! -f "$STATE/dbgate/schema.txt" ]; then
    cp "$SELF_DIR/fresh_db/schema.txt" "$STATE/dbgate/schema.txt"
    echo "fresh database: created $STATE/dbgate/schema.txt (empty world)"
  fi
  if [ ! -f "$ACC" ]; then
    printf 'nextAccountId=1\n' > "$ACC"
    echo "fresh accounts file: $ACC (no accounts; players register over HTTPS)"
  fi
}

action=${1:-status}; [ $# -gt 0 ] && shift
case $action in
  status)  status ;;
  check)   check "${1:-600}" ;;
  save)    save_all ;;
  stop)    sel=($(selected "$@")); stop_selected "${sel[@]}" ;;
  start)   preflight; sel=($(selected "$@")); rotate_logs "${sel[@]}"; rm -f "$RUN/frontend.stop"
           for n in "${sel[@]}"; do start_host $n; sleep 4; done; status ;;
  restart) preflight; sel=($(selected "$@"))
           stop_selected "${sel[@]}"; sleep 2; rotate_logs "${sel[@]}"; rm -f "$RUN/frontend.stop"
           for n in "${sel[@]}"; do start_host $n; sleep 4; done; status ;;
  *) echo "usage: $0 start|stop|restart|status [host...] | check [seconds] | save" >&2; exit 2 ;;
esac
