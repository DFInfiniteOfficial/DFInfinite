#!/usr/bin/env bash
# [fresh wipe 2026-10-24, Source/notes/fresh_wipe_2026-10-24.md] Fresh-world wipe of ONE server stack: every account, character,
# item, bank, clan, house, city owner, village, journal/event row and per-character side file goes; the world (data/dev/dfdata),
# code, secrets, TLS, listing, news, arena_mode.properties, tester-token config, schema.txt stay. A fresh world = the dbgate dir
# with only schema.txt + accounts.properties "nextAccountId=1" (as linux/stack.sh preflight / docs/LINUX_VPS.md): on the next
# start the gld re-creates the 97 holdings (unclaimed: stone + wall rubble) and the player villages from the XML plans.
# Nothing is deleted: the old files are MOVED into the backup folder.
#
# Run as root, from a copy OUTSIDE deployment_backups (the deploy scripts' busy check greps 'deployment_backups/.*\.sh'):
#   cp /opt/dfi/linux/fresh_wipe.sh /tmp/ && sudo bash /tmp/fresh_wipe.sh <action> ...
#   fresh_wipe.sh inventory <root>              what player data exists (counts, no content)
#   fresh_wipe.sh plan      <root>              DRY RUN: what a wipe would move (dbgate entries, accounts, side files); changes nothing
#   fresh_wipe.sh backup    <root> <dir>        copy every player-data store into <dir>/files + MANIFEST.sha256 + player_data.tar.gz, verified
#   fresh_wipe.sh wipe      <root> <dir> <tag>  stack must be DOWN: MOVE the player data into <dir>/moved_<tag>/, fresh accounts file
#   fresh_wipe.sh restore   <root> <dir>        stack must be DOWN: current state -> <dir>/displaced_<time>/, then <dir>/files back
#   fresh_wipe.sh live      <root> <dir>        lock, pause watchdog, 0 clients twice 60 s apart (max 2 h), stop, backup, wipe,
#                                               start, check, verify (test account), stop, wipe again (test data), start, check
# Options (environment): DFI_WIPE_GM=1 (test account raised to 16: vendor buy/sell, field + dungeon spawn visits; main),
#   DFI_WIPE_HOLD=<s> (test character stays N s in the world; arena: Lobby + max-out), DFI_WIPE_NO_VERIFY=1 (no test account).
# <root> = /opt/dfi | /opt/dfi-arena | /opt/dfi-arena-staging (unit, watchdog state and port offset are derived from it).
set -u
act=${1:?inventory|plan|backup|wipe|restore|live}; ROOT=${2:?root}; DIR=${3:-}
ROOT=${ROOT%/}
case $ROOT in
  /opt/dfi) UNIT=dfi; WDS=/var/lib/dfi-watchdog ;;
  /opt/dfi-arena) UNIT=dfi-arena; WDS=/var/lib/dfi-arena-watchdog ;;
  /opt/dfi-arena-staging) UNIT=dfi-arena-staging; WDS=/var/lib/dfi-arena-staging-watchdog ;;
  *) if [ -n "${DFI_WIPE_ALLOW_ROOT:-}" ] && [ "$DFI_WIPE_ALLOW_ROOT" = "$ROOT" ]; then UNIT=dfi-test; WDS=${DFI_WIPE_WDS:-$ROOT/.wds}   # test rig only (a fake tree)
     else echo "unknown root $ROOT"; exit 2; fi ;;
esac
OFF=$(grep -E '^DFI_PORT_OFFSET=' "$ROOT/linux/stack.env" 2>/dev/null | cut -d= -f2); OFF=${OFF:-0}
HERE=$ROOT/Source/server_host; DB=$HERE/dbgate; ACC=$HERE/accounts; DATA=$ROOT/data
JAVA=$(ls -d /usr/lib/jvm/temurin-8-jdk*/bin/java 2>/dev/null | head -1)
LOG=${DIR:+$DIR/wipe.log}
say() { local l; l="$(date -u '+%F %T') [$UNIT] $*"; echo "$l"; [ -n "$LOG" ] && [ -d "$DIR" ] && echo "$l" >> "$LOG"; }
die() { say "ABORT: $*"; exit 1; }
# per-character / per-clan side files the hosts write next to data/dev (GL cwd): ../X = data/X
# [audit 3 L1-25] arena_loadouts.properties is keyed by character id (DfArenaLoadouts): a fresh world re-uses the ids, so the old
# loadouts must go with the characters. arena_mode.properties (GM placements, config) and tester_token.properties (config) STAY.
SIDE="map_sharing.properties recall_cooldowns.properties clan_build_ranks.properties tester_token_ledger.txt webgate_xml arena_loadouts.properties"
# the admin panel's holdings cache (Source/admin_panel/state/holdings_live.json) describes the OLD world's holdings: moved with the rest
HOLD=$ROOT/Source/admin_panel/state/holdings_live.json
running() { pgrep -f -- "-Ddfhost\.stackId=dfi$OFF:" >/dev/null 2>&1; }

