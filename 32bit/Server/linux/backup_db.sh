#!/usr/bin/env bash
# Back up the dfhost database (dbgate TSV tables + object storage + journal), the accounts file and the game's side files - the
# Linux twin of Source\server_host\tools\backup_db.ps1.
# [audit 3, W1-B: L1-22 / L1-25 / L1-32] A running gate is NOT a consistent source, so this script
#   1. asks the game for a save-all first (stack.sh save, waits for the *.saveall.done OK) - the storage then holds the current state;
#   2. copies storage/ FIRST and sql/ LAST (a character row whose object record is missing restores as "Inconsistent character" and
#      burns the id; an object record without its row is harmless) and re-checks objects.dat (size + mtime) - if the gate appended
#      meanwhile, the copy is repeated (max 3 tries);
#   3. leaves out events.log, *.torn-*, *.tmp* and dbgate/recovery (L1-32: never pruned, copied into every backup);
#   4. adds the side files outside the dbgate (L1-25): arena_mode / arena_loadouts / arena_maxout_notkept, map_sharing,
#      recall_cooldowns, clan_build_ranks, tester token ledger + config, webgate_xml, admin_panel holdings cache, listing, news;
#   5. verifies the tarball (tar -tzf, the key files are in it) before it keeps it, then prunes to KEEP and optionally pushes it offsite.
# Secrets are NOT included on purpose (keep a separate offline copy of Source/server_host/secrets).
#   linux/backup_db.sh            -> Source/server_host/backups/<yyyyMMdd_HHmmss>.tar.gz, keeps the newest 96 (2 days at */30)
#   KEEP=200 linux/backup_db.sh   -> keep more
# Environment (all optional):
#   DFI_ROOT                 install root (default: the parent of this script's folder)
#   KEEP                     tarballs to keep (default 96)
#   DFI_BACKUP_DIR           output folder (default Source/server_host/backups)
#   DFI_BACKUP_RSYNC         offsite target for the finished tarball, e.g. backup@host:/srv/dfi-backups/main/ (rsync over ssh;
#                            a failure is a WARNING, the local backup stands)
#   DFI_BACKUP_NO_SAVE=1     do not request a save-all (stack down / emergency)
#   DFI_BACKUP_SAVE_WAIT     seconds to wait for the save-all (default 90)
#   DFI_BACKUP_REQUIRE_SAVE=1  a save-all that is not confirmed OK fails the backup (default: warn, copy anyway - the stack may be down)
#   DFI_BACKUP_XML_MAX_MB    webgate_xml is included when it is smaller than this (default 50)
# Restore = stop the stack, unpack over Source/server_host (dbgate, accounts); state/* goes back as listed in state/README.txt.
# cron (every 30 min, as the dfi user):  */30 * * * * /opt/dfi/linux/backup_db.sh >> /opt/dfi/data/backup.log 2>&1
set -eu
set -o pipefail
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="${DFI_ROOT:-$(cd "$SELF_DIR/.." && pwd)}"
HERE="$ROOT/Source/server_host"
DATA="$ROOT/data"
KEEP="${KEEP:-96}"
OUT="${DFI_BACKUP_DIR:-$HERE/backups}"
SAVE_WAIT="${DFI_BACKUP_SAVE_WAIT:-90}"
XML_MAX_MB="${DFI_BACKUP_XML_MAX_MB:-50}"
stamp=$(date +%Y%m%d_%H%M%S)
log() { echo "$(date -u '+%F %T') backup_db: $*"; }
mkdir -p "$OUT"

# one backup at a time per output folder (cron + a deploy's backup must not interleave)
if command -v flock >/dev/null 2>&1; then
  exec 7>"$OUT/.backup.lock"
  flock -w 300 7 || { log "ABORT: another backup holds $OUT/.backup.lock for over 300 s"; exit 1; }
fi

stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/accounts" "$stage/state"

# --- 1. save-all
if [ "${DFI_BACKUP_NO_SAVE:-0}" != "1" ] && [ -f "$SELF_DIR/stack.sh" ]; then
  if save_out=$(DFI_ROOT="$ROOT" DFI_SAVE_WAIT="$SAVE_WAIT" bash "$SELF_DIR/stack.sh" save 2>&1 7>&-); then
    log "save-all OK: $(echo "$save_out" | tail -n 1 | cut -c1-160)"
  else
    log "WARNING: no confirmed save-all ($(echo "$save_out" | tail -n 1 | cut -c1-160)) - the storage is as fresh as the last periodic save"
    if [ "${DFI_BACKUP_REQUIRE_SAVE:-0}" = "1" ]; then log "ABORT: DFI_BACKUP_REQUIRE_SAVE=1"; exit 1; fi
  fi
fi

