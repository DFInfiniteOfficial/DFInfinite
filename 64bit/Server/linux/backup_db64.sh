#!/usr/bin/env bash
# Back up the 64-bit server's own state (2026-10-30): a save-all first (stack64.sh save), then state/dbgate (storage/ FIRST,
# sql/ LAST: an object record without its row is harmless, the other way round is not), the accounts and the side files of
# state/ -> <root>/backups/<yyyyMMdd_HHmmss>.tar.gz, newest KEEP (default 96 = 2 days at */30) kept. Secrets are NOT included
# (keep an offline copy of <root>/secrets). Restore: systemctl stop dfi64, unpack into <root>, start.
# cron (install_dfi64.sh adds it, as the dfi user):  */30 * * * * DFI_ROOT=/opt/dfi64 /opt/dfi64/linux/backup_db64.sh
set -eu
set -o pipefail
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
R="${DFI_ROOT:-$(cd "$SELF_DIR/.." && pwd)}"
OUT="${DFI_BACKUP_DIR:-$R/backups}"
KEEP="${KEEP:-96}"
stamp=$(date +%Y%m%d_%H%M%S)
log() { echo "$(date -u '+%F %T') backup_db64: $*"; }
mkdir -p "$OUT"
[ "${DFI_BACKUP_NO_SAVE:-0}" = 1 ] || bash "$SELF_DIR/stack64.sh" save || log "WARNING: save-all not confirmed - copying anyway"
cd "$R"
items=()
[ -d state/dbgate/storage ] && items+=(state/dbgate/storage)
[ -d state/dbgate/sql ] && items+=(state/dbgate/sql)
for f in state/dbgate/schema.txt state/accounts state/listing.properties state/news.json state/pirate_ships.properties \
         state/map_sharing.properties state/recall_cooldowns.properties state/clan_build_ranks.properties state/skill_extensions.properties \
         state/tester_token.properties state/tester_token_ledger.txt state/ocean.properties state/parry_disabled.properties \
         state/auction state/bank state/craft; do
  [ -e "$f" ] && items+=("$f")
done
[ ${#items[@]} -gt 0 ] || { log "nothing to back up"; exit 0; }
tmp="$OUT/.$stamp.tar.gz"
# tar exit 1 = "file changed as we read it" (the server is live, set -e would abort the backup): a warning; 2 = a real error
rc=0
tar -czf "$tmp" --warning=no-file-changed --warning=no-file-removed --exclude='*.lock' --exclude='*.tmp*' --exclude='*.torn-*' "${items[@]}" || rc=$?
if [ "$rc" -gt 1 ]; then rm -f "$tmp"; log "ABORT: tar failed (rc $rc)"; exit 1; fi
[ "$rc" -eq 0 ] || log "WARNING: files changed during the copy (tar rc 1); kept"
tar -tzf "$tmp" >/dev/null
mv "$tmp" "$OUT/$stamp.tar.gz"
log "wrote $OUT/$stamp.tar.gz ($(du -h "$OUT/$stamp.tar.gz" | cut -f1))"
ls -1 "$OUT"/*.tar.gz 2>/dev/null | sort -r | tail -n +$((KEEP + 1)) | while read -r f; do rm -f "$f"; done
