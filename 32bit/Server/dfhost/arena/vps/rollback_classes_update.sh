#!/usr/bin/env bash
# [arena 2026-10-24] Undo apply_classes_update.sh: sudo bash rollback_classes_update.sh <root> <backup dir>
#   <backup dir> = <root>/deployment_backups/classes_<stamp> (printed by the apply)
# Puts back classes_arena, the copied main / data files (old/), removes the files the apply installed NEW (new_files.txt), takes
# out exactly the arena_mode.properties lines the apply appended (config_added.txt) and restarts the arena.
# [audit 3 L1-27 / L1-39] Safer than before: takes deploy.lock + the other-deploy guard; refuses when a file the apply installed was
# replaced later (installed.md5; FORCE=1 overrides); unpacks classes_arena into a temp folder, checks it and only THEN swaps it in
# (a bad tarball no longer leaves the arena classless); the displaced classes stay in classes_arena.before_rollback.
# Backups made by the OLD apply (no new_files.txt / installed.md5 / config_added.txt) are still accepted, with the old behaviour for
# those parts (arena_mode.properties restored whole).
set -eu
R="${1:?root}"; B="${2:?backup dir}"
case "$R" in /opt/dfi-arena|/opt/dfi-arena-staging) ;; *) echo "refusing root $R"; exit 1 ;; esac
svc=$(basename "$R")
log() { echo "$(date -u '+%F %T') rollback_classes_update[$svc]: $*"; }
[ -f "$B/classes_arena.tgz" ] || { echo "no $B/classes_arena.tgz - wrong backup dir?"; exit 1; }

anc=" $$ "; p=$$
while [ "$p" -gt 1 ]; do p=$(ps -o ppid= -p "$p" 2>/dev/null | tr -d ' ') || break; [ -n "$p" ] || break; anc="$anc$p "; done
others() { pgrep -af 'deployment_backups/.*\.sh|apply_classes_update|rollback_classes_update' | grep -v pgrep | while read -r pid rest; do case "$anc" in *" $pid "*) ;; *) echo "$pid $rest" ;; esac; done; }
o=$(others); if [ -n "$o" ]; then log "ABORT: another deploy script runs: $(echo "$o" | head -1)"; exit 1; fi
mkdir -p "$R/deployment_backups"
exec 9>"$R/deployment_backups/deploy.lock"
flock -w 600 9 || { log "ABORT: deploy.lock is held"; exit 1; }

# the classes backup must read back BEFORE anything is stopped or removed
tar -tzf "$B/classes_arena.tgz" | grep -q '^classes_arena/DfArena.class$' || { log "ABORT: $B/classes_arena.tgz is damaged or has no DfArena.class - nothing changed"; exit 1; }
# a later deploy replaced a file this apply installed -> rolling back would silently revert that deploy too
if [ -s "$B/installed.md5" ] && [ "${FORCE:-0}" != 1 ]; then
  bad=$(cd "$R" && md5sum -c "$B/installed.md5" 2>/dev/null | grep -v ': OK$' | cut -d: -f1 | tr '\n' ' ' || true)
  if [ -n "$bad" ]; then
    # a file that is already the old version (rolled back by hand / never installed) is fine
    real=""
    for f in $bad; do
      if [ -f "$B/old/$f" ] && [ -f "$R/$f" ] && cmp -s "$B/old/$f" "$R/$f"; then continue; fi
      if [ ! -f "$R/$f" ] && grep -qx "$f" "$B/new_files.txt" 2>/dev/null; then continue; fi
      real="$real $f"
    done
    [ -z "$real" ] || { log "REFUSED: changed since the apply (a later deploy?):$real - nothing rolled back (FORCE=1 to override)"; exit 1; }
  fi
fi