# --- 2./3. the dbgate: storage first, sql last, no events.log / torn / temp files
# tar exit 1 = "file changed as we read it" (the gate is live): fine, the objects.dat re-check below decides; 2 = real error
copy_part() { # src-parent part dest-parent
  local rc=0
  tar -C "$1" --warning=no-file-changed --warning=no-file-removed \
      --exclude='*.torn-*' --exclude='*.tmp' --exclude='*.tmp.*' --exclude='*.tmp-*' --exclude='events.log' --exclude='recovery' \
      -cf - "$2" | tar -C "$3" -xpf - || rc=$?
  [ "$rc" -le 1 ] || { log "ABORT: copying $2 failed (tar rc $rc)"; exit 1; }
}
sig() { stat -c '%s:%Y' "$1" 2>/dev/null || echo none; }
DB="$HERE/dbgate"
[ -d "$DB" ] || { log "ABORT: no $DB"; exit 1; }
try=1
while :; do
  rm -rf "$stage/dbgate"; mkdir -p "$stage/dbgate"
  before=$(sig "$DB/storage/objects.dat")
  if [ -d "$DB/storage" ]; then copy_part "$DB" storage "$stage/dbgate"; fi
  if [ -d "$DB/sql" ]; then copy_part "$DB" sql "$stage/dbgate"; fi
  for f in "$DB"/*; do   # schema.txt and any other plain file of the gate folder (events.log is skipped)
    [ -f "$f" ] || continue
    case "$(basename "$f")" in events.log|*.torn-*|*.tmp|*.tmp.*|*.tmp-*) continue ;; esac
    cp -p "$f" "$stage/dbgate/"
  done
  after=$(sig "$DB/storage/objects.dat")
  [ "$before" = "$after" ] && break
  if [ "$try" -ge 3 ]; then log "WARNING: objects.dat kept changing during the copy ($before -> $after); using the last copy (the gate repairs a torn tail on start)"; break; fi
  log "objects.dat changed during the copy ($before -> $after) - copying again ($try/3)"
  try=$((try + 1)); sleep 2
done

# --- accounts + 4. side files
cp -a "$HERE"/accounts/*.properties "$stage/accounts/" 2>/dev/null || log "WARNING: no accounts/*.properties"
# [persistence audit 2026-10-22] state outside the dbgate (GL cwd data/dev, so "../X" = data/X).
{
  echo "Restore map (stop the stack first):"
  echo "  dbgate/ -> Source/server_host/dbgate     accounts/ -> Source/server_host/accounts"
  echo "  listing.properties news.json -> Source/server_host/"
  echo "  holdings_live.json -> Source/admin_panel/state/"
  echo "  webgate_xml/ and every other file here -> data/"
} > "$stage/state/README.txt"
for f in recall_cooldowns.properties clan_build_ranks.properties map_sharing.properties arena_mode.properties arena_loadouts.properties \
         arena_maxout_notkept.txt tester_token_ledger.txt tester_token.properties; do
  if [ -f "$DATA/$f" ]; then cp -a "$DATA/$f" "$stage/state/"; fi
done
for f in "$HERE/listing.properties" "$HERE/news.json" "$ROOT/Source/admin_panel/state/holdings_live.json"; do
  if [ -f "$f" ]; then cp -a "$f" "$stage/state/"; fi
done
if [ -d "$DATA/webgate_xml" ]; then
  xml_kb=$(du -sk "$DATA/webgate_xml" | cut -f1)
  if [ "$xml_kb" -le $((XML_MAX_MB * 1024)) ]; then cp -a "$DATA/webgate_xml" "$stage/state/webgate_xml"
  else log "WARNING: data/webgate_xml is $((xml_kb / 1024)) MB (> $XML_MAX_MB) - left out"; fi
fi

# --- 5. pack, verify, prune, offsite
tmp="$OUT/.$stamp.tar.gz.partial"
tar -czf "$tmp" -C "$stage" dbgate accounts state
listing=$(tar -tzf "$tmp") || { rm -f "$tmp"; log "ABORT: the tarball does not read back (tar -tzf)"; exit 1; }
for must in dbgate/ accounts/ state/README.txt; do
  echo "$listing" | grep -qx -- "$must" || { rm -f "$tmp"; log "ABORT: tarball lacks $must"; exit 1; }
done
if [ -f "$DB/storage/objects.dat" ] && ! echo "$listing" | grep -qx 'dbgate/storage/objects.dat'; then rm -f "$tmp"; log "ABORT: tarball lacks objects.dat"; exit 1; fi
if [ -f "$DB/sql/login_characters.tsv" ] && ! echo "$listing" | grep -qx 'dbgate/sql/login_characters.tsv'; then rm -f "$tmp"; log "ABORT: tarball lacks login_characters.tsv"; exit 1; fi
mv -f "$tmp" "$OUT/$stamp.tar.gz"
log "backup $OUT/$stamp.tar.gz ($(stat -c %s "$OUT/$stamp.tar.gz") bytes, $(echo "$listing" | grep -vc '/$') files, verified)"
ls -1 "$OUT"/*.tar.gz 2>/dev/null | sort -r | tail -n +$((KEEP + 1)) | while read -r f; do rm -f "$f"; echo "pruned $(basename "$f")"; done
if [ -n "${DFI_BACKUP_RSYNC:-}" ]; then
  if rsync -a --partial -e "ssh -o BatchMode=yes -o ConnectTimeout=20" "$OUT/$stamp.tar.gz" "$DFI_BACKUP_RSYNC"; then log "offsite: $DFI_BACKUP_RSYNC ok"
  else log "WARNING: offsite rsync to $DFI_BACKUP_RSYNC FAILED (local backup kept)"; fi
fi
