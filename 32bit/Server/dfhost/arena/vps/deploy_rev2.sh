#!/usr/bin/env bash
# [arena rev 2 2026-10-24, Source/notes/arena_server_vps.md 12] Replace an arena install's code + data with rev 2, as root, with
# its service STOPPED. Keeps the arena's database, accounts, secrets, listing, news and units.
#   sudo bash deploy_rev2.sh <root> <upload dir>
#     <root>    /opt/dfi-arena (live) or /opt/dfi-arena-staging
#     <upload>  arena_src/ (Source/server_host/arena/src incl. PatchArena + vps/build_classes_arena.sh), arena_build/
#               (build_arena_data.py output), stack.sh (repo linux/stack.sh with DFI_READY_AI)
# Steps: 1 backup (DB, accounts, config, classes_arena, server_content, stack files) -> <root>/deployment_backups/rev2_<stamp>
#        2 code from the main install (Build, catalog, tools, gen, webgate_static, classes: same as install_arena.sh)
#        3 stack.sh + DFI_READY_AI in stack.env (the x27-only arena has no spawnpoint)
#        4 classes_arena rebuilt against those classes (--patch: gty / jua / bib re-made from the current main jua)
#        5 data: apply_arena_data.sh logic (fresh main data/dev + the arena overlay - delete list; server_content = the overlay)
#        6 arena_mode.properties = the build's (the old one kept in the backup)
set -eu
R="${1:?root}"; U="${2:?upload dir}"
MAIN=/opt/dfi
case "$R" in /opt/dfi-arena|/opt/dfi-arena-staging) ;; *) echo "refusing root $R"; exit 1 ;; esac
svc=$(basename "$R")
systemctl is-active -q "$svc" && { echo "stop $svc first"; exit 1; }
[ -f "$U/arena_src/DfArena.java" ] && [ -d "$U/arena_build/server/dfdata" ] && [ -f "$U/stack.sh" ] || { echo "upload incomplete: $U"; exit 1; }
log() { echo "$(date -u '+%F %T') deploy_rev2[$svc]: $*"; }
asdfi() { sudo -u dfi "$@"; }
stamp=$(date -u +%Y%m%d_%H%M%S); bk="$R/deployment_backups/rev2_$stamp"
asdfi mkdir -p "$bk"
log "1. backup -> $bk"
asdfi tar czf "$bk/db_accounts.tgz" -C "$R/Source/server_host" dbgate accounts
asdfi tar czf "$bk/classes_arena.tgz" -C "$R/Source/server_host" classes_arena
asdfi tar czf "$bk/server_content.tgz" -C "$R/Source/server_host" server_content
asdfi cp -p "$R/data/arena_mode.properties" "$R/linux/stack.sh" "$R/linux/stack.env" "$bk/"
log "2. code from $MAIN (read only)"
asdfi rsync -a --delete "$MAIN/Build/" "$R/Build/"
asdfi rsync -a --delete "$MAIN/Source/catalog/" "$R/Source/catalog/"
asdfi rsync -a --delete "$MAIN/Source/tools/" "$R/Source/tools/"
for d in gen webgate_static classes; do asdfi rsync -a --delete "$MAIN/Source/server_host/$d/" "$R/Source/server_host/$d/"; done
log "3. stack.sh + DFI_READY_AI"
install -o dfi -g dfi -m 755 "$U/stack.sh" "$R/linux/stack.sh"
grep -q '^DFI_READY_AI=' "$R/linux/stack.env" || printf '%s\n' '# [arena 2026-10-24] x27-only: no spawnpoints; AI READY at its first navmesh report' 'DFI_READY_AI=spawn-point requests=[0-9]' >> "$R/linux/stack.env"
log "4. classes_arena"
chmod -R a+rX "$U"
asdfi bash "$U/arena_src/build_classes_arena.sh" "$R" "$U/arena_src" --patch
log "5. data"
asdfi ionice -c3 nice -n 19 rsync -a --delete "$MAIN/data/dev/" "$R/data/dev/"
asdfi rsync -a "$U/arena_build/server/dfdata/" "$R/data/dev/dfdata/"
n=0
while IFS= read -r rel; do
  case "$rel" in ''|'#'*) continue ;; esac
  case "$rel" in *..*|/*) echo "bad path in delete list: $rel"; exit 1 ;; esac
  if [ -e "$R/data/dev/dfdata/$rel" ]; then rm -f "$R/data/dev/dfdata/$rel"; n=$((n+1)); fi
done < "$U/arena_build/server/delete.txt"
log "   removed $n x27 island terrain / collision files from the server ground model"
asdfi rsync -a --delete --exclude RELOAD "$U/arena_build/content/" "$R/Source/server_host/server_content/"
asdfi touch "$R/Source/server_host/server_content/RELOAD"
log "6. arena_mode.properties"
install -o dfi -g dfi -m 644 "$U/arena_build/server/arena_mode.properties" "$R/data/arena_mode.properties"
log "done: client files $(find "$R/Source/server_host/server_content/data" -type f | wc -l), x27.lvl $(sha256sum "$R/data/dev/dfdata/level/x27.lvl" | cut -c1-16), backup $bk"
