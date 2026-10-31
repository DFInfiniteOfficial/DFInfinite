#!/usr/bin/env bash
# [fresh wipe 2026-10-24] Fresh-world wipe of the ARENA server (/opt/dfi-arena; DFI_WIPE_ROOT=/opt/dfi-arena-staging for the
# private staging copy) - see fresh_wipe.sh and Source/notes/fresh_wipe_2026-10-24.md. Keeps arena_mode.properties, stack.env,
# classes_arena, secrets, listing. Run as root from a /tmp copy:
#   cp /opt/dfi/linux/fresh_wipe.sh /opt/dfi/linux/wipe_arena.sh /tmp/ && sudo bash /tmp/wipe_arena.sh live
#   sudo bash /tmp/wipe_arena.sh restore <backup dir>       (rollback; systemctl stop dfi-arena first, start after)
D="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
R=${DFI_WIPE_ROOT:-/opt/dfi-arena}
act=${1:-inventory}; dir=${2:-$R/wipe_backups/$(date -u +%Y%m%d_%H%M)}
exec bash "$D/fresh_wipe.sh" "$act" "$R" "$dir" "${@:3}"
