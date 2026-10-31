#!/usr/bin/env bash
# [arena 2026-10-24] Arena code update without touching its data or config (the GM placements in arena_mode.properties stay):
#   sudo bash apply_classes_update.sh <root> <upload dir>
#     <upload>/arena_src        Source/server_host/arena/src + vps/build_classes_arena.sh  -> classes_arena (patched gty/jua/bib kept)
#     <upload>/main_classes/... optional: main-server class files to copy in first, same relative paths below <root>
#                               (e.g. the Frontend spell-effect fix of /opt/dfi/deployment_backups/20261024_spellfx)
# Stops the arena, backs up classes_arena + the copied files, builds, starts it again (the unit's own READY check).
# [audit 3 L1-27] now also: refuses while another deploy script / apply / rollback runs (others() guard), takes
# <root>/deployment_backups/deploy.lock, runs backup_db.sh BEFORE stopping, records which main_classes files were NEW
# (new_files.txt) and what was installed (installed.md5) so rollback_classes_update.sh can remove them and can refuse when a later
# deploy replaced one, records the arena_mode.properties lines it appended (config_added.txt), verifies the classes_arena
# backup before anything is replaced, and keeps the lock fd away from the JVMs.
set -eu
R="${1:?root}"; U="${2:?upload}"
case "$R" in /opt/dfi-arena|/opt/dfi-arena-staging) ;; *) echo "refusing root $R"; exit 1 ;; esac
svc=$(basename "$R"); stamp=$(date -u +%Y%m%d_%H%M%S); bk="$R/deployment_backups/classes_$stamp"
log() { echo "$(date -u '+%F %T') apply_classes_update[$svc]: $*"; }
asdfi() { sudo -u dfi env DFI_ROOT="$R" "$@"; }

# --- guards: nobody else deploys / rolls back / applies at the same time
anc=" $$ "; p=$$
while [ "$p" -gt 1 ]; do p=$(ps -o ppid= -p "$p" 2>/dev/null | tr -d ' ') || break; [ -n "$p" ] || break; anc="$anc$p "; done
others() { pgrep -af 'deployment_backups/.*\.sh|apply_classes_update|rollback_classes_update' | grep -v pgrep | while read -r pid rest; do case "$anc" in *" $pid "*) ;; *) echo "$pid $rest" ;; esac; done; }
o=$(others); if [ -n "$o" ]; then log "ABORT: another deploy script runs: $(echo "$o" | head -1)"; exit 1; fi
mkdir -p "$R/deployment_backups"
exec 9>"$R/deployment_backups/deploy.lock"
flock -w 600 9 || { log "ABORT: deploy.lock is held"; exit 1; }
trap 'rc=$?; [ $rc -ne 0 ] && log "FAILED (rc $rc) - $svc may be stopped; state saved in $bk; undo with: bash $(dirname "$0")/rollback_classes_update.sh $R $bk"' EXIT

sudo -u dfi mkdir -p "$bk"
chmod -R a+rX "$U"
# a backup of the database first (data replacement below makes it mandatory; a pure code update only warns)
if ! asdfi bash "$R/linux/backup_db.sh" > "$bk/backup_db.log" 2>&1; then
  if [ -d "$U/arena_build/server/dfdata" ]; then log "ABORT: backup_db failed (see $bk/backup_db.log) and this update replaces game data"; exit 1; fi
  log "warning: backup_db failed (see $bk/backup_db.log) - code-only update, continuing"
fi
systemctl stop "$svc"
sudo -u dfi tar czf "$bk/classes_arena.tgz" -C "$R/Source/server_host" classes_arena
tar -tzf "$bk/classes_arena.tgz" | grep -q '^classes_arena/DfArena.class$' || { log "ABORT: the classes_arena backup does not read back - nothing replaced; start the arena again: systemctl start $svc"; exit 1; }
if [ -d "$U/arena_build/server/dfdata" ]; then   # a full arena data set (build_arena_data.py): fresh main data + the overlay
  sudo -u dfi tar czf "$bk/server_content.tgz" -C "$R/Source/server_host" server_content
  [ -d "$R/deployment_backups/last_arena_build" ] && sudo -u dfi rm -rf "$bk/prev_arena_build" && sudo -u dfi cp -a "$R/deployment_backups/last_arena_build" "$bk/prev_arena_build"
  log "data/dev <- fresh copy of /opt/dfi/data/dev + the arena overlay"
  sudo -u dfi ionice -c3 nice -n 19 rsync -a --delete /opt/dfi/data/dev/ "$R/data/dev/"
  sudo -u dfi rsync -a "$U/arena_build/server/dfdata/" "$R/data/dev/dfdata/"
  while IFS= read -r rel; do
    case "$rel" in ''|'#'*) continue ;; *..*|/*) echo "bad path $rel"; exit 1 ;; esac
    rm -f "$R/data/dev/dfdata/$rel"
  done < "$U/arena_build/server/delete.txt"
  sudo -u dfi rsync -a --delete --exclude RELOAD "$U/arena_build/content/" "$R/Source/server_host/server_content/"
  sudo -u dfi touch "$R/Source/server_host/server_content/RELOAD"
  sudo -u dfi rm -rf "$R/deployment_backups/last_arena_build"; sudo -u dfi cp -a "$U/arena_build" "$R/deployment_backups/last_arena_build"
  log "data: client files $(find "$R/Source/server_host/server_content/data" -type f | wc -l)"
fi
if [ -d "$U/main_classes" ]; then
  : > "$bk/new_files.txt"; : > "$bk/installed.md5"
  (cd "$U/main_classes" && find . -type f) | while read -r f; do
    f=${f#./}
    if [ -f "$R/$f" ]; then sudo -u dfi install -D -m 644 "$R/$f" "$bk/old/$f"; else echo "$f" >> "$bk/new_files.txt"; fi   # a file installed NEW is removed by the rollback
    sudo -u dfi install -D -m 644 "$U/main_classes/$f" "$R/$f"
    (cd "$R" && md5sum "$f") >> "$bk/installed.md5"
    log "installed $f"
  done
  log "main_classes: $(wc -l < "$bk/installed.md5") file(s) installed, $(wc -l < "$bk/new_files.txt") of them new"
fi
if [ -f "$U/arena_maxout_notkept.txt" ] && [ ! -f "$R/data/arena_maxout_notkept.txt" ]; then   # max-out: skills the game does not keep
  sudo -u dfi install -m 644 "$U/arena_maxout_notkept.txt" "$R/data/arena_maxout_notkept.txt"; log "installed data/arena_maxout_notkept.txt"
  echo "data/arena_maxout_notkept.txt" > "$bk/new_data_files.txt"
fi
if [ -f "$U/config_add.properties" ]; then   # keys missing from the arena's config are appended (existing ones, e.g. GM placements, stay)
  sudo -u dfi cp -p "$R/data/arena_mode.properties" "$bk/arena_mode.properties"
  : > "$bk/config_added.txt"
  grep -E '^[A-Za-z0-9_.]+=' "$U/config_add.properties" | while IFS='=' read -r k v; do
    grep -q "^$k=" "$R/data/arena_mode.properties" || { echo "$k=$v" | sudo -u dfi tee -a "$R/data/arena_mode.properties" >/dev/null; echo "$k=$v" >> "$bk/config_added.txt"; log "config + $k=$v"; }
  done
fi
sudo -u dfi bash "$U/arena_src/build_classes_arena.sh" "$R" "$U/arena_src"
t0=$(date +%s); systemctl start "$svc" 9>&-; log "started in $(( $(date +%s) - t0 )) s (backup $bk)"