census() {
  [ -n "$JAVA" ] || return 0
  sudo -u dfi "$JAVA" -Xmx256m -Ddfhost.proxy.catalogDir="$ROOT/Source/catalog" \
    -cp "$WCP:$HERE/classes:$ROOT/Build/All/test1048.jar" dfhost.frontend.WipeVerifyTest --census "$DB" 2>&1 | tail -2
}
WCP=$ROOT/wipe_tools/classes

inventory() {
  echo "== $ROOT ($UNIT, offset $OFF)"
  echo "accounts: $(grep -c '^account\..*\.id=' "$ACC/accounts.properties" 2>/dev/null) ($(grep '^nextAccountId' "$ACC/accounts.properties")), backups of the file: $(ls "$ACC" | grep -c bak_)"
  echo "dbgate dir: $(ls -A "$DB" | tr '\n' ' ')"
  census
  for f in $SIDE; do [ -e "$DATA/$f" ] && echo "side file: data/$f ($(du -sb "$DATA/$f" | cut -f1) bytes)"; done
  [ -e "$HOLD" ] && echo "side file: Source/admin_panel/state/holdings_live.json ($(du -sb "$HOLD" | cut -f1) bytes)"
  return 0
}

plan() { # dry run of wipe: what would be moved, nothing is touched
  echo "== wipe plan for $ROOT ($UNIT)"
  echo "dbgate entries moved (all but schema.txt): $(ls -A "$DB" 2>/dev/null | grep -vx schema.txt | tr '
' ' ')"
  echo "accounts files moved (all but accounts.properties.lock): $(ls -A "$ACC" 2>/dev/null | grep -vx accounts.properties.lock | wc -l) file(s); a fresh accounts.properties (nextAccountId=1) is written"
  for f in $SIDE; do if [ -e "$DATA/$f" ]; then echo "side file moved: data/$f"; else echo "side file absent: data/$f"; fi; done
  if [ -e "$HOLD" ]; then echo "side file moved: Source/admin_panel/state/holdings_live.json"; fi
  echo "stays: schema.txt, data/dev, arena_mode.properties, arena_maxout_notkept.txt, tester_token.properties, listing, news, secrets, stack.env"
}

backup() {
  [ -n "$DIR" ] || die "no backup dir"
  mkdir -p "$DIR/files" && chmod 700 "$DIR" || die "mkdir $DIR"
  local F=$DIR/files
  mkdir -p "$F/Source/server_host" "$F/data"
  cp -a "$DB" "$F/Source/server_host/dbgate" && cp -a "$ACC" "$F/Source/server_host/accounts" || die "copy dbgate/accounts"
  for f in $SIDE arena_mode.properties arena_maxout_notkept.txt tester_token.properties; do [ -e "$DATA/$f" ] && cp -a "$DATA/$f" "$F/data/"; done
  for f in listing.properties news.json; do [ -e "$HERE/$f" ] && cp -a "$HERE/$f" "$F/Source/server_host/"; done
  [ -f "$ROOT/Source/admin_panel/state/holdings_live.json" ] && mkdir -p "$F/Source/admin_panel/state" && cp -a "$ROOT/Source/admin_panel/state/holdings_live.json" "$F/Source/admin_panel/state/"
  (cd "$F" && find . -type f -print0 | sort -z | xargs -0 sha256sum) > "$DIR/MANIFEST.sha256"
  tar -czf "$DIR/player_data.tar.gz" -C "$F" . || die "tar"
  inventory > "$DIR/INVENTORY.txt" 2>&1
  # verify: unpack into a scratch dir and check every hash
  local T; T=$(mktemp -d); tar -xzf "$DIR/player_data.tar.gz" -C "$T" || die "untar check"
  (cd "$T" && sha256sum -c --quiet "$DIR/MANIFEST.sha256") || { rm -rf "$T"; die "backup hash check FAILED"; }
  rm -rf "$T"
  say "backup OK: $DIR ($(wc -l < "$DIR/MANIFEST.sha256") files, tar $(stat -c %s "$DIR/player_data.tar.gz") bytes, objects.dat $(stat -c %s "$F/Source/server_host/dbgate/storage/objects.dat" 2>/dev/null || echo 0) bytes)"
}

