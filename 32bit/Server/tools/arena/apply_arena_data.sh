#!/usr/bin/env bash
# [arena map 2026-10-24] Apply a built arena data set (Source/tools/arena/build_arena_data.py -> data/arena_build) to an arena
# install on the VPS, as root, with the arena's service STOPPED:
#   sudo bash apply_arena_data.sh <arena root> <arena_build dir>
#     <arena root>  /opt/dfi-arena-staging (private staging) or /opt/dfi-arena (live arena)
# What it does (the data part of install_arena.sh, nothing else):
#   1. backup of the root's server_content (the client overlay it publishes) -> <root>/deployment_backups/arena_map_<stamp>/
#   2. <root>/data/dev = a fresh real copy of the MAIN game's /opt/dfi/data/dev (rsync --delete: anything an earlier overlay
#      added, e.g. the lab's 236 island-removal sea tiles, goes; the main game's files come back)
#   3. + the arena's server overlay (arena_build/server/dfdata), minus arena_build/server/delete.txt (x27's island terrain)
#   4. server_content = arena_build/content exactly (rsync --delete), RELOAD touched (the gate republishes at its next start)
# NOT touched: <root>/data/arena_mode.properties (owned by the arena server code), classes, database, accounts, secrets, units.
# /opt/dfi is only READ.
set -eu
R="${1:?usage: apply_arena_data.sh <arena root> <arena_build dir>}"
B="${2:?usage: apply_arena_data.sh <arena root> <arena_build dir>}"
MAIN=/opt/dfi
log() { echo "$(date -u '+%F %T') apply_arena_data: $*"; }
asdfi() { sudo -u dfi "$@"; }
case "$R" in /opt/dfi-arena|/opt/dfi-arena-staging) ;; *) echo "refusing root $R"; exit 1 ;; esac
[ -d "$B/server/dfdata" ] && [ -d "$B/content/data/dev/dfdata" ] && [ -f "$B/server/delete.txt" ] || { echo "not an arena_build: $B"; exit 1; }
svc=$(basename "$R")
if systemctl is-active -q "$svc" 2>/dev/null; then echo "stop $svc first"; exit 1; fi

stamp=$(date -u +%Y%m%d_%H%M%S)
bk="$R/deployment_backups/arena_map_$stamp"
asdfi mkdir -p "$bk"
asdfi tar czf "$bk/server_content.tgz" -C "$R/Source/server_host" server_content
log "backup: $bk/server_content.tgz"

log "data/dev <- fresh copy of $MAIN/data/dev (low I/O priority)"
asdfi ionice -c3 nice -n 19 rsync -a --delete "$MAIN/data/dev/" "$R/data/dev/"
log "arena server overlay"
asdfi rsync -a "$B/server/dfdata/" "$R/data/dev/dfdata/"
n=0
while IFS= read -r rel; do
  case "$rel" in ''|'#'*) continue ;; esac
  case "$rel" in *..*|/*) echo "bad path in delete list: $rel"; exit 1 ;; esac
  if [ -e "$R/data/dev/dfdata/$rel" ]; then rm -f "$R/data/dev/dfdata/$rel"; n=$((n+1)); fi
done < "$B/server/delete.txt"
log "removed $n x27 island terrain / collision files from the server ground model"
log "client overlay (server_content)"
asdfi rsync -a --delete --exclude RELOAD "$B/content/" "$R/Source/server_host/server_content/"
asdfi touch "$R/Source/server_host/server_content/RELOAD"
log "client files: $(find "$R/Source/server_host/server_content/data" -type f | wc -l), x27.lvl $(sha256sum "$R/data/dev/dfdata/level/x27.lvl" | cut -c1-16)"
log "done; start: systemctl start $svc"
