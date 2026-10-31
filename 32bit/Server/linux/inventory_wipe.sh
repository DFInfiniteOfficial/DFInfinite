#!/usr/bin/env bash
# [inventory clear 2026-10-22, Source/notes/inventory_clear_fix.md] Owner emergency tool: list / wipe the inventory of an
# OFFLINE character through the running dbgate (the same 513 storage read / write the GameLogic uses). Run as the dfi user:
#   sudo -u dfi /opt/dfi/linux/inventory_wipe.sh list <CharacterID>
#   sudo -u dfi /opt/dfi/linux/inventory_wipe.sh wipe <CharacterID> backpack|all|under:<resource> [--dry-run] [--bank] [--keep-starting-gear no]
#   sudo -u dfi /opt/dfi/linux/inventory_wipe.sh restore <CharacterID> <backup .bin>
# CharacterIDs: Source/server_host/dbgate/sql/login_characters.tsv (4th column). A wipe/restore first runs backup_db.sh, refuses
# while the character is online or left less than 90 s ago (Frontend log), and keeps the old record in
# Source/server_host/dbgate/inventory_wipe_backups/gf_<M>_<time>.bin.
set -eu
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="${DFI_ROOT:-$(cd "$SELF_DIR/.." && pwd)}"
JAVA="${JAVA:-/usr/lib/jvm/temurin-8-jdk-amd64/bin/java}"
CP="$ROOT/Source/server_host/classes:$ROOT/Source/tools/quest_check/xstream_jvm_shadow/classes:$ROOT/Build/All/test1048.jar"
# [audit 3 L1-37] the dbgate of THIS root: port 31104 + the stack's port offset (DFI_PORT_OFFSET, else <root>/linux/stack.env, else 0).
# It used to be fixed to main's 31104, so a run from the arena root wiped the same character id on MAIN (ids collide across servers).
OFF="${DFI_PORT_OFFSET:-}"
if [ -z "$OFF" ] && [ -f "$ROOT/linux/stack.env" ]; then OFF=$(grep -E '^DFI_PORT_OFFSET=' "$ROOT/linux/stack.env" | tail -n 1 | cut -d= -f2 | tr -d '[:space:]'); fi
OFF="${OFF:-0}"
case "$OFF" in ''|*[!0-9]*) echo "inventory_wipe: bad port offset '$OFF'" >&2; exit 2 ;; esac
GATE="${DFI_GATE:-127.0.0.1:$((31104 + OFF))}"
# a root other than main must resolve to its own offset - never fall back silently to main's gate
case "$ROOT" in /opt/dfi) [ "$OFF" = 0 ] || { echo "inventory_wipe: main root with port offset $OFF - refusing" >&2; exit 2; } ;; /opt/dfi-arena*) [ "$OFF" != 0 ] || { echo "inventory_wipe: $ROOT has no DFI_PORT_OFFSET (stack.env missing?) - refusing to talk to main's dbgate" >&2; exit 2; } ;; esac
echo "inventory_wipe: root $ROOT, dbgate $GATE" >&2
cmd=${1:?list|wipe|restore}
if [ "$cmd" != "list" ] && ! printf '%s\n' "$@" | grep -qx -- "--dry-run"; then
  bash "$ROOT/linux/backup_db.sh"
fi
cd "$ROOT"
exec "$JAVA" -Xmx512m -Ddfhost.dataRoot="$ROOT/data/dev/dfdata" -Ddfhost.proxy.catalogDir="$ROOT/Source/catalog" -cp "$CP" \
  dfhost.dbgate.InventoryWipeTool "$@" --gate "$GATE" --frontend-log "$ROOT/data/frontend_host.log" \
  --backup-dir "$ROOT/Source/server_host/dbgate"