wipe() {
  local tag=${1:?tag} M
  running && die "stack $UNIT still has processes (dfi$OFF) - stop it first"
  M=$DIR/moved_$tag; [ -e "$M" ] && die "$M exists"
  mkdir -p "$M/dbgate" "$M/accounts" "$M/data" || die "mkdir $M"
  local e
  for e in $(ls -A "$DB"); do [ "$e" = schema.txt ] || mv "$DB/$e" "$M/dbgate/" || die "move dbgate/$e"; done
  local mode; mode=$(stat -c %a "$ACC/accounts.properties" 2>/dev/null || echo 640)
  for e in $(ls -A "$ACC"); do [ "$e" = accounts.properties.lock ] || mv "$ACC/$e" "$M/accounts/" || die "move accounts/$e"; done
  printf 'nextAccountId=1\n' > "$ACC/accounts.properties.new" && chown dfi:dfi "$ACC/accounts.properties.new" && chmod "$mode" "$ACC/accounts.properties.new" \
    && mv "$ACC/accounts.properties.new" "$ACC/accounts.properties" || die "fresh accounts file"
  for e in $SIDE; do [ -e "$DATA/$e" ] && { mv "$DATA/$e" "$M/data/" || die "move data/$e"; }; done
  if [ -e "$HOLD" ]; then mkdir -p "$M/admin_panel" && mv "$HOLD" "$M/admin_panel/" || die "move holdings_live.json"; fi
  rm -f "$DATA/dfhost_gld_live.saveall.request"
  say "wiped ($tag): moved to $M: dbgate [$(ls -A "$M/dbgate" | tr '\n' ' ')] accounts [$(ls -A "$M/accounts" | wc -l) file(s)] data [$(ls -A "$M/data" | tr '\n' ' ')]; left: dbgate [$(ls -A "$DB" | tr '\n' ' ')] accounts.properties = $(cat "$ACC/accounts.properties")"
}

restore() {
  running && die "stack $UNIT still has processes - stop it first (systemctl stop $UNIT)"
  [ -d "$DIR/files/Source/server_host/dbgate" ] || die "no backup in $DIR/files"
  (cd "$DIR/files" && sha256sum -c --quiet "$DIR/MANIFEST.sha256") || die "backup does not match its manifest"
  local X; X=$DIR/displaced_$(date -u +%Y%m%d_%H%M%S); mkdir -p "$X/data"
  mv "$DB" "$X/dbgate"; mv "$ACC" "$X/accounts"
  for e in $SIDE; do [ -e "$DATA/$e" ] && mv "$DATA/$e" "$X/data/"; done
  if [ -e "$HOLD" ]; then mkdir -p "$X/admin_panel" && mv "$HOLD" "$X/admin_panel/"; fi
  cp -a "$DIR/files/Source/server_host/dbgate" "$DB" && cp -a "$DIR/files/Source/server_host/accounts" "$ACC" || die "copy back"
  for e in $SIDE; do [ -e "$DIR/files/data/$e" ] && cp -a "$DIR/files/data/$e" "$DATA/"; done
  if [ -e "$DIR/files/Source/admin_panel/state/holdings_live.json" ]; then mkdir -p "$(dirname "$HOLD")" && cp -a "$DIR/files/Source/admin_panel/state/holdings_live.json" "$HOLD"; fi
  say "restored from $DIR/files (the state before the restore is in $X); start with: systemctl start $UNIT"
}