systemctl stop "$svc"
tmp=$(sudo -u dfi mktemp -d "$R/Source/server_host/.rb_classes.XXXXXX")
sudo -u dfi tar xzf "$B/classes_arena.tgz" -C "$tmp" || { rm -rf "$tmp"; log "ABORT: unpacking failed - classes_arena untouched; start the arena again: systemctl start $svc"; exit 1; }
[ -f "$tmp/classes_arena/DfArena.class" ] || { rm -rf "$tmp"; log "ABORT: the unpacked classes_arena has no DfArena.class - untouched; systemctl start $svc"; exit 1; }
rm -rf "$R/Source/server_host/classes_arena.before_rollback"
[ -d "$R/Source/server_host/classes_arena" ] && mv "$R/Source/server_host/classes_arena" "$R/Source/server_host/classes_arena.before_rollback"
mv "$tmp/classes_arena" "$R/Source/server_host/classes_arena"; rmdir "$tmp"
log "classes_arena restored (the replaced set is in classes_arena.before_rollback)"

if [ -d "$B/old" ]; then (cd "$B/old" && find . -type f) | while read -r f; do sudo -u dfi install -D -m 644 "$B/old/${f#./}" "$R/${f#./}"; done; fi
if [ -f "$B/new_files.txt" ]; then while IFS= read -r f; do [ -n "$f" ] && { rm -f "$R/$f"; log "removed new file $f"; }; done < "$B/new_files.txt"; fi
if [ -f "$B/new_data_files.txt" ]; then while IFS= read -r f; do [ -n "$f" ] && { rm -f "$R/$f"; log "removed new data file $f"; }; done < "$B/new_data_files.txt"; fi
if [ -f "$B/config_added.txt" ]; then   # new apply: take out only the lines it appended; GM placements made since stay
  if [ -s "$B/config_added.txt" ]; then
    sudo -u dfi cp -p "$R/data/arena_mode.properties" "$R/data/arena_mode.properties.before_rollback"
    grep -vxFf "$B/config_added.txt" "$R/data/arena_mode.properties.before_rollback" | sudo -u dfi tee "$R/data/arena_mode.properties" >/dev/null
    log "arena_mode.properties: $(wc -l < "$B/config_added.txt") appended line(s) removed"
  fi
elif [ -f "$B/arena_mode.properties" ]; then   # backup of the OLD apply: whole-file restore (loses placements made after the apply)
  sudo -u dfi cp -p "$R/data/arena_mode.properties" "$R/data/arena_mode.properties.before_rollback"
  sudo -u dfi cp -p "$B/arena_mode.properties" "$R/data/arena_mode.properties"
  log "WARNING: old-style backup - arena_mode.properties restored whole (the version before the rollback: arena_mode.properties.before_rollback)"
fi
if [ -d "$B/prev_arena_build" ]; then   # the data set that was live before (fresh main data + that overlay)
  P="$B/prev_arena_build"
  log "WARNING: data/dev is rebuilt from MAIN's CURRENT data/dev + the previous overlay (main's data may have changed since the apply)"
  sudo -u dfi rsync -a --delete /opt/dfi/data/dev/ "$R/data/dev/"
  sudo -u dfi rsync -a "$P/server/dfdata/" "$R/data/dev/dfdata/"
  while IFS= read -r rel; do case "$rel" in ''|'#'*|*..*|/*) continue ;; esac; rm -f "$R/data/dev/dfdata/$rel"; done < "$P/server/delete.txt"
  sudo -u dfi rsync -a --delete --exclude RELOAD "$P/content/" "$R/Source/server_host/server_content/"
  sudo -u dfi touch "$R/Source/server_host/server_content/RELOAD"
  sudo -u dfi rm -rf "$R/deployment_backups/last_arena_build"; sudo -u dfi cp -a "$P" "$R/deployment_backups/last_arena_build"
elif [ -f "$B/server_content.tgz" ]; then
  echo "note: no previous arena data set saved - server data stays at the new set; server_content restored"
  sudo -u dfi rm -rf "$R/Source/server_host/server_content"; sudo -u dfi tar xzf "$B/server_content.tgz" -C "$R/Source/server_host"
fi
systemctl start "$svc" 9>&-
echo "rolled back from $B"