clients_zero_twice() { # Frontend report, as the deploy scripts; 2 h max
  local FE=$DATA/frontend_host.log zeros=0 deadline=$(( $(date +%s) + 7200 )) line age n
  while [ $zeros -lt 2 ]; do
    [ "$(date +%s)" -gt $deadline ] && return 1
    line=$(grep -ah "frontend report" "$FE" | tail -1)
    age=$(( $(date +%s) - $(date -u -d "$(echo "$line" | cut -c1-19)" +%s 2>/dev/null || echo 0) ))
    n=$(echo "$line" | sed -nE 's/.*frontend report: ([0-9]+) client.*/\1/p')
    if [ "$n" = "0" ] && [ $age -lt 180 ]; then zeros=$((zeros + 1)); else zeros=0; fi
    say "clients=${n:-?} (report ${age}s old) zero-streak=$zeros"
    [ $zeros -ge 2 ] || sleep 60
  done
}

start_check() {
  systemctl start "$UNIT" || say "WARNING: systemctl start $UNIT returned $?"
  sudo -u dfi env DFI_ROOT="$ROOT" bash "$ROOT/linux/stack.sh" check 600 | tail -1 | tee -a "$LOG"
  sudo -u dfi env DFI_ROOT="$ROOT" bash "$ROOT/linux/stack.sh" status >> "$LOG" 2>&1
}

live() {
  [ -n "$DIR" ] || die "no dir"; mkdir -p "$DIR"; chmod 700 "$DIR"
  local o; o=$(pgrep -af 'deployment_backups/.*\.sh' | grep -v pgrep); [ -n "$o" ] && die "a deploy script runs: $(echo "$o" | head -1)"
  exec 9>"$ROOT/deployment_backups/deploy.lock"; flock -n 9 || die "deploy.lock is held"
  PAUSED=0; [ -f "$WDS/PAUSE" ] || { mkdir -p "$WDS"; touch "$WDS/PAUSE"; PAUSED=1; }
  trap '[ "$PAUSED" = 1 ] && rm -f "$WDS/PAUSE"' EXIT
  say "lock held, watchdog paused; waiting for 0 clients twice"
  clients_zero_twice || die "players stayed online for 2 h - nothing changed"
  say "stopping $UNIT (Frontend down, save-all, hosts)"
  systemctl stop "$UNIT"; sleep 2
  running && die "processes of dfi$OFF still run after the stop"
  backup
  wipe world
  say "starting the fresh world"; start_check
  say "fresh census: $(census | tr '\n' ' ')"
  if [ "${DFI_WIPE_NO_VERIFY:-0}" != 1 ]; then
    local api port; port=$((21000 + OFF)); api=https://127.0.0.1:$((21443 + OFF))
    say "verify: test account + character on 127.0.0.1:$port"
    sudo -u dfi "$JAVA" -Xmx512m -Ddfhost.proxy.catalogDir="$ROOT/Source/catalog" -cp "$WCP:$HERE/classes:$ROOT/Build/All/test1048.jar" \
      dfhost.frontend.WipeVerifyTest --port $port --api $api --dfdata "$DATA/dev/dfdata" --name wipecheck$(date +%H%M%S) \
      ${DFI_WIPE_GM:+--gm "$ACC/accounts.properties"} ${DFI_WIPE_HOLD:+--hold $DFI_WIPE_HOLD} > "$DIR/verify_client.log" 2>&1
    say "verify: $(tail -1 "$DIR/verify_client.log")"
    grep -a "spawnhealth:" "$DATA/dfhost_ai_live.log" | tail -1 | cut -c1-200 >> "$LOG"
    say "census with the test character: $(census | tr '\n' ' ')"
    sleep 10   # the stop below saves the test character; the second wipe then moves it out
    systemctl stop "$UNIT"; sleep 2; running && die "processes still run after the second stop"
    wipe verify
    start_check
    say "final census: $(census | tr '\n' ' ')"
  fi
  say "DONE - watchdog resumed, lock released"
}

case $act in
  inventory) inventory ;;
  plan) plan ;;
  backup) backup ;;
  wipe) wipe "${4:?tag}" ;;
  restore) restore ;;
  live) live ;;
  *) echo "unknown action $act"; exit 2 ;;
esac
